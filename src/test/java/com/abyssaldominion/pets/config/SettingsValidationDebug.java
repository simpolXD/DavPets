package com.abyssaldominion.pets.config;
import com.abyssaldominion.pets.AbyssalPetsPlugin;
import java.nio.file.*;
import java.util.*;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SettingsValidationDebug {
    @TempDir Path dir;
    @Test void debug() throws Exception {
        var plugin=mock(AbyssalPetsPlugin.class);
        when(plugin.getDataFolder()).thenReturn(dir.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        var y=new YamlConfiguration();
        try(var stream=getClass().getResourceAsStream("/config.yml")) {
            y.load(new java.io.InputStreamReader(stream, java.nio.charset.StandardCharsets.UTF_8));
        }
        y.set("balance.bonus-window-millis", 0);
        y.save(dir.resolve("config.yml").toFile());
        var p2=mock(AbyssalPetsPlugin.class);
        when(p2.getDataFolder()).thenReturn(dir.toFile());
        when(p2.getLogger()).thenReturn(Logger.getAnonymousLogger());
        // Simulate Settings.load
        var cfg=new YamlConfiguration();
        cfg.load(dir.resolve("config.yml").toFile());
        cfg.setDefaults(new YamlConfiguration() {{ try(var s=getClass().getResourceAsStream("/config.yml")){load(new java.io.InputStreamReader(s));}} });
        for(String k:cfg.getKeys(true)){
            if(cfg.get(k) instanceof Number n && !Double.isFinite(n.doubleValue())){
                throw new IllegalArgumentException("Non-finite at "+k);
            }
        }
        // manual checks
        checkAll(cfg);
        validateRuntimeBounds(cfg);
        System.out.println("ALL CHECKS PASSED");
    }
    private static void checkAll(YamlConfiguration y){
        check(y,"pet-slots.default",0,10);
        check(y,"pet-slots.max",1,10);
        check(y,"pet-entity.update-interval-ticks",2,100);
        check(y,"pet-entity.scale",0.0625,2);
        check(y,"effect-refresh-ticks",20,100);
        check(y,"storage.autosave-seconds",5,3600);
        check(y,"skills.min-chance",0,100);
        check(y,"skills.max-chance",0,100);
        check(y,"balance.passive-damage-cap",0,.30);
        check(y,"balance.reduction-cap",0,.35);
        check(y,"balance.dodge-cap",0,.15);
        check(y,"balance.movement-cap",0,.25);
        check(y,"balance.bonus-per-victim-hp",0,4);
        check(y,"balance.pvp-bonus-per-victim-hp",0,2);
        check(y,"balance.pvp-scaling",0,1);
        check(y,"summons.owner-limit",1,2);
        check(y,"summons.server-limit",1,128);
        check(y,"anti-farming.max-xp-per-award",1,1000000);
        check(y,"anti-farming.max-xp-per-second",1,1000000);
        if(!y.getString("tiering.disabled-mode","freeze").equals("freeze")) throw new IllegalArgumentException("Only freeze supported");
        if(!y.getString("tiering.permission","abyssalpets.tiering.earn").matches("[a-zA-Z0-9_.-]{1,128}")) throw new IllegalArgumentException("Invalid permission");
    }
    private static void validateRuntimeBounds(YamlConfiguration y){
        if(!y.isSet("auto-deactivate-check-seconds")) return;
        Number v1=(Number)y.get("auto-deactivate-check-seconds");
        if(!(v1 instanceof Number)||!Double.isFinite(v1.doubleValue())||v1.intValue()<=0) throw new IllegalArgumentException("auto-deactivate-check-seconds must be a positive integer");
        if(!y.isSet("effect-refresh-ticks")) return;
        Number v2=(Number)y.get("effect-refresh-ticks");
        if(!(v2 instanceof Number)||!Double.isFinite(v2.doubleValue())||v2.intValue()<=0) throw new IllegalArgumentException("effect-refresh-ticks must be a positive integer");
        if(!y.isSet("effects.enabled")) return;
        if(!(y.get("effects.enabled") instanceof Boolean)) throw new IllegalArgumentException("effects.enabled must be boolean");
        if(y.isSet("effects.script")&&y.getBoolean("effects.script",false)) throw new IllegalArgumentException("effects.script=true");
        if(!y.isSet("pet-entity.update-interval-ticks")) return;
        Number v3=(Number)y.get("pet-entity.update-interval-ticks");
        if(!(v3 instanceof Number)||!Double.isFinite(v3.doubleValue())||v3.intValue()<=0) throw new IllegalArgumentException("pet-entity.update-interval-ticks must be a positive integer");
        if(!y.isSet("storage.autosave-seconds")) return;
        Number v4=(Number)y.get("storage.autosave-seconds");
        if(!(v4 instanceof Number)||!Double.isFinite(v4.doubleValue())||v4.intValue()<=0) throw new IllegalArgumentException("storage.autosave-seconds must be a positive integer");
        if(!y.isSet("balance.passive-damage-cap")) return;
        check(y,"balance.passive-damage-cap",0,.30);
        if(!y.isSet("balance.reduction-cap")) return;
        check(y,"balance.reduction-cap",0,.35);
        if(!y.isSet("balance.dodge-cap")) return;
        check(y,"balance.dodge-cap",0,.15);
        if(!y.isSet("balance.movement-cap")) return;
        check(y,"balance.movement-cap",0,.25);
        if(!y.isSet("balance.bonus-per-victim-hp")) return;
        check(y,"balance.bonus-per-victim-hp",0,4);
        if(!y.isSet("balance.pvp-bonus-per-victim-hp")) return;
        check(y,"balance.pvp-bonus-per-victim-hp",0,2);
        if(!y.isSet("balance.pvp-scaling")) return;
        check(y,"balance.pvp-scaling",0,1);
        if(!y.isSet("balance.bonus-window-millis")) return;
        Number bw=(Number)y.get("balance.bonus-window-millis");
        System.out.println("FINAL CHECK - bw: "+bw+" issSet: "+y.isSet("balance.bonus-window-millis"));
        if(!(bw instanceof Number)||!Double.isFinite(bw.doubleValue())||bw.intValue()<=0) throw new IllegalArgumentException("balance.bonus-window-millis must be a positive integer");
        if(!y.isSet("summons.owner-limit")) return;
        check(y,"summons.owner-limit",1,2);
        if(!y.isSet("summons.server-limit")) return;
        check(y,"summons.server-limit",1,128);
        if(!y.isSet("anti-farming.max-xp-per-award")) return;
        check(y,"anti-farming.max-xp-per-award",1,1000000);
        if(!y.isSet("anti-farming.max-xp-per-second")) return;
        check(y,"anti-farming.max-xp-per-second",1,1000000);
        if(!y.isSet("flight.deny-in-combat")) return;
        if(!(y.get("flight.deny-in-combat") instanceof Boolean)) throw new IllegalArgumentException("flight.deny-in-combat must be boolean");
        if(!y.isSet("flight.combat-seconds")) return;
        Number v5=(Number)y.get("flight.combat-seconds");
        if(!(v5 instanceof Number)||!Double.isFinite(v5.doubleValue())||v5.intValue()<=0) throw new IllegalArgumentException("flight.combat-seconds must be a positive integer");
        var zones=y.getMapList("protection.safe-zones");
        for(int i=0;i<zones.size();i++){
            Map<?,?> z=zones.get(i);
            if(z==null) z=new LinkedHashMap<>();
            for(String k:new String[]{"world","min-x","max-x","min-y","max-y","min-z","max-z"}){
                if(!z.containsKey(k)) throw new IllegalArgumentException("safe-zones["+i+"] missing "+k);
                if(k.equals("world")){
                    if(!(z.get(k) instanceof String s)||s.isBlank()) throw new IllegalArgumentException("world must be non-blank");
                } else if(!(z.get(k) instanceof Number n)||!Double.isFinite(n.doubleValue())) throw new IllegalArgumentException("safe-zones["+i+"] "+k+" must be numeric");
            }
        }
    }
    private static void check(YamlConfiguration y,String key,double min,double max){
        if(!y.isSet(key)) return;
        Object raw=y.get(key);
        if(!(raw instanceof Number n)||!Double.isFinite(n.doubleValue())||n.doubleValue()<min||n.doubleValue()>max) throw new IllegalArgumentException(key+" must be "+min+".."+max);
    }
}
