package com.abyssaldominion.pets.pet;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import com.abyssaldominion.pets.config.*;
import com.abyssaldominion.pets.data.PlayerDataStore;
import com.abyssaldominion.pets.effect.EffectEngine;
import com.abyssaldominion.pets.skill.SkillManager;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.MockedConstruction;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PetServiceLifecycleTest {
    @Test void reloadRemovesMissingDefinitionsWithoutMutatingImmutableActiveView() {
        try (var eggs = mockConstruction(PetEggService.class);
             var engines = mockConstruction(EffectEngine.class);
             var skills = mockConstruction(SkillManager.class);
             var bukkit = mockStatic(Bukkit.class)) {
            var plugin = mock(AbyssalPetsPlugin.class);
            var pets = mock(PetManager.class);
            var store = mock(PlayerDataStore.class);
            var settings = mock(Settings.class);
            var player = mock(Player.class);
            UUID id = UUID.randomUUID();
            when(player.getUniqueId()).thenReturn(id);
            var profile = new PlayerProfile(id, "Test");
            profile.addPet("wolf", 4, 5); profile.activate("wolf");
            profile.addPet("missing", 2, 0); profile.activate("missing"); profile.clean();
            when(store.loaded(id)).thenReturn(profile);
            when(pets.exists("wolf")).thenReturn(true);
            when(settings.defaultSlots()).thenReturn(5);
            when(settings.maxSlots()).thenReturn(5);
            bukkit.when(Bukkit::getOnlinePlayers).thenReturn(List.of(player));
            var service = new PetService(plugin, pets, store, settings, mock(Messages.class));
            assertDoesNotThrow(service::reload);
            assertEquals(List.of("wolf"), profile.activePetIds());
            assertTrue(profile.hasPet("missing"), "Missing definition must not delete owned data");
            assertTrue(profile.dirty());
            verify(engines.constructed().getFirst()).apply(player);
        }
    }

    @Test void loweringSlotsImmediatelyRefreshesRemovedPetsEffects() {
        try (var eggs = mockConstruction(PetEggService.class);
             var engines = mockConstruction(EffectEngine.class);
             var skills = mockConstruction(SkillManager.class);
             var bukkit = mockStatic(Bukkit.class)) {
            var plugin = mock(AbyssalPetsPlugin.class);
            var pets = mock(PetManager.class);
            var store = mock(PlayerDataStore.class);
            var settings = mock(Settings.class);
            var player = mock(Player.class);
            UUID id = UUID.randomUUID(); when(player.getUniqueId()).thenReturn(id);
            when(player.getName()).thenReturn("Test");
            var profile = new PlayerProfile(id, "Test");
            for (String petId : List.of("wolf", "cat")) {
                profile.addPet(petId, 3, 7); profile.activate(petId);
                var pet = mock(Pet.class); when(pet.id()).thenReturn(petId); when(pet.name()).thenReturn(petId);
                when(pets.pet(petId)).thenReturn(pet);
            }
            when(store.loaded(id)).thenReturn(profile);
            when(settings.defaultSlots()).thenReturn(1); when(settings.maxSlots()).thenReturn(5);
            var service = new PetService(plugin, pets, store, settings, mock(Messages.class));
            service.enforceSlotLimit(player);
            assertEquals(List.of("wolf"), profile.activePetIds());
            verify(engines.constructed().getFirst()).apply(player);
            assertEquals(2, profile.pets().size());
        }
    }
}
