package com.abyssaldominion.pets.skill;

import com.abyssaldominion.pets.config.Settings;
import com.abyssaldominion.pets.pet.*;
import java.util.*;
import java.util.logging.Logger;
import org.bukkit.Particle;
import org.bukkit.configuration.ConfigurationSection;

/** Immutable numeric definition; registry-backed Bukkit values resolve only in a running server. */
public final class PetSkill {
    public record Resolved(
            double chance,
            double amount,
            double ward,
            int cooldownSeconds,
            int durationTicks,
            int amplifier,
            int summonCount,
            double radius,
            int maxTargets) {
        public double durationSeconds() {
            return durationTicks / 20.0;
        }
    }

    private final boolean enabled;
    private final String id, name, description, trigger;
    private final boolean manual;
    private final double minChance, maxChance, amount, amountMax, drainFraction, ward, wardMax;
    private final int cooldownSeconds, cooldownMinSeconds, durationTicks, durationMaxTicks, amplifier, amplifierMax;
    private final int summonCount, summonCountMax, maxTargets;
    private final double radius;
    private final SkillAction action;
    private final SkillTarget target;
    private final String potionName;
    private final Set<CrippleEffect> crippleEffects;

    public enum CrippleEffect { SLOWNESS, WEAKNESS, BLINDNESS }
    private final String message, particleName, sound;

    public PetSkill(boolean enabled, String id, String name, String description, Trigger trigger,
            double minChance, double maxChance, int cooldownSeconds, SkillAction action, SkillTarget target,
            String potionName, int durationTicks, int amplifier, double amount, double amountMax, double drainFraction,
            String message, String particleName, String sound, boolean manual, double radius, int maxTargets,
            double ward, double wardMax) {
        this(enabled, id, name, description, trigger,
                minChance, maxChance, cooldownSeconds, cooldownSeconds, action, target,
                potionName, durationTicks, durationTicks, amplifier, amplifier,
                amount, amountMax, drainFraction, message, particleName, sound, manual,
                radius, maxTargets, ward, wardMax,
                action == SkillAction.GOLEMS ? 5 : 1, action == SkillAction.GOLEMS ? 5 : 1);
    }

    public PetSkill(boolean enabled, String id, String name, String description, Trigger trigger,
            double minChance, double maxChance, int cooldownSeconds, int cooldownMinSeconds,
            SkillAction action, SkillTarget target, String potionName,
            int durationTicks, int durationMaxTicks, int amplifier, int amplifierMax,
            double amount, double amountMax, double drainFraction,
            String message, String particleName, String sound, boolean manual, double radius, int maxTargets,
            double ward, double wardMax, int summonCount, int summonCountMax) {
        this(enabled, id, name, description, trigger, minChance, maxChance, cooldownSeconds,
                cooldownMinSeconds, action, target, potionName, durationTicks, durationMaxTicks,
                amplifier, amplifierMax, amount, amountMax, drainFraction, message, particleName,
                sound, manual, radius, maxTargets, ward, wardMax, summonCount, summonCountMax,
                EnumSet.allOf(CrippleEffect.class));
    }

    private PetSkill(boolean enabled, String id, String name, String description, Trigger trigger,
            double minChance, double maxChance, int cooldownSeconds, int cooldownMinSeconds,
            SkillAction action, SkillTarget target, String potionName,
            int durationTicks, int durationMaxTicks, int amplifier, int amplifierMax,
            double amount, double amountMax, double drainFraction,
            String message, String particleName, String sound, boolean manual, double radius, int maxTargets,
            double ward, double wardMax, int summonCount, int summonCountMax, Set<CrippleEffect> crippleEffects) {
        this.crippleEffects = Collections.unmodifiableSet(EnumSet.copyOf(crippleEffects));
        this.enabled = enabled;
        this.id = id;
        this.name = name;
        this.description = description;
        this.trigger = trigger != null ? trigger.name() : "";
        this.manual = manual;
        this.minChance = minChance;
        this.maxChance = maxChance;
        this.cooldownSeconds = cooldownSeconds;
        this.cooldownMinSeconds = cooldownMinSeconds;
        this.action = action;
        this.target = target;
        this.potionName = potionName;
        this.durationTicks = durationTicks;
        this.durationMaxTicks = durationMaxTicks;
        this.amplifier = amplifier;
        this.amplifierMax = amplifierMax;
        this.amount = amount;
        this.amountMax = amountMax;
        this.drainFraction = drainFraction;
        this.message = message;
        this.particleName = particleName;
        this.sound = sound;
        this.radius = radius;
        this.maxTargets = maxTargets;
        this.ward = ward;
        this.wardMax = wardMax;
        this.summonCount = summonCount;
        this.summonCountMax = summonCountMax;
    }

    public static PetSkill disabled() {
        return new PetSkill(false, "", "", "", null, 0, 0, 25, SkillAction.DAMAGE, SkillTarget.SELF, "",
                60, 0, 0, 0, 0, "", "", "", false, 3, 5, 0, 0);
    }

    public static PetSkill load(ConfigurationSection s, double min, double max, int cooldown, int maxTier, Logger log, String pet) {
        return load(s, s == null ? "main" : s.getString("id", "main"), min, max, cooldown, maxTier, log, pet);
    }

    public static PetSkill load(ConfigurationSection s, String key, double min, double max, int cooldown, int maxTier, Logger log, String pet) {
        if (s == null || !s.getBoolean("enabled", true)) return disabled();
        if (key == null || !key.matches("[a-z0-9_]{1,64}")) throw new IllegalArgumentException(pet + ": invalid skill ID");
        String kind = s.getString("type", s.getString("action", ""));
        SkillAction action = SkillAction.byId(kind);
        if (action == null) throw new IllegalArgumentException(pet + "/" + key + ": unsupported skill action '" + kind + "'");

        String rawTrigger = s.getString("trigger", "melee_attack");
        boolean manual = s.getBoolean("manual", false) || rawTrigger.equals("manual");
        Trigger trigger = Trigger.byId(rawTrigger);
        if (trigger == null && !rawTrigger.equals("manual") && !(action == SkillAction.RESURRECT && rawTrigger.equals("resurrect")))
            throw new IllegalArgumentException(pet + "/" + key + ": unknown trigger '" + rawTrigger + "'");
        if (action == SkillAction.RESURRECT && manual)
            throw new IllegalArgumentException("Resurrection is automatic, not a manual skill");

        double low = number(s, "chance.min", action == SkillAction.RESURRECT ? 100 : min, 0, 100);
        double high = number(s, "chance.max", action == SkillAction.RESURRECT ? 100 : max, 0, 100);
        if (low > high) throw new IllegalArgumentException(pet + "/" + key + ": minimum probability exceeds maximum");

        int cdFloor = action == SkillAction.RESURRECT ? 300 : 1;
        int cd = integer(s, "cooldown-seconds", action == SkillAction.RESURRECT ? 300 : cooldown, cdFloor, 86400);
        int cdMin = integer(s, "cooldown-min-seconds", cd, cdFloor, 86400);
        if (cdMin > cd) {
            throw new IllegalArgumentException(pet + "/" + key + ": cooldown-min-seconds cannot exceed cooldown-seconds");
        }

        double maxDurationSec = switch (action) {
            case RESURRECT -> 60.0;
            case GOLEMS, SUMMON -> 30.0;
            default -> 10.0;
        };
        int maxDurationTicks = (int) Math.round(maxDurationSec * 20.0);
        int ticks;
        int maxTicks;
        if (s.contains("duration-ticks")) {
            ticks = integer(s, "duration-ticks", 60, 1, maxDurationTicks);
            maxTicks = integer(s, "duration-max-ticks", ticks, 1, maxDurationTicks);
        } else {
            double durSec = number(s, "duration-seconds", 3.0, 0.05, maxDurationSec);
            double durMaxSec = number(s, "duration-max-seconds", durSec, 0.05, maxDurationSec);
            if (durMaxSec < durSec) {
                throw new IllegalArgumentException(pet + "/" + key + ": duration-max-seconds must be at least duration-seconds");
            }
            ticks = Math.max(1, (int) Math.round(durSec * 20.0));
            maxTicks = Math.max(ticks, (int) Math.round(durMaxSec * 20.0));
        }
        if (maxTicks < ticks) {
            throw new IllegalArgumentException(pet + "/" + key + ": duration-max-ticks must be at least duration-ticks");
        }
        if (Set.of(SkillAction.POTION, SkillAction.CRIPPLE, SkillAction.SUPPRESS_FIRE).contains(action)) {
            double maxSec = maxTicks / 20.0;
            boolean explicitTieredBounds = s.contains("cooldown-min-seconds")
                    || s.contains("duration-max-seconds")
                    || s.contains("duration-max-ticks");
            if (maxSec >= cdMin - 1e-9 || (explicitTieredBounds && maxSec > 0.65 * cdMin + 1e-9)) {
                throw new IllegalArgumentException(pet + "/" + key
                        + ": max duration (" + maxSec + "s) exceeds 65% of minimum cooldown (" + cdMin + "s)");
            }
            if (maxSec > 0.65 * cdMin + 1e-9) {
                int clampedTicks = Math.max(1, (int) Math.floor(0.65 * cdMin * 20.0));
                if (log != null) {
                    log.warning(pet + "/" + key + ": legacy duration (" + maxSec + "s) exceeds 65% of cooldown ("
                            + cdMin + "s); clamping effective duration to " + (clampedTicks / 20.0)
                            + "s for safe upgrade compatibility. Update pets/" + pet + ".yml to the 2.2.0 defaults.");
                }
                ticks = Math.min(ticks, clampedTicks);
                maxTicks = Math.min(maxTicks, clampedTicks);
            }
        }

        int amp = integer(s, "amplifier", 0, 0, 1);
        int ampMax = integer(s, "amplifier-max", amp, 0, 1);
        if (ampMax < amp) {
            throw new IllegalArgumentException(pet + "/" + key + ": amplifier-max must be at least amplifier");
        }

        double limit = switch (action) {
            case RESURRECT -> 20.0;
            case THUNDER -> 8.0;
            case GOLEMS, SUMMON -> 6.0;
            default -> 4.0;
        };
        double amount = number(s, "amount", 0, 0, limit);
        double top = number(s, "amount-max", amount, 0, limit);
        if (top < amount) throw new IllegalArgumentException(pet + "/" + key + ": amount-max must be at least amount");

        int defaultSummonCount = action == SkillAction.GOLEMS ? 5 : 1;
        int summonCount = integer(s, "summon-count", defaultSummonCount, 1, 10);
        int summonCountMax = integer(s, "summon-count-max", summonCount, 1, 10);
        if (summonCountMax < summonCount) {
            throw new IllegalArgumentException(pet + "/" + key + ": summon-count-max must be at least summon-count");
        }

        double radius = number(s, "radius", 3, .1, 4);
        double ward = number(s, "ward", 0, 0, .35);
        double wardMax = number(s, "ward-max", ward, 0, .35);
        if (wardMax < ward) throw new IllegalArgumentException("ward-max must be at least ward");

        boolean self = Set.of(SkillAction.HEAL, SkillAction.FLIGHT, SkillAction.RESURRECT, SkillAction.WARD).contains(action);
        SkillTarget t = SkillTarget.byId(s.getString("target", self ? "self" : "enemy"));
        if (t == null || (self && t != SkillTarget.SELF))
            throw new IllegalArgumentException(pet + "/" + key + ": invalid skill target");

        String potion = s.getString("effect", s.getString("potion", "")).toLowerCase(Locale.ROOT);
        if (action == SkillAction.POTION
                && !Set.of("glowing", "darkness", "weakness", "slowness", "speed", "night_vision", "regeneration", "fire_resistance").contains(potion))
            throw new IllegalArgumentException("Unsupported potion '" + potion + "'");

        String particle = s.getString("particle", "");
        if (!particle.isBlank()) {
            final Particle value;
            try { value = Particle.valueOf(particle.toUpperCase(Locale.ROOT)); }
            catch (IllegalArgumentException e) { throw new IllegalArgumentException(pet + "/" + key + ": invalid particle '" + particle + "'", e); }
            if (value.getDataType() != Void.class && !(value == Particle.DRAGON_BREATH && value.getDataType() == Float.class))
                throw new IllegalArgumentException(pet + "/" + key + ": particle '" + particle + "' requires unsupported data");
        }
        String sound = s.getString("sound", "");
        validateSound(sound);

        String name = s.getString("name", key);
        String description = s.getString("description", "");
        if (name.length() > 128 || description.length() > 1024) throw new IllegalArgumentException("Oversized skill text");

        return new PetSkill(true, key, name, description, trigger,
                low, high, cd, cdMin, action, t, potion,
                ticks, maxTicks, amp, ampMax, amount, top,
                number(s, "drain-fraction", .25, 0, .5),
                s.getString("message", "%pet% — %skill%"),
                particle, sound, manual, radius,
                integer(s, "max-targets", 5, 1, 5),
                ward, wardMax, summonCount, summonCountMax, readCrippleEffects(s, action));
    }

    private static Set<CrippleEffect> readCrippleEffects(ConfigurationSection s, SkillAction action) {
        if (!s.contains("cripple-effects")) return EnumSet.allOf(CrippleEffect.class);
        if (action != SkillAction.CRIPPLE || !s.isList("cripple-effects")) {
            throw new IllegalArgumentException("cripple-effects must be a list on a cripple skill");
        }
        var effects = EnumSet.noneOf(CrippleEffect.class);
        for (Object value : s.getList("cripple-effects", List.of())) {
            if (!(value instanceof String name)) throw new IllegalArgumentException("Invalid Cripple effect: " + value);
            try { effects.add(CrippleEffect.valueOf(name.toUpperCase(Locale.ROOT))); }
            catch (IllegalArgumentException e) { throw new IllegalArgumentException("Unsupported Cripple effect: " + name, e); }
        }
        if (effects.isEmpty()) throw new IllegalArgumentException("cripple-effects must not be empty; use enabled: false to disable the skill");
        return effects;
    }

    public static double number(ConfigurationSection s, String key, double fallback, double min, double max) {
        Object raw = s.get(key);
        double n;
        if (raw == null) n = fallback;
        else if (raw instanceof Number v) n = v.doubleValue();
        else throw new IllegalArgumentException(key + " must be numeric");
        if (!Double.isFinite(n) || n < min || n > max)
            throw new IllegalArgumentException(key + " must be finite and " + min + ".." + max);
        return n;
    }

    private static int integer(ConfigurationSection s, String key, int fallback, int min, int max) {
        double n = number(s, key, fallback, min, max);
        if (n != Math.rint(n)) throw new IllegalArgumentException(key + " must be an integer");
        return (int) n;
    }

    private static final class SoundSymbols {
        static final Set<String> VALUES = load();
        private static Set<String> load() {
            try (var stream = PetSkill.class.getResourceAsStream("/sound-symbols.txt")) {
                if (stream == null) throw new IllegalStateException("Missing exact-API sound validation resource");
                return new java.io.BufferedReader(new java.io.InputStreamReader(stream, java.nio.charset.StandardCharsets.UTF_8))
                        .lines().filter(line -> !line.isBlank() && !line.startsWith("#"))
                        .collect(java.util.stream.Collectors.toUnmodifiableSet());
            } catch (java.io.IOException e) { throw new IllegalStateException("Cannot read sound symbols", e); }
        }
    }

    public static void validateSound(String sound) {
        if (sound == null || sound.isBlank()) return;
        if (!SoundSymbols.VALUES.contains(sound.toUpperCase(Locale.ROOT)))
            throw new IllegalArgumentException("Unknown sound '" + sound + "'; use an exact target API Sound symbol");
    }

    private static double progress(int tier, int maxTier) {
        return maxTier <= 1 ? 0.0 : Math.clamp((tier - 1d) / (maxTier - 1d), 0.0, 1.0);
    }

    public boolean enabled() { return enabled; }
    public String id() { return id; }
    public String name() { return name; }
    public String description() { return description; }
    public String trigger() { return trigger; }
    public boolean manual() { return manual; }
    public double minChance() { return minChance; }
    public double maxChance() { return maxChance; }
    public int cooldownSeconds() { return cooldownSeconds; }
    public int cooldownMinSeconds() { return cooldownMinSeconds; }
    public SkillAction action() { return action; }
    public SkillTarget target() { return target; }
    public String potionName() { return potionName; }
    public Set<CrippleEffect> crippleEffects() { return crippleEffects; }
    public int durationTicks() { return durationTicks; }
    public int durationMaxTicks() { return durationMaxTicks; }
    public int amplifier() { return amplifier; }
    public int amplifierMax() { return amplifierMax; }
    public double amount() { return amount; }
    public double amountMax() { return amountMax; }
    public double drainFraction() { return drainFraction; }
    public String message() { return message; }
    public String particleName() { return particleName; }
    public String sound() { return sound; }
    public double radius() { return radius; }
    public int maxTargets() { return maxTargets; }
    public double ward() { return ward; }
    public double wardMax() { return wardMax; }
    public int summonCount() { return summonCount; }
    public int summonCountMax() { return summonCountMax; }

    public double chanceAt(int tier, int maxTier) {
        return minChance + (maxChance - minChance) * progress(tier, maxTier);
    }

    public double amountAt(int tier, int maxTier) {
        return amount + (amountMax - amount) * progress(tier, maxTier);
    }

    public double wardAt(int tier, int maxTier) {
        return ward + (wardMax - ward) * progress(tier, maxTier);
    }

    public int cooldownSecondsAt(int tier, int maxTier) {
        int floor = action == SkillAction.RESURRECT ? 300 : 1;
        double scaled = cooldownSeconds - (cooldownSeconds - cooldownMinSeconds) * progress(tier, maxTier);
        return Math.max(floor, Math.clamp((int) Math.round(scaled), cooldownMinSeconds, cooldownSeconds));
    }

    public int durationTicksAt(int tier, int maxTier) {
        double scaled = durationTicks + (durationMaxTicks - durationTicks) * progress(tier, maxTier);
        return Math.max(1, Math.clamp((int) Math.round(scaled), durationTicks, durationMaxTicks));
    }

    public int amplifierAt(int tier, int maxTier) {
        int step = (int) Math.floor((amplifierMax - amplifier) * progress(tier, maxTier) + 1e-9);
        return Math.clamp(amplifier + step, amplifier, amplifierMax);
    }

    public int summonCountAt(int tier, int maxTier, int ownerLimit) {
        int limit = Math.max(1, Math.min(10, ownerLimit));
        int step = (int) Math.floor((summonCountMax - summonCount) * progress(tier, maxTier) + 1e-9);
        return Math.clamp(summonCount + step, 1, limit);
    }

    public Resolved resolveAt(int tier, int maxTier, Settings settings) {
        int ownerLimit = settings == null ? 5 : settings.summonsOwnerLimit();
        return new Resolved(
                chanceAt(tier, maxTier),
                amountAt(tier, maxTier),
                wardAt(tier, maxTier),
                cooldownSecondsAt(tier, maxTier),
                durationTicksAt(tier, maxTier),
                amplifierAt(tier, maxTier),
                summonCountAt(tier, maxTier, ownerLimit),
                radius,
                maxTargets);
    }
}
