package com.abyssaldominion.pets.util;

import java.util.Locale;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.entity.Player;

/** Runtime resolution keeps model parsing independent from Paper registries. */
public final class Sounds {
    private Sounds() {}

    public static void play(Player player, Location location, String configured, float volume, float pitch) {
        if (configured == null || configured.isBlank()) return;
        if (configured.indexOf(':') >= 0 || configured.indexOf('.') >= 0) {
            player.playSound(location, configured, SoundCategory.PLAYERS, volume, pitch);
        } else {
            // Legacy API symbols are not sound keys: e.g. ENDER_DRAGON contains an underscore.
            player.playSound(location, Sound.valueOf(configured.toUpperCase(Locale.ROOT)),
                    SoundCategory.PLAYERS, volume, pitch);
        }
    }
}
