package com.abyssaldominion.pets;

import com.abyssaldominion.pets.command.*;
import com.abyssaldominion.pets.config.*;
import com.abyssaldominion.pets.data.PlayerDataStore;
import com.abyssaldominion.pets.display.PetDisplayManager;
import com.abyssaldominion.pets.gui.GuiManager;
import com.abyssaldominion.pets.listener.*;
import com.abyssaldominion.pets.papi.AbyssalPetsExpansion;
import com.abyssaldominion.pets.pet.*;
import com.abyssaldominion.pets.text.Text;
import java.util.*;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import org.bukkit.NamespacedKey;
import org.bukkit.command.*;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;

/** Paper 26.1+ / Java 25. Recovered-source provenance is documented in RECOVERY.md. */
public final class AbyssalPetsPlugin extends JavaPlugin {
    private static final String LEGACY_DATA_DIRECTORY = "AbyssalDominionPets";
    private static final String LEGACY_KEY_NAMESPACE = "abyssaldominionpets";

    // Persisted item, entity and attribute keys must not change when the plugin name does.
    public static NamespacedKey compatibilityKey(String key){
        return Objects.requireNonNull(NamespacedKey.fromString(LEGACY_KEY_NAMESPACE+":"+key));
    }

    static void verifyLegacyDirectoryMoved(Path dataDirectory){
        Path sibling=dataDirectory.resolveSibling(LEGACY_DATA_DIRECTORY);
        if(!dataDirectory.equals(sibling)&&!Files.notExists(sibling,LinkOption.NOFOLLOW_LINKS)){
            throw new IllegalStateException("A legacy Pets data path is still present. Stop the server, back up both folders, and complete the offline migration in the README before starting Pets.");
        }
    }

    private Settings settings;private Messages messages;private PetManager petManager;private PlayerDataStore store;
    private PetService service;private PetDisplayManager displays;private GuiManager gui;private AbyssalPetsExpansion expansion;
    private final List<BukkitTask> tasks=new ArrayList<>();
    @Override public void onEnable(){
        try{
            if(getServer().getPluginManager().getPlugin(LEGACY_DATA_DIRECTORY)!=null){
                throw new IllegalStateException("Remove the previous Pets plugin JAR before loading this release.");
            }
            verifyLegacyDirectoryMoved(getDataFolder().toPath());
            saveDefaultConfig();settings=new Settings(this);
            if(settings.integer("config-version",0)<4)throw new IllegalArgumentException("Old config schema: stop and use tools/migrate.py; runtime will not rewrite administrator data.");
            Text.configure(settings.textSmallCaps(),settings.textGradient(),settings.textGradientColors());
            messages=new Messages(this);petManager=new PetManager(this);petManager.seedDefaults();petManager.reload();
            store=new PlayerDataStore(this);service=new PetService(this,petManager,store,settings,messages);
            displays=new PetDisplayManager(this,service,settings);service.setDisplays(displays);displays.start();
            gui=new GuiManager(this,service,petManager,settings,messages);
            var pets=new PetsCommand(gui,messages);register("pets",pets,pets);
            var admin=new AdminCommand(this,service);register("abyssalpets",admin,admin);
            var events=getServer().getPluginManager();events.registerEvents(new GameplayListener(service),this);events.registerEvents(new CombatListener(service),this);
            events.registerEvents(new EggListener(service),this);events.registerEvents(gui,this);service.skills().start();
            if(events.isPluginEnabled("PlaceholderAPI")){
                expansion=new AbyssalPetsExpansion(this);if(!expansion.register())throw new IllegalStateException("PlaceholderAPI expansion registration failed");
            }
            startTasks();for(Player p:getServer().getOnlinePlayers())service.handleJoin(p);
            getLogger().info("Pets "+getPluginMeta().getVersion()+" enabled with "+petManager.all().size()+" pets; transactional schema 2.");
        }catch(Exception e){getLogger().log(java.util.logging.Level.SEVERE,"Pets startup rejected; do not overwrite existing data. "+e.getMessage(),e);getServer().getPluginManager().disablePlugin(this);}
    }
    private void register(String name,CommandExecutor executor,TabCompleter completer){var command=Objects.requireNonNull(getCommand(name),"Missing descriptor command "+name);command.setExecutor(executor);command.setTabCompleter(completer);}
    private void startTasks(){
        tasks.add(getServer().getScheduler().runTaskTimer(this,()->service.skills().tick(),5,5));
        tasks.add(getServer().getScheduler().runTaskTimer(this,()->service.effects().refreshPotions(),20,settings.effectRefreshTicks()));
        tasks.add(getServer().getScheduler().runTaskTimer(this,()->{for(Player p:getServer().getOnlinePlayers())service.checkConditions(p);},20,settings.autoDeactivateSeconds()*20L));
        tasks.add(getServer().getScheduler().runTaskTimer(this,()->store.saveDirty(),100,settings.autoSaveSeconds()*20L));
    }
    private void cancelTasks(){for(var task:tasks)task.cancel();tasks.clear();}
    /** All fallible parsing/validation is staged before replacing any active definitions. */
    public void reloadAll(){
        var candidate=new Settings(this);var petCandidate=petManager.prepare(candidate);var messageCandidate=messages.prepare();
        for(Player player:getServer().getOnlinePlayers()){
            var profile=store.loaded(player.getUniqueId());if(profile==null)continue;
            for(var entry:profile.pets().entrySet()){
                var definition=petCandidate.pets().get(entry.getKey());
                if(definition!=null&&entry.getValue().tier()>definition.maxTier())throw new IllegalArgumentException("Reload would lower owned Tier for "+entry.getKey()+"; migrate explicitly instead");
            }
        }
        settings.install(candidate);messages.install(messageCandidate);petManager.install(petCandidate);
        Text.configure(settings.textSmallCaps(),settings.textGradient(),settings.textGradientColors());
        gui.closeAll();service.reload();displays.reload();cancelTasks();startTasks();
    }
    @Override public void onDisable(){
        cancelTasks();if(expansion!=null&&expansion.isRegistered())expansion.unregister();
        if(gui!=null)gui.closeAll();if(service!=null)service.shutdown();if(displays!=null)displays.stop();if(store!=null)store.shutdown();
        getLogger().info("Pets disabled; persistent cooldowns retained.");
    }
    public Settings settings(){return settings;}public Messages messages(){return messages;}public PetManager petManager(){return petManager;}
    public PetService service(){return service;}public PetDisplayManager displays(){return displays;}public PlayerDataStore store(){return store;}
}
