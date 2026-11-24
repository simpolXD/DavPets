package com.abyssaldominion.pets.config;

import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MessageCoverageTest {
    @Test void newCommandsHaveShippedFeedbackAndHelp() {
        var y = YamlConfiguration.loadConfiguration(new InputStreamReader(
                getClass().getResourceAsStream("/messages.yml"), StandardCharsets.UTF_8));
        for (String key : List.of("tiering-status", "usage-tiering", "usage-admin-tiering", "usage-skill",
                "skill-unavailable", "usage-convertegg", "operation-rejected", "operation-failed", "xp-paused",
                "xp-applied", "egg-requested", "player-help")) assertTrue(y.contains(key), key);
        assertFalse(y.getString("gave-pet").contains("%level%"));
    }
}
