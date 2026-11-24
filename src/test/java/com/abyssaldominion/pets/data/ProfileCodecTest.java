package com.abyssaldominion.pets.data;

import com.abyssaldominion.pets.pet.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProfileCodecTest {
    @Test void roundTripPreservesPreferencesOverridesInstanceClaimsAndBothCooldownGates() throws Exception {
        var p=new PlayerProfile(UUID.randomUUID(),"Player");p.tieringPreference(false);p.adminTieringOverride(true);p.hidden(true);p.sessionOpen(true);
        var d=p.addPet("azrath",40,123);d.rescueCooldownExpiry(987654321L);d.cooldowns().put("azrath/last_covenant",987654321L);d.claims().add("tier:40");
        p.azrathRescueExpiry(999999999L);p.cooldownUntil("azrath/last_covenant",999999999L);p.activate("azrath");
        var result=ProfileCodec.read(ProfileCodec.snapshot(p));
        assertEquals(p.uuid(),result.uuid());assertTrue(result.hidden());assertFalse(result.tieringPreference());assertEquals(Boolean.TRUE,result.adminTieringOverride());
        assertTrue(result.sessionOpen());assertFalse(result.ready());assertEquals(List.of("azrath"),result.activePetIds());
        assertEquals(d.instanceId(),result.pet("azrath").instanceId());assertEquals(d.claims(),result.pet("azrath").claims());assertEquals(d.cooldowns(),result.pet("azrath").cooldowns());
        assertEquals(999999999L,result.azrathRescueExpiry());assertEquals(p.revision(),result.revision());
    }
    @Test void corruptionDoesNotBecomeABlankWritableProfile() {
        assertThrows(Exception.class,()->ProfileCodec.read(new Ledger.ProfileRow(UUID.randomUUID(),1,"schema-version: 2\npets:\n  azrath:\n    tier: 1\n    xp: .NaN\n    instance-id: 123\n")));
        assertThrows(Exception.class,()->ProfileCodec.read(new Ledger.ProfileRow(UUID.randomUUID(),1,"schema-version: 1\n")));
    }
}
