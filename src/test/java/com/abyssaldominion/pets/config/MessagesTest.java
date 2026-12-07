package com.abyssaldominion.pets.config;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MessagesTest {
    @TempDir Path dir;
    Messages messages() throws Exception {
        Files.writeString(dir.resolve("messages.yml"), "prefix: '&4Old Prefix '", java.nio.charset.StandardCharsets.UTF_8);
        Files.writeString(dir.resolve("messages.yml"), "\nhello: '&6Your tome awaits %player% &7/pets'\n", java.nio.file.StandardOpenOption.APPEND);
        AbyssalPetsPlugin plugin=mock(AbyssalPetsPlugin.class);
        when(plugin.getDataFolder()).thenReturn(dir.toFile());
        return new Messages(plugin);
    }
    @ParameterizedTest @ValueSource(strings={"send","raw","lines","rawLines"})
    void everyChatRouteKeepsCustomizedPrefixAndLiteralPlayerInput(String route) throws Exception {
        Messages messages=messages(); CommandSender sender=mock(CommandSender.class);
        Map<String,String> values=Map.of("player","<red>Guest</red>");
        switch(route) {
            case "send" -> messages.send(sender,"hello",values);
            case "raw" -> messages.sendRaw(sender,"hello",values);
            case "lines" -> messages.sendLines(sender,List.of(messages.raw("hello")),values);
            case "rawLines" -> messages.sendRawLines(sender,List.of(messages.raw("hello")),values);
        }
        ArgumentCaptor<Component> output=ArgumentCaptor.forClass(Component.class);
        verify(sender).sendMessage(output.capture());
        Component value=output.getValue();
        assertEquals("Old Prefix Your tome awaits <red>Guest</red> /pets",
                PlainTextComponentSerializer.plainText().serialize(value));
        assertEquals(Key.key("minecraft:default"),value.font());
        assertEquals(TextDecoration.State.FALSE,value.decoration(TextDecoration.ITALIC));
    }
    @Test void missingMessageErrorsUseConfiguredPrefix() throws Exception {
        Messages messages=messages(); CommandSender sender=mock(CommandSender.class);
        messages.send(sender,"missing-key");
        ArgumentCaptor<Component> output=ArgumentCaptor.forClass(Component.class);verify(sender).sendMessage(output.capture());
        assertEquals("Old Prefix Missing message key: missing-key",
                PlainTextComponentSerializer.plainText().serialize(output.getValue()));
    }
    @Test void shippedDefaultsExposeLocalizedLoreAndGuiKeys() throws Exception {
        Files.writeString(dir.resolve("messages.yml"), "prefix: '&bPets &8» &r'\n", java.nio.charset.StandardCharsets.UTF_8);
        AbyssalPetsPlugin plugin = mock(AbyssalPetsPlugin.class);
        when(plugin.getDataFolder()).thenReturn(dir.toFile());
        when(plugin.getResource("messages.yml")).thenAnswer(inv -> getClass().getResourceAsStream("/messages.yml"));
        when(plugin.getResource("legacy-brand-defaults.yml")).thenAnswer(inv -> getClass().getResourceAsStream("/legacy-brand-defaults.yml"));
        Messages m = new Messages(plugin);
        assertEquals("[DavPets] ", com.abyssaldominion.pets.text.Text.strip(m.prefix()));
        assertEquals("DavPets · Pet Eggs", m.getString("gui.convert-title", ""));
        assertEquals("How to level up:", m.getString("lore.how-to-level-header", ""));
        assertEquals("Convert Pet to Egg", m.getString("gui.eggs-menu", ""));
        assertEquals("Ready", m.getString("gui.cooldown-ready", ""));
    }
}
