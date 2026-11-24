package com.abyssaldominion.pets.papi;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import com.abyssaldominion.pets.effect.EffectType;
import com.abyssaldominion.pets.pet.*;
import com.abyssaldominion.pets.text.Text;
import java.util.*;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.OfflinePlayer;

/** Canonical Tier queries and deprecated Level queries share the same state and aliases. */
public final class AbyssalPetsExpansion extends PlaceholderExpansion {
    private static final List<String> SUFFIXES = List.of("percentage_progress", "required_xp", "display_name",
            "max_tier", "max_level", "description", "progress", "active", "owned", "tier", "level", "name", "lore", "xp");
    private final AbyssalPetsPlugin plugin;
    public AbyssalPetsExpansion(AbyssalPetsPlugin plugin) { this.plugin = plugin; }
    @Override public String getIdentifier() { return "abyssalpets"; }
    @Override public String getAuthor() { return "simp0ol"; }
    @Override public String getVersion() { return plugin.getPluginMeta().getVersion(); }
    @Override public boolean persist() { return true; }

    @Override public String onRequest(OfflinePlayer player, String params) {
        if (params == null || params.isBlank()) return "";
        String key = params.toLowerCase(Locale.ROOT);
        switch (key) {
            case "version": return getVersion();
            case "author", "authors": return getAuthor();
            case "pet_count", "pets_loaded": return Integer.toString(plugin.petManager().all().size());
        }
        if (player == null) return "";
        var online = player.getPlayer();
        var profile = plugin.store().loaded(player.getUniqueId());
        if (key.equals("slot_limit") || key.equals("max_slots"))
            return Integer.toString(online == null ? plugin.settings().defaultSlots() : plugin.service().slotLimit(online));
        if (profile == null) return "";
        switch (key) {
            case "active_count", "active_pets", "slots_used": return Integer.toString(profile.activePetIds().size());
            case "owned_count", "pets_owned": return Integer.toString(profile.pets().size());
            case "total_tiers", "total_levels": return Long.toString(profile.pets().values().stream().mapToLong(PetData::tier).sum());
            case "hidden": return Boolean.toString(profile.hidden());
            case "tiering_status": return online == null ? "offline" : plugin.service().progressionReason(online);
            case "tiering_preference": return Boolean.toString(profile.tieringPreference());
        }
        String query = key.startsWith("pet_") ? key.substring(4) : key;
        for (String suffix : SUFFIXES) {
            String id = query.endsWith("_" + suffix) ? query.substring(0, query.length() - suffix.length() - 1)
                    : query.startsWith(suffix + "_") ? query.substring(suffix.length() + 1) : null;
            if (id == null) continue;
            Pet pet = plugin.petManager().pet(id);
            if (pet != null) return value(profile, pet, suffix);
        }
        return null;
    }
    private String value(PlayerProfile profile, Pet pet, String suffix) {
        var data = profile.pet(pet.id());
        return switch (suffix) {
            case "tier", "level" -> data == null ? "0" : Integer.toString(data.tier());
            case "max_tier", "max_level" -> Integer.toString(pet.maxTier());
            case "xp" -> data == null ? "0" : EffectType.formatNumber(data.xp());
            case "required_xp" -> data == null ? "0" : Long.toString(pet.levelCurve().requiredXp(data.tier()));
            case "progress", "percentage_progress" -> data == null ? "0" : Long.toString(Math.round(data.progress(pet.levelCurve()) * 100));
            case "active" -> Boolean.toString(profile.isActive(pet.id()));
            case "owned" -> Boolean.toString(data != null);
            case "name", "display_name" -> Text.smallCapsPlain(pet.name());
            case "description" -> Text.smallCapsPlain(pet.description());
            case "lore" -> Text.smallCapsPlain(String.join(" ", pet.lore()));
            default -> null;
        };
    }
}
