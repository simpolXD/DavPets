package com.abyssaldominion.pets.data;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import java.nio.file.Path;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class LedgerTest {
    @TempDir Path dir;
    @Test void failedWithdrawalNeverRemovesOwnershipAndSerialCanOnlyBeRedeemedOnce() throws Exception {
        try (var db = new Ledger(dir.resolve("pets.db"))) {
            var owner = UUID.randomUUID(); var serial = UUID.randomUUID();
            db.saveProfile(new Ledger.ProfileRow(owner, 1, "owns pet"));
            assertThrows(Exception.class, () -> db.withdraw(new Ledger.ProfileRow(owner, 2, "removed"), 0, serial, "payload"));
            assertEquals("owns pet", db.loadProfile(owner).data());
            assertNull(db.egg(serial));
            db.withdraw(new Ledger.ProfileRow(owner, 2, "removed"), 1, serial, "payload");
            assertEquals("removed", db.loadProfile(owner).data());
            db.delivered(serial, owner);
            assertTrue(db.prepareRedeem(serial, "payload", owner));
            assertFalse(db.prepareRedeem(serial, "payload", owner));
            db.finishRedeem(serial, owner, new Ledger.ProfileRow(owner, 3, "owns again"), 2);
            assertEquals("REDEEMED", db.egg(serial).state());
            assertFalse(db.prepareRedeem(serial, "payload", UUID.randomUUID()));
        }
    }
    @Test void withdrawalRequiresAnAdvancingOwnershipSnapshot() throws Exception {
        try (var db = new Ledger(dir.resolve("pets.db"))) {
            var owner = UUID.randomUUID(); var serial = UUID.randomUUID();
            db.saveProfile(new Ledger.ProfileRow(owner, 7, "still owns pet"));
            assertThrows(java.sql.SQLException.class, () -> db.withdraw(
                    new Ledger.ProfileRow(owner, 7, "removed pet"), 7, serial, "payload"));
            assertEquals("still owns pet", db.loadProfile(owner).data());
            assertNull(db.egg(serial));
        }
    }
    @Test void oldAsyncSnapshotsCannotOverwriteNewerCommittedProfile() throws Exception {
        try (var db = new Ledger(dir.resolve("pets.db"))) {
            var id = UUID.randomUUID();
            db.saveProfile(new Ledger.ProfileRow(id, 9, "new"));
            db.saveProfile(new Ledger.ProfileRow(id, 3, "stale"));
            assertEquals("new", db.loadProfile(id).data());
        }
    }
    @Test void redemptionCannotConsumeASerialWithoutAnAdvancingProfile() throws Exception {
        try (var db = new Ledger(dir.resolve("pets.db"))) {
            var owner = UUID.randomUUID(); var serial = UUID.randomUUID();
            db.saveProfile(new Ledger.ProfileRow(owner, 5, "no pet yet"));
            db.issue(serial, "payload", owner); db.delivered(serial, owner);
            assertTrue(db.prepareRedeem(serial, "payload", owner));
            assertThrows(java.sql.SQLException.class, () -> db.finishRedeem(serial, owner,
                    new Ledger.ProfileRow(owner, 5, "adopted pet"), 5));
            assertEquals("no pet yet", db.loadProfile(owner).data());
            assertEquals("REDEEMING", db.egg(serial).state());
        }
    }
    @Test void interruptedRedemptionRecoversTheSameSerialNotNewOwnership() throws Exception {
        var owner = UUID.randomUUID(); var serial = UUID.randomUUID();
        try (var db = new Ledger(dir.resolve("pets.db"))) {
            db.issue(serial, "signed", owner); db.delivered(serial, owner);
            assertTrue(db.prepareRedeem(serial, "signed", owner));
        }
        try (var db = new Ledger(dir.resolve("pets.db"))) {
            db.recover();
            assertEquals("PENDING_DELIVERY", db.egg(serial).state());
            assertEquals(1, db.pending(owner).size());
            assertNull(db.loadProfile(owner));
        }
    }
}
