package com.abyssaldominion.pets;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Properties;
import static org.junit.jupiter.api.Assertions.*;

class DescriptorTest {
    @Test void descriptorExposesVersionWithoutRootAdminGateAndDeclaresGranularChildren() throws Exception {
        var yaml = YamlConfiguration.loadConfiguration(new InputStreamReader(
                getClass().getResourceAsStream("/plugin.yml"), StandardCharsets.UTF_8));
        assertNull(yaml.get("commands.abyssalpets.permission"));
        assertTrue(yaml.getStringList("commands.abyssalpets.aliases").contains("abyssaldominionpets"));
        assertTrue(yaml.getBoolean("permissions.abyssalpets.version.default"));
        assertEquals(List.of("simp0ol"), yaml.getStringList("authors"));
        assertFalse(yaml.contains("website"), "Do not ship the legacy placeholder website");
        assertTrue(yaml.getBoolean("permissions.abyssalpets.tiering.earn.default"));
        assertTrue(yaml.getBoolean("permissions.abyssalpets.skill.use.default"));
        assertFalse(yaml.getBoolean("permissions.abyssalpets.tiering.toggle.default"));
        assertFalse(yaml.getBoolean("permissions.abyssalpets.flight.default"));
        assertEquals("op", yaml.getString("permissions.abyssalpets.admin.tiering.default"));
        assertEquals("op", yaml.getString("permissions.abyssalpets.admin.legacy-eggs.default"));
        assertFalse(yaml.contains("permissions.abyssalpets.admin.children.abyssalpets.admin.legacy-eggs"));
        for (String sub : List.of("reload","give","take","xp","egg","activate","deactivate","list","slots","validate")) {
            assertEquals("op", yaml.getString("permissions.abyssalpets.admin."+sub+".default"));
            assertTrue(yaml.getBoolean("permissions.abyssalpets.admin.children.abyssalpets.admin."+sub));
        }
        assertEquals("2.2.1",yaml.getString("version"));
        assertEquals("26.1",yaml.getString("api-version"));
        assertTrue(yaml.getStringList("softdepend").contains("PlaceholderAPI"));
        assertTrue(yaml.getStringList("softdepend").contains("WorldGuard"));
        assertTrue(yaml.getStringList("softdepend").contains("Oraxen"));
        assertTrue(yaml.getBoolean("permissions.abyssalpets.egg.withdraw.default"));
        assertTrue(yaml.getBoolean("permissions.abyssalpets.egg.redeem.default"));
        assertTrue(yaml.getBoolean("permissions.abyssalpets.egg.claim.default"));
        assertEquals("op", yaml.getString("permissions.abyssalpets.admin.egg.recover.default"));
        assertEquals("op", yaml.getString("permissions.abyssalpets.admin.egg.revoke.default"));
        assertEquals("op", yaml.getString("permissions.abyssalpets.admin.egg.audit.default"));
        Properties info=new Properties(); info.load(getClass().getResourceAsStream("/suite-info.properties"));
        assertEquals("Unknown (not recorded)",info.getProperty("created"));
        assertEquals("2026-11-06",info.getProperty("updated"));
    }
}
