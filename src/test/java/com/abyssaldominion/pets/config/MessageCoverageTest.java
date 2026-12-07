package com.abyssaldominion.pets.config;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MessageCoverageTest {
    @Test
    void newCommandsAndEggAndLoreFlowsHaveShippedFeedbackAndHelp() {
        var y = YamlConfiguration.loadConfiguration(new InputStreamReader(
                getClass().getResourceAsStream("/messages.yml"), StandardCharsets.UTF_8));
        for (String key : List.of(
                "tiering-status", "usage-tiering", "usage-admin-tiering", "usage-skill",
                "skill-unavailable", "usage-convertegg", "operation-rejected", "operation-failed",
                "xp-paused", "xp-applied", "egg-requested", "player-help", "admin-help",
                "usage-egg", "usage-grantegg",
                "egg-redeemed-active", "egg-redeemed-inactive", "egg-redeem-slots-full",
                "egg-redeem-conditions", "egg-redeem-invalid", "egg-redeem-spent",
                "egg-withdraw-combat", "egg-withdraw-inventory-full", "egg-withdraw-disabled",
                "egg-withdraw-ineligible", "egg-withdraw-queued",
                "egg-claim-none", "egg-claim-delivered", "egg-claim-inventory-full", "egg-claim-busy",
                "egg-grant-console-only", "egg-grant-created", "egg-grant-duplicate",
                "egg-revoked", "egg-recovered", "egg-not-found",
                "lore.passive-line", "lore.skill-header", "lore.how-to-level-header",
                "lore.how-to-level-active", "lore.how-to-level-method", "lore.tier-progress",
                "lore.tier-max", "lore.egg-tier", "lore.egg-xp", "lore.egg-redeem-hint",
                "gui.previous", "gui.next", "gui.eggs-menu", "gui.convert-title",
                "gui.confirm-title", "gui.confirm-button", "gui.cancel-button", "gui.cooldown-ready")) {
            assertTrue(y.contains(key), "Missing message key: " + key);
        }
        assertFalse(y.getString("gave-pet").contains("%level%"));
        assertTrue(y.getStringList("player-help").stream().noneMatch(l -> l.contains("<fenrir|zephyros>")),
                "Obsolete manual skill hint should be removed from player-help");
    }
}
