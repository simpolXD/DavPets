package com.abyssaldominion.pets.papi;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import com.abyssaldominion.pets.data.PlayerDataStore;
import com.abyssaldominion.pets.pet.*;
import java.util.*;
import org.bukkit.OfflinePlayer;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PapiCompatibilityTest {
    @Test void canonicalTierAndDeprecatedLevelQueriesResolveTheSameProfileAndAliases() {
        var plugin = mock(AbyssalPetsPlugin.class);
        var store = mock(PlayerDataStore.class);
        var pets = mock(PetManager.class);
        var player = mock(OfflinePlayer.class);
        var pet = mock(Pet.class);
        UUID id = UUID.randomUUID();
        var profile = new PlayerProfile(id, "Test");
        profile.addPet("fenrir", 17, 10);
        when(plugin.store()).thenReturn(store);
        when(plugin.petManager()).thenReturn(pets);
        when(player.getUniqueId()).thenReturn(id);
        when(store.loaded(id)).thenReturn(profile);
        when(pet.id()).thenReturn("fenrir");
        when(pet.maxTier()).thenReturn(60);
        when(pets.all()).thenReturn(List.of(pet));
        when(pets.pet("fenrir")).thenReturn(pet);
        when(pets.pet("wolf")).thenReturn(pet);
        var expansion = new AbyssalPetsExpansion(plugin);
        assertEquals("17", expansion.onRequest(player, "total_tiers"));
        assertEquals("17", expansion.onRequest(player, "pet_fenrir_tier"));
        assertEquals("17", expansion.onRequest(player, "pet_wolf_level"));
        assertEquals("60", expansion.onRequest(player, "max_tier_fenrir"));
        assertEquals("17", expansion.onRequest(player, "total_levels"));
    }
}
