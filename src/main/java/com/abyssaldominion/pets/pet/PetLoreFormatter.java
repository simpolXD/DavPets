package com.abyssaldominion.pets.pet;

import com.abyssaldominion.pets.config.Messages;
import com.abyssaldominion.pets.config.Settings;
import com.abyssaldominion.pets.effect.EffectType;
import com.abyssaldominion.pets.skill.PetSkill;
import com.abyssaldominion.pets.skill.SkillAction;
import com.abyssaldominion.pets.skill.SkillTarget;
import com.abyssaldominion.pets.text.Text;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;

/**
 * Single authoritative lore formatter shared by /davpets GUI, /davpets <player> preview,
 * Tier Progression GUI, and physical Pet Eggs. Driven exclusively by PetTierStats and runtime XP triggers.
 */
public final class PetLoreFormatter {
    private PetLoreFormatter() {}

    public static List<String> effectLines(Pet pet, int tier, Settings settings) {
        return effectLines(pet, tier, settings, null);
    }

    public static List<String> effectLines(Pet pet, int tier, Settings settings, Messages messages) {
        PetTierStats stats = pet.resolveAt(tier, settings);
        var lines = new ArrayList<String>();
        List<String> custom = pet.rawDescriptionsFor(stats.tier());
        if (!custom.isEmpty()) {
            lines.addAll(custom);
        } else {
            for (var entry : stats.passives().entrySet()) {
                EffectType type = entry.getKey();
                lines.add(msg(messages, "lore.passive-line", "Passive: %effect% %value%",
                        Map.of("effect", formatEffectName(type), "value", type.format(entry.getValue()))));
            }
        }
        for (PetSkill skill : pet.skills()) {
            PetSkill.Resolved resolved = stats.skill(skill);
            if (resolved == null) continue;
            lines.add(msg(messages, "lore.skill-header", "Skill: %skill% (%trigger%)",
                    Map.of("skill", skill.name(), "trigger", triggerLabel(skill, messages))));
            lines.add(skillDetailLine(skill, resolved, messages));
        }
        return List.copyOf(lines);
    }

    public static List<String> howToLevelTriggerLines(Pet pet, Settings settings, Messages messages) {
        var lines = new ArrayList<String>();
        lines.add(msg(messages, "lore.how-to-level-header", "How to level up:", Map.of()));
        if (pet.xpMethods().isEmpty()) {
            lines.add(msg(messages, "lore.how-to-level-none", "• Admin XP grants only", Map.of()));
            return List.copyOf(lines);
        }
        String spawnerNote = (settings == null || settings.ignoreSpawnerMobs())
                ? msg(messages, "lore.how-to-level-spawner-note", ", non-spawner mobs", Map.of())
                : "";
        lines.add(msg(messages, "lore.how-to-level-active",
                "• Keep active in /davpets (Survival/Adventure, enabled worlds%spawner%)",
                Map.of("spawner", spawnerNote)));
        for (XpMethod method : pet.xpMethods()) {
            lines.add(msg(messages, "lore.how-to-level-method", "• +%xp% XP per %unit%",
                    Map.of("xp", EffectType.formatNumber(method.multiplier()),
                           "unit", xpUnitLabel(method.trigger(), messages))));
        }
        return List.copyOf(lines);
    }

    public static List<String> howToLevelLines(Pet pet, PetData data, Settings settings, Messages messages) {
        var lines = new ArrayList<String>(howToLevelTriggerLines(pet, settings, messages));
        if (data == null) {
            lines.add(msg(messages, "lore.tier-preview", "Tier 1 / %max% (Preview)",
                    Map.of("max", Integer.toString(pet.maxTier()))));
        } else if (data.tier() >= pet.maxTier()) {
            lines.add(msg(messages, "lore.tier-max", "Tier %tier% / %max% · Max Tier",
                    Map.of("tier", Integer.toString(data.tier()), "max", Integer.toString(pet.maxTier()))));
        } else {
            long req = pet.levelCurve().requiredXp(data.tier());
            lines.add(msg(messages, "lore.tier-progress", "Tier %tier% / %max% · XP: %xp% / %required%",
                    Map.of("tier", Integer.toString(data.tier()),
                           "max", Integer.toString(pet.maxTier()),
                           "xp", EffectType.formatNumber(data.xp()),
                           "required", Long.toString(req))));
        }
        return List.copyOf(lines);
    }

    public static List<String> menuLore(Pet pet, PetData data, boolean active, boolean editable,
            Settings settings, Messages messages) {
        var lines = new ArrayList<String>();
        if (!pet.description().isBlank()) lines.add(pet.description());
        lines.addAll(pet.lore());
        int displayTier = data == null ? 1 : data.tier();
        lines.addAll(effectLines(pet, displayTier, settings, messages));
        lines.addAll(howToLevelLines(pet, data, settings, messages));
        if (data == null) {
            lines.add(msg(messages, "lore.not-owned", "Not owned — unlock using a server-issued pet egg.", Map.of()));
        } else {
            lines.add(active
                    ? msg(messages, "lore.status-active", "Active · Left-click to deactivate", Map.of())
                    : msg(messages, "lore.status-inactive", "Inactive · Left-click to activate", Map.of()));
            lines.add(msg(messages, "lore.hint-tiers", "Right-click: Tier Progression", Map.of()));
            if (pet.spawnEgg().enabled() && pet.spawnEgg().withdrawable()) {
                lines.add(msg(messages, "lore.hint-withdraw", "Shift-click: Convert to pet egg", Map.of()));
            }
        }
        if (!editable) {
            lines.add(msg(messages, "lore.read-only", "Read-only view", Map.of()));
        }
        return List.copyOf(lines);
    }

    public static List<String> tierComparisonLines(Pet pet, int tier, Settings settings) {
        return tierComparisonLines(pet, tier, settings, null);
    }

    public static List<String> tierComparisonLines(Pet pet, int tier, Settings settings, Messages messages) {
        int clamped = Math.clamp(tier, 1, pet.maxTier());
        var lines = new ArrayList<String>(effectLines(pet, clamped, settings, messages));
        if (clamped > 1) {
            PetTierStats now = pet.resolveAt(clamped, settings);
            PetTierStats prev = pet.resolveAt(clamped - 1, settings);
            for (PetSkill skill : pet.skills()) {
                PetSkill.Resolved rNow = now.skill(skill);
                PetSkill.Resolved rPrev = prev.skill(skill);
                if (rNow == null || rPrev == null) continue;
                if ((skill.action() == SkillAction.GOLEMS || skill.action() == SkillAction.SUMMON)
                        && rNow.summonCount() > rPrev.summonCount()) {
                    lines.add(msg(messages, "lore.milestone-summon", "Milestone: Summon count %prev% -> %now%",
                            Map.of("prev", Integer.toString(rPrev.summonCount()),
                                   "now", Integer.toString(rNow.summonCount()))));
                }
                if (skill.action() == SkillAction.DISINTEGRATE
                        && Math.round(rNow.amount()) > Math.round(rPrev.amount())) {
                    lines.add(msg(messages, "lore.milestone-durability", "Milestone: Armor wear %prev% -> %now% durability",
                            Map.of("prev", Long.toString(Math.round(rPrev.amount())),
                                   "now", Long.toString(Math.round(rNow.amount())))));
                }
                if (rNow.amplifier() > rPrev.amplifier()) {
                    lines.add(msg(messages, "lore.milestone-amplifier", "Milestone: Effect potency %prev% -> %now%",
                            Map.of("prev", roman(rPrev.amplifier() + 1),
                                   "now", roman(rNow.amplifier() + 1))));
                }
                if (rNow.cooldownSeconds() < rPrev.cooldownSeconds()) {
                    lines.add(msg(messages, "lore.milestone-cooldown", "Milestone: Cooldown %prev%s -> %now%s",
                            Map.of("prev", Integer.toString(rPrev.cooldownSeconds()),
                                   "now", Integer.toString(rNow.cooldownSeconds()))));
                }
            }
        }
        if (clamped >= pet.maxTier()) {
            lines.add(msg(messages, "lore.max-tier", "Max Tier", Map.of()));
        } else {
            lines.add(msg(messages, "lore.xp-to-next", "XP to next Tier: %required%",
                    Map.of("required", Long.toString(pet.levelCurve().requiredXp(clamped)))));
        }
        return List.copyOf(lines);
    }

    public static List<String> eggLore(Pet pet, int tier, double xp, Settings settings, Messages messages) {
        int clamped = Math.clamp(tier, 1, pet.maxTier());
        var lines = new ArrayList<String>();
        lines.add(msg(messages, "lore.egg-tier", "Tier %tier% / %max%",
                Map.of("tier", Integer.toString(clamped), "max", Integer.toString(pet.maxTier()))));
        long req = pet.levelCurve().requiredXp(clamped);
        if (req <= 0) {
            lines.add(msg(messages, "lore.max-tier", "Max Tier", Map.of()));
        } else {
            lines.add(msg(messages, "lore.egg-xp", "XP: %xp% / %required%",
                    Map.of("xp", EffectType.formatNumber(xp), "required", Long.toString(req))));
        }
        if (!pet.description().isBlank()) lines.add(pet.description());
        lines.addAll(pet.lore());
        lines.addAll(effectLines(pet, clamped, settings, messages));
        lines.addAll(howToLevelTriggerLines(pet, settings, messages));
        lines.add(msg(messages, "lore.egg-redeem-hint", "Right-click to redeem; one-time server serial.", Map.of()));
        return List.copyOf(lines);
    }

    public static List<Component> toComponents(List<String> lines) {
        var out = new ArrayList<Component>(lines.size());
        for (String line : lines) {
            out.add(Component.text(line, NamedTextColor.GRAY)
                    .decoration(TextDecoration.ITALIC, false)
                    .decoration(TextDecoration.BOLD, false));
        }
        return List.copyOf(out);
    }

    private static String skillDetailLine(PetSkill skill, PetSkill.Resolved r, Messages messages) {
        String chance = EffectType.formatNumber(r.chance());
        String amount = EffectType.formatNumber(r.amount());
        String duration = EffectType.formatNumber(r.durationSeconds());
        String cooldown = Integer.toString(r.cooldownSeconds());
        String roman = roman(r.amplifier() + 1);
        return switch (skill.action()) {
            case RESURRECT -> r.chance() == 100
                    ? msg(messages, "lore.skill-resurrect",
                          "Survive fatal hit (+%amount% HP, %duration%s buffs) · %cooldown%s CD",
                          Map.of("amount", amount, "duration", duration, "cooldown", cooldown))
                    : msg(messages, "lore.skill-resurrect-chance",
                          "%chance%% · Survive fatal hit (+%amount% HP, %duration%s buffs) · %cooldown%s CD",
                          Map.of("chance", chance, "amount", amount, "duration", duration, "cooldown", cooldown));
            case DISINTEGRATE -> msg(messages, "lore.skill-disintegrate",
                    "%chance%% · -%wear% armor durability/piece · %cooldown%s CD",
                    Map.of("chance", chance, "wear", Long.toString(Math.round(r.amount())), "cooldown", cooldown));
            case GOLEMS -> msg(messages, "lore.skill-golems",
                    "%chance%% · Summon %count% iron golems (%amount% HP/hit, %duration%s) · %cooldown%s CD",
                    Map.of("chance", chance, "count", Integer.toString(r.summonCount()),
                           "amount", amount, "duration", duration, "cooldown", cooldown));
            case SUMMON -> msg(messages, "lore.skill-summon",
                    "%chance%% · Summon %count% spirits (%amount% HP/hit, %duration%s) · %cooldown%s CD",
                    Map.of("chance", chance, "count", Integer.toString(r.summonCount()),
                           "amount", amount, "duration", duration, "cooldown", cooldown));
            case SUPPRESS_FIRE -> msg(messages, "lore.skill-suppress-fire",
                    "%chance%% · Suppress Fire Resistance for %duration%s · %cooldown%s CD",
                    Map.of("chance", chance, "duration", duration, "cooldown", cooldown));
            case CRIPPLE -> {
                if (skill.crippleEffects().size() == PetSkill.CrippleEffect.values().length) {
                    yield msg(messages, "lore.skill-cripple",
                            "%chance%% · Blind, Weaken & Slow %roman% for %duration%s · %cooldown%s CD",
                            Map.of("chance", chance, "roman", roman, "duration", duration, "cooldown", cooldown));
                }
                var effects = skill.crippleEffects().stream().map(effect -> switch (effect) {
                    case SLOWNESS -> msg(messages, "lore.cripple-slow", "Slowness", Map.of());
                    case WEAKNESS -> msg(messages, "lore.cripple-weaken", "Weakness", Map.of());
                    case BLINDNESS -> msg(messages, "lore.cripple-blind", "Blindness", Map.of());
                }).toList();
                yield msg(messages, "lore.skill-cripple-custom",
                        "%chance%% · %effects% %roman% for %duration%s · %cooldown%s CD",
                        Map.of("chance", chance, "effects", String.join(", ", effects), "roman", roman,
                               "duration", duration, "cooldown", cooldown));
            }
            case THUNDER -> msg(messages, "lore.skill-thunder",
                    "%chance%% · Lightning strike (%amount% HP) · %cooldown%s CD",
                    Map.of("chance", chance, "amount", amount, "cooldown", cooldown));
            case SIPHON -> msg(messages, "lore.skill-siphon",
                    "%chance%% · Drain up to %amount% HP · %cooldown%s CD",
                    Map.of("chance", chance, "amount", amount, "cooldown", cooldown));
            case POTION -> {
                String target = skill.target() == SkillTarget.SELF ? "Self" : "Target";
                String potion = titleCase(skill.potionName());
                String effectLabel = "glowing".equals(skill.potionName()) ? potion : potion + " " + roman;
                yield msg(messages, "lore.skill-potion",
                        "%chance%% · %target% %effect% for %duration%s · %cooldown%s CD",
                        Map.of("chance", chance, "target", target, "effect", effectLabel,
                               "duration", duration, "cooldown", cooldown));
            }
            case HEAL -> msg(messages, "lore.skill-heal",
                    "%chance%% · Heal %amount% HP · %cooldown%s CD",
                    Map.of("chance", chance, "amount", amount, "cooldown", cooldown));
            case WARD -> msg(messages, "lore.skill-ward",
                    "%chance%% · Heal %amount% HP & +%ward%% ward (%duration%s) · %cooldown%s CD",
                    Map.of("chance", chance, "amount", amount,
                           "ward", EffectType.formatNumber(r.ward() * 100.0),
                           "duration", duration, "cooldown", cooldown));
            case DAMAGE -> msg(messages, "lore.skill-damage",
                    "%chance%% · +%amount% bonus HP · %cooldown%s CD",
                    Map.of("chance", chance, "amount", amount, "cooldown", cooldown));
            case LIGHTNING -> msg(messages, "lore.skill-lightning",
                    "%chance%% · Lightning +%amount% HP · %cooldown%s CD",
                    Map.of("chance", chance, "amount", amount, "cooldown", cooldown));
            case DRAIN -> msg(messages, "lore.skill-drain",
                    "%chance%% · Deal %amount% HP & heal · %cooldown%s CD",
                    Map.of("chance", chance, "amount", amount, "cooldown", cooldown));
            case AOE -> msg(messages, "lore.skill-aoe",
                    "%chance%% · %amount% HP AoE (%radius%m, up to %targets%) · %cooldown%s CD",
                    Map.of("chance", chance, "amount", amount,
                           "radius", EffectType.formatNumber(r.radius()),
                           "targets", Integer.toString(r.maxTargets()), "cooldown", cooldown));
            case IGNITE -> msg(messages, "lore.skill-ignite",
                    "%chance%% · Burn %amount% HP/s (%duration%s) · %cooldown%s CD",
                    Map.of("chance", chance, "amount", amount, "duration", duration, "cooldown", cooldown));
            case KNOCKBACK -> msg(messages, "lore.skill-knockback",
                    "%chance%% · Knockback enemy · %cooldown%s CD",
                    Map.of("chance", chance, "cooldown", cooldown));
            case FLIGHT -> msg(messages, "lore.skill-flight",
                    "Temporary flight (%duration%s) · %cooldown%s CD",
                    Map.of("duration", duration, "cooldown", cooldown));
        };
    }

    private static String triggerLabel(PetSkill skill, Messages messages) {
        if (skill.action() == SkillAction.RESURRECT) return msg(messages, "lore.trigger-fatal", "Fatal hit", Map.of());
        if (skill.manual()) return msg(messages, "lore.trigger-manual", "Manual", Map.of());
        return switch (skill.trigger()) {
            case "ATTACK_HIT" -> msg(messages, "lore.trigger-attack-hit", "Melee / ranged hit", Map.of());
            case "MELEE_ATTACK" -> msg(messages, "lore.trigger-melee", "Melee hit", Map.of());
            case "ARROW_ATTACK" -> msg(messages, "lore.trigger-ranged", "Ranged hit", Map.of());
            case "TAKE_DAMAGE" -> msg(messages, "lore.trigger-take-damage", "On hit taken", Map.of());
            case "MOB_KILL" -> msg(messages, "lore.trigger-mob-kill", "Mob kill", Map.of());
            case "PLAYER_KILL" -> msg(messages, "lore.trigger-player-kill", "Player kill", Map.of());
            default -> titleCase(skill.trigger());
        };
    }

    private static String xpUnitLabel(Trigger trigger, Messages messages) {
        return switch (trigger) {
            case MELEE_ATTACK -> msg(messages, "lore.xp-melee", "melee damage (HP)", Map.of());
            case ARROW_ATTACK -> msg(messages, "lore.xp-ranged", "ranged damage (HP)", Map.of());
            case TAKE_DAMAGE -> msg(messages, "lore.xp-take-damage", "damage taken (HP)", Map.of());
            case MOB_KILL -> msg(messages, "lore.xp-mob-kill", "mob kill", Map.of());
            case PLAYER_KILL -> msg(messages, "lore.xp-player-kill", "player kill", Map.of());
            case BLOCK_BREAK -> msg(messages, "lore.xp-block-break", "block mined", Map.of());
            case FISHING -> msg(messages, "lore.xp-fishing", "fish caught", Map.of());
            case CRAFTING -> msg(messages, "lore.xp-crafting", "item crafted", Map.of());
            case ENCHANTING -> msg(messages, "lore.xp-enchanting", "enchant level spent", Map.of());
            case BREEDING -> msg(messages, "lore.xp-breeding", "mob bred", Map.of());
            case TAMING -> msg(messages, "lore.xp-taming", "mob tamed", Map.of());
            case TRAVEL -> msg(messages, "lore.xp-travel", "block travelled", Map.of());
            case CONSUME -> msg(messages, "lore.xp-consume", "item consumed", Map.of());
            case SHEAR -> msg(messages, "lore.xp-shear", "entity sheared", Map.of());
            case ATTACK_HIT -> msg(messages, "lore.xp-attack-hit", "attack damage (HP)", Map.of());
        };
    }

    private static String formatEffectName(EffectType type) {
        return titleCase(type.key());
    }

    private static String titleCase(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String[] parts = raw.toLowerCase(Locale.ROOT).split("[_\\s]+");
        var out = new StringBuilder();
        for (String part : parts) {
            if (part.isEmpty()) continue;
            if (!out.isEmpty()) out.append(' ');
            out.append(Character.toUpperCase(part.charAt(0))).append(part.substring(1));
        }
        return out.toString();
    }

    private static String roman(int level) {
        return switch (level) {
            case 1 -> "I";
            case 2 -> "II";
            case 3 -> "III";
            case 4 -> "IV";
            case 5 -> "V";
            default -> Integer.toString(level);
        };
    }

    private static String msg(Messages messages, String key, String fallback, Map<String, String> vars) {
        String template = messages == null ? fallback : messages.getString(key, fallback);
        return Text.applyPlaceholders(template, vars);
    }
}
