package com.abyssaldominion.pets.pet;

import com.abyssaldominion.pets.config.Settings;
import com.abyssaldominion.pets.effect.EffectType;
import com.abyssaldominion.pets.skill.*;
import com.abyssaldominion.pets.text.Text;
import com.abyssaldominion.pets.util.Expression;
import java.util.*;
import java.util.logging.Logger;
import java.util.regex.*;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/** Validated immutable definition; numeric formulas are evaluated and bounded at load time. */
public final class Pet {
    private final String id, name, description, grantPermission, entityTexture, iconSpec;
    private final boolean bold;
    private final List<String> lore, gradient;
    private final LevelCurve curve;
    private final List<XpMethod> xp;
    private final Map<String, Expression> placeholders;
    private final List<PetEffect> effects;
    private final List<PetSkill> skills;
    private final ConditionSet conditions;
    private final Trail trail;
    private final SpawnEgg egg;
    private final List<LevelUpReward> rewards;
    private final NavigableMap<Integer, List<String>> descriptions, rewardText, tierMessages;

    private Pet(String id, ConfigurationSection s, Logger log, double minChance, double maxChance, int cooldown) {
        PlayerProfile.requireId(id);
        this.id = id;
        name = s.getString("name", id);
        if (name.isBlank() || name.length() > 128) throw new IllegalArgumentException(id + ": invalid name");
        description = s.getString("description", "");
        lore = List.copyOf(s.getStringList("lore"));
        if (lore.size() > 32) throw new IllegalArgumentException(id + ": too much lore");
        gradient = List.copyOf(s.getStringList("gradient"));
        if (!gradient.isEmpty() && (gradient.size() < 2 || gradient.size() > 8 || gradient.stream().anyMatch(c -> !c.matches("#[0-9a-fA-F]{6}"))))
            throw new IllegalArgumentException(id + ": invalid gradient");
        bold = s.getBoolean("style.bold", false);
        curve = LevelCurve.parse(s, log, id);

        var methods = new ArrayList<XpMethod>();
        for (var entry : s.getMapList("xp-gain-methods")) {
            var c = section(entry);
            Trigger trigger = Trigger.byId(c.getString("id"));
            if (trigger == null) throw new IllegalArgumentException(id + ": unknown XP trigger");
            methods.add(new XpMethod(trigger, PetSkill.number(c, "multiplier", 1, 0, 10), ConditionSet.parse(c.getStringList("conditions"), log, id + " XP")));
        }
        if (methods.size() > 16) throw new IllegalArgumentException(id + ": too many XP methods");
        xp = List.copyOf(methods);

        var vars = new LinkedHashMap<String, Expression>();
        String pk = LevelCurve.key(s, "tier-placeholders", "level-placeholders", log);
        for (var entry : s.getMapList(pk)) {
            String key = Objects.toString(entry.get("id"), "");
            PlayerProfile.requireId(key);
            if (Set.of("tier", "level").contains(key) || vars.put(key, Expression.parse(Objects.toString(entry.get("value"), ""))) != null)
                throw new IllegalArgumentException(id + ": duplicate/reserved Tier placeholder");
        }
        if (vars.size() > 16) throw new IllegalArgumentException(id + ": too many placeholders");
        placeholders = Collections.unmodifiableMap(vars);

        var list = new ArrayList<PetEffect>();
        for (var entry : s.getMapList("effects")) {
            var c = section(entry);
            var type = EffectType.byKey(c.getString("id"));
            if (type == null || !type.supported())
                throw new IllegalArgumentException(id + ": unsupported passive effect " + c.getString("id") + "; migrate this custom definition explicitly");
            String value = c.getString("value", c.getString("multiplier", c.getString("args.value", c.getString("args.multiplier", "0"))));
            list.add(new PetEffect(type, Expression.parse(value)));
        }
        if (list.size() > 16) throw new IllegalArgumentException(id + ": too many effects");
        effects = List.copyOf(list);

        for (int tier = 1; tier <= maxTier(); tier++) {
            var v = effectVariables(tier);
            for (var e : effects) {
                double amount = e.value().eval(v);
                double maximum = PetTierStats.maxAllowed(e.type(), null);
                if (amount < e.type().defaultValue() - 1e-9 || amount > maximum + 1e-9)
                    throw new IllegalArgumentException(id + ": " + e.type().key() + " outside balance bounds at Tier " + tier);
            }
        }

        var actions = new ArrayList<PetSkill>();
        var block = s.getConfigurationSection("skills");
        if (block != null) {
            if (s.contains("skill")) log.warning(id + ": skills wins over deprecated skill");
            for (String key : block.getKeys(false)) {
                var skill = PetSkill.load(block.getConfigurationSection(key), key, minChance, maxChance, cooldown, maxTier(), log, id);
                if (skill.enabled()) actions.add(skill);
            }
        } else if (s.contains("skill")) {
            log.warning(id + ": deprecated single skill block");
            var skill = PetSkill.load(s.getConfigurationSection("skill"), minChance, maxChance, cooldown, maxTier(), log, id);
            if (skill.enabled()) actions.add(skill);
        }
        if (actions.size() > 8) throw new IllegalArgumentException(id + ": at most 8 skills");
        skills = List.copyOf(actions);

        conditions = ConditionSet.parse(s.getStringList("activate-conditions"), log, id + " activation");
        grantPermission = s.getString("grant-permission", "");
        if (!grantPermission.isBlank() && !grantPermission.matches("[a-zA-Z0-9_.-]{1,128}"))
            throw new IllegalArgumentException(id + ": invalid grant permission");

        entityTexture = s.getString("entity-texture", "item:player_head");
        iconSpec = s.getString("icon", "player_head");
        validateItem(iconSpec);
        if (entityTexture.startsWith("item:")) validateItem(entityTexture.substring(5));
        else if (entityTexture.startsWith("oraxen:")) validateItem(entityTexture);
        else if (entityTexture.startsWith("modelengine:") || entityTexture.startsWith("bettermodel:"))
            throw new IllegalArgumentException(id + ": model adapters not installed/supported");

        String particle = s.getString("trail.particle", "cloud");
        Particle type = Particle.valueOf(particle.toUpperCase(Locale.ROOT));
        if (type.getDataType() != Void.class) throw new IllegalArgumentException(id + ": trail particle requires data");
        int gap = s.getInt("trail.gap", 10), amount = s.getInt("trail.amount", 1);
        double y = s.getDouble("trail.y-offset", 0);
        if (gap < 5 || gap > 1200 || amount < 1 || amount > 3 || !Double.isFinite(y) || Math.abs(y) > 3)
            throw new IllegalArgumentException(id + ": invalid/costly trail");
        trail = new Trail(s.getBoolean("trail.enabled", false), particle, gap, amount, y);

        var es = s.getConfigurationSection("spawn-egg");
        if (es == null) es = new YamlConfiguration();
        String item = es.getString("item", iconSpec);
        validateItem(item);
        String costKey = LevelCurve.key(es, "withdraw-cost-tiers", "withdraw-cost-levels", log);
        int cost = es.getInt(costKey, 0);
        if (cost < 0 || cost >= maxTier()) throw new IllegalArgumentException(id + ": invalid Tier withdrawal fee");
        egg = new SpawnEgg(es.getBoolean("enabled", true), item, es.getString("name", name + " Pet Egg"), es.getStringList("lore"), es.getBoolean("withdrawable", true), cost);

        var r = new ArrayList<LevelUpReward>();
        String rk = LevelCurve.key(s, "tier-up-effects", "level-up-effects", log);
        for (var entry : s.getMapList(rk)) {
            var c = section(entry);
            String action = c.getString("id", "");
            if (!Set.of("message", "console_command", "player_command", "run_command").contains(action))
                throw new IllegalArgumentException(id + ": unsupported Tier reward action " + action);
            String value = c.getString("value", c.getString("args.command", c.getString("args.message", c.getString("command", c.getString("message", "")))));
            r.add(new LevelUpReward(action, value, c.getInt("every", 0), c.getString("require", "")));
        }
        if (r.size() > 16) throw new IllegalArgumentException(id + ": too many Tier rewards");
        rewards = List.copyOf(r);

        descriptions = readText(s, "effects-description");
        rewardText = readText(s, "rewards-description");
        tierMessages = readText(s, LevelCurve.key(s, "tier-up-messages", "level-up-messages", log));
    }

    public static Pet load(String id, ConfigurationSection section, Logger log, double min, double max, int cooldown) {
        return new Pet(id, section, log, min, max, cooldown);
    }

    private static YamlConfiguration section(Map<?, ?> values) {
        var c = new YamlConfiguration();
        values.forEach((k, v) -> c.set(Objects.toString(k), v));
        return c;
    }

    static void validateItem(String spec) {
        if (spec == null || spec.isBlank()) throw new IllegalArgumentException("Blank material/item spec");
        String[] tokens = spec.trim().split("\\s+");
        String first = tokens[0];
        if (first.startsWith("item:")) first = first.substring(5);
        if (first.startsWith("oraxen:")) {
            String oraxenId = first.substring("oraxen:".length());
            if (!oraxenId.matches("[a-zA-Z0-9_.:-]{1,128}"))
                throw new IllegalArgumentException("Invalid oraxen item spec " + first);
        } else {
            try {
                Material material = Material.valueOf(first.toUpperCase(Locale.ROOT));
                if (Set.of(Material.AIR, Material.CAVE_AIR, Material.VOID_AIR).contains(material)
                        || material.name().startsWith("LEGACY_")) {
                    throw new IllegalArgumentException("Air/legacy icon");
                }
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Invalid material/item spec " + first, e);
            }
        }
        for (int i = 1; i < tokens.length; i++) {
            String token = tokens[i];
            int colon = token.indexOf(':');
            if (colon < 1 || colon == token.length() - 1)
                throw new IllegalArgumentException("Invalid item option token " + token);
            String key = token.substring(0, colon).toLowerCase(Locale.ROOT);
            String val = token.substring(colon + 1);
            switch (key) {
                case "custom-model-data" -> {
                    try { Integer.parseInt(val); }
                    catch (NumberFormatException e) { throw new IllegalArgumentException("Invalid custom-model-data " + val, e); }
                }
                case "item-model" -> {
                    if (!val.matches("[a-z0-9_.-]+:[a-z0-9_./-]+"))
                        throw new IllegalArgumentException("Invalid item-model " + val);
                }
                case "texture" -> {
                    if (val.isBlank() || val.length() > 2048 || !val.matches("[A-Za-z0-9+/=_-]+"))
                        throw new IllegalArgumentException("Invalid texture token");
                }
                case "fallback" -> {
                    Material material = Material.valueOf(val.toUpperCase(Locale.ROOT));
                    if (Set.of(Material.AIR, Material.CAVE_AIR, Material.VOID_AIR).contains(material)
                            || material.name().startsWith("LEGACY_")) {
                        throw new IllegalArgumentException("Air/legacy fallback material " + val);
                    }
                }
                default -> throw new IllegalArgumentException("Unsupported item option " + key);
            }
        }
    }

    private NavigableMap<Integer, List<String>> readText(ConfigurationSection s, String key) {
        var map = new TreeMap<Integer, List<String>>();
        var block = s.getConfigurationSection(key);
        if (block != null) {
            for (String tier : block.getKeys(false)) {
                int n = Integer.parseInt(tier);
                if (n < 1 || n > maxTier()) throw new IllegalArgumentException(id + ": invalid Tier text key");
                map.put(n, List.copyOf(block.getStringList(tier)));
            }
        }
        return Collections.unmodifiableNavigableMap(map);
    }

    private static List<String> text(NavigableMap<Integer, List<String>> map, int tier) {
        var e = map.floorEntry(tier);
        return e == null ? List.of() : e.getValue();
    }

    public String id() { return id; }
    public String name() { return name; }
    public String description() { return description; }
    public List<String> lore() { return lore; }
    public List<String> gradient() { return gradient; }
    public boolean bold() { return bold; }
    public Component nameComponent() { return Text.petName(this); }
    public LevelCurve levelCurve() { return curve; }
    public int maxTier() { return curve.maxTier(); }
    @Deprecated public int maxLevel() { return maxTier(); }
    public List<XpMethod> xpMethods() { return xp; }
    public Map<String, Expression> levelPlaceholders() { return placeholders; }
    public List<PetEffect> effects() { return effects; }
    public List<PetSkill> skills() { return skills; }
    public PetSkill skill() { return skills.isEmpty() ? PetSkill.disabled() : skills.getFirst(); }
    public ConditionSet activateConditions() { return conditions; }
    public String grantPermission() { return grantPermission; }
    public String entityTexture() { return entityTexture; }
    public String iconSpec() { return iconSpec; }
    public Trail trail() { return trail; }
    public SpawnEgg spawnEgg() { return egg; }
    public List<LevelUpReward> levelUpRewards() { return rewards; }
    public List<LevelUpReward> tierUpRewards() { return rewards; }

    public Map<String, Double> effectVariables(int tier) {
        var vars = Expression.levelVariables(tier);
        for (var e : placeholders.entrySet()) vars.put(e.getKey(), e.getValue().eval(vars));
        return vars;
    }

    public Map<String, String> formattedPlaceholders(int tier) {
        var result = new LinkedHashMap<String, String>();
        effectVariables(tier).forEach((k, v) -> result.put(k, EffectType.formatNumber(v)));
        return result;
    }

    public PetTierStats resolveAt(int tier, Settings settings) {
        return PetTierStats.resolve(this, tier, settings);
    }

    public PetTierStats resolveAt(int tier) {
        return resolveAt(tier, null);
    }

    public List<String> rawDescriptionsFor(int tier) {
        return text(descriptions, tier);
    }

    public List<String> effectsDescriptionFor(int tier) {
        return PetLoreFormatter.effectLines(this, tier, null);
    }

    public List<String> effectsDescriptionFor(int tier, Settings settings) {
        return PetLoreFormatter.effectLines(this, tier, settings);
    }

    public List<String> rewardsFor(int tier) { return text(rewardText, tier); }
    public List<String> tierUpMessagesFor(int tier) { return text(tierMessages, tier); }
    public List<String> levelUpMessagesFor(int tier) { return tierUpMessagesFor(tier); }

    public record Trail(boolean enabled, String particle, int gapTicks, int amount, double yOffset) {}
    public record SpawnEgg(boolean enabled, String itemSpec, String name, List<String> lore, boolean withdrawable, int withdrawCostTiers) {
        @Deprecated public int withdrawCostLevels() { return withdrawCostTiers; }
    }
    public record LevelUpReward(String action, String value, int every, String require) {
        private static final Pattern RULE = Pattern.compile("%(?:tier|level)%\\s*(>=|<=|==|=|>|<)\\s*([0-9]{1,4})");
        public LevelUpReward {
            if (value == null || value.length() > 512 || value.contains("\n") || value.contains("\r")
                    || every < 0 || every > 1000 || require == null
                    || (!require.isBlank() && !RULE.matcher(require).matches()))
                throw new IllegalArgumentException("Invalid Tier reward command/condition");
        }
        public boolean matches(int tier) {
            if (every > 0 && tier % every != 0) return false;
            if (require.isBlank()) return true;
            var m = RULE.matcher(require);
            if (!m.matches()) return false;
            int n = Integer.parseInt(m.group(2));
            return switch (m.group(1)) {
                case ">=" -> tier >= n;
                case "<=" -> tier <= n;
                case "=", "==" -> tier == n;
                case ">" -> tier > n;
                default -> tier < n;
            };
        }
    }
}
