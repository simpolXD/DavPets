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

class SettingsValidationTest {
    @TempDir Path dir;
    @Test void taskIntervalsTypesAndSafeZoneCoordinatesAreValidatedBeforeInstallation() throws Exception {
        var plugin=mock(AbyssalPetsPlugin.class);
        when(plugin.getDataFolder()).thenReturn(dir.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        Map<String,Object> invalid = new LinkedHashMap<>();
        invalid.put("auto-deactivate-check-seconds", 0);
        invalid.put("balance.bonus-window-millis", 0);
        invalid.put("balance.passive-damage-cap", 0.5);
        invalid.put("balance.pvp-bonus-per-victim-hp", -0.1);
        invalid.put("summons.owner-limit", 6);
        invalid.put("summons.server-limit", 0);
        invalid.put("anti-farming.max-xp-per-award", 0);
        invalid.put("protection.safe-zones", List.of(Map.of("world", "world", "min-x", 0)));
        invalid.put("flight.combat-seconds", 0);
        invalid.put("effects.enabled", "yes");
        invalid.put("flight.deny-in-combat", "true");
        invalid.put("anti-farming.ignore-spawner-mobs", "yes");
        invalid.put("anti-farming.ignore-placed-blocks", 123);
        invalid.put("eggs.block-withdrawal-in-combat", "no");
        for(var entry:invalid.entrySet()) {
            var y=new YamlConfiguration();
            try(var stream=getClass().getResourceAsStream("/config.yml")) {
                y.load(new java.io.InputStreamReader(stream, java.nio.charset.StandardCharsets.UTF_8));
            }
            y.set(entry.getKey(),entry.getValue());y.save(dir.resolve("config.yml").toFile());
            assertThrows(IllegalArgumentException.class,()->new Settings(plugin),entry.getKey());
        }
    }
}
