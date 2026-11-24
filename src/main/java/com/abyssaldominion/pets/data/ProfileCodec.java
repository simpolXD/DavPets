package com.abyssaldominion.pets.data;

import com.abyssaldominion.pets.pet.*;
import java.util.*;
import org.yaml.snakeyaml.*;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/** Safe, typed schema-2 YAML. Literal cooldown keys are never interpreted as configuration paths. */
public final class ProfileCodec {
 public static final int SCHEMA=2;private ProfileCodec(){}
 public static Ledger.ProfileRow snapshot(PlayerProfile p){
  var root=new LinkedHashMap<String,Object>();root.put("schema-version",SCHEMA);root.put("name",p.name());root.put("hidden",p.hidden());
  var tiering=new LinkedHashMap<String,Object>();tiering.put("preference",p.tieringPreference());if(p.adminTieringOverride()!=null)tiering.put("admin-override",p.adminTieringOverride());root.put("tiering",tiering);
  root.put("session-open",p.sessionOpen());root.put("owner-rescue-until",p.azrathRescueExpiry());root.put("cooldowns",new LinkedHashMap<>(p.cooldowns()));root.put("active",p.activePetIds());
  var pets=new LinkedHashMap<String,Object>();
  for(var entry:p.pets().entrySet()){
   PlayerProfile.requireId(entry.getKey());var d=entry.getValue();var state=new LinkedHashMap<String,Object>();
   state.put("tier",d.tier());state.put("xp",d.xp());state.put("instance-id",d.instanceId().toString());state.put("rescue-until",d.rescueCooldownExpiry());state.put("cooldowns",new LinkedHashMap<>(d.cooldowns()));state.put("claims",new ArrayList<>(d.claims()));pets.put(entry.getKey(),state);
  }
  root.put("pets",pets);var options=new DumperOptions();options.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);String yaml=new Yaml(options).dump(root);
  if(yaml.length()>4_000_000)throw new IllegalArgumentException("Oversized profile");return new Ledger.ProfileRow(p.uuid(),p.revision(),yaml);
 }
 public static PlayerProfile read(Ledger.ProfileRow row){
  if(row.revision()<0||row.data()==null||row.data().length()>4_000_000)throw new IllegalArgumentException("Invalid profile snapshot");
  var options=new LoaderOptions();options.setAllowDuplicateKeys(false);options.setMaxAliasesForCollections(16);options.setNestingDepthLimit(32);options.setCodePointLimit(4_000_000);
  Map<?,?> y=map(new Yaml(new SafeConstructor(options)).load(row.data()),"profile");
  if(integer(y.get("schema-version"),"schema-version",1,100)!=SCHEMA)throw new IllegalArgumentException("Unmigrated profile: use stopped-server tools/migrate.py");
  requireFields(y, "profile", "pets", "active", "cooldowns", "tiering", "session-open", "owner-rescue-until");
  String name=string(y.getOrDefault("name",null),"Unknown","name",128);var p=new PlayerProfile(row.uuid(),name);
  p.hidden(bool(y.get("hidden"),false,"hidden"));var t=optionalMap(y.get("tiering"),"tiering");p.tieringPreference(bool(t.get("preference"),true,"tiering.preference"));
  Object override=t.get("admin-override");if(override!=null&&!(override instanceof Boolean))throw new IllegalArgumentException("Invalid administrator override");p.adminTieringOverride((Boolean)override);
  p.sessionOpen(bool(y.get("session-open"),false,"session-open"));p.azrathRescueExpiry(timestamp(y.get("owner-rescue-until"),"owner-rescue-until"));p.cooldowns().putAll(cooldowns(y.get("cooldowns")));
  var pets=optionalMap(y.get("pets"),"pets");if(pets.size()>1024)throw new IllegalArgumentException("Too many pets");
  for(var entry:pets.entrySet()){
   if(!(entry.getKey() instanceof String id))throw new IllegalArgumentException("Invalid pet ID");PlayerProfile.requireId(id);var state=map(entry.getValue(),"pet "+id);
   int tier=integer(state.get("tier"),"tier",1,1000);Object raw=state.get("xp");if(!(raw instanceof Number xp)||!Double.isFinite(xp.doubleValue()))throw new IllegalArgumentException("Invalid numeric pet XP");
   UUID instance=UUID.fromString(string(state.get("instance-id"),null,"instance-id",36));var d=p.addPet(id,tier,xp.doubleValue(),instance,timestamp(state.get("rescue-until"),"rescue-until"));d.cooldowns().putAll(cooldowns(state.get("cooldowns")));
   for(Object claim:list(state.get("claims"),"claims",4096)){String c=string(claim,null,"claim",160);if(c.isBlank()||c.chars().anyMatch(Character::isISOControl))throw new IllegalArgumentException("Invalid claim");d.claims().add(c);}
  }
  for(Object raw:list(y.get("active"),"active",1024)){String id=string(raw,null,"active ID",64);PlayerProfile.requireId(id);if(p.hasPet(id))p.activate(id);}
  p.restoreRevision(row.revision());p.ready(false);return p;
 }
 private static void requireFields(Map<?, ?> values, String name, String... keys) {
  for (String key : keys) if (!values.containsKey(key) || values.get(key) == null)
   throw new IllegalArgumentException("Incomplete " + name + ": missing " + key);
 }
 private static Map<String,Long> cooldowns(Object raw){var values=optionalMap(raw,"cooldowns");if(values.size()>1024)throw new IllegalArgumentException("Too many cooldowns");var result=new LinkedHashMap<String,Long>();for(var e:values.entrySet()){if(!(e.getKey() instanceof String k)||!k.matches("[a-z0-9_/:.-]{1,128}"))throw new IllegalArgumentException("Invalid cooldown key");result.put(k,timestamp(e.getValue(),k));}return result;}
 private static long timestamp(Object raw,String name){if(raw==null)return 0;if(!(raw instanceof Number n)||!Double.isFinite(n.doubleValue())||n.doubleValue()!=n.longValue()||n.longValue()<0)throw new IllegalArgumentException("Invalid timestamp: "+name);return n.longValue();}
 private static int integer(Object raw,String name,int min,int max){if(!(raw instanceof Number n)||!Double.isFinite(n.doubleValue())||n.doubleValue()!=n.longValue()||n.longValue()<min||n.longValue()>max)throw new IllegalArgumentException("Invalid integer: "+name);return n.intValue();}
 private static boolean bool(Object raw,boolean fallback,String name){if(raw==null)return fallback;if(!(raw instanceof Boolean b))throw new IllegalArgumentException("Invalid boolean: "+name);return b;}
 private static String string(Object raw,String fallback,String name,int max){if(raw==null&&fallback!=null)return fallback;if(!(raw instanceof String s)||s.length()>max)throw new IllegalArgumentException("Invalid string: "+name);return s;}
 private static Map<?,?> map(Object raw,String name){if(!(raw instanceof Map<?,?> m))throw new IllegalArgumentException("Expected mapping: "+name);return m;}
 private static Map<?,?> optionalMap(Object raw,String name){return raw==null?Map.of():map(raw,name);}
 private static List<?> list(Object raw,String name,int max){if(raw==null)return List.of();if(!(raw instanceof List<?> l)||l.size()>max)throw new IllegalArgumentException("Invalid list: "+name);return l;}
}
