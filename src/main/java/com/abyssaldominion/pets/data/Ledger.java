package com.abyssaldominion.pets.data;

import java.nio.file.*;
import java.sql.*;
import java.util.*;

/**
 * Authoritative SQLite v3 transactional ledger. Invoke on the single ordered storage executor.
 * No Bukkit objects enter this class. FULL synchronous WAL + BEGIN IMMEDIATE commits precede delivery.
 */
public final class Ledger implements AutoCloseable {
    public static final int SCHEMA_VERSION = 3;

    public static final String STATE_PENDING_DELIVERY = "PENDING_DELIVERY";
    public static final String STATE_PENDING_CLAIM = "PENDING_CLAIM";
    public static final String STATE_ISSUED = "ISSUED";
    public static final String STATE_REDEEMING = "REDEEMING";
    public static final String STATE_REDEEMED = "REDEEMED";
    public static final String STATE_REVOKED = "REVOKED";

    private static final Set<String> VALID_STATES = Set.of(
            STATE_PENDING_DELIVERY, STATE_PENDING_CLAIM, STATE_ISSUED,
            STATE_REDEEMING, STATE_REDEEMED, STATE_REVOKED
    );

    public record ProfileRow(UUID uuid, long revision, String data) {}

    public record EggRow(
            String serial,
            String petId,
            String instanceId,
            int tier,
            double xp,
            String payload,
            String state,
            String source,
            String externalGrantId,
            String ownerUuid,
            String issuedToUuid,
            String redeemedByUuid,
            String operationId,
            long createdAt,
            long updatedAt,
            Long deliveredAt,
            Long redeemedAt
    ) {
        public UUID owner() {
            return ownerUuid == null ? null : UUID.fromString(ownerUuid);
        }

        public long created() {
            return createdAt;
        }

        public UUID serialUuid() {
            return UUID.fromString(serial);
        }
    }

    public record AuditRow(
            long id,
            long ts,
            String serial,
            String event,
            String actorType,
            String actorId,
            String targetUuid,
            String petId,
            String instanceId,
            String operationId,
            String fromState,
            String toState,
            String details
    ) {}

    public record GrantResult(boolean created, EggRow row) {}

    private static final String EGG_COLUMNS =
            "serial,pet_id,instance_id,tier,xp,payload,state,source,external_grant_id,"
                    + "owner_uuid,issued_to_uuid,redeemed_by_uuid,operation_id,"
                    + "created_at,updated_at,delivered_at,redeemed_at";

    private static final String AUDIT_COLUMNS =
            "id,ts,serial,event,actor_type,actor_id,target_uuid,pet_id,instance_id,"
                    + "operation_id,from_state,to_state,details";

    private final Connection connection;

    public Ledger(Path path) throws Exception {
        Files.createDirectories(path.toAbsolutePath().getParent());
        Class.forName("org.sqlite.JDBC");
        connection = DriverManager.getConnection("jdbc:sqlite:" + path.toAbsolutePath());
        try {
            try (var s = connection.createStatement()) {
                s.execute("PRAGMA busy_timeout=5000");
                s.execute("PRAGMA journal_mode=WAL");
                s.execute("PRAGMA synchronous=FULL");
                s.execute("PRAGMA foreign_keys=ON");
            }
            int version = readUserVersion();
            if (version == 0) {
                initializeSchemaV3();
            } else if (version == 2) {
                migrateV2ToV3();
            } else if (version == SCHEMA_VERSION) {
                verifySchemaV3();
            } else {
                throw new SQLException("Unsupported pets.db schema " + version);
            }
        } catch (Exception e) {
            try {
                connection.close();
            } catch (Exception closeError) {
                e.addSuppressed(closeError);
            }
            throw e;
        }
    }

    private int readUserVersion() throws SQLException {
        try (var s = connection.createStatement(); var r = s.executeQuery("PRAGMA user_version")) {
            if (!r.next()) {
                throw new SQLException("Unable to read pets.db user_version");
            }
            return r.getInt(1);
        }
    }

    public synchronized int schemaVersion() throws SQLException {
        return readUserVersion();
    }

    private void initializeSchemaV3() throws SQLException {
        transaction(() -> {
            try (var s = connection.createStatement()) {
                createBaseTables(s);
                createEggsV3Table(s, "eggs");
                createEggsV3Indexes(s);
                createAuditTableAndIndexes(s);
                s.execute("PRAGMA user_version=" + SCHEMA_VERSION);
            }
            return null;
        });
    }

    private void migrateV2ToV3() throws SQLException {
        transaction(() -> {
            long now = System.currentTimeMillis();
            try (var s = connection.createStatement()) {
                createBaseTables(s);
                createEggsV3Table(s, "eggs_v3");
                createAuditTableAndIndexes(s);
            }
            List<LegacyV2Egg> legacyRows = new ArrayList<>();
            try (var q = connection.prepareStatement("SELECT serial,payload,state,owner_uuid,created FROM eggs");
                 var r = q.executeQuery()) {
                while (r.next()) {
                    legacyRows.add(new LegacyV2Egg(
                            r.getString(1), r.getString(2), r.getString(3), r.getString(4), r.getLong(5)));
                }
            }
            try (var ins = connection.prepareStatement(
                    "INSERT INTO eggs_v3(" + EGG_COLUMNS + ") VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")) {
                for (var old : legacyRows) {
                    if (old.serial() == null || old.payload() == null || old.state() == null || !VALID_STATES.contains(old.state())) {
                        throw new SQLException("Corrupt v2 egg row during migration: invalid serial/payload/state");
                    }
                    EggPayload decoded;
                    try {
                        decoded = EggPayload.decode(Base64.getDecoder().decode(old.payload()));
                    } catch (IllegalArgumentException ex) {
                        throw new SQLException("Corrupt v2 egg payload during migration for serial " + old.serial(), ex);
                    }
                    if (!decoded.serial().toString().equals(old.serial())) {
                        throw new SQLException("Corrupt v2 egg row: serial column does not match payload serial " + old.serial());
                    }
                    boolean redeemed = STATE_REDEEMED.equals(old.state());
                    String activeOwner = redeemed ? null : old.ownerUuid();
                    String redeemedBy = redeemed ? old.ownerUuid() : null;
                    Long deliveredAt = STATE_ISSUED.equals(old.state()) || STATE_REDEEMING.equals(old.state()) || redeemed
                            ? old.created() : null;
                    Long redeemedAt = redeemed ? old.created() : null;
                    ins.setString(1, old.serial());
                    ins.setString(2, decoded.petId());
                    ins.setString(3, decoded.instanceId().toString());
                    ins.setInt(4, decoded.tier());
                    ins.setDouble(5, decoded.xp());
                    ins.setString(6, old.payload());
                    ins.setString(7, old.state());
                    ins.setString(8, "LEGACY_V2");
                    ins.setNull(9, Types.VARCHAR);
                    setNullableString(ins, 10, activeOwner);
                    setNullableString(ins, 11, old.ownerUuid());
                    setNullableString(ins, 12, redeemedBy);
                    ins.setNull(13, Types.VARCHAR);
                    ins.setLong(14, old.created());
                    ins.setLong(15, old.created());
                    setNullableLong(ins, 16, deliveredAt);
                    setNullableLong(ins, 17, redeemedAt);
                    assertOneRow(ins.executeUpdate(), "v2->v3 egg migration insert");
                    insertAudit(now, old.serial(), "MIGRATED_V2_TO_V3", "SYSTEM", "migration",
                            old.ownerUuid(), decoded.petId(), decoded.instanceId().toString(),
                            null, old.state(), old.state(), "schema=2->3");
                }
            }
            try (var s = connection.createStatement()) {
                s.execute("DROP TABLE eggs");
                s.execute("ALTER TABLE eggs_v3 RENAME TO eggs");
                createEggsV3Indexes(s);
                s.execute("PRAGMA user_version=" + SCHEMA_VERSION);
            }
            putMetaInternal("schema-v3-migrated-at", Long.toString(now));
            return null;
        });
    }

    private void verifySchemaV3() throws SQLException {
        Set<String> tables = new HashSet<>();
        try (var s = connection.createStatement();
             var r = s.executeQuery("SELECT name FROM sqlite_master WHERE type='table'")) {
            while (r.next()) {
                tables.add(r.getString(1));
            }
        }
        for (String required : List.of("profiles", "eggs", "meta", "reward_claims", "egg_audit")) {
            if (!tables.contains(required)) {
                throw new SQLException("Corrupt schema v3 database: missing table " + required);
            }
        }
        transaction(() -> {
            try (var s = connection.createStatement()) {
                createEggsV3Indexes(s);
                s.execute("CREATE INDEX IF NOT EXISTS idx_egg_audit_serial ON egg_audit(serial,id)");
                s.execute("CREATE INDEX IF NOT EXISTS idx_egg_audit_target ON egg_audit(target_uuid,ts)");
            }
            return null;
        });
    }

    private static void createBaseTables(Statement s) throws SQLException {
        s.execute("CREATE TABLE IF NOT EXISTS profiles("
                + "uuid TEXT PRIMARY KEY,"
                + "revision INTEGER NOT NULL CHECK(revision >= 0),"
                + "data TEXT NOT NULL)");
        s.execute("CREATE TABLE IF NOT EXISTS meta(key TEXT PRIMARY KEY,value TEXT NOT NULL)");
        s.execute("CREATE TABLE IF NOT EXISTS reward_claims("
                + "instance TEXT NOT NULL,"
                + "claim TEXT NOT NULL,"
                + "owner_uuid TEXT NOT NULL,"
                + "PRIMARY KEY(instance,claim))");
    }

    private static void createEggsV3Table(Statement s, String tableName) throws SQLException {
        s.execute("CREATE TABLE IF NOT EXISTS " + tableName + "("
                + "serial TEXT PRIMARY KEY,"
                + "pet_id TEXT NOT NULL,"
                + "instance_id TEXT NOT NULL,"
                + "tier INTEGER NOT NULL CHECK(tier BETWEEN 1 AND 1000),"
                + "xp REAL NOT NULL CHECK(xp >= 0),"
                + "payload TEXT NOT NULL,"
                + "state TEXT NOT NULL CHECK(state IN ('PENDING_DELIVERY','PENDING_CLAIM','ISSUED','REDEEMING','REDEEMED','REVOKED')),"
                + "source TEXT NOT NULL,"
                + "external_grant_id TEXT,"
                + "owner_uuid TEXT,"
                + "issued_to_uuid TEXT,"
                + "redeemed_by_uuid TEXT,"
                + "operation_id TEXT,"
                + "created_at INTEGER NOT NULL,"
                + "updated_at INTEGER NOT NULL,"
                + "delivered_at INTEGER,"
                + "redeemed_at INTEGER)");
    }

    private static void createEggsV3Indexes(Statement s) throws SQLException {
        s.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_eggs_ext_grant "
                + "ON eggs(source,external_grant_id) WHERE external_grant_id IS NOT NULL");
        s.execute("CREATE UNIQUE INDEX IF NOT EXISTS idx_eggs_live_instance "
                + "ON eggs(instance_id) WHERE state IN ('PENDING_DELIVERY','PENDING_CLAIM','ISSUED','REDEEMING')");
        s.execute("CREATE INDEX IF NOT EXISTS idx_eggs_owner_state ON eggs(owner_uuid,state,created_at)");
        s.execute("CREATE INDEX IF NOT EXISTS idx_eggs_pet_state ON eggs(pet_id,state)");
    }

    private static void createAuditTableAndIndexes(Statement s) throws SQLException {
        s.execute("CREATE TABLE IF NOT EXISTS egg_audit("
                + "id INTEGER PRIMARY KEY AUTOINCREMENT,"
                + "ts INTEGER NOT NULL,"
                + "serial TEXT NOT NULL,"
                + "event TEXT NOT NULL,"
                + "actor_type TEXT NOT NULL,"
                + "actor_id TEXT,"
                + "target_uuid TEXT,"
                + "pet_id TEXT,"
                + "instance_id TEXT,"
                + "operation_id TEXT,"
                + "from_state TEXT,"
                + "to_state TEXT,"
                + "details TEXT)");
        s.execute("CREATE INDEX IF NOT EXISTS idx_egg_audit_serial ON egg_audit(serial,id)");
        s.execute("CREATE INDEX IF NOT EXISTS idx_egg_audit_target ON egg_audit(target_uuid,ts)");
    }

    // ---- Profile operations ----

    public synchronized ProfileRow loadProfile(UUID id) throws SQLException {
        try (var q = connection.prepareStatement("SELECT revision,data FROM profiles WHERE uuid=?")) {
            q.setString(1, id.toString());
            try (var r = q.executeQuery()) {
                return r.next() ? new ProfileRow(id, r.getLong(1), r.getString(2)) : null;
            }
        }
    }

    /** Background/monotonic snapshot save: older revisions silently no-op instead of overwriting newer commits. */
    public synchronized void saveProfile(ProfileRow p) throws SQLException {
        upsertMonotonic(p);
    }

    private int upsertMonotonic(ProfileRow p) throws SQLException {
        if (p == null || p.uuid() == null || p.revision() < 0 || p.data() == null || p.data().length() > 4_000_000) {
            throw new SQLException("Invalid profile snapshot");
        }
        try (var q = connection.prepareStatement(
                "INSERT INTO profiles(uuid,revision,data) VALUES(?,?,?) "
                        + "ON CONFLICT(uuid) DO UPDATE SET revision=excluded.revision,data=excluded.data "
                        + "WHERE excluded.revision>profiles.revision")) {
            q.setString(1, p.uuid().toString());
            q.setLong(2, p.revision());
            q.setString(3, p.data());
            return q.executeUpdate();
        }
    }

    private void upsertStrict(ProfileRow p) throws SQLException {
        assertOneRow(upsertMonotonic(p), "profile upsert for " + p.uuid());
    }

    private void checkRevision(UUID id, long expected) throws SQLException {
        ProfileRow existing = loadProfile(id);
        if (expected > 0) {
            if (existing == null || existing.revision() != expected) {
                throw new SQLException("Profile revision conflict; expected " + expected
                        + " but found " + (existing == null ? "none" : existing.revision()));
            }
        } else {
            if (existing != null && existing.revision() != 0) {
                throw new SQLException("Profile revision conflict; expected 0 but found " + existing.revision());
            }
        }
    }

    private static void requireAdvancingSnapshot(ProfileRow row, long expected) throws SQLException {
        if (row == null || expected < 0 || row.revision() <= expected) {
            throw new SQLException("Transaction snapshot must advance the expected profile revision");
        }
    }

    // ---- v3 Primary Egg Ledger API ----

    public synchronized GrantResult grantEgg(
            String serial,
            EggPayload payload,
            String source,
            String externalGrantId,
            String actorType,
            String actorId,
            UUID targetUuid,
            String operationId
    ) throws SQLException {
        Objects.requireNonNull(payload, "payload");
        Objects.requireNonNull(targetUuid, "targetUuid");
        String normSerial = requireNonBlank(serial, "serial", 64);
        if (!payload.serial().toString().equals(normSerial)) {
            throw new SQLException("Serial does not match payload serial");
        }
        String normSource = requireNonBlank(source, "source", 128);
        String normActorType = requireNonBlank(actorType, "actorType", 32);
        String normExtId = blankToNull(externalGrantId, 160);
        String normActorId = blankToNull(actorId, 128);
        String normOpId = blankToNull(operationId, 128);
        String encoded = payload.encoded();
        validateEncodedPayload(encoded);

        return transaction(() -> {
            if (normExtId != null) {
                EggRow existing = findByExternalGrant(normSource, normExtId);
                if (existing != null) {
                    return new GrantResult(false, existing);
                }
            }
            long now = System.currentTimeMillis();
            String target = targetUuid.toString();
            insertEggRow(normSerial, payload.petId(), payload.instanceId().toString(),
                    payload.tier(), payload.xp(), encoded, STATE_PENDING_DELIVERY,
                    normSource, normExtId, target, target, null, normOpId, now, now, null, null);
            insertAudit(now, normSerial, "GRANT_ISSUED", normActorType, normActorId, target,
                    payload.petId(), payload.instanceId().toString(), normOpId,
                    null, STATE_PENDING_DELIVERY,
                    "source=" + normSource + ",tier=" + payload.tier()
                            + (normExtId != null ? ",ext=" + normExtId : ""));
            return new GrantResult(true, loadEggOrThrow(normSerial));
        });
    }

    public synchronized EggRow withdraw(
            UUID owner,
            long expectedRevision,
            String profileYaml,
            String serial,
            EggPayload payload,
            String operationId
    ) throws SQLException {
        Objects.requireNonNull(owner, "owner");
        return withdraw(new ProfileRow(owner, Math.addExact(expectedRevision, 1L), profileYaml),
                expectedRevision, serial, payload, operationId);
    }

    public synchronized EggRow withdraw(
            ProfileRow removed,
            long expectedRevision,
            String serial,
            EggPayload payload,
            String operationId
    ) throws SQLException {
        Objects.requireNonNull(payload, "payload");
        requireAdvancingSnapshot(removed, expectedRevision);
        String normSerial = requireNonBlank(serial, "serial", 64);
        if (!payload.serial().toString().equals(normSerial)) {
            throw new SQLException("Serial does not match payload serial");
        }
        String normOpId = blankToNull(operationId, 128);
        String encoded = payload.encoded();
        validateEncodedPayload(encoded);

        return transaction(() -> {
            checkRevision(removed.uuid(), expectedRevision);
            upsertStrict(removed);
            long now = System.currentTimeMillis();
            String ownerStr = removed.uuid().toString();
            insertEggRow(normSerial, payload.petId(), payload.instanceId().toString(),
                    payload.tier(), payload.xp(), encoded, STATE_PENDING_DELIVERY,
                    "WITHDRAW", null, ownerStr, ownerStr, null, normOpId, now, now, null, null);
            insertAudit(now, normSerial, "WITHDRAW_ISSUED", "PLAYER", ownerStr, ownerStr,
                    payload.petId(), payload.instanceId().toString(), normOpId,
                    null, STATE_PENDING_DELIVERY, "tier=" + payload.tier() + ",rev=" + removed.revision());
            return loadEggOrThrow(normSerial);
        });
    }

    public synchronized void delivered(String serial, UUID owner, String operationId) throws SQLException {
        String normSerial = requireNonBlank(serial, "serial", 64);
        Objects.requireNonNull(owner, "owner");
        String normOpId = blankToNull(operationId, 128);
        String ownerStr = owner.toString();

        transaction(() -> {
            EggRow existing = inspectEggInternal(normSerial);
            if (existing == null) {
                throw new IllegalStateException("Cannot acknowledge delivery for unknown serial " + normSerial);
            }
            long now = System.currentTimeMillis();
            try (var q = connection.prepareStatement(
                    "UPDATE eggs SET state=?,owner_uuid=NULL,operation_id=NULL,delivered_at=?,updated_at=? "
                            + "WHERE serial=? AND owner_uuid=? AND state IN ('PENDING_DELIVERY','PENDING_CLAIM')")) {
                q.setString(1, STATE_ISSUED);
                q.setLong(2, now);
                q.setLong(3, now);
                q.setString(4, normSerial);
                q.setString(5, ownerStr);
                assertOneRow(q.executeUpdate(), "delivered transition for " + normSerial);
            }
            insertAudit(now, normSerial, "DELIVERED", "PLAYER", ownerStr, ownerStr,
                    existing.petId(), existing.instanceId(), normOpId,
                    existing.state(), STATE_ISSUED, null);
            return null;
        });
    }

    public synchronized void markPendingClaim(String serial, UUID owner, String operationId, String reason) throws SQLException {
        String normSerial = requireNonBlank(serial, "serial", 64);
        Objects.requireNonNull(owner, "owner");
        String normOpId = blankToNull(operationId, 128);
        String ownerStr = owner.toString();

        transaction(() -> {
            EggRow existing = inspectEggInternal(normSerial);
            if (existing == null) {
                throw new IllegalStateException("Cannot queue pending claim for unknown serial " + normSerial);
            }
            long now = System.currentTimeMillis();
            try (var q = connection.prepareStatement(
                    "UPDATE eggs SET state=?,operation_id=NULL,updated_at=? "
                            + "WHERE serial=? AND owner_uuid=? AND state='PENDING_DELIVERY'")) {
                q.setString(1, STATE_PENDING_CLAIM);
                q.setLong(2, now);
                q.setString(3, normSerial);
                q.setString(4, ownerStr);
                assertOneRow(q.executeUpdate(), "markPendingClaim transition for " + normSerial);
            }
            insertAudit(now, normSerial, "QUEUED_FOR_CLAIM", "SYSTEM", "delivery", ownerStr,
                    existing.petId(), existing.instanceId(), normOpId,
                    STATE_PENDING_DELIVERY, STATE_PENDING_CLAIM, trimDetails(reason));
            return null;
        });
    }

    public synchronized EggRow prepareRedeem(String serial, UUID redeemer, String operationId) throws SQLException {
        return prepareRedeem(serial, null, redeemer, operationId);
    }

    public synchronized EggRow prepareRedeem(
            String serial,
            String expectedPayload,
            UUID redeemer,
            String operationId
    ) throws SQLException {
        String normSerial = requireNonBlank(serial, "serial", 64);
        Objects.requireNonNull(redeemer, "redeemer");
        String normOpId = requireNonBlank(operationId, "operationId", 128);
        String redeemerStr = redeemer.toString();

        return transaction(() -> {
            long now = System.currentTimeMillis();
            int updated;
            if (expectedPayload != null) {
                try (var q = connection.prepareStatement(
                        "UPDATE eggs SET state=?,owner_uuid=?,operation_id=?,updated_at=? "
                                + "WHERE serial=? AND payload=? AND state='ISSUED'")) {
                    q.setString(1, STATE_REDEEMING);
                    q.setString(2, redeemerStr);
                    q.setString(3, normOpId);
                    q.setLong(4, now);
                    q.setString(5, normSerial);
                    q.setString(6, expectedPayload);
                    updated = q.executeUpdate();
                }
            } else {
                try (var q = connection.prepareStatement(
                        "UPDATE eggs SET state=?,owner_uuid=?,operation_id=?,updated_at=? "
                                + "WHERE serial=? AND state='ISSUED'")) {
                    q.setString(1, STATE_REDEEMING);
                    q.setString(2, redeemerStr);
                    q.setString(3, normOpId);
                    q.setLong(4, now);
                    q.setString(5, normSerial);
                    updated = q.executeUpdate();
                }
            }
            if (updated == 0) {
                return null;
            }
            assertOneRow(updated, "prepareRedeem for " + normSerial);
            EggRow row = loadEggOrThrow(normSerial);
            insertAudit(now, normSerial, "REDEEM_STARTED", "PLAYER", redeemerStr, redeemerStr,
                    row.petId(), row.instanceId(), normOpId, STATE_ISSUED, STATE_REDEEMING, null);
            return row;
        });
    }

    public synchronized EggRow finishRedeem(
            UUID redeemer,
            long expectedRevision,
            String profileYaml,
            String serial,
            String operationId
    ) throws SQLException {
        Objects.requireNonNull(redeemer, "redeemer");
        return finishRedeem(new ProfileRow(redeemer, Math.addExact(expectedRevision, 1L), profileYaml),
                expectedRevision, serial, operationId);
    }

    public synchronized EggRow finishRedeem(
            ProfileRow adopted,
            long expectedRevision,
            String serial,
            String operationId
    ) throws SQLException {
        requireAdvancingSnapshot(adopted, expectedRevision);
        String normSerial = requireNonBlank(serial, "serial", 64);
        String normOpId = requireNonBlank(operationId, "operationId", 128);
        String redeemerStr = adopted.uuid().toString();

        return transaction(() -> {
            checkRevision(adopted.uuid(), expectedRevision);
            long now = System.currentTimeMillis();
            try (var q = connection.prepareStatement(
                    "UPDATE eggs SET state=?,owner_uuid=NULL,redeemed_by_uuid=?,operation_id=NULL,"
                            + "redeemed_at=?,updated_at=? "
                            + "WHERE serial=? AND state='REDEEMING' AND owner_uuid=? AND operation_id=?")) {
                q.setString(1, STATE_REDEEMED);
                q.setString(2, redeemerStr);
                q.setLong(3, now);
                q.setLong(4, now);
                q.setString(5, normSerial);
                q.setString(6, redeemerStr);
                q.setString(7, normOpId);
                assertOneRow(q.executeUpdate(), "finishRedeem reservation for " + normSerial);
            }
            upsertStrict(adopted);
            EggRow row = loadEggOrThrow(normSerial);
            insertAudit(now, normSerial, "REDEEM_COMMITTED", "PLAYER", redeemerStr, redeemerStr,
                    row.petId(), row.instanceId(), normOpId, STATE_REDEEMING, STATE_REDEEMED,
                    "rev=" + adopted.revision());
            return row;
        });
    }

    public synchronized void abortRedeem(String serial, String operationId, String reason) throws SQLException {
        String normSerial = requireNonBlank(serial, "serial", 64);
        String normOpId = requireNonBlank(operationId, "operationId", 128);

        transaction(() -> {
            EggRow existing = inspectEggInternal(normSerial);
            if (existing == null) {
                throw new IllegalStateException("Cannot abort redemption for unknown serial " + normSerial);
            }
            long now = System.currentTimeMillis();
            try (var q = connection.prepareStatement(
                    "UPDATE eggs SET state=?,owner_uuid=NULL,operation_id=NULL,updated_at=? "
                            + "WHERE serial=? AND state='REDEEMING' AND operation_id=?")) {
                q.setString(1, STATE_ISSUED);
                q.setLong(2, now);
                q.setString(3, normSerial);
                q.setString(4, normOpId);
                assertOneRow(q.executeUpdate(), "abortRedeem for " + normSerial);
            }
            insertAudit(now, normSerial, "REDEEM_ABORTED", "SYSTEM", existing.ownerUuid(), existing.ownerUuid(),
                    existing.petId(), existing.instanceId(), normOpId,
                    STATE_REDEEMING, STATE_ISSUED, trimDetails(reason));
            return null;
        });
    }

    public synchronized void returnToInbox(String serial, UUID owner, String operationId, String reason) throws SQLException {
        String normSerial = requireNonBlank(serial, "serial", 64);
        Objects.requireNonNull(owner, "owner");
        String normOpId = requireNonBlank(operationId, "operationId", 128);
        String ownerStr = owner.toString();

        transaction(() -> {
            EggRow existing = inspectEggInternal(normSerial);
            if (existing == null) {
                throw new IllegalStateException("Cannot return unknown serial to inbox: " + normSerial);
            }
            long now = System.currentTimeMillis();
            try (var q = connection.prepareStatement(
                    "UPDATE eggs SET state=?,owner_uuid=?,operation_id=NULL,updated_at=? "
                            + "WHERE serial=? AND state='REDEEMING' AND owner_uuid=? AND operation_id=?")) {
                q.setString(1, STATE_PENDING_CLAIM);
                q.setString(2, ownerStr);
                q.setLong(3, now);
                q.setString(4, normSerial);
                q.setString(5, ownerStr);
                q.setString(6, normOpId);
                assertOneRow(q.executeUpdate(), "returnToInbox for " + normSerial);
            }
            insertAudit(now, normSerial, "REDEEM_RETURNED_TO_INBOX", "SYSTEM", ownerStr, ownerStr,
                    existing.petId(), existing.instanceId(), normOpId,
                    STATE_REDEEMING, STATE_PENDING_CLAIM, trimDetails(reason));
            return null;
        });
    }

    public synchronized EggRow revokeEgg(String serial, String actorType, String actorId, String reason) throws SQLException {
        String normSerial = requireNonBlank(serial, "serial", 64);
        String normActorType = requireNonBlank(actorType, "actorType", 32);
        String normActorId = blankToNull(actorId, 128);

        return transaction(() -> {
            EggRow existing = inspectEggInternal(normSerial);
            if (existing == null) {
                throw new IllegalStateException("Egg serial not found: " + normSerial);
            }
            if (STATE_REDEEMED.equals(existing.state())
                    || STATE_REDEEMING.equals(existing.state())
                    || STATE_REVOKED.equals(existing.state())) {
                throw new IllegalStateException("Cannot revoke egg in state " + existing.state());
            }
            long now = System.currentTimeMillis();
            try (var q = connection.prepareStatement(
                    "UPDATE eggs SET state=?,owner_uuid=NULL,operation_id=NULL,updated_at=? "
                            + "WHERE serial=? AND state IN ('PENDING_DELIVERY','PENDING_CLAIM','ISSUED')")) {
                q.setString(1, STATE_REVOKED);
                q.setLong(2, now);
                q.setString(3, normSerial);
                assertOneRow(q.executeUpdate(), "revokeEgg for " + normSerial);
            }
            String target = existing.ownerUuid() != null ? existing.ownerUuid() : existing.issuedToUuid();
            insertAudit(now, normSerial, "REVOKED", normActorType, normActorId, target,
                    existing.petId(), existing.instanceId(), null,
                    existing.state(), STATE_REVOKED, trimDetails(reason));
            return loadEggOrThrow(normSerial);
        });
    }

    /** Moves all interrupted REDEEMING rows to PENDING_CLAIM so the claimant can recover safely. */
    public synchronized int recover() throws SQLException {
        return transaction(() -> {
            long now = System.currentTimeMillis();
            List<EggRow> stuck = new ArrayList<>();
            try (var q = connection.prepareStatement(
                    "SELECT " + EGG_COLUMNS + " FROM eggs WHERE state='REDEEMING' ORDER BY created_at ASC");
                 var r = q.executeQuery()) {
                while (r.next()) {
                    stuck.add(readEggRow(r));
                }
            }
            for (EggRow row : stuck) {
                String nextState = row.ownerUuid() != null ? STATE_PENDING_CLAIM : STATE_ISSUED;
                try (var q = connection.prepareStatement(
                        "UPDATE eggs SET state=?,operation_id=NULL,updated_at=? WHERE serial=? AND state='REDEEMING'")) {
                    q.setString(1, nextState);
                    q.setLong(2, now);
                    q.setString(3, row.serial());
                    assertOneRow(q.executeUpdate(), "startup recover for " + row.serial());
                }
                insertAudit(now, row.serial(), "STARTUP_RECOVER", "SYSTEM", "startup", row.ownerUuid(),
                        row.petId(), row.instanceId(), row.operationId(),
                        STATE_REDEEMING, nextState, "interrupted-redemption-recovered");
            }
            return stuck.size();
        });
    }

    public synchronized EggRow recoverSerial(String serial, String actorType, String actorId, String reason) throws SQLException {
        String normSerial = requireNonBlank(serial, "serial", 64);
        String normActorType = requireNonBlank(actorType, "actorType", 32);
        String normActorId = blankToNull(actorId, 128);

        return transaction(() -> {
            EggRow existing = inspectEggInternal(normSerial);
            if (existing == null) {
                throw new IllegalStateException("Egg serial not found: " + normSerial);
            }
            if (!STATE_REDEEMING.equals(existing.state())) {
                throw new IllegalStateException("Egg serial is not in REDEEMING state: " + existing.state());
            }
            long now = System.currentTimeMillis();
            String nextState = existing.ownerUuid() != null ? STATE_PENDING_CLAIM : STATE_ISSUED;
            try (var q = connection.prepareStatement(
                    "UPDATE eggs SET state=?,operation_id=NULL,updated_at=? WHERE serial=? AND state='REDEEMING'")) {
                q.setString(1, nextState);
                q.setLong(2, now);
                q.setString(3, normSerial);
                assertOneRow(q.executeUpdate(), "recoverSerial for " + normSerial);
            }
            insertAudit(now, normSerial, "ADMIN_RECOVER", normActorType, normActorId, existing.ownerUuid(),
                    existing.petId(), existing.instanceId(), existing.operationId(),
                    STATE_REDEEMING, nextState, trimDetails(reason));
            return loadEggOrThrow(normSerial);
        });
    }

    // ---- Query & Audit API ----

    public synchronized EggRow inspectEgg(String serial) throws SQLException {
        if (serial == null || serial.isBlank()) {
            return null;
        }
        return inspectEggInternal(serial.trim());
    }

    public synchronized EggRow egg(UUID serial) throws SQLException {
        return serial == null ? null : inspectEggInternal(serial.toString());
    }

    public synchronized List<EggRow> pending(UUID owner) throws SQLException {
        Objects.requireNonNull(owner, "owner");
        var result = new ArrayList<EggRow>();
        try (var q = connection.prepareStatement(
                "SELECT " + EGG_COLUMNS + " FROM eggs "
                        + "WHERE owner_uuid=? AND state IN ('PENDING_DELIVERY','PENDING_CLAIM') "
                        + "ORDER BY created_at ASC LIMIT 128")) {
            q.setString(1, owner.toString());
            try (var r = q.executeQuery()) {
                while (r.next()) {
                    result.add(readEggRow(r));
                }
            }
        }
        return List.copyOf(result);
    }

    public synchronized List<EggRow> listEggs(UUID ownerOrNull, String stateOrNull, int limit) throws SQLException {
        int bounded = Math.clamp(limit, 1, 256);
        String normState = blankToNull(stateOrNull, 32);
        if (normState != null) {
            normState = normState.toUpperCase(Locale.ROOT);
            if (!VALID_STATES.contains(normState)) {
                throw new IllegalArgumentException("Unknown egg state: " + normState);
            }
        }
        var sql = new StringBuilder("SELECT ").append(EGG_COLUMNS).append(" FROM eggs WHERE 1=1");
        if (ownerOrNull != null) {
            sql.append(" AND (owner_uuid=? OR issued_to_uuid=? OR redeemed_by_uuid=?)");
        }
        if (normState != null) {
            sql.append(" AND state=?");
        }
        sql.append(" ORDER BY created_at DESC LIMIT ?");

        var result = new ArrayList<EggRow>();
        try (var q = connection.prepareStatement(sql.toString())) {
            int idx = 1;
            if (ownerOrNull != null) {
                String ownerStr = ownerOrNull.toString();
                q.setString(idx++, ownerStr);
                q.setString(idx++, ownerStr);
                q.setString(idx++, ownerStr);
            }
            if (normState != null) {
                q.setString(idx++, normState);
            }
            q.setInt(idx, bounded);
            try (var r = q.executeQuery()) {
                while (r.next()) {
                    result.add(readEggRow(r));
                }
            }
        }
        return List.copyOf(result);
    }

    public synchronized List<AuditRow> auditForSerial(String serial, int limit) throws SQLException {
        String normSerial = requireNonBlank(serial, "serial", 64);
        int bounded = Math.clamp(limit, 1, 256);
        var result = new ArrayList<AuditRow>();
        try (var q = connection.prepareStatement(
                "SELECT " + AUDIT_COLUMNS + " FROM egg_audit WHERE serial=? ORDER BY id DESC LIMIT ?")) {
            q.setString(1, normSerial);
            q.setInt(2, bounded);
            try (var r = q.executeQuery()) {
                while (r.next()) {
                    result.add(readAuditRow(r));
                }
            }
        }
        return List.copyOf(result);
    }

    public synchronized List<AuditRow> auditForPlayer(UUID player, int limit) throws SQLException {
        Objects.requireNonNull(player, "player");
        int bounded = Math.clamp(limit, 1, 256);
        String playerStr = player.toString();
        var result = new ArrayList<AuditRow>();
        try (var q = connection.prepareStatement(
                "SELECT " + AUDIT_COLUMNS + " FROM egg_audit "
                        + "WHERE target_uuid=? OR actor_id=? ORDER BY id DESC LIMIT ?")) {
            q.setString(1, playerStr);
            q.setString(2, playerStr);
            q.setInt(3, bounded);
            try (var r = q.executeQuery()) {
                while (r.next()) {
                    result.add(readAuditRow(r));
                }
            }
        }
        return List.copyOf(result);
    }

    // ---- Legacy Convenience Overloads (backwards-compatible with v2 callers & tests) ----

    public synchronized void issue(UUID serial, String payload, UUID owner) throws SQLException {
        issueEgg(serial, payload, owner);
    }

    public synchronized void issueEgg(UUID serial, String payload, UUID owner) throws SQLException {
        Objects.requireNonNull(serial, "serial");
        Objects.requireNonNull(owner, "owner");
        validateEncodedPayload(payload);
        LegacyMeta meta = decodeOrFallbackMeta(serial, payload);
        transaction(() -> {
            long now = System.currentTimeMillis();
            String ownerStr = owner.toString();
            insertEggRow(serial.toString(), meta.petId(), meta.instanceId(), meta.tier(), meta.xp(),
                    payload, STATE_PENDING_DELIVERY, "ADMIN", null, ownerStr, ownerStr, null, null,
                    now, now, null, null);
            insertAudit(now, serial.toString(), "GRANT_ISSUED", "ADMIN", "legacy-api", ownerStr,
                    meta.petId(), meta.instanceId(), null, null, STATE_PENDING_DELIVERY, null);
            return null;
        });
    }

    public synchronized void withdraw(ProfileRow removed, long expected, UUID serial, String payload) throws SQLException {
        requireAdvancingSnapshot(removed, expected);
        Objects.requireNonNull(serial, "serial");
        validateEncodedPayload(payload);
        LegacyMeta meta = decodeOrFallbackMeta(serial, payload);
        transaction(() -> {
            checkRevision(removed.uuid(), expected);
            upsertStrict(removed);
            long now = System.currentTimeMillis();
            String ownerStr = removed.uuid().toString();
            insertEggRow(serial.toString(), meta.petId(), meta.instanceId(), meta.tier(), meta.xp(),
                    payload, STATE_PENDING_DELIVERY, "WITHDRAW", null, ownerStr, ownerStr, null, null,
                    now, now, null, null);
            insertAudit(now, serial.toString(), "WITHDRAW_ISSUED", "PLAYER", ownerStr, ownerStr,
                    meta.petId(), meta.instanceId(), null, null, STATE_PENDING_DELIVERY, null);
            return null;
        });
    }

    public synchronized void delivered(UUID serial, UUID owner) throws SQLException {
        Objects.requireNonNull(serial, "serial");
        delivered(serial.toString(), owner, null);
    }

    public synchronized boolean prepareRedeem(UUID serial, String payload, UUID owner) throws SQLException {
        Objects.requireNonNull(serial, "serial");
        Objects.requireNonNull(owner, "owner");
        return prepareRedeem(serial.toString(), payload, owner, legacyOpId(owner)) != null;
    }

    public synchronized void abortRedeem(UUID serial, UUID owner) throws SQLException {
        Objects.requireNonNull(serial, "serial");
        Objects.requireNonNull(owner, "owner");
        abortRedeem(serial.toString(), legacyOpId(owner), "legacy-abort");
    }

    public synchronized void returnToInbox(UUID serial, UUID owner) throws SQLException {
        Objects.requireNonNull(serial, "serial");
        Objects.requireNonNull(owner, "owner");
        returnToInbox(serial.toString(), owner, legacyOpId(owner), "legacy-return");
    }

    public synchronized void finishRedeem(UUID serial, UUID owner, ProfileRow adopted, long expected) throws SQLException {
        Objects.requireNonNull(serial, "serial");
        Objects.requireNonNull(owner, "owner");
        if (adopted == null || !owner.equals(adopted.uuid())) {
            throw new SQLException("Redemption owner mismatch");
        }
        finishRedeem(adopted, expected, serial.toString(), legacyOpId(owner));
    }

    private static String legacyOpId(UUID owner) {
        return "legacy:" + owner;
    }

    // ---- Reward Claims & Meta ----

    public synchronized boolean claimReward(ProfileRow profile, UUID instance, String claim) throws SQLException {
        return transaction(() -> {
            boolean fresh;
            try (var q = connection.prepareStatement(
                    "INSERT OR IGNORE INTO reward_claims(instance,claim,owner_uuid) VALUES(?,?,?)")) {
                q.setString(1, instance.toString());
                q.setString(2, claim);
                q.setString(3, profile.uuid().toString());
                fresh = q.executeUpdate() == 1;
            }
            upsertMonotonic(profile);
            return fresh;
        });
    }

    public synchronized String meta(String key) throws SQLException {
        try (var q = connection.prepareStatement("SELECT value FROM meta WHERE key=?")) {
            q.setString(1, key);
            try (var r = q.executeQuery()) {
                return r.next() ? r.getString(1) : null;
            }
        }
    }

    public synchronized void meta(String key, String value) throws SQLException {
        transaction(() -> {
            putMetaInternal(key, value);
            return null;
        });
    }

    private void putMetaInternal(String key, String value) throws SQLException {
        try (var q = connection.prepareStatement(
                "INSERT INTO meta(key,value) VALUES(?,?) ON CONFLICT(key) DO UPDATE SET value=excluded.value")) {
            q.setString(1, key);
            q.setString(2, value);
            assertOneRow(q.executeUpdate(), "meta upsert " + key);
        }
    }

    public synchronized long eggCount() throws SQLException {
        try (var s = connection.createStatement(); var r = s.executeQuery("SELECT COUNT(*) FROM eggs")) {
            r.next();
            return r.getLong(1);
        }
    }

    // ---- Internal Helpers ----

    private EggRow inspectEggInternal(String serial) throws SQLException {
        try (var q = connection.prepareStatement("SELECT " + EGG_COLUMNS + " FROM eggs WHERE serial=?")) {
            q.setString(1, serial);
            try (var r = q.executeQuery()) {
                return r.next() ? readEggRow(r) : null;
            }
        }
    }

    private EggRow loadEggOrThrow(String serial) throws SQLException {
        EggRow row = inspectEggInternal(serial);
        if (row == null) {
            throw new IllegalStateException("Expected egg row missing after mutation: " + serial);
        }
        return row;
    }

    private EggRow findByExternalGrant(String source, String externalGrantId) throws SQLException {
        try (var q = connection.prepareStatement(
                "SELECT " + EGG_COLUMNS + " FROM eggs WHERE source=? AND external_grant_id=?")) {
            q.setString(1, source);
            q.setString(2, externalGrantId);
            try (var r = q.executeQuery()) {
                return r.next() ? readEggRow(r) : null;
            }
        }
    }

    private void insertEggRow(
            String serial, String petId, String instanceId, int tier, double xp, String payload,
            String state, String source, String externalGrantId, String ownerUuid,
            String issuedToUuid, String redeemedByUuid, String operationId,
            long createdAt, long updatedAt, Long deliveredAt, Long redeemedAt
    ) throws SQLException {
        try (var q = connection.prepareStatement(
                "INSERT INTO eggs(" + EGG_COLUMNS + ") VALUES(?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)")) {
            q.setString(1, serial);
            q.setString(2, petId);
            q.setString(3, instanceId);
            q.setInt(4, tier);
            q.setDouble(5, xp);
            q.setString(6, payload);
            q.setString(7, state);
            q.setString(8, source);
            setNullableString(q, 9, externalGrantId);
            setNullableString(q, 10, ownerUuid);
            setNullableString(q, 11, issuedToUuid);
            setNullableString(q, 12, redeemedByUuid);
            setNullableString(q, 13, operationId);
            q.setLong(14, createdAt);
            q.setLong(15, updatedAt);
            setNullableLong(q, 16, deliveredAt);
            setNullableLong(q, 17, redeemedAt);
            assertOneRow(q.executeUpdate(), "egg insert for " + serial);
        }
    }

    private void insertAudit(
            long ts, String serial, String event, String actorType, String actorId,
            String targetUuid, String petId, String instanceId, String operationId,
            String fromState, String toState, String details
    ) throws SQLException {
        try (var q = connection.prepareStatement(
                "INSERT INTO egg_audit(ts,serial,event,actor_type,actor_id,target_uuid,"
                        + "pet_id,instance_id,operation_id,from_state,to_state,details) "
                        + "VALUES(?,?,?,?,?,?,?,?,?,?,?,?)")) {
            q.setLong(1, ts);
            q.setString(2, serial);
            q.setString(3, event);
            q.setString(4, actorType);
            setNullableString(q, 5, actorId);
            setNullableString(q, 6, targetUuid);
            setNullableString(q, 7, petId);
            setNullableString(q, 8, instanceId);
            setNullableString(q, 9, operationId);
            setNullableString(q, 10, fromState);
            setNullableString(q, 11, toState);
            setNullableString(q, 12, trimDetails(details));
            assertOneRow(q.executeUpdate(), "audit insert for " + serial);
        }
    }

    private static EggRow readEggRow(ResultSet r) throws SQLException {
        long delRaw = r.getLong(16);
        Long deliveredAt = r.wasNull() ? null : delRaw;
        long redRaw = r.getLong(17);
        Long redeemedAt = r.wasNull() ? null : redRaw;
        return new EggRow(
                r.getString(1), r.getString(2), r.getString(3), r.getInt(4), r.getDouble(5),
                r.getString(6), r.getString(7), r.getString(8), r.getString(9), r.getString(10),
                r.getString(11), r.getString(12), r.getString(13), r.getLong(14), r.getLong(15),
                deliveredAt, redeemedAt
        );
    }

    private static AuditRow readAuditRow(ResultSet r) throws SQLException {
        return new AuditRow(
                r.getLong(1), r.getLong(2), r.getString(3), r.getString(4), r.getString(5),
                r.getString(6), r.getString(7), r.getString(8), r.getString(9), r.getString(10),
                r.getString(11), r.getString(12), r.getString(13)
        );
    }

    private static void setNullableString(PreparedStatement q, int index, String value) throws SQLException {
        if (value == null) {
            q.setNull(index, Types.VARCHAR);
        } else {
            q.setString(index, value);
        }
    }

    private static void setNullableLong(PreparedStatement q, int index, Long value) throws SQLException {
        if (value == null) {
            q.setNull(index, Types.BIGINT);
        } else {
            q.setLong(index, value);
        }
    }

    private static void assertOneRow(int affected, String op) {
        if (affected != 1) {
            throw new IllegalStateException("Expected 1 affected row for " + op + ", got " + affected);
        }
    }

    private static void validateEncodedPayload(String payload) throws SQLException {
        if (payload == null || payload.isBlank() || payload.length() > 100_000) {
            throw new SQLException("Invalid egg payload");
        }
    }

    private static String requireNonBlank(String value, String field, int max) {
        if (value == null || value.isBlank() || value.length() > max) {
            throw new IllegalArgumentException("Invalid " + field);
        }
        return value.trim();
    }

    private static String blankToNull(String value, int max) {
        if (value == null || value.isBlank()) {
            return null;
        }
        String trimmed = value.trim();
        if (trimmed.length() > max) {
            throw new IllegalArgumentException("Field exceeds maximum length " + max);
        }
        return trimmed;
    }

    private static String trimDetails(String details) {
        if (details == null || details.isBlank()) {
            return null;
        }
        String clean = details.replace('\r', ' ').replace('\n', ' ').trim();
        return clean.length() > 512 ? clean.substring(0, 512) : clean;
    }

    private record LegacyV2Egg(String serial, String payload, String state, String ownerUuid, long created) {}

    private record LegacyMeta(String petId, String instanceId, int tier, double xp) {}

    private static LegacyMeta decodeOrFallbackMeta(UUID serial, String payload) {
        try {
            EggPayload decoded = EggPayload.decode(Base64.getDecoder().decode(payload));
            return new LegacyMeta(decoded.petId(), decoded.instanceId().toString(), decoded.tier(), decoded.xp());
        } catch (IllegalArgumentException ignored) {
            return new LegacyMeta("unknown", serial.toString(), 1, 0.0);
        }
    }

    @FunctionalInterface
    private interface TxWork<T> {
        T run() throws SQLException;
    }

    private <T> T transaction(TxWork<T> work) throws SQLException {
        try (var s = connection.createStatement()) {
            s.execute("BEGIN IMMEDIATE");
        }
        boolean committed = false;
        try {
            T result = work.run();
            try (var s = connection.createStatement()) {
                s.execute("COMMIT");
            }
            committed = true;
            return result;
        } catch (SQLException | RuntimeException e) {
            if (!committed) {
                try (var s = connection.createStatement()) {
                    s.execute("ROLLBACK");
                } catch (SQLException rollbackError) {
                    e.addSuppressed(rollbackError);
                }
            }
            throw e;
        }
    }

    @Override
    public synchronized void close() throws SQLException {
        connection.close();
    }
}
