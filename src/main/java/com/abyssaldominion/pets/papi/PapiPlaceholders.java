/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  me.clip.placeholderapi.PlaceholderAPI
 *  org.bukkit.Bukkit
 *  org.bukkit.entity.Player
 */
package com.abyssaldominion.pets.papi;

import java.util.Map;
import me.clip.placeholderapi.PlaceholderAPI;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

public final class PapiPlaceholders {
    private PapiPlaceholders() {
    }

    public static String apply(Player player, String input) {
        if (player == null || input == null || input.isEmpty() || !Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")) {
            return input;
        }
        try {
            String parsed = Bridge.apply(player, input);
            return parsed == null ? input : parsed;
        }
        catch (Throwable ignored) {
            return input;
        }
    }

    public static void applyToValues(Player player, Map<String, String> values) {
        if (player == null || values == null || values.isEmpty()) {
            return;
        }
        values.replaceAll((key, value) -> PapiPlaceholders.apply(player, value));
    }

    private static final class Bridge {
        private Bridge() {
        }

        private static String apply(Player player, String input) {
            return PlaceholderAPI.setPlaceholders((Player)player, (String)input);
        }
    }
}

