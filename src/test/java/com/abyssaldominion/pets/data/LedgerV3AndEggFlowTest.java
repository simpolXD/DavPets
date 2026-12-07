package com.abyssaldominion.pets.data;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import com.abyssaldominion.pets.config.Messages;
import com.abyssaldominion.pets.config.Settings;
import com.abyssaldominion.pets.gui.MenuHolder;
import com.abyssaldominion.pets.pet.*;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Logger;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class LedgerV3AndEggFlowTest {
    @TempDir Path dir;

    private static EggPayload samplePayload(UUID serial, String petId, int tier, double xp, UUID instanceId) {
        return new EggPayload(serial, petId, tier, xp, instanceId, 0L, Map.of(), Set.of("tier:1"));
    }

    @Test
    void migratesV2DatabaseAtomicallyToV3PreservingProfilesEggsAndAuditTrail() throws Exception {
        Path dbPath = dir.resolve("pets.db");
        UUID playerA = UUID.randomUUID();
        UUID playerB = UUID.randomUUID();
        UUID serialIssued = UUID.randomUUID();
        UUID serialPending = UUID.randomUUID();
        UUID serialRedeemed = UUID.randomUUID();
        UUID instIssued = UUID.randomUUID();
        UUID instPending = UUID.randomUUID();
        UUID instRedeemed = UUID.randomUUID();

        var pIssued = samplePayload(serialIssued, "fenrir", 12, 45.5, instIssued);
        var pPending = samplePayload(serialPending, "azrath", 3, 0.0, instPending);
        var pRedeemed = samplePayload(serialRedeemed, "vorthak", 60, 0.0, instRedeemed);

        // Seed a realistic Schema v2 SQLite database directly.
        Class.forName("org.sqlite.JDBC");
        try (var conn = DriverManager.getConnection("jdbc:sqlite:" + dbPath.toAbsolutePath());
             var st = conn.createStatement()) {
            st.execute("CREATE TABLE profiles(uuid TEXT PRIMARY KEY,revision INTEGER NOT NULL,data TEXT NOT NULL)");
            st.execute("CREATE TABLE eggs(serial TEXT PRIMARY KEY,payload TEXT NOT NULL,state TEXT NOT NULL,owner_uuid TEXT,created INTEGER NOT NULL)");
            st.execute("CREATE TABLE meta(key TEXT PRIMARY KEY,value TEXT NOT NULL)");
            st.execute("CREATE TABLE reward_claims(instance TEXT NOT NULL,claim TEXT NOT NULL,owner_uuid TEXT NOT NULL,PRIMARY KEY(instance,claim))");
            st.execute("PRAGMA user_version=2");

            try (var q = conn.prepareStatement("INSERT INTO profiles(uuid,revision,data) VALUES(?,?,?)")) {
                q.setString(1, playerA.toString()); q.setLong(2, 4L); q.setString(3, "schema-version: 2");
                q.executeUpdate();
            }
            try (var q = conn.prepareStatement("INSERT INTO eggs(serial,payload,state,owner_uuid,created) VALUES(?,?,?,?,?)")) {
                q.setString(1, serialIssued.toString()); q.setString(2, pIssued.encoded()); q.setString(3, "ISSUED"); q.setNull(4, java.sql.Types.VARCHAR); q.setLong(5, 1000L); q.executeUpdate();
                q.setString(1, serialPending.toString()); q.setString(2, pPending.encoded()); q.setString(3, "PENDING_DELIVERY"); q.setString(4, playerA.toString()); q.setLong(5, 2000L); q.executeUpdate();
                q.setString(1, serialRedeemed.toString()); q.setString(2, pRedeemed.encoded()); q.setString(3, "REDEEMED"); q.setString(4, playerB.toString()); q.setLong(5, 3000L); q.executeUpdate();
            }
        }

        try (var ledger = new Ledger(dbPath)) {
            assertEquals(3, ledger.schemaVersion());
            assertNotNull(ledger.meta("schema-v3-migrated-at"));
            assertEquals(4L, ledger.loadProfile(playerA).revision());

            Ledger.EggRow rIssued = ledger.inspectEgg(serialIssued.toString());
            assertEquals("fenrir", rIssued.petId());
            assertEquals(instIssued.toString(), rIssued.instanceId());
            assertEquals(12, rIssued.tier());
            assertEquals(45.5, rIssued.xp(), 1e-6);
            assertEquals("ISSUED", rIssued.state());
            assertEquals("LEGACY_V2", rIssued.source());

            Ledger.EggRow rPending = ledger.inspectEgg(serialPending.toString());
            assertEquals("azrath", rPending.petId());
            assertEquals(playerA.toString(), rPending.ownerUuid());
            assertEquals(playerA.toString(), rPending.issuedToUuid());

            Ledger.EggRow rRedeemed = ledger.inspectEgg(serialRedeemed.toString());
            assertEquals("REDEEMED", rRedeemed.state());
            assertNull(rRedeemed.ownerUuid());
            assertEquals(playerB.toString(), rRedeemed.redeemedByUuid());

            assertFalse(ledger.auditForSerial(serialIssued.toString(), 10).isEmpty());
            assertEquals("MIGRATED_V2_TO_V3", ledger.auditForSerial(serialIssued.toString(), 10).getFirst().event());
        }
    }

    @Test
    void rejectsUnsupportedSchemaVersionsAndCorruptV2RowsFailClosed() throws Exception {
        Path badVersion = dir.resolve("bad-version.db");
        try (var conn = DriverManager.getConnection("jdbc:sqlite:" + badVersion.toAbsolutePath());
             var st = conn.createStatement()) {
            st.execute("PRAGMA user_version=99");
        }
        assertThrows(SQLException.class, () -> new Ledger(badVersion));

        Path corruptV2 = dir.resolve("corrupt-v2.db");
        try (var conn = DriverManager.getConnection("jdbc:sqlite:" + corruptV2.toAbsolutePath());
             var st = conn.createStatement()) {
            st.execute("CREATE TABLE profiles(uuid TEXT PRIMARY KEY,revision INTEGER NOT NULL,data TEXT NOT NULL)");
            st.execute("CREATE TABLE eggs(serial TEXT PRIMARY KEY,payload TEXT NOT NULL,state TEXT NOT NULL,owner_uuid TEXT,created INTEGER NOT NULL)");
            st.execute("CREATE TABLE meta(key TEXT PRIMARY KEY,value TEXT NOT NULL)");
            st.execute("CREATE TABLE reward_claims(instance TEXT NOT NULL,claim TEXT NOT NULL,owner_uuid TEXT NOT NULL,PRIMARY KEY(instance,claim))");
            st.execute("INSERT INTO eggs VALUES('not-a-serial','not-base64!!!','ISSUED',NULL,1000)");
            st.execute("PRAGMA user_version=2");
        }
        assertThrows(SQLException.class, () -> new Ledger(corruptV2));
        // Confirm schema stayed at 2 after rollback (no partial corruption).
        try (var conn = DriverManager.getConnection("jdbc:sqlite:" + corruptV2.toAbsolutePath());
             var st = conn.createStatement();
             var rs = st.executeQuery("PRAGMA user_version")) {
            assertTrue(rs.next());
            assertEquals(2, rs.getInt(1));
        }
    }

    @Test
    void enforcesExternalGrantIdempotencyAndLiveInstanceUniqueness() throws Exception {
        try (var db = new Ledger(dir.resolve("pets.db"))) {
            UUID target = UUID.randomUUID();
            UUID s1 = UUID.randomUUID();
            UUID s2 = UUID.randomUUID();
            UUID inst1 = UUID.randomUUID();
            UUID inst2 = UUID.randomUUID();

            var first = db.grantEgg(s1.toString(), samplePayload(s1, "fenrir", 1, 0, inst1),
                    "ecocrates:mythic", "order-123", "CONSOLE", "CONSOLE", target, "op-1");
            assertTrue(first.created());
            assertEquals(s1.toString(), first.row().serial());

            // Same (source, external_grant_id) returns idempotent no-op without minting s2.
            var dup = db.grantEgg(s2.toString(), samplePayload(s2, "fenrir", 1, 0, inst2),
                    "ecocrates:mythic", "order-123", "CONSOLE", "CONSOLE", target, "op-2");
            assertFalse(dup.created());
            assertEquals(s1.toString(), dup.row().serial());
            assertNull(db.inspectEgg(s2.toString()));

            // Different serial reusing the SAME live instance_id is blocked by partial UNIQUE index.
            assertThrows(SQLException.class, () -> db.grantEgg(
                    s2.toString(), samplePayload(s2, "fenrir", 1, 0, inst1),
                    "ADMIN", null, "ADMIN", "mod", target, "op-3"));
        }
    }

    @Test
    void enforcesOperationIdFencingOptimisticRevisionAndSpentOrRevokedRejection() throws Exception {
        try (var db = new Ledger(dir.resolve("pets.db"))) {
            UUID playerA = UUID.randomUUID();
            UUID playerB = UUID.randomUUID();
            UUID serial = UUID.randomUUID();
            UUID instanceId = UUID.randomUUID();
            EggPayload payload = samplePayload(serial, "drakon", 15, 10.0, instanceId);

            db.saveProfile(new Ledger.ProfileRow(playerA, 5L, "owns-drakon"));

            // Stale expectedRevision (4 != 5) is rejected cleanly.
            assertThrows(SQLException.class, () -> db.withdraw(
                    playerA, 4L, "removed-drakon", serial.toString(), payload, "op-w-stale"));
            assertNull(db.inspectEgg(serial.toString()));
            assertEquals(5L, db.loadProfile(playerA).revision());

            // Valid withdrawal advances revision 5 -> 6 and creates PENDING_DELIVERY egg.
            Ledger.EggRow withdrawn = db.withdraw(
                    playerA, 5L, "removed-drakon", serial.toString(), payload, "op-w1");
            assertEquals("PENDING_DELIVERY", withdrawn.state());
            assertEquals(6L, db.loadProfile(playerA).revision());

            // Inventory-full deferral -> PENDING_CLAIM -> delivered -> ISSUED.
            db.markPendingClaim(serial.toString(), playerA, "op-w1", "inventory-full");
            assertEquals("PENDING_CLAIM", db.inspectEgg(serial.toString()).state());
            assertEquals(1, db.pending(playerA).size());

            db.delivered(serial.toString(), playerA, "op-del1");
            assertEquals("ISSUED", db.inspectEgg(serial.toString()).state());
            assertTrue(db.pending(playerA).isEmpty());

            // Player B begins redemption under op-r1; duplicate/concurrent prepareRedeem returns null.
            Ledger.EggRow reserved = db.prepareRedeem(serial.toString(), payload.encoded(), playerB, "op-r1");
            assertNotNull(reserved);
            assertEquals("REDEEMING", reserved.state());
            assertNull(db.prepareRedeem(serial.toString(), payload.encoded(), playerB, "op-r2"));

            // Stale / mismatched operation_id cannot commit, abort, or returnToInbox.
            assertThrows(IllegalStateException.class, () -> db.finishRedeem(
                    playerB, 0L, "adopted-drakon", serial.toString(), "op-wrong"));
            assertThrows(IllegalStateException.class, () -> db.abortRedeem(
                    serial.toString(), "op-wrong", "stale"));
            assertThrows(IllegalStateException.class, () -> db.returnToInbox(
                    serial.toString(), playerB, "op-wrong", "stale"));
            assertEquals("REDEEMING", db.inspectEgg(serial.toString()).state());

            // Cannot revoke while REDEEMING.
            assertThrows(IllegalStateException.class, () -> db.revokeEgg(
                    serial.toString(), "ADMIN", "mod", "test"));

            // Matching op-r1 commits REDEEMED + profile atomically.
            Ledger.EggRow committed = db.finishRedeem(
                    playerB, 0L, "adopted-drakon", serial.toString(), "op-r1");
            assertEquals("REDEEMED", committed.state());
            assertEquals(playerB.toString(), committed.redeemedByUuid());
            assertEquals(1L, db.loadProfile(playerB).revision());

            // Spent egg is permanently rejected even if replayed/restored, and cannot be revoked.
            assertNull(db.prepareRedeem(serial.toString(), payload.encoded(), playerA, "op-replay"));
            assertThrows(IllegalStateException.class, () -> db.revokeEgg(
                    serial.toString(), "ADMIN", "mod", "too-late"));

            // Revoked unredeemed egg is also permanently rejected.
            UUID serialRevoked = UUID.randomUUID();
            EggPayload revPayload = samplePayload(serialRevoked, "valdris", 2, 0.0, UUID.randomUUID());
            db.grantEgg(serialRevoked.toString(), revPayload, "ADMIN", null, "ADMIN", "mod", playerA, "op-g2");
            db.delivered(serialRevoked.toString(), playerA, "op-d2");
            Ledger.EggRow revoked = db.revokeEgg(serialRevoked.toString(), "ADMIN", "mod", "chargeback");
            assertEquals("REVOKED", revoked.state());
            assertNull(db.prepareRedeem(serialRevoked.toString(), revPayload.encoded(), playerA, "op-r-revoked"));

            // Audit trail captured every lifecycle event.
            List<Ledger.AuditRow> trail = db.auditForSerial(serial.toString(), 20);
            var events = trail.stream().map(Ledger.AuditRow::event).toList();
            assertTrue(events.containsAll(List.of(
                    "WITHDRAW_ISSUED", "QUEUED_FOR_CLAIM", "DELIVERED", "REDEEM_STARTED", "REDEEM_COMMITTED")));
        }
    }

    @Test
    void simulatedMidRedemptionCrashRecoversToPendingClaimWithoutDuplicatingSerialOrOwnership() throws Exception {
        Path dbPath = dir.resolve("crash.db");
        UUID player = UUID.randomUUID();
        UUID serial = UUID.randomUUID();
        EggPayload payload = samplePayload(serial, "ragnarok", 20, 0.0, UUID.randomUUID());

        try (var db = new Ledger(dbPath)) {
            db.grantEgg(serial.toString(), payload, "ecocrates:storm", null, "CONSOLE", "CONSOLE", player, "op-1");
            db.delivered(serial.toString(), player, "op-2");
            assertNotNull(db.prepareRedeem(serial.toString(), payload.encoded(), player, "op-crash"));
            // Simulate hard crash before finishRedeem commits.
        }

        try (var db = new Ledger(dbPath)) {
            int recovered = db.recover();
            assertEquals(1, recovered);
            assertEquals(1L, db.eggCount());
            Ledger.EggRow row = db.inspectEgg(serial.toString());
            assertEquals("PENDING_CLAIM", row.state());
            assertEquals(player.toString(), row.ownerUuid());
            assertNull(row.operationId());
            assertNull(db.loadProfile(player));
            assertEquals(1, db.pending(player).size());
            assertEquals("STARTUP_RECOVER", db.auditForSerial(serial.toString(), 5).getFirst().event());
        }
    }

    @Test
    void menuHolderBindsConfirmationSnapshotAndRejectsStaleRevisionOrInstance() {
        UUID viewer = UUID.randomUUID();
        UUID instExpected = UUID.randomUUID();
        UUID instChanged = UUID.randomUUID();
        var holder = new MenuHolder(MenuHolder.Type.CONFIRM, viewer, viewer, 1, "fenrir",
                7L, instExpected, 15, 22.5);
        assertEquals(7L, holder.expectedRevision());
        assertEquals(instExpected, holder.expectedInstanceId());
        assertEquals(15, holder.expectedTier());
        assertEquals(22.5, holder.expectedXp(), 1e-6);

        // Verify PetEggService.withdraw rejects stale revision or stale instanceId before touching DB.
        var plugin = mock(AbyssalPetsPlugin.class);
        var store = mock(PlayerDataStore.class);
        var service = mock(PetService.class);
        var messages = mock(Messages.class);
        var settings = mock(Settings.class);
        var player = mock(Player.class);
        var pet = mock(Pet.class);

        when(plugin.getName()).thenReturn("AbyssalDominionPets");
        when(plugin.getName()).thenReturn("AbyssalDominionPets");
        when(plugin.namespace()).thenReturn("abyssaldominionpets");
        when(plugin.getDataFolder()).thenReturn(dir.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(plugin.store()).thenReturn(store);
        when(plugin.service()).thenReturn(service);
        when(plugin.settings()).thenReturn(settings);
        when(plugin.messages()).thenReturn(messages);
        when(store.submit(any())).thenReturn(CompletableFuture.completedFuture(false));
        when(service.messages()).thenReturn(messages);
        when(service.withdrawBlockReason(player, pet)).thenReturn(null);
        when(pet.id()).thenReturn("fenrir");
        when(pet.name()).thenReturn("Fenrir");

        var profile = new PlayerProfile(viewer, "Tester");
        profile.addPet("fenrir", 15, 22.5, instExpected, 0L);
        profile.restoreRevision(8L); // Revision advanced from 7 -> 8 after confirm GUI opened!
        when(service.profile(player)).thenReturn(profile);

        var eggService = new PetEggService(plugin);
        // Stale revision (7 != 8) rejected cleanly:
        assertFalse(eggService.withdraw(player, pet, holder.expectedRevision(), holder.expectedInstanceId()));
        // Stale instanceId rejected cleanly:
        assertFalse(eggService.withdraw(player, pet, 8L, instChanged));
        verify(store, never()).withdraw(any(Ledger.ProfileRow.class), anyLong(), anyString(), any(), anyString());
        verify(messages, times(2)).send(eq(player), eq("egg-withdraw-ineligible"), anyMap());

        // Console-only grantFromConsole rejects non-console sender:
        assertNull(eggService.grantFromConsole(player, viewer, "Tester", pet, 1, "console", null).join());
        verify(messages).send(player, "egg-grant-console-only");

        // Console sender passes console check (and rejects invalid tier cleanly without DB write):
        ConsoleCommandSender console = mock(ConsoleCommandSender.class);
        when(pet.spawnEgg()).thenReturn(new Pet.SpawnEgg(true, "bone", "Fenrir Egg", List.of(), true, 0));
        when(pet.maxTier()).thenReturn(60);
        assertNull(eggService.grantFromConsole(console, viewer, "Tester", pet, 99, "console", null).join());
        verify(messages).send(eq(console), eq("operation-rejected"), anyMap());
    }
}
