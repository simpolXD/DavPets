package com.abyssaldominion.pets.data;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import com.abyssaldominion.pets.pet.PlayerProfile;
import java.io.*;
import java.nio.channels.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.logging.Level;
import org.bukkit.Bukkit;

/** Ordered async SQLite commits; immutable YAML snapshots; no blank fallback on errors. */
public final class PlayerDataStore {
    @FunctionalInterface public interface DatabaseWork<T> { T run(Ledger db) throws Exception; }
    private final AbyssalPetsPlugin plugin;
    private final Path folder;
    private final ExecutorService io=Executors.newSingleThreadExecutor(r->{var t=new Thread(r,"AbyssalPets-IO");t.setDaemon(true);return t;});
    private final Map<UUID,PlayerProfile> loaded=new ConcurrentHashMap<>();
    private final Map<UUID,CompletableFuture<PlayerProfile>> loading=new ConcurrentHashMap<>();
    private final Ledger ledger;
    private final FileChannel lockChannel;
    private final FileLock lock;
    private volatile boolean closing;

    public PlayerDataStore(AbyssalPetsPlugin plugin) {
        this.plugin=plugin;folder=plugin.getDataFolder().toPath();
        FileChannel acquiredChannel = null;
        FileLock acquiredLock = null;
        Ledger opened = null;
        try {
            Files.createDirectories(folder);
            Path lockPath = folder.resolve(".pets-runtime.lock");
            if (Files.isSymbolicLink(lockPath)) throw new IOException("Runtime lock must not be a symlink");
            acquiredChannel=FileChannel.open(lockPath,StandardOpenOption.CREATE,StandardOpenOption.WRITE);
            acquiredLock=acquiredChannel.tryLock();
            if(acquiredLock==null)throw new IOException("Another pets runtime or migration owns this folder");
            Path journal = folder.resolve(".pets-migration.json");
            String migrationId = null;
            if (Files.exists(journal)) {
                if (Files.size(journal) > 16384) throw new IOException("Oversized migration journal");
                var options = new org.yaml.snakeyaml.LoaderOptions();
                options.setAllowDuplicateKeys(false); options.setMaxAliasesForCollections(0); options.setNestingDepthLimit(8);
                Object value = new org.yaml.snakeyaml.Yaml(new org.yaml.snakeyaml.constructor.SafeConstructor(options)).load(Files.readString(journal));
                if (!(value instanceof Map<?,?> fields) || !"complete".equals(fields.get("state"))
                        || !(fields.get("id") instanceof String id) || !Files.isRegularFile(folder.resolve("pets.db")))
                    throw new IOException("Migration is incomplete: resume the stopped-server migrator before startup");
                migrationId = id;
            }
            Path legacy=folder.resolve("playerdata");
            if(!Files.exists(folder.resolve("pets.db")) && Files.isDirectory(legacy))
                try(var files=Files.list(legacy)){if(files.anyMatch(p->p.getFileName().toString().endsWith(".yml")))throw new IOException("Legacy profiles detected. Stop and run tools/migrate.py --dry-run before upgrading; no data changed.");}
            opened=new Ledger(folder.resolve("pets.db"));
            if (migrationId != null && !migrationId.equals(opened.meta("migration-id"))) throw new IOException("Migration journal/database identity mismatch");
            opened.recover();
            lockChannel=acquiredChannel; lock=acquiredLock; ledger=opened;
        }catch(Exception e){
            for (AutoCloseable resource : new AutoCloseable[]{opened, acquiredLock, acquiredChannel}) {
                if (resource != null) try { resource.close(); } catch (Exception closeError) { e.addSuppressed(closeError); }
            }
            io.shutdownNow();throw new IllegalStateException("Cannot open pet transaction storage: "+e.getMessage(),e);
        }
    }
    public PlayerProfile loaded(UUID uuid){return loaded.get(uuid);}
    public void replace(PlayerProfile profile){loaded.put(profile.uuid(),profile);}
    public CompletableFuture<PlayerProfile> load(UUID uuid,String name) {
        var existing=loaded.get(uuid);if(existing!=null)return CompletableFuture.completedFuture(existing);
        var pending=loading.get(uuid);if(pending!=null)return pending;
        var future=submit(db->{var row=db.loadProfile(uuid);if(row!=null)return ProfileCodec.read(row);
            var p=new PlayerProfile(uuid,name);p.tieringPreference(plugin.settings().tieringDefaultPlayerEnabled());return p;});
        loading.put(uuid,future);
        // Detached result: only the current main-thread session may install it in the cache.
        future.whenComplete((p,e)->{loading.remove(uuid,future);if(e!=null)plugin.getLogger().log(Level.SEVERE,"Pet profile load failed for "+uuid+". Profile remains unavailable; file is not overwritten.",e);});
        return future;
    }
    public <T> CompletableFuture<T> submit(DatabaseWork<T> work) {
        if(closing)return CompletableFuture.failedFuture(new IllegalStateException("Pet storage is closing"));
        return CompletableFuture.supplyAsync(()->{try{return work.run(ledger);}catch(Exception e){throw new CompletionException(e);}},io);
    }
    public CompletableFuture<Void> saveAsync(PlayerProfile profile) {
        if(profile==null)return CompletableFuture.completedFuture(null);
        var row=ProfileCodec.snapshot(profile);
        return submit(db->{db.saveProfile(row);export(row);return (Void)null;}).whenComplete((v,e)->{
            if(e==null) main(()->profile.saved(row.revision()));
            else {plugin.getLogger().log(Level.SEVERE,"Pet save failed for "+profile.uuid()+"; dirty state retained and gameplay frozen.",e);main(()->profile.ready(false));}
        });
    }
    /** Startup/test compatibility only; normal gameplay never calls blocking persistence. */
    public void saveNow(PlayerProfile profile){saveAsync(profile).join();}
    private void export(Ledger.ProfileRow row) throws IOException {
        // An export failure must not roll back an already committed authoritative DB transaction.
        try {
            Path dir=folder.resolve("exports");Files.createDirectories(dir);
            Path target=dir.resolve(row.uuid()+".yml"),tmp=dir.resolve(row.uuid()+".yml.tmp");
            Files.writeString(tmp,row.data(),StandardCharsets.UTF_8,StandardOpenOption.CREATE,StandardOpenOption.TRUNCATE_EXISTING);
            try{Files.move(tmp,target,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}catch(AtomicMoveNotSupportedException e){Files.move(tmp,target,StandardCopyOption.REPLACE_EXISTING);}
        }catch(IOException e){plugin.getLogger().warning("Pet YAML export failed for "+row.uuid()+" (SQLite state is committed): "+e.getMessage());}
    }
    public void unload(UUID uuid) {
        var p=loaded.remove(uuid);if(p!=null){p.ready(false);p.sessionOpen(false);saveAsync(p);}
    }
    public void saveDirty(){for(var p:List.copyOf(loaded.values()))if(p.dirty())saveAsync(p);}
    public int cachedProfiles(){return loaded.size();}
    public Path folder(){return folder;}
    private void main(Runnable r){if(plugin.isEnabled()) {if(Bukkit.isPrimaryThread())r.run();else Bukkit.getScheduler().runTask(plugin,r);}}
    public void shutdown() {
        if(closing)return;
        for(var p:List.copyOf(loaded.values())){p.ready(false);p.sessionOpen(false);saveAsync(p);}
        closing=true;io.shutdown();
        try {
            if(!io.awaitTermination(30,TimeUnit.SECONDS)){plugin.getLogger().severe("Pet storage drain timed out. Durable session fences will force conservative cooldown recovery.");return;}
            ledger.close();lock.release();lockChannel.close();loaded.clear();
        }catch(Exception e){plugin.getLogger().log(Level.SEVERE,"Pet storage shutdown failed; preserve pets.db and its WAL/SHM files.",e);if(e instanceof InterruptedException)Thread.currentThread().interrupt();}
    }
}
