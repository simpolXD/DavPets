package com.abyssaldominion.pets.data;

import java.nio.file.*;
import java.sql.*;
import java.util.*;

/**
 * Authoritative SQLite transactions. Invoke on the single ordered storage executor.
 * No Bukkit objects enter this class. FULL synchronous WAL commits precede delivery.
 */
public final class Ledger implements AutoCloseable {
    public record ProfileRow(UUID uuid, long revision, String data) {}
    public record EggRow(UUID serial, String payload, String state, UUID owner, long created) {}
    private final Connection connection;

    public Ledger(Path path) throws Exception {
        Files.createDirectories(path.toAbsolutePath().getParent());
        Class.forName("org.sqlite.JDBC");
        connection = DriverManager.getConnection("jdbc:sqlite:" + path.toAbsolutePath());
        try (var s = connection.createStatement()) {
            s.execute("PRAGMA busy_timeout=5000"); s.execute("PRAGMA journal_mode=WAL");
            s.execute("PRAGMA synchronous=FULL"); s.execute("PRAGMA foreign_keys=ON");
            int version;
            try (var r=s.executeQuery("PRAGMA user_version")) { r.next(); version=r.getInt(1); }
            if (version != 0 && version != 2) throw new SQLException("Unsupported pets.db schema " + version);
            s.execute("CREATE TABLE IF NOT EXISTS profiles(uuid TEXT PRIMARY KEY,revision INTEGER NOT NULL,data TEXT NOT NULL)");
            s.execute("CREATE TABLE IF NOT EXISTS eggs(serial TEXT PRIMARY KEY,payload TEXT NOT NULL,state TEXT NOT NULL,owner_uuid TEXT,created INTEGER NOT NULL)");
            s.execute("CREATE TABLE IF NOT EXISTS meta(key TEXT PRIMARY KEY,value TEXT NOT NULL)");
            s.execute("CREATE TABLE IF NOT EXISTS reward_claims(instance TEXT NOT NULL,claim TEXT NOT NULL,owner_uuid TEXT NOT NULL,PRIMARY KEY(instance,claim))");
            s.execute("PRAGMA user_version=2");
        }
    }
    public synchronized ProfileRow loadProfile(UUID id) throws SQLException {
        try(var q=connection.prepareStatement("SELECT revision,data FROM profiles WHERE uuid=?")) {
            q.setString(1,id.toString()); try(var r=q.executeQuery()) { return r.next()?new ProfileRow(id,r.getLong(1),r.getString(2)):null; }
        }
    }
    public synchronized void saveProfile(ProfileRow p) throws SQLException { upsert(p); }
    private void upsert(ProfileRow p) throws SQLException {
        if(p.revision()<0 || p.data()==null || p.data().length()>4_000_000) throw new SQLException("Invalid profile snapshot");
        try(var q=connection.prepareStatement("INSERT INTO profiles(uuid,revision,data) VALUES(?,?,?) ON CONFLICT(uuid) DO UPDATE SET revision=excluded.revision,data=excluded.data WHERE excluded.revision>profiles.revision")) {
            q.setString(1,p.uuid().toString()); q.setLong(2,p.revision()); q.setString(3,p.data()); q.executeUpdate();
        }
    }
    private void checkRevision(UUID id,long expected) throws SQLException {
        ProfileRow existing=loadProfile(id);
        if(existing!=null && existing.revision()>expected) throw new SQLException("Profile revision conflict; mutation refused");
    }
    public synchronized void issue(UUID serial,String payload,UUID owner) throws SQLException {
        insertEgg(serial,payload,"PENDING_DELIVERY",owner);
    }
    private void insertEgg(UUID serial,String payload,String state,UUID owner) throws SQLException {
        if(payload==null || payload.length()>100_000) throw new SQLException("Invalid egg payload");
        try(var q=connection.prepareStatement("INSERT INTO eggs(serial,payload,state,owner_uuid,created) VALUES(?,?,?,?,?)")) {
            q.setString(1,serial.toString());q.setString(2,payload);q.setString(3,state);q.setString(4,owner.toString());q.setLong(5,System.currentTimeMillis());q.executeUpdate();
        }
    }
    public synchronized void withdraw(ProfileRow removed,long expected,UUID serial,String payload) throws SQLException {
        requireAdvancingSnapshot(removed, expected);
        transaction(() -> {checkRevision(removed.uuid(),expected);upsert(removed);insertEgg(serial,payload,"PENDING_DELIVERY",removed.uuid());});
    }
    private static void requireAdvancingSnapshot(ProfileRow row, long expected) throws SQLException {
        if (row == null || expected < 0 || row.revision() <= expected) {
            throw new SQLException("Transaction snapshot must advance the expected profile revision");
        }
    }
    public synchronized EggRow egg(UUID serial) throws SQLException {
        try(var q=connection.prepareStatement("SELECT payload,state,owner_uuid,created FROM eggs WHERE serial=?")) {
            q.setString(1,serial.toString());try(var r=q.executeQuery()){return r.next()?row(serial,r):null;}
        }
    }
    private EggRow row(UUID serial,ResultSet r) throws SQLException {
        String owner=r.getString(3);return new EggRow(serial,r.getString(1),r.getString(2),owner==null?null:UUID.fromString(owner),r.getLong(4));
    }
    public synchronized List<EggRow> pending(UUID owner) throws SQLException {
        var result=new ArrayList<EggRow>();
        try(var q=connection.prepareStatement("SELECT serial,payload,state,owner_uuid,created FROM eggs WHERE owner_uuid=? AND state='PENDING_DELIVERY' ORDER BY created LIMIT 128")) {
            q.setString(1,owner.toString());try(var r=q.executeQuery()){while(r.next()) result.add(new EggRow(UUID.fromString(r.getString(1)),r.getString(2),r.getString(3),UUID.fromString(r.getString(4)),r.getLong(5)));}
        } return List.copyOf(result);
    }
    public synchronized void delivered(UUID serial,UUID owner) throws SQLException {
        try(var q=connection.prepareStatement("UPDATE eggs SET state='ISSUED',owner_uuid=NULL WHERE serial=? AND state='PENDING_DELIVERY' AND owner_uuid=?")) {
            q.setString(1,serial.toString());q.setString(2,owner.toString());q.executeUpdate();
        }
    }
    public synchronized boolean prepareRedeem(UUID serial,String payload,UUID owner) throws SQLException {
        try(var q=connection.prepareStatement("UPDATE eggs SET state='REDEEMING',owner_uuid=? WHERE serial=? AND payload=? AND state='ISSUED'")) {
            q.setString(1,owner.toString());q.setString(2,serial.toString());q.setString(3,payload);return q.executeUpdate()==1;
        }
    }
    public synchronized void abortRedeem(UUID serial,UUID owner) throws SQLException {
        try(var q=connection.prepareStatement("UPDATE eggs SET state='ISSUED',owner_uuid=NULL WHERE serial=? AND state='REDEEMING' AND owner_uuid=?")) {
            q.setString(1,serial.toString());q.setString(2,owner.toString());q.executeUpdate();
        }
    }
    public synchronized void returnToInbox(UUID serial,UUID owner) throws SQLException {
        try(var q=connection.prepareStatement("UPDATE eggs SET state='PENDING_DELIVERY' WHERE serial=? AND state='REDEEMING' AND owner_uuid=?")) {
            q.setString(1,serial.toString());q.setString(2,owner.toString());q.executeUpdate();
        }
    }
    public synchronized void finishRedeem(UUID serial,UUID owner,ProfileRow adopted,long expected) throws SQLException {
        requireAdvancingSnapshot(adopted, expected);
        transaction(() -> {
            checkRevision(owner,expected);
            try(var q=connection.prepareStatement("UPDATE eggs SET state='REDEEMED',owner_uuid=? WHERE serial=? AND state='REDEEMING' AND owner_uuid=?")) {
                q.setString(1,owner.toString());q.setString(2,serial.toString());q.setString(3,owner.toString());
                if(q.executeUpdate()!=1) throw new SQLException("Egg redemption lost its reservation");
            }
            if(!owner.equals(adopted.uuid())) throw new SQLException("Redemption owner mismatch");
            upsert(adopted);
        });
    }
    /** A crashed reservation is returned as the SAME serial; copies never create another pet. */
    public synchronized void recover() throws SQLException {
        try(var s=connection.createStatement()){s.executeUpdate("UPDATE eggs SET state='PENDING_DELIVERY' WHERE state='REDEEMING'");}
    }
    public synchronized boolean claimReward(ProfileRow profile,UUID instance,String claim) throws SQLException {
        final boolean[] fresh={false};
        transaction(() -> {
            try(var q=connection.prepareStatement("INSERT OR IGNORE INTO reward_claims(instance,claim,owner_uuid) VALUES(?,?,?)")) {
                q.setString(1,instance.toString());q.setString(2,claim);q.setString(3,profile.uuid().toString());fresh[0]=q.executeUpdate()==1;
            } upsert(profile);
        }); return fresh[0];
    }
    public synchronized String meta(String key) throws SQLException {
        try(var q=connection.prepareStatement("SELECT value FROM meta WHERE key=?")) {q.setString(1,key);try(var r=q.executeQuery()){return r.next()?r.getString(1):null;}}
    }
    public synchronized void meta(String key,String value) throws SQLException {
        try(var q=connection.prepareStatement("INSERT INTO meta(key,value) VALUES(?,?) ON CONFLICT(key) DO UPDATE SET value=excluded.value")){q.setString(1,key);q.setString(2,value);q.executeUpdate();}
    }
    public synchronized long eggCount() throws SQLException {try(var s=connection.createStatement();var r=s.executeQuery("SELECT COUNT(*) FROM eggs")){r.next();return r.getLong(1);}}
    @FunctionalInterface private interface Work {void run() throws SQLException;}
    private void transaction(Work work) throws SQLException {
        connection.setAutoCommit(false);
        try{work.run();connection.commit();}catch(SQLException|RuntimeException e){connection.rollback();throw e;}finally{connection.setAutoCommit(true);}
    }
    @Override public synchronized void close() throws SQLException { connection.close(); }
}
