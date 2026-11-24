package com.abyssaldominion.pets.skill;
import java.util.*;import org.junit.jupiter.api.Test;import static org.junit.jupiter.api.Assertions.*;
class CombatCoreTest {
 @Test void nestedDamageAttributionUnwindsAfterExceptions(){var owner=UUID.randomUUID();var victim=UUID.randomUUID();assertFalse(DamageContext.active());try(var first=DamageContext.enter(owner,victim,"burn")){assertEquals("burn",DamageContext.current().source());assertThrows(IllegalStateException.class,()->{try(var nested=DamageContext.enter(owner,victim,"thorns")){assertEquals("thorns",DamageContext.current().source());throw new IllegalStateException();}});assertEquals("burn",DamageContext.current().source());}assertFalse(DamageContext.active());}
 @Test void allPetsAndActionsShareOneOwnerVictimBudget(){var b=new BonusBudget();var o=UUID.randomUUID();var v=UUID.randomUUID();assertEquals(3,b.take(o,v,100,3,4,1000));assertEquals(1,b.take(o,v,101,3,4,1000));assertEquals(0,b.take(o,v,102,3,4,1000));assertEquals(4,b.take(o,v,1100,4,4,1000));}
 @Test void budgetRejectsNonfiniteAndNegativeInputs(){var b=new BonusBudget();var o=UUID.randomUUID();var v=UUID.randomUUID();assertThrows(IllegalArgumentException.class,()->b.take(o,v,0,Double.NaN,4,1000));assertThrows(IllegalArgumentException.class,()->b.take(o,v,0,-1,4,1000));}
}
