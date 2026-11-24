package com.abyssaldominion.pets.command;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import com.abyssaldominion.pets.config.Messages;
import com.abyssaldominion.pets.pet.PetService;
import io.papermc.paper.plugin.configuration.PluginMeta;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class AdminCommandTest {
    final AbyssalPetsPlugin plugin = mock(AbyssalPetsPlugin.class);
    final PetService service = mock(PetService.class);
    final Messages messages = mock(Messages.class);
    final CommandSender sender = mock(CommandSender.class);
    final Command command = mock(Command.class);
    AdminCommand subject() {
        when(service.messages()).thenReturn(messages);
        return new AdminCommand(plugin, service);
    }
    @Test void versionIsPublicIndependentlyOfAdminAndUsesLiveMetadata() {
        PluginMeta meta = mock(PluginMeta.class);
        when(plugin.getPluginMeta()).thenReturn(meta);
        when(meta.getName()).thenReturn("AbyssalDominionPets");
        when(meta.getVersion()).thenReturn("9.8.7-test");
        when(plugin.getResource("suite-info.properties")).thenReturn(new ByteArrayInputStream(
                "created=Unknown (not recorded)\nupdated=2026-11-06\n".getBytes(StandardCharsets.UTF_8)));
        when(sender.hasPermission("abyssalpets.version")).thenReturn(true);
        assertTrue(subject().onCommand(sender, command, "abyssaldominionpets", new String[]{"version"}));
        ArgumentCaptor<Component> output = ArgumentCaptor.forClass(Component.class);
        verify(sender, times(4)).sendMessage(output.capture());
        String text = output.getAllValues().stream().map(PlainTextComponentSerializer.plainText()::serialize)
                .reduce("", (a,b)->a+"\n"+b);
        assertTrue(text.contains("AbyssalDominionPets v9.8.7-test"));
        assertTrue(text.contains("Author: simp0ol"));
        assertTrue(text.contains("Created: Unknown (not recorded)"));
        assertTrue(text.contains("Updated: 2026-11-06"));
        verifyNoInteractions(messages);
    }

    @ParameterizedTest @ValueSource(strings={"give","take","xp","egg","activate","deactivate"})
    void oneGranularPermissionAllowsOnlyItsSubcommand(String sub) {
        when(sender.hasPermission("abyssalpets.admin."+sub)).thenReturn(true);
        subject().onCommand(sender, command, "abyssalpets", new String[]{sub});
        verify(messages).sendRaw(sender, "usage-"+sub);
        verify(messages, never()).send(sender, "no-permission");
    }

    @Test void completionsAreFilteredByPerCommandPermission() {
        when(sender.hasPermission("abyssalpets.version")).thenReturn(true);
        when(sender.hasPermission("abyssalpets.help")).thenReturn(true);
        when(sender.hasPermission("abyssalpets.admin.xp")).thenReturn(true);
        assertEquals(java.util.Set.of("version","help","xp"), java.util.Set.copyOf(
                subject().onTabComplete(sender, command, "abyssaldominionpets", new String[]{""})));
        assertTrue(subject().onTabComplete(sender, command, "abyssalpets", new String[]{"give",""}).isEmpty());
    }

    @Test void publicVersionPermissionDoesNotGrantAdministrativeOperations() {
        when(sender.hasPermission("abyssalpets.version")).thenReturn(true);
        subject().onCommand(sender, command, "abyssalpets", new String[]{"reload"});
        verify(messages).send(sender, "no-permission");
        verify(plugin, never()).reloadAll();
    }

    @Test void listEntriesUseSharedPaletteAndFont() {
        var pets = mock(com.abyssaldominion.pets.pet.PetManager.class);
        var pet = mock(com.abyssaldominion.pets.pet.Pet.class);
        when(plugin.petManager()).thenReturn(pets);
        when(pets.all()).thenReturn(java.util.List.of(pet));
        when(pet.id()).thenReturn("wolf"); when(pet.name()).thenReturn("&bWolf"); when(pet.maxTier()).thenReturn(50);
        when(pet.nameComponent()).thenReturn(Component.text("Wolf"));
        when(sender.hasPermission("abyssalpets.admin.list")).thenReturn(true);
        subject().onCommand(sender, command, "abyssalpets", new String[]{"list"});
        var output = ArgumentCaptor.forClass(Component.class);
        verify(sender).sendMessage(output.capture());
        assertEquals(com.abyssaldominion.suite.RpgMessages.FONT, output.getValue().font());
        assertTrue(PlainTextComponentSerializer.plainText().serialize(output.getValue()).startsWith("[Abyssal Dominion · Pets] "));
    }

    @Test void explicitVersionDenialIsRespectedEvenForAdmin() {
        when(sender.hasPermission("abyssalpets.admin")).thenReturn(true);
        subject().onCommand(sender, command, "abyssalpets", new String[]{"version"});
        verify(messages).send(sender, "no-permission");
    }
}
