package com.abyssaldominion.pets.skill;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class PetSkillTest {
 private PetSkill load(String action,String trigger,int cooldown) {
  var y=new YamlConfiguration();y.set("type",action);y.set("trigger",trigger);y.set("cooldown-seconds",cooldown);y.set("amount",1);y.set("amount-max",3);return PetSkill.load(y,"strike",5,15,25,60,Logger.getAnonymousLogger(),"test");
 }
 @Test void amountAndProbabilityHaveExactTierEndpoints(){var s=load("damage","melee_attack",22);assertEquals(1,s.amountAt(1,60));assertEquals(3,s.amountAt(60,60));assertEquals(5,s.chanceAt(1,60));assertEquals(15,s.chanceAt(60,60));}
 @Test void unknownActionsRejectRatherThanFallBack(){assertThrows(IllegalArgumentException.class,()->load("not_an_action","melee_attack",22));}
 @Test void resurrectionIsAutomaticAndNeverHasShortCooldown(){assertThrows(IllegalArgumentException.class,()->load("resurrect","resurrect",299));var s=load("resurrect","resurrect",300);assertEquals(SkillAction.RESURRECT,s.action());assertFalse(s.manual());}
 @Test void manualSkillSharesTheSameDefinitionAndRejectsUnknownTrigger(){assertTrue(load("summon","manual",35).manual());assertThrows(IllegalArgumentException.class,()->load("damage","not_a_trigger",22));}
 @Test void nonfiniteAndUnboundedActionsReject(){var y=new YamlConfiguration();y.set("type","aoe");y.set("trigger","melee_attack");y.set("radius",5);assertThrows(IllegalArgumentException.class,()->PetSkill.load(y,"aoe",5,15,25,60,Logger.getAnonymousLogger(),"test"));y.set("radius",3);y.set("amount",Double.NaN);assertThrows(IllegalArgumentException.class,()->PetSkill.load(y,"aoe",5,15,25,60,Logger.getAnonymousLogger(),"test"));}
}
