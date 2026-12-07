package com.abyssaldominion.pets.config;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class LegacyBrandDefaultsTest {
    @TempDir Path data;

    private AbyssalPetsPlugin plugin() {
        var plugin = mock(AbyssalPetsPlugin.class);
        when(plugin.getDataFolder()).thenReturn(data.toFile());
        when(plugin.getLogger()).thenReturn(Logger.getAnonymousLogger());
        when(plugin.getResource("legacy-brand-defaults.yml"))
                .thenAnswer(call -> getClass().getResourceAsStream("/legacy-brand-defaults.yml"));
        when(plugin.getResource("config.yml")).thenAnswer(call -> getClass().getResourceAsStream("/config.yml"));
        when(plugin.getResource("messages.yml")).thenAnswer(call -> getClass().getResourceAsStream("/messages.yml"));
        return plugin;
    }

    @Test void upgradedStockTitleChangesButCustomTitleAndFileSurviveReload() throws Exception {
        var config = data.resolve("config.yml");
        String fixture = "gui:\n  title: Pets\ntier-gui:\n  title: 'My custom tiers'\n";
        Files.writeString(config, fixture);
        var settings = new Settings(plugin());
        assertEquals("DavPets", settings.string("gui.title", ""));
        assertEquals("My custom tiers", settings.string("tier-gui.title", ""));
        assertEquals(fixture, Files.readString(config));
    }

    @Test void upgradedStockMessagesRefreshWithoutChangingCustomLinesOrFile() throws Exception {
        var messagesFile = data.resolve("messages.yml");
        String fixture = "prefix: '&bPets &8» &r'\n"
                + "usage-tiering: '&7/pets tiering <on|off|status>'\n"
                + "usage-give: 'Ask staff to run /abyssalpets give'\n"
                + "gui:\n  convert-title: 'Convert Pet to Egg'\n  confirm-title: 'My custom confirmation'\n";
        Files.writeString(messagesFile, fixture);
        var messages = new Messages(plugin());
        messages.reload();
        assertEquals("&8[&bDavPets&8] &r", messages.prefix());
        assertTrue(messages.raw("usage-tiering").contains("/davpets "));
        assertEquals("Ask staff to run /abyssalpets give", messages.raw("usage-give"));
        assertEquals("DavPets · Pet Eggs", messages.getString("gui.convert-title", ""));
        assertEquals("My custom confirmation", messages.getString("gui.confirm-title", ""));
        assertEquals(fixture, Files.readString(messagesFile));
    }
}
