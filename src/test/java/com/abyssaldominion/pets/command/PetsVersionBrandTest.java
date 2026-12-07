package com.abyssaldominion.pets.command;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import com.abyssaldominion.pets.config.Messages;
import com.abyssaldominion.pets.gui.GuiManager;
import io.papermc.paper.plugin.configuration.PluginMeta;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.command.Command;
import org.bukkit.command.ConsoleCommandSender;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PetsVersionBrandTest {
    @Test void consoleVersionUsesBrandedNameAndVersionWithoutPetAccess() {
        var plugin = mock(AbyssalPetsPlugin.class);
        var meta = mock(PluginMeta.class);
        when(plugin.getPluginMeta()).thenReturn(meta);
        when(meta.getVersion()).thenReturn("2.2.3");
        var console = mock(ConsoleCommandSender.class);
        when(console.hasPermission("abyssalpets.version")).thenReturn(true);
        var messages = mock(Messages.class);
        var subject = new PetsCommand(plugin, mock(GuiManager.class), messages);
        var command = mock(Command.class);
        assertEquals(List.of("version"), subject.onTabComplete(console, command, "davpets", new String[]{"ver"}));
        assertTrue(subject.onCommand(console, command, "davpets", new String[]{"version"}));
        var output = ArgumentCaptor.forClass(Component.class);
        verify(console, times(4)).sendMessage(output.capture());
        assertEquals("[DavPets] DavPets v2.2.3",
                PlainTextComponentSerializer.plainText().serialize(output.getAllValues().getFirst()));
        verifyNoInteractions(messages);
    }
}
