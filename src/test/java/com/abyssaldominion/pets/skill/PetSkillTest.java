package com.abyssaldominion.pets.skill;

import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PetSkillTest {
    private PetSkill load(String action, String trigger, int cooldown) {
        var y = new YamlConfiguration();
        y.set("type", action);
        y.set("trigger", trigger);
        y.set("cooldown-seconds", cooldown);
        y.set("amount", 1);
        y.set("amount-max", 3);
        return PetSkill.load(y, "strike", 5, 15, 25, 60, Logger.getAnonymousLogger(), "test");
    }

    @Test
    void configurableCrippleEffectsRetainOldDefaultsAndRejectInvalidDefinitions() {
        var y = new YamlConfiguration();
        y.set("type", "cripple");
        y.set("trigger", "take_damage");
        assertEquals(java.util.EnumSet.allOf(PetSkill.CrippleEffect.class),
                PetSkill.load(y, "cripple", 10, 25, 9, 60, Logger.getAnonymousLogger(), "test").crippleEffects());
        y.set("cripple-effects", java.util.List.of("slowness", "weakness"));
        assertEquals(java.util.Set.of(PetSkill.CrippleEffect.SLOWNESS, PetSkill.CrippleEffect.WEAKNESS),
                PetSkill.load(y, "cripple", 10, 25, 9, 60, Logger.getAnonymousLogger(), "test").crippleEffects());
        y.set("cripple-effects", java.util.List.of("poison"));
        assertThrows(IllegalArgumentException.class,
                () -> PetSkill.load(y, "cripple", 10, 25, 9, 60, Logger.getAnonymousLogger(), "test"));
        y.set("cripple-effects", java.util.List.of());
        assertThrows(IllegalArgumentException.class,
                () -> PetSkill.load(y, "cripple", 10, 25, 9, 60, Logger.getAnonymousLogger(), "test"));
    }

    @Test
    void resurrectionChanceUsesConfiguredTierEndpointsWhileOldDefaultsStayGuaranteed() {
        var y = new YamlConfiguration();
        y.set("type", "resurrect");
        y.set("trigger", "resurrect");
        var defaults = PetSkill.load(y, "revive", 5, 15, 25, 60, Logger.getAnonymousLogger(), "test");
        assertTrue(ResurrectionController.passesChance(defaults.chanceAt(1, 60), 99.999));
        y.set("chance.min", 0);
        y.set("chance.max", 75);
        var changed = PetSkill.load(y, "revive", 5, 15, 25, 60, Logger.getAnonymousLogger(), "test");
        assertFalse(ResurrectionController.passesChance(changed.chanceAt(1, 60), 0));
        assertTrue(ResurrectionController.passesChance(changed.chanceAt(60, 60), 74.99));
        assertFalse(ResurrectionController.passesChance(changed.chanceAt(60, 60), 75));
    }

    @Test
    void amountAndProbabilityHaveExactTierEndpoints() {
        var s = load("damage", "melee_attack", 22);
        assertEquals(1, s.amountAt(1, 60));
        assertEquals(3, s.amountAt(60, 60));
        assertEquals(5, s.chanceAt(1, 60));
        assertEquals(15, s.chanceAt(60, 60));
    }

    @Test
    void unknownActionsRejectRatherThanFallBack() {
        assertThrows(IllegalArgumentException.class, () -> load("not_an_action", "melee_attack", 22));
    }

    @Test
    void resurrectionIsAutomaticAndNeverHasShortCooldown() {
        assertThrows(IllegalArgumentException.class, () -> load("resurrect", "resurrect", 299));
        var badMin = new YamlConfiguration();
        badMin.set("type", "resurrect");
        badMin.set("trigger", "resurrect");
        badMin.set("cooldown-seconds", 300);
        badMin.set("cooldown-min-seconds", 299);
        assertThrows(IllegalArgumentException.class, () -> PetSkill.load(badMin, "revive", 100, 100, 300, 60, Logger.getAnonymousLogger(), "test"));

        var s = load("resurrect", "resurrect", 300);
        assertEquals(SkillAction.RESURRECT, s.action());
        assertFalse(s.manual());
        assertEquals(300, s.cooldownSecondsAt(60, 60));
    }

    @Test
    void manualSkillSharesTheSameDefinitionAndRejectsUnknownTrigger() {
        assertTrue(load("summon", "manual", 35).manual());
        assertThrows(IllegalArgumentException.class, () -> load("damage", "not_a_trigger", 22));
    }

    @Test
    void nonfiniteAndUnboundedActionsReject() {
        var y = new YamlConfiguration();
        y.set("type", "aoe");
        y.set("trigger", "melee_attack");
        y.set("radius", 5);
        assertThrows(IllegalArgumentException.class, () -> PetSkill.load(y, "aoe", 5, 15, 25, 60, Logger.getAnonymousLogger(), "test"));
        y.set("radius", 3);
        y.set("amount", Double.NaN);
        assertThrows(IllegalArgumentException.class, () -> PetSkill.load(y, "aoe", 5, 15, 25, 60, Logger.getAnonymousLogger(), "test"));
        y.set("amount", -1);
        assertThrows(IllegalArgumentException.class, () -> PetSkill.load(y, "aoe", 5, 15, 25, 60, Logger.getAnonymousLogger(), "test"));
    }

    @Test
    void buffAndDebuffUptimeCapRejectsPermanentLoops() {
        var badCripple = new YamlConfiguration();
        badCripple.set("type", "cripple");
        badCripple.set("trigger", "take_damage");
        badCripple.set("cooldown-seconds", 5);
        badCripple.set("duration-seconds", 5);
        assertThrows(IllegalArgumentException.class, () -> PetSkill.load(badCripple, "cripple", 10, 25, 10, 60, Logger.getAnonymousLogger(), "test"));

        var badRegen = new YamlConfiguration();
        badRegen.set("type", "potion");
        badRegen.set("effect", "regeneration");
        badRegen.set("target", "self");
        badRegen.set("trigger", "take_damage");
        badRegen.set("cooldown-seconds", 10);
        badRegen.set("cooldown-min-seconds", 6);
        badRegen.set("duration-seconds", 3);
        badRegen.set("duration-max-seconds", 4.5); // 4.5/6 = 75% > 65%
        assertThrows(IllegalArgumentException.class, () -> PetSkill.load(badRegen, "mend", 10, 25, 10, 60, Logger.getAnonymousLogger(), "test"));

        badRegen.set("cooldown-min-seconds", 7); // 4.5/7 = 64.3% <= 65%
        var ok = PetSkill.load(badRegen, "mend", 10, 25, 10, 60, Logger.getAnonymousLogger(), "test");
        assertEquals(10, ok.cooldownSecondsAt(1, 60));
        assertEquals(7, ok.cooldownSecondsAt(60, 60));
        assertEquals(60, ok.durationTicksAt(1, 60));
        assertEquals(90, ok.durationTicksAt(60, 60));

        // Legacy 2.1.2 untiered configs (e.g. nocturn 4s/5s, valdris 4s/6s) must upgrade cleanly by clamping <= 65%.
        var legacyNocturn = new YamlConfiguration();
        legacyNocturn.set("type", "cripple");
        legacyNocturn.set("trigger", "take_damage");
        legacyNocturn.set("cooldown-seconds", 5);
        legacyNocturn.set("duration-seconds", 4);
        var clampedNocturn = PetSkill.load(legacyNocturn, "cripple", 20, 20, 5, 60, Logger.getAnonymousLogger(), "nocturn");
        assertEquals(65, clampedNocturn.durationTicksAt(1, 60)); // floor(0.65 * 5 * 20) = 65 ticks (3.25s)
        assertEquals(65, clampedNocturn.durationTicksAt(60, 60));
    }

    @Test
    void summonCountAndAmplifierAndCooldownScaleCleanlyAndRespectBounds() {
        var y = new YamlConfiguration();
        y.set("type", "golems");
        y.set("trigger", "take_damage");
        y.set("cooldown-seconds", 150);
        y.set("cooldown-min-seconds", 90);
        y.set("duration-seconds", 15);
        y.set("duration-max-seconds", 30);
        y.set("summon-count", 2);
        y.set("summon-count-max", 5);
        y.set("amount", 1.5);
        y.set("amount-max", 3.0);
        var s = PetSkill.load(y, "iron_guard", 15, 30, 120, 60, Logger.getAnonymousLogger(), "fenrir");
        var r1 = s.resolveAt(1, 60, null);
        var r60 = s.resolveAt(60, 60, null);
        assertEquals(2, r1.summonCount());
        assertEquals(5, r60.summonCount());
        assertEquals(3, s.summonCountAt(60, 60, 3)); // clamped to owner limit
        assertEquals(150, r1.cooldownSeconds());
        assertEquals(90, r60.cooldownSeconds());
        assertEquals(300, r1.durationTicks());
        assertEquals(600, r60.durationTicks());

        y.set("summon-count-max", 11);
        assertThrows(IllegalArgumentException.class, () -> PetSkill.load(y, "iron_guard", 15, 30, 120, 60, Logger.getAnonymousLogger(), "fenrir"));
        y.set("summon-count-max", 5);
        y.set("cooldown-min-seconds", 200); // exceeds cooldown-seconds
        assertThrows(IllegalArgumentException.class, () -> PetSkill.load(y, "iron_guard", 15, 30, 120, 60, Logger.getAnonymousLogger(), "fenrir"));
    }
}
