package com.abyssaldominion.pets.data;
import com.abyssaldominion.pets.pet.*;import java.util.*;import org.bukkit.configuration.file.YamlConfiguration;import org.junit.jupiter.api.Test;import static org.junit.jupiter.api.Assertions.*;
class CorruptProfileTest {
 private PlayerProfile profile(){var p=new PlayerProfile(UUID.randomUUID(),"Test");p.addPet("azrath",3,1);return p;}
 @Test void textualXpCannotSilentlyBecomeZero()throws Exception{var row=ProfileCodec.snapshot(profile());var y=new YamlConfiguration();y.loadFromString(row.data());y.set("pets.azrath.xp","corrupt");assertThrows(IllegalArgumentException.class,()->ProfileCodec.read(new Ledger.ProfileRow(row.uuid(),row.revision(),y.saveToString())));}
 @Test void nonBooleanPreferenceRejects()throws Exception{var row=ProfileCodec.snapshot(profile());var y=new YamlConfiguration();y.loadFromString(row.data());y.set("tiering.preference","false");assertThrows(IllegalArgumentException.class,()->ProfileCodec.read(new Ledger.ProfileRow(row.uuid(),row.revision(),y.saveToString())));}
 @Test void truncatedSchemaTwoCannotResetOwnershipOrCooldowns() throws Exception {
  var row=ProfileCodec.snapshot(profile());
  for(String required:List.of("pets","active","cooldowns","tiering","session-open","owner-rescue-until")){
   var y=new YamlConfiguration();y.loadFromString(row.data());y.set(required,null);
   String truncated=y.saveToString();
   assertThrows(IllegalArgumentException.class,()->ProfileCodec.read(new Ledger.ProfileRow(row.uuid(),row.revision(),truncated)),required);
  }
 }
 @Test void literalCooldownKeysRoundTrip()throws Exception{var p=profile();p.cooldowns().put("custom.main/skill",123456L);assertEquals(123456L,ProfileCodec.read(ProfileCodec.snapshot(p)).cooldownUntil("custom.main/skill"));}
}
