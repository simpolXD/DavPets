package com.abyssaldominion.pets.pet;

import com.abyssaldominion.pets.effect.EffectType;
import com.abyssaldominion.pets.skill.PetSkill;
import com.abyssaldominion.pets.skill.SkillAction;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TierScalingAndLoreTest {
    private Pet loadPet(String id) throws Exception {
        var y = new YamlConfiguration();
        try (var in = getClass().getResourceAsStream("/pets/" + id + ".yml")) {
            assertNotNull(in, "Missing resource for " + id);
            y.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        return Pet.load(id, y, Logger.getAnonymousLogger(), 5, 15, 25);
    }

    @Test
    void allTenPetsScaleMeaningfullyFromTier1ToTier30ToTier60WithinCaps() throws Exception {
        for (String id : PetManager.BUNDLED) {
            Pet pet = loadPet(id);
            PetTierStats t1 = pet.resolveAt(1, null);
            PetTierStats t30 = pet.resolveAt(30, null);
            PetTierStats t60 = pet.resolveAt(60, null);

            boolean scaledSomething = false;

            // Every passive stays within PetTierStats.maxAllowed at every tier 1..60
            for (int tier = 1; tier <= pet.maxTier(); tier++) {
                PetTierStats stats = pet.resolveAt(tier, null);
                for (var entry : stats.passives().entrySet()) {
                    EffectType type = entry.getKey();
                    double v = entry.getValue();
                    assertTrue(v >= type.defaultValue() - 1e-9, id + " passive below default at T" + tier);
                    assertTrue(v <= PetTierStats.maxAllowed(type, null) + 1e-9, id + " passive above cap at T" + tier);
                }
            }
            for (EffectType type : t1.passives().keySet()) {
                double v1 = t1.passive(type);
                double v30 = t30.passive(type);
                double v60 = t60.passive(type);
                assertTrue(v1 < v30 && v30 < v60, id + " passive " + type + " should strictly increase: " + v1 + " -> " + v30 + " -> " + v60);
                scaledSomething = true;
            }

            // Every skill obeys hard bounds and scales meaningfully across T1 -> T30 -> T60
            for (PetSkill skill : pet.skills()) {
                PetSkill.Resolved r1 = t1.skill(skill);
                PetSkill.Resolved r30 = t30.skill(skill);
                PetSkill.Resolved r60 = t60.skill(skill);
                assertNotNull(r1);
                assertNotNull(r30);
                assertNotNull(r60);

                if (skill.action() == SkillAction.RESURRECT) {
                    assertTrue(r1.cooldownSeconds() >= 300, id + " resurrect CD floor violated at T1");
                    assertTrue(r30.cooldownSeconds() >= 300, id + " resurrect CD floor violated at T30");
                    assertTrue(r60.cooldownSeconds() >= 300, id + " resurrect CD floor violated at T60");
                }
                if (Set.of(SkillAction.POTION, SkillAction.CRIPPLE, SkillAction.SUPPRESS_FIRE).contains(skill.action())) {
                    assertTrue(r60.durationSeconds() <= 0.65 * r60.cooldownSeconds() + 1e-9,
                            id + " uptime cap violated: " + r60.durationSeconds() + "s / " + r60.cooldownSeconds() + "s");
                }
                if (skill.action() == SkillAction.GOLEMS || skill.action() == SkillAction.SUMMON) {
                    assertTrue(r60.summonCount() <= 5, id + " summon count exceeds default owner limit");
                    assertEquals(2, skill.summonCountAt(60, 60, 2), id + " summon count must clamp to owner-limit");
                }

                boolean chanceScaled = r1.chance() < r30.chance() && r30.chance() < r60.chance();
                boolean amountScaled = r1.amount() < r30.amount() && r30.amount() < r60.amount();
                boolean durScaled = r1.durationTicks() < r30.durationTicks() && r30.durationTicks() < r60.durationTicks();
                boolean cdScaled = r1.cooldownSeconds() > r30.cooldownSeconds() && r30.cooldownSeconds() > r60.cooldownSeconds();
                boolean countScaled = r1.summonCount() < r30.summonCount() && r30.summonCount() < r60.summonCount();
                assertTrue(chanceScaled || amountScaled || durScaled || cdScaled || countScaled,
                        id + "/" + skill.id() + " did not scale from T1 -> T30 -> T60");
                scaledSomething = true;
            }
            assertTrue(scaledSomething, id + " has no tier scaling");
        }
    }

    @Test
    void fenrirAndDrakonExactDiscreteBreakpointsMatchDesign() throws Exception {
        Pet fenrir = loadPet("fenrir");
        PetSkill ironGuard = fenrir.skill();
        assertEquals(2, ironGuard.summonCountAt(1, 60, 5));
        assertEquals(2, ironGuard.summonCountAt(20, 60, 5));
        assertEquals(3, ironGuard.summonCountAt(21, 60, 5));
        assertEquals(3, ironGuard.summonCountAt(40, 60, 5));
        assertEquals(4, ironGuard.summonCountAt(41, 60, 5));
        assertEquals(4, ironGuard.summonCountAt(59, 60, 5));
        assertEquals(5, ironGuard.summonCountAt(60, 60, 5));
        assertEquals(150, ironGuard.cooldownSecondsAt(1, 60));
        assertEquals(121, ironGuard.cooldownSecondsAt(30, 60));
        assertEquals(90, ironGuard.cooldownSecondsAt(60, 60));

        List<String> t21 = PetLoreFormatter.tierComparisonLines(fenrir, 21, null);
        assertTrue(t21.stream().anyMatch(l -> l.contains("2 -> 3")), "Expected summon milestone at T21: " + t21);

        Pet drakon = loadPet("drakon");
        PetSkill disintegrate = drakon.skill();
        assertEquals(1L, Math.round(disintegrate.amountAt(30, 60)));
        assertEquals(2L, Math.round(disintegrate.amountAt(31, 60)));
        List<String> t31 = PetLoreFormatter.tierComparisonLines(drakon, 31, null);
        assertTrue(t31.stream().anyMatch(l -> l.contains("1 -> 2")), "Expected durability milestone at T31: " + t31);
    }

    @Test
    void loreFormatterMatchesRuntimeStatsAndXpMethodsWithoutDuplication() throws Exception {
        for (String id : PetManager.BUNDLED) {
            Pet pet = loadPet(id);
            PetData mid = new PetData(30, 123.45);
            PetData max = new PetData(60, 0);

            // Pure Pet.lore() must remain clean flavor lines without injected XP/UI prose
            assertFalse(pet.lore().isEmpty(), id + " should have flavor lore");
            assertTrue(pet.lore().stream().noneMatch(l -> l.contains("base XP per") || l.contains("Activate in /pets")),
                    id + " Pet.lore() must stay pure YAML flavor");

            List<String> ownerLore = PetLoreFormatter.menuLore(pet, mid, true, true, null, null);
            List<String> adminPreviewLore = PetLoreFormatter.menuLore(pet, mid, true, false, null, null);
            assertEquals(ownerLore.size() + 1, adminPreviewLore.size());
            assertEquals(ownerLore, adminPreviewLore.subList(0, ownerLore.size()),
                    id + " owner and admin preview lore must show identical stats/XP lines");
            assertTrue(adminPreviewLore.getLast().contains("Read-only"));

            // No duplicate lines
            assertEquals(new LinkedHashSet<>(ownerLore).size(), ownerLore.size(),
                    id + " lore contains duplicate lines: " + ownerLore);

            // Every configured XP trigger appears in "How to level up"
            assertTrue(ownerLore.stream().anyMatch(l -> l.contains("How to level up")));
            assertTrue(ownerLore.stream().anyMatch(l -> l.contains("Keep active in /davpets")));
            for (XpMethod method : pet.xpMethods()) {
                String expectedMultiplier = "+" + EffectType.formatNumber(method.multiplier()) + " XP per ";
                assertTrue(ownerLore.stream().anyMatch(l -> l.contains(expectedMultiplier)),
                        id + " missing XP trigger " + method.trigger() + " in lore: " + ownerLore);
            }

            // Tier & XP progress line (mid vs max)
            assertTrue(ownerLore.stream().anyMatch(l -> l.contains("Tier 30 / 60") && l.contains("123.45")),
                    id + " missing mid-tier XP line: " + ownerLore);
            List<String> maxLore = PetLoreFormatter.menuLore(pet, max, false, true, null, null);
            assertTrue(maxLore.stream().anyMatch(l -> l.contains("Max Tier")),
                    id + " missing Max Tier line: " + maxLore);

            // Egg lore uses formatted XP and resolved tier stats
            List<String> eggLore = PetLoreFormatter.eggLore(pet, 30, 123.45000000000001, null, null);
            assertTrue(eggLore.stream().anyMatch(l -> l.contains("Tier 30 / 60")));
            assertTrue(eggLore.stream().anyMatch(l -> l.contains("123.45") && !l.contains("123.45000")));

            // Resolved stats appear verbatim in rendered lore
            PetTierStats resolved = pet.resolveAt(30, null);
            for (var entry : resolved.passives().entrySet()) {
                String formatted = entry.getKey().format(entry.getValue());
                assertTrue(ownerLore.stream().anyMatch(l -> l.contains(formatted)),
                        id + " missing formatted passive " + formatted + " in " + ownerLore);
            }
            for (PetSkill skill : pet.skills()) {
                PetSkill.Resolved r = resolved.skill(skill);
                String cdStr = r.cooldownSeconds() + "s CD";
                assertTrue(ownerLore.stream().anyMatch(l -> l.contains(cdStr)),
                        id + " missing resolved cooldown " + cdStr + " in " + ownerLore);
            }
        }
    }

    @Test
    void effectTypeFormatsPercentagesHeartsAndMultipliersCleanly() {
        assertEquals("+2 hearts", EffectType.MAX_HEALTH.format(4));
        assertEquals("+10 hearts", EffectType.MAX_HEALTH.format(20));
        assertEquals("+5.93 hearts", EffectType.MAX_HEALTH.format(11.86));
        assertEquals("+10%", EffectType.MOVEMENT_SPEED.format(0.10));
        assertEquals("+15%", EffectType.ATTACK_SPEED.format(0.15));
        assertEquals("+12%", EffectType.MINING_SPEED.format(0.12));
        assertEquals("30%", EffectType.DAMAGE_REDUCTION.format(0.30));
        assertEquals("15%", EffectType.DODGE_CHANCE.format(0.15));
        assertEquals("20%", EffectType.KNOCKBACK_RESISTANCE.format(0.20));
        assertEquals("25%", EffectType.FALL_DAMAGE_REDUCTION.format(0.25));
        assertEquals("35%", EffectType.FIRE_RESISTANCE.format(0.35));
        assertEquals("+20%", EffectType.DAMAGE_MULTIPLIER.format(1.20));
        assertEquals("+12.37%", EffectType.ARROW_DAMAGE_MULTIPLIER.format(1.1237));
    }

    @Test
    void petValidateItemAcceptsOraxenAndCosmeticOptionsAndRejectsAirOrLegacy() {
        assertDoesNotThrow(() -> Pet.validateItem("oraxen:abyssal_fenrir_egg"));
        assertDoesNotThrow(() -> Pet.validateItem("oraxen:abyssal_fenrir_egg fallback:turtle_egg"));
        assertDoesNotThrow(() -> Pet.validateItem("turtle_egg custom-model-data:1001 item-model:abyssal:fenrir_egg"));
        assertDoesNotThrow(() -> Pet.validateItem("player_head texture:eyJ0ZXh0dXJlcyI6e319"));
        assertThrows(IllegalArgumentException.class, () -> Pet.validateItem("air"));
        assertThrows(IllegalArgumentException.class, () -> Pet.validateItem("oraxen:bad id!"));
        assertThrows(IllegalArgumentException.class, () -> Pet.validateItem("turtle_egg custom-model-data:abc"));
    }
}
