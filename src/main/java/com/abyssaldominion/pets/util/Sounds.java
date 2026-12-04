package com.abyssaldominion.pets.util;

import java.util.Locale;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;

/** Runtime resolution keeps model parsing independent from Paper registries. */
public final class Sounds {
    private static final class Symbols {
        static final java.util.Map<String,org.bukkit.NamespacedKey> keys =
                org.bukkit.Registry.SOUNDS.keyStream().filter(k -> k.getNamespace().equals("minecraft"))
                .collect(java.util.stream.Collectors.toUnmodifiableMap(k -> k.getKey().replace('.', '_').toUpperCase(Locale.ROOT), k -> k, (a,b) -> a));
    }
    private Sounds() {}

    public static void play(Player player, Location location, String configured, float volume, float pitch) {
        if (configured == null || configured.isBlank()) return;
        if (configured.indexOf(':') >= 0 || configured.indexOf('.') >= 0) {
            player.playSound(location, configured, SoundCategory.PLAYERS, volume, pitch);
        } else {
            // Legacy API symbols are not sound keys: e.g. ENDER_DRAGON contains an underscore.
            var key = Symbols.keys.get(configured.toUpperCase(Locale.ROOT));
            if (key == null) return;
            player.playSound(location, key.toString(),
                    SoundCategory.PLAYERS, volume, pitch);
        }
    }
}
