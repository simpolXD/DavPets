package com.abyssaldominion.pets.pet;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ProgressionPolicyTest {
    @Test void adminOnCannotBypassGlobalOrEarnPermission() {
        assertEquals("global switch off",ProgressionPolicy.reason(false,true,true,true,true,true,true));
        assertEquals("earning permission denied",ProgressionPolicy.reason(true,true,false,true,true,true,true));
    }
    @Test void playerPreferenceAndAdminResetAreIndependent() {
        var p=new PlayerProfile(java.util.UUID.randomUUID(),"Player");
        p.tieringPreference(false); p.adminTieringOverride(true); assertTrue(p.resolvedTiering());
        p.adminTieringOverride(null);assertFalse(p.resolvedTiering());
        p.adminTieringOverride(false);p.hidden(true);assertFalse(p.resolvedTiering());
    }
    @Test void aLateSaveAcknowledgementNeverCleansNewChanges() {
        var p=new PlayerProfile(java.util.UUID.randomUUID(),"Player");
        p.hidden(true);long sent=p.revision();p.tieringPreference(false);p.saved(sent);assertTrue(p.dirty());
        p.saved(p.revision());assertFalse(p.dirty());
    }
    @Test void invalidProfilesAndDisabledWorldsPauseEvenWithOverride() {
        assertEquals("profile unavailable",ProgressionPolicy.reason(true,true,true,false,true,true,true));
        assertEquals("world disabled",ProgressionPolicy.reason(true,true,true,true,false,true,true));
        assertEquals("game mode excluded",ProgressionPolicy.reason(true,true,true,true,true,false,true));
        assertEquals("player/admin preference off",ProgressionPolicy.reason(true,true,true,true,true,true,false));
        assertEquals("enabled",ProgressionPolicy.reason(true,true,true,true,true,true,true));
    }
}
