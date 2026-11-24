package com.abyssaldominion.pets.pet;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class PetDataSafetyTest {
    @Test void rejectsNonFiniteXpInsteadOfCreatingAnInstantMaxTierPet() {
        assertThrows(IllegalArgumentException.class, () -> new PetData(1, Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> new PetData(1, Double.POSITIVE_INFINITY));
        assertThrows(IllegalArgumentException.class, () -> new PetData(1, -1));
    }
    @Test void rejectsInvalidTierAndXpMutations() {
        assertThrows(IllegalArgumentException.class, () -> new PetData(0, 0));
        var data = new PetData(5, 3);
        assertThrows(IllegalArgumentException.class, () -> data.setXp(Double.NaN));
        assertThrows(IllegalArgumentException.class, () -> data.setTier(1001));
        assertEquals(5, data.tier()); assertEquals(3, data.xp());
    }
}
