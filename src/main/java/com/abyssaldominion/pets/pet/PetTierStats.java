package com.abyssaldominion.pets.pet;

import com.abyssaldominion.pets.config.Settings;
import com.abyssaldominion.pets.effect.EffectType;
import com.abyssaldominion.pets.skill.PetSkill;
import java.util.*;

/**
 * Single authoritative tier-scaling resolver shared by runtime execution (EffectEngine, SkillManager)
 * and UI/lore rendering (PetLoreFormatter, GuiManager, PetEggService, PlaceholderAPI).
 */
public final class PetTierStats {
    private final int tier;
    private final int maxTier;
    private final Map<EffectType, Double> passives;
    private final Map<String, PetSkill.Resolved> skills;

    private PetTierStats(int tier, int maxTier, Map<EffectType, Double> passives, Map<String, PetSkill.Resolved> skills) {
        this.tier = tier;
        this.maxTier = maxTier;
        this.passives = passives;
        this.skills = skills;
    }

    public static double maxAllowed(EffectType type, Settings settings) {
        return switch (type) {
            case DAMAGE_MULTIPLIER, ARROW_DAMAGE_MULTIPLIER -> 1.0 + (settings == null ? 0.30 : settings.passiveDamageCap());
            case DAMAGE_REDUCTION, FIRE_RESISTANCE, FALL_DAMAGE_REDUCTION -> settings == null ? 0.35 : settings.reductionCap();
            case DODGE_CHANCE -> settings == null ? 0.15 : settings.dodgeCap();
            case MOVEMENT_SPEED -> settings == null ? 0.25 : settings.movementCap();
            case MAX_HEALTH -> 20.0;
            case ARMOR -> 4.0;
            case KNOCKBACK_RESISTANCE -> 0.20;
            case ATTACK_SPEED, MINING_SPEED -> 0.15;
            case SAFE_FALL -> 3.0;
            case PET_XP_MULTIPLIER -> 2.0;
            case SELF_HEAL -> 1.0;
            default -> 1.0;
        };
    }

    public static double cap(EffectType type, double value, Settings settings) {
        double floor = type.defaultValue();
        double ceiling = Math.max(floor, maxAllowed(type, settings));
        return Math.clamp(value, floor, ceiling);
    }

    public static PetTierStats resolve(Pet pet, int rawTier, Settings settings) {
        int maxTier = Math.max(1, pet.maxTier());
        int tier = Math.clamp(rawTier, 1, maxTier);
        var vars = pet.effectVariables(tier);
        var passives = new LinkedHashMap<EffectType, Double>();
        for (PetEffect effect : pet.effects()) {
            double value = effect.value().eval(vars);
            if (!Double.isFinite(value)) continue;
            passives.merge(effect.type(), value, (a, b) -> switch (effect.type().stacking()) {
                case ADD -> a + b;
                case MAX -> Math.max(a, b);
                case MULTIPLY -> a * b;
            });
        }
        passives.replaceAll((type, value) -> cap(type, value, settings));

        var skills = new LinkedHashMap<String, PetSkill.Resolved>();
        for (PetSkill skill : pet.skills()) {
            skills.put(skill.id(), skill.resolveAt(tier, maxTier, settings));
        }
        return new PetTierStats(tier, maxTier, Collections.unmodifiableMap(passives), Collections.unmodifiableMap(skills));
    }

    public int tier() { return tier; }
    public int maxTier() { return maxTier; }
    public Map<EffectType, Double> passives() { return passives; }
    public double passive(EffectType type) { return passives.getOrDefault(type, type.defaultValue()); }
    public Map<String, PetSkill.Resolved> skills() { return skills; }
    public PetSkill.Resolved skill(String id) { return skills.get(id); }
    public PetSkill.Resolved skill(PetSkill skill) { return skill == null ? null : skills.get(skill.id()); }
}
