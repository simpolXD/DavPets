package com.abyssaldominion.pets.command;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import com.abyssaldominion.pets.config.Messages;
import com.abyssaldominion.pets.config.Settings;
import com.abyssaldominion.pets.pet.Pet;
import com.abyssaldominion.pets.pet.PetEggService;
import com.abyssaldominion.pets.pet.PetService;
import com.abyssaldominion.pets.pet.PlayerProfile;
import io.papermc.paper.plugin.configuration.PluginMeta;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.ArgumentCaptor;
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

    @Test
    void versionIsPublicIndependentlyOfAdminAndUsesLiveMetadata() {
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
                .reduce("", (a, b) -> a + "\n" + b);
        assertTrue(text.contains("AbyssalDominionPets v9.8.7-test"));
        assertTrue(text.contains("Author: simp0ol"));
        assertTrue(text.contains("Created: Unknown (not recorded)"));
        assertTrue(text.contains("Updated: 2026-11-06"));
        verifyNoInteractions(messages);
    }

    @ParameterizedTest
    @ValueSource(strings = {"give", "take", "xp", "egg", "activate", "deactivate"})
    void oneGranularPermissionAllowsOnlyItsSubcommand(String sub) {
        when(sender.hasPermission("abyssalpets.admin." + sub)).thenReturn(true);
        subject().onCommand(sender, command, "abyssalpets", new String[]{sub});
        verify(messages).sendRaw(sender, "usage-" + sub);
        verify(messages, never()).send(sender, "no-permission");
    }

    @Test
    void completionsAreFilteredByPerCommandPermission() {
        when(sender.hasPermission("abyssalpets.version")).thenReturn(true);
        when(sender.hasPermission("abyssalpets.help")).thenReturn(true);
        when(sender.hasPermission("abyssalpets.admin.xp")).thenReturn(true);
        assertEquals(Set.of("version", "help", "xp"), Set.copyOf(
                subject().onTabComplete(sender, command, "abyssaldominionpets", new String[]{""})));
        assertTrue(subject().onTabComplete(sender, command, "abyssalpets", new String[]{"give", ""}).isEmpty());
    }

    @Test
    void publicVersionPermissionDoesNotGrantAdministrativeOperations() {
        when(sender.hasPermission("abyssalpets.version")).thenReturn(true);
        subject().onCommand(sender, command, "abyssalpets", new String[]{"reload"});
        verify(messages).send(sender, "no-permission");
        verify(plugin, never()).reloadAll();
    }

    @Test
    void listEntriesUseSharedPaletteAndFont() {
        var pets = mock(com.abyssaldominion.pets.pet.PetManager.class);
        var pet = mock(Pet.class);
        when(plugin.petManager()).thenReturn(pets);
        when(pets.all()).thenReturn(List.of(pet));
        when(pet.id()).thenReturn("wolf");
        when(pet.name()).thenReturn("&bWolf");
        when(pet.maxTier()).thenReturn(50);
        when(pet.nameComponent()).thenReturn(Component.text("Wolf"));
        when(sender.hasPermission("abyssalpets.admin.list")).thenReturn(true);
        subject().onCommand(sender, command, "abyssalpets", new String[]{"list"});
        var output = ArgumentCaptor.forClass(Component.class);
        verify(sender).sendMessage(output.capture());
        assertEquals(com.abyssaldominion.suite.RpgMessages.FONT, output.getValue().font());
        assertTrue(PlainTextComponentSerializer.plainText().serialize(output.getValue()).startsWith("[Abyssal Dominion · Pets] "));
    }

    @Test
    void explicitVersionDenialIsRespectedEvenForAdmin() {
        when(sender.hasPermission("abyssalpets.admin")).thenReturn(true);
        subject().onCommand(sender, command, "abyssalpets", new String[]{"version"});
        verify(messages).send(sender, "no-permission");
    }

    @Test
    void grantEggRejectsPlayerSenderEvenWithOpAndAdminPermission() {
        Player opPlayer = mock(Player.class);
        when(opPlayer.isOp()).thenReturn(true);
        when(opPlayer.hasPermission(anyString())).thenReturn(true);
        PetEggService eggs = mock(PetEggService.class);
        when(service.eggs()).thenReturn(eggs);

        assertTrue(subject().onCommand(opPlayer, command, "abyssalpets",
                new String[]{"grantegg", "Steve", "fenrir", "1", "ecocrates:mythic"}));
        verify(messages).send(opPlayer, "egg-grant-console-only");
        verifyNoInteractions(eggs);
    }

    @Test
    void grantEggSucceedsForConsoleSenderAndPassesSourceAndGrantId() {
        ConsoleCommandSender console = mock(ConsoleCommandSender.class);
        PetEggService eggs = mock(PetEggService.class);
        Pet fenrir = mock(Pet.class);
        Player target = mock(Player.class);
        UUID targetId = UUID.randomUUID();
        when(target.getUniqueId()).thenReturn(targetId);
        when(target.getName()).thenReturn("Steve");
        when(fenrir.maxTier()).thenReturn(60);
        when(service.eggs()).thenReturn(eggs);
        when(service.petByInput("fenrir")).thenReturn(fenrir);
        when(eggs.grantFromConsole(any(), any(), any(), any(), anyInt(), any(), any()))
                .thenReturn(CompletableFuture.completedFuture(null));

        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayerExact("Steve")).thenReturn(target);
            assertTrue(subject().onCommand(console, command, "abyssalpets",
                    new String[]{"grantegg", "Steve", "fenrir", "5", "ecocrates:mythic", "order-99"}));
        }
        verify(eggs).grantFromConsole(console, targetId, "Steve", fenrir, 5, "ecocrates:mythic", "order-99");
        verify(messages, never()).send(console, "egg-grant-console-only");
    }

    @Test
    void xpCommandWithUnknownPetSendsInvalidPetInsteadOfNpe() {
        Player target = mock(Player.class);
        Settings settings = mock(Settings.class);
        when(sender.hasPermission("abyssalpets.admin.xp")).thenReturn(true);
        when(service.profile(target)).thenReturn(new PlayerProfile(UUID.randomUUID(), "Steve"));
        when(service.settings()).thenReturn(settings);
        when(settings.number("anti-farming.max-xp-per-award", 1000)).thenReturn(1000.0);
        when(service.petByInput("nonexistent")).thenReturn(null);

        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(() -> Bukkit.getPlayerExact("Steve")).thenReturn(target);
            assertDoesNotThrow(() -> subject().onCommand(sender, command, "abyssalpets",
                    new String[]{"xp", "Steve", "nonexistent", "50"}));
        }
        verify(messages).send(sender, "invalid-pet", Map.of("pet", "nonexistent"));
        verify(messages, never()).send(sender, "operation-failed");
    }
}
