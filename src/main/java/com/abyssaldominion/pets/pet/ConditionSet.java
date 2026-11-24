package com.abyssaldominion.pets.pet;
import java.util.*;import java.util.logging.Logger;import org.bukkit.entity.Player;
/** AND conditions; malformed/unknown rules fail candidate validation, including negated rules. */
public final class ConditionSet {
 @FunctionalInterface private interface Condition{boolean test(Player player,PlayerProfile profile,PetService service);}
 private final List<Condition> conditions;private ConditionSet(List<Condition> c){conditions=List.copyOf(c);}public static ConditionSet empty(){return new ConditionSet(List.of());}
 public static ConditionSet parse(List<String> entries,Logger log,String context){
  if(entries==null)return empty();if(entries.size()>32)throw new IllegalArgumentException(context+": too many conditions");var conditions=new ArrayList<Condition>();
  for(String entry:entries){if(entry==null||entry.isBlank())continue;if(entry.length()>256)throw new IllegalArgumentException(context+": condition too long");String rule=entry.trim();boolean negate=rule.startsWith("!");if(negate)rule=rule.substring(1);int colon=rule.indexOf(':');if(colon<1)throw new IllegalArgumentException(context+": expected type:value");String type=rule.substring(0,colon),value=rule.substring(colon+1);Condition c;
   switch(type){
    case "permission"->{if(!value.matches("[a-zA-Z0-9_.-]{1,128}"))throw new IllegalArgumentException(context+": invalid permission");c=(p,d,s)->p.hasPermission(value);}
    case "world"->{var worlds=List.of(value.split("\\|",-1));if(worlds.size()>16||worlds.stream().anyMatch(String::isBlank))throw new IllegalArgumentException(context+": invalid world condition");c=(p,d,s)->worlds.stream().anyMatch(w->w.equalsIgnoreCase(p.getWorld().getName()));}
    case "min-tier","min-pet-tier","min-level","min-pet-level","max-tier","max-pet-tier","max-level","max-pet-level"->{if(type.contains("level"))log.warning("Deprecated "+type+"; use Tier conditions");String[] parts=value.split(":",-1);if(parts.length!=2)throw new IllegalArgumentException(context+": expected min-tier:<pet>:<n>");PlayerProfile.requireId(parts[0]);int tier;try{tier=Integer.parseInt(parts[1]);}catch(NumberFormatException e){throw new IllegalArgumentException(context+": invalid Tier",e);}if(tier<1||tier>1000)throw new IllegalArgumentException(context+": Tier outside 1..1000");boolean minimum=type.startsWith("min");c=(p,d,s)->{var pet=d==null?null:d.pet(resolve(parts[0],s));return pet!=null&&(minimum?pet.tier()>=tier:pet.tier()<=tier);};}
    case "has-pet","missing-pet"->{PlayerProfile.requireId(value);boolean has=type.equals("has-pet");c=(p,d,s)->(d!=null&&d.hasPet(resolve(value,s)))==has;}
    default->throw new IllegalArgumentException(context+": unsupported condition "+type);
   }
   Condition positive=c;conditions.add(negate?(p,d,s)->!positive.test(p,d,s):positive);
  }return new ConditionSet(conditions);
 }
 private static String resolve(String id,PetService service){return service==null?id:service.petManager().resolveId(id);}
 public boolean test(Player p,PlayerProfile d,PetService s){for(var c:conditions)if(!c.test(p,d,s))return false;return true;}public boolean isEmpty(){return conditions.isEmpty();}
}
