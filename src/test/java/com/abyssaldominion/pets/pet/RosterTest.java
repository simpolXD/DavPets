package com.abyssaldominion.pets.pet;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class RosterTest {
    private Pet pet(String id) throws Exception {
        var y = new YamlConfiguration();
        try (var in = getClass().getResourceAsStream("/pets/" + id + ".yml")) {
            assertNotNull(in);
            y.load(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
        return Pet.load(id, y, Logger.getAnonymousLogger(), 5, 15, 25);
    }

    @Test
    void exactlyTenCanonicalDefaultsLoadAndHaveRequestedStyles() throws Exception {
        var bold = Set.of("netherclaw", "vorthak", "drakon", "ragnarok", "valdris");
        var palettes = new HashSet<List<String>>();
        for (String id : PetManager.BUNDLED) {
            var p = pet(id);
            assertEquals(60, p.maxTier());
            assertEquals(bold.contains(id), p.bold(), id);
            assertTrue(palettes.add(p.gradient()), "Distinct gradients");
            assertEquals(id.equals("vorthak"), p.skills().isEmpty(), id);
            assertEquals(40L, p.levelCurve().requiredXp(1), id + " Tier 1 XP requirement");
            assertEquals(0L, p.levelCurve().requiredXp(p.maxTier()), id + " Max Tier XP requirement");
            assertFalse(p.xpMethods().isEmpty(), id + " must have XP methods");
        }
        assertEquals(10, palettes.size());
    }

    @Test
    void legacyAliasesCoverEveryOriginalExactlyOnce() throws Exception {
        var y = new YamlConfiguration();
        try (var in = getClass().getResourceAsStream("/aliases.yml")) {
            y.load(new InputStreamReader(Objects.requireNonNull(in), StandardCharsets.UTF_8));
        }
        var section = y.getConfigurationSection("aliases");
        assertNotNull(section);
        assertEquals(PetManager.LEGACY, section.getKeys(false));
        for (String id : section.getKeys(false)) assertTrue(PetManager.BUNDLED.contains(section.getString(id)));
    }

    @Test
    void azrathIsTheOnlyDefaultResurrectionAndHasFixedMinimum() throws Exception {
        int count = 0;
        for (String id : PetManager.BUNDLED) {
            for (var s : pet(id).skills()) {
                if (s.action() == com.abyssaldominion.pets.skill.SkillAction.RESURRECT) {
                    assertEquals("azrath", id);
                    assertEquals(300, s.cooldownSeconds());
                    assertEquals(300, s.cooldownMinSeconds());
                    assertEquals(300, s.cooldownSecondsAt(60, 60));
                    assertFalse(s.manual());
                    assertEquals(2.0, s.amountAt(1, 60));
                    assertEquals(10.0, s.amountAt(60, 60));
                    count++;
                }
            }
        }
        assertEquals(1, count);
    }
}
