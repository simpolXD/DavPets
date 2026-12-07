package com.abyssaldominion.pets.config;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/** Validated candidate; active state changes only through install after complete validation. */
public final class Settings {
    private final AbyssalPetsPlugin plugin;
    private YamlConfiguration config;

    public Settings(AbyssalPetsPlugin plugin) {
        this.plugin = plugin;
        config = load();
    }

    private YamlConfiguration load() {
        try {
            Path file = plugin.getDataFolder().toPath().resolve("config.yml");
            if (Files.size(file) > 1_000_000) {
                throw new IllegalArgumentException("config.yml too large");
            }
            var y = new YamlConfiguration();
            y.load(file.toFile());
            alias(y, "tier-up", "level-up");
            alias(y, "tier-gui", "level-gui");
            alias(y, "gui.pet-icon.max-tier-lore", "gui.pet-icon.max-level-lore");
            alias(y, "tier-gui.tier-as-amount", "tier-gui.level-as-amount");
            try (var stream = plugin.getResource("config.yml")) {
                if (stream != null) {
                    var defaults = new YamlConfiguration();
                    defaults.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
                    LegacyBrandDefaults.refresh(plugin, "settings", y, defaults);
                    y.setDefaults(defaults);
                }
            }
            for (String key : y.getKeys(true)) {
                if (y.get(key) instanceof Number n && !Double.isFinite(n.doubleValue())) {
                    throw new IllegalArgumentException("Non-finite number at " + key);
                }
            }
            check(y, "pet-slots.default", 0, 10);
            check(y, "pet-slots.max", 1, 10);
            if (y.getInt("pet-slots.default", 1) > y.getInt("pet-slots.max", 5)) {
                throw new IllegalArgumentException("Default slots exceed maximum");
            }
            check(y, "pet-entity.update-interval-ticks", 2, 100);
            check(y, "pet-entity.scale", 0.0625, 2);
            check(y, "effect-refresh-ticks", 20, 100);
            check(y, "storage.autosave-seconds", 5, 3600);
            check(y, "skills.min-chance", 0, 100);
            check(y, "skills.max-chance", 0, 100);
            if (y.getDouble("skills.min-chance", 5) > y.getDouble("skills.max-chance", 15)) {
                throw new IllegalArgumentException("Skill chance min exceeds max");
            }
            check(y, "balance.passive-damage-cap", 0, .30);
            check(y, "balance.reduction-cap", 0, .35);
            check(y, "balance.dodge-cap", 0, .15);
            check(y, "balance.movement-cap", 0, .25);
            check(y, "balance.bonus-per-victim-hp", 0, 4);
            check(y, "balance.pvp-bonus-per-victim-hp", 0, 2);
            check(y, "balance.pvp-scaling", 0, 1);
            check(y, "summons.owner-limit", 1, 5);
            check(y, "summons.server-limit", 1, 128);
            check(y, "anti-farming.max-xp-per-award", 1, 1000000);
            check(y, "anti-farming.max-xp-per-second", 1, 1000000);
            if (!y.getString("tiering.disabled-mode", "freeze").equals("freeze")) {
                throw new IllegalArgumentException("Only tiering.disabled-mode: freeze supported");
            }
            if (!y.getString("tiering.permission", "abyssalpets.tiering.earn").matches("[a-zA-Z0-9_.-]{1,128}")) {
                throw new IllegalArgumentException("Invalid tiering permission");
            }
            validateRuntimeBounds(y);
            var colors = y.getStringList("text.gradient.colors");
            if (colors.size() < 2 || colors.size() > 8 || colors.stream().anyMatch(c -> !c.matches("#[0-9a-fA-F]{6}"))) {
                throw new IllegalArgumentException("Gradient requires 2..8 hex stops");
            }
            return y;
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid config.yml: " + e.getMessage(), e);
        }
    }

    private void alias(YamlConfiguration y, String canonical, String legacy) {
        if (y.contains(legacy, true)) {
            if (y.contains(canonical, true)) {
                plugin.getLogger().warning(canonical + " wins over deprecated " + legacy);
            } else {
                y.set(canonical, y.get(legacy));
                plugin.getLogger().warning("Deprecated " + legacy + "; use " + canonical);
            }
        }
    }

    /** Runtime field bounds before install; run before alias duplication or gradient checks. */
    private void validateRuntimeBounds(YamlConfiguration y) {
        if (y.isSet("auto-deactivate-check-seconds")) {
            Number v1 = (Number) y.get("auto-deactivate-check-seconds");
            if (!(v1 instanceof Number) || !Double.isFinite(v1.doubleValue()) || v1.intValue() <= 0) {
                throw new IllegalArgumentException("auto-deactivate-check-seconds must be a positive integer");
            }
        }
        if (y.isSet("effect-refresh-ticks")) {
            Number v2 = (Number) y.get("effect-refresh-ticks");
            if (!(v2 instanceof Number) || !Double.isFinite(v2.doubleValue()) || v2.intValue() <= 0) {
                throw new IllegalArgumentException("effect-refresh-ticks must be a positive integer");
            }
        }
        if (y.isSet("effects.enabled")) {
            if (!(y.get("effects.enabled") instanceof Boolean)) {
                throw new IllegalArgumentException("effects.enabled must be boolean");
            }
            if (y.isSet("effects.script") && y.getBoolean("effects.script", false)) {
                throw new IllegalArgumentException("effects.script=true disables the bounded formula engine; do not enable");
            }
        }
        if (y.isSet("pet-entity.update-interval-ticks")) {
            Number v3 = (Number) y.get("pet-entity.update-interval-ticks");
            if (!(v3 instanceof Number) || !Double.isFinite(v3.doubleValue()) || v3.intValue() <= 0) {
                throw new IllegalArgumentException("pet-entity.update-interval-ticks must be a positive integer");
            }
        }
        if (y.isSet("storage.autosave-seconds")) {
            Number v4 = (Number) y.get("storage.autosave-seconds");
            if (!(v4 instanceof Number) || !Double.isFinite(v4.doubleValue()) || v4.intValue() <= 0) {
                throw new IllegalArgumentException("storage.autosave-seconds must be a positive integer");
            }
        }
        if (y.isSet("balance.passive-damage-cap")) {
            check(y, "balance.passive-damage-cap", 0, .30);
        }
        if (y.isSet("balance.reduction-cap")) {
            check(y, "balance.reduction-cap", 0, .35);
        }
        if (y.isSet("balance.dodge-cap")) {
            check(y, "balance.dodge-cap", 0, .15);
        }
        if (y.isSet("balance.movement-cap")) {
            check(y, "balance.movement-cap", 0, .25);
        }
        if (y.isSet("balance.bonus-per-victim-hp")) {
            check(y, "balance.bonus-per-victim-hp", 0, 4);
        }
        if (y.isSet("balance.pvp-bonus-per-victim-hp")) {
            check(y, "balance.pvp-bonus-per-victim-hp", 0, 2);
        }
        if (y.isSet("balance.pvp-scaling")) {
            check(y, "balance.pvp-scaling", 0, 1);
        }
        if (y.isSet("balance.bonus-window-millis")) {
            Number bw = (Number) y.get("balance.bonus-window-millis");
            if (!(bw instanceof Number) || !Double.isFinite(bw.doubleValue()) || bw.intValue() <= 0) {
                throw new IllegalArgumentException("balance.bonus-window-millis must be a positive integer");
            }
        }
        if (y.isSet("summons.owner-limit")) {
            check(y, "summons.owner-limit", 1, 5);
        }
        if (y.isSet("summons.server-limit")) {
            check(y, "summons.server-limit", 1, 128);
        }
        if (y.isSet("anti-farming.max-xp-per-award")) {
            check(y, "anti-farming.max-xp-per-award", 1, 1000000);
        }
        if (y.isSet("anti-farming.max-xp-per-second")) {
            check(y, "anti-farming.max-xp-per-second", 1, 1000000);
        }
        if (y.isSet("flight.deny-in-combat")) {
            if (!(y.get("flight.deny-in-combat") instanceof Boolean)) {
                throw new IllegalArgumentException("flight.deny-in-combat must be boolean");
            }
        }
        if (y.isSet("flight.combat-seconds")) {
            Number v5 = (Number) y.get("flight.combat-seconds");
            if (!(v5 instanceof Number) || !Double.isFinite(v5.doubleValue()) || v5.intValue() <= 0) {
                throw new IllegalArgumentException("flight.combat-seconds must be a positive integer");
            }
        }
        if (y.isSet("anti-farming.ignore-spawner-mobs") && !(y.get("anti-farming.ignore-spawner-mobs") instanceof Boolean)) {
            throw new IllegalArgumentException("anti-farming.ignore-spawner-mobs must be boolean");
        }
        if (y.isSet("anti-farming.ignore-placed-blocks") && !(y.get("anti-farming.ignore-placed-blocks") instanceof Boolean)) {
            throw new IllegalArgumentException("anti-farming.ignore-placed-blocks must be boolean");
        }
        if (y.isSet("eggs.block-withdrawal-in-combat") && !(y.get("eggs.block-withdrawal-in-combat") instanceof Boolean)) {
            throw new IllegalArgumentException("eggs.block-withdrawal-in-combat must be boolean");
        }
        var zones = y.getMapList("protection.safe-zones");
        for (int i = 0; i < zones.size(); i++) {
            Map<?, ?> z = zones.get(i);
            if (z == null) {
                z = new LinkedHashMap<>();
            }
            for (String key : new String[]{"world", "min-x", "max-x", "min-y", "max-y", "min-z", "max-z"}) {
                if (!z.containsKey(key)) {
                    throw new IllegalArgumentException("protection.safe-zones[" + i + "] missing " + key);
                }
                if (key.equals("world")) {
                    if (!(z.get(key) instanceof String s) || s.isBlank()) {
                        throw new IllegalArgumentException("protection.safe-zones[" + i + "] world must be a non-blank string");
                    }
                } else if (!(z.get(key) instanceof Number n) || !Double.isFinite(n.doubleValue())) {
                    throw new IllegalArgumentException("protection.safe-zones[" + i + "] " + key + " must be numeric");
                }
            }
        }
    }
    private static void check(YamlConfiguration y, String key, double min, double max) {
        if (!y.isSet(key)) {
            return;
        }
        Object raw = y.get(key);
        if (!(raw instanceof Number n) || !Double.isFinite(n.doubleValue()) || n.doubleValue() < min || n.doubleValue() > max) {
            throw new IllegalArgumentException(key + " must be " + min + ".." + max);
        }
    }

    public void install(Settings candidate) {
        config = candidate.config;
    }

    public void reload() {
        config = load();
    }

    public ConfigurationSection raw() {
        return config;
    }

    public double number(String k, double f) {
        return config.getDouble(k, f);
    }

    public int integer(String k, int f) {
        return config.getInt(k, f);
    }

    public boolean bool(String k, boolean f) {
        return config.getBoolean(k, f);
    }

    public String string(String k, String f) {
        return config.getString(k, f);
    }

    public List<String> strings(String k) {
        return List.copyOf(config.getStringList(k));
    }

    public boolean tieringEnabled() {
        return bool("tiering.enabled", true);
    }

    public boolean tieringRequirePermission() {
        return bool("tiering.require-permission", true);
    }

    public String tieringPermission() {
        return string("tiering.permission", "abyssalpets.tiering.earn");
    }

    public boolean tieringDefaultPlayerEnabled() {
        return bool("tiering.default-player-enabled", true);
    }

    public boolean textSmallCaps() {
        return bool("text.small-caps", false);
    }

    public boolean textGradient() {
        return bool("text.gradient.enabled", true);
    }

    public List<String> textGradientColors() {
        return strings("text.gradient.colors");
    }

    public boolean isDisabledWorld(String w) {
        return strings("disabled-in-worlds").stream().anyMatch(x -> x.equalsIgnoreCase(w));
    }

    public int autoSaveSeconds() {
        return integer("storage.autosave-seconds", 30);
    }

    public boolean saveOnQuit() {
        return true;
    }

    public int defaultSlots() {
        return integer("pet-slots.default", 1);
    }

    public int maxSlots() {
        return integer("pet-slots.max", 5);
    }

    public String slotPermission() {
        return string("pet-slots.permission", "abyssalpets.slots.%s");
    }

    public boolean entityEnabled() {
        return bool("pet-entity.enabled", true);
    }

    public int entityUpdateTicks() {
        return integer("pet-entity.update-interval-ticks", 5);
    }

    public boolean hologramEnabled() {
        return bool("pet-entity.show-hologram", true);
    }

    public String hologramName() {
        return string("pet-entity.name", "%pet% · Tier %tier%");
    }

    public double xOffset() {
        return number("pet-entity.x-offset", .75);
    }

    public double yOffset() {
        return number("pet-entity.y-offset", .5);
    }

    public double zOffset() {
        return number("pet-entity.z-offset", .75);
    }

    public boolean bobbing() {
        return bool("pet-entity.bobbing", true);
    }

    public double bobbingIntensity() {
        return number("pet-entity.bobbing-intensity", .15);
    }

    public boolean rotation() {
        return bool("pet-entity.rotation", true);
    }

    public double rotationSpeed() {
        return number("pet-entity.rotation-speed", 10);
    }

    public double entityScale() {
        return number("pet-entity.scale", .6);
    }

    public int effectRefreshTicks() {
        return integer("effect-refresh-ticks", 40);
    }

    public int autoDeactivateSeconds() {
        return integer("auto-deactivate-check-seconds", 5);
    }

    public String eggConflict() {
        return string("pet-egg.redeem-conflict", "keep-higher");
    }

    public boolean autoActivateOnUnlock() {
        return bool("pet-egg.auto-activate-on-unlock", true);
    }

    public boolean blockWithdrawalInCombat() {
        return bool("eggs.block-withdrawal-in-combat", true);
    }

    public boolean ignoreSpawnerMobs() {
        return bool("anti-farming.ignore-spawner-mobs", true);
    }

    public boolean ignorePlacedBlocks() {
        return bool("anti-farming.ignore-placed-blocks", true);
    }

    public int summonsOwnerLimit() {
        return integer("summons.owner-limit", 5);
    }

    public int summonsServerLimit() {
        return integer("summons.server-limit", 64);
    }

    public double passiveDamageCap() {
        return number("balance.passive-damage-cap", .30);
    }

    public double reductionCap() {
        return number("balance.reduction-cap", .35);
    }

    public double dodgeCap() {
        return number("balance.dodge-cap", .15);
    }

    public double movementCap() {
        return number("balance.movement-cap", .25);
    }

    public boolean levelUpMessageEnabled() {
        return bool("tier-up.message.enabled", true);
    }

    public List<String> levelUpMessageLines() {
        return strings("tier-up.message.lines");
    }

    public boolean levelUpSoundEnabled() {
        return bool("tier-up.sound.enabled", true);
    }

    public String levelUpSound() {
        return string("tier-up.sound.sound", "entity_player_levelup");
    }

    public float levelUpVolume() {
        return (float) number("tier-up.sound.volume", .8);
    }

    public float levelUpPitch() {
        return (float) number("tier-up.sound.pitch", 1.3);
    }

    public boolean skillsEnabled() {
        return bool("skills.enabled", true);
    }

    public double skillMinChance() {
        return number("skills.min-chance", 5);
    }

    public double skillMaxChance() {
        return number("skills.max-chance", 15);
    }

    public int skillDefaultCooldownSeconds() {
        return integer("skills.default-cooldown-seconds", 25);
    }

    public boolean skillAnnounce() {
        return bool("skills.announce", true);
    }

    public boolean debug() {
        return bool("debug", false);
    }
}
