package com.abyssaldominion.pets.config;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Objects;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

/** Apply new branding only to exact old stock values. Never rewrite administrator YAML. */
final class LegacyBrandDefaults {
    private LegacyBrandDefaults() {}

    static void refresh(JavaPlugin plugin, String section, YamlConfiguration candidate,
                        YamlConfiguration defaults) throws IOException {
        try (var resource = plugin.getResource("legacy-brand-defaults.yml")) {
            if (resource == null) return;
            var legacy = YamlConfiguration.loadConfiguration(new InputStreamReader(resource, StandardCharsets.UTF_8))
                    .getConfigurationSection(section);
            if (legacy == null) return;
            for (var path : legacy.getKeys(true)) {
                if (!legacy.isConfigurationSection(path) && candidate.contains(path, true)
                        && Objects.equals(candidate.get(path), legacy.get(path)) && defaults.contains(path, true)) {
                    candidate.set(path, defaults.get(path));
                }
            }
        }
    }
}
