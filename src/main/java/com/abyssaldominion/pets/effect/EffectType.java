package com.abyssaldominion.pets.effect;
import java.util.*;import org.bukkit.*;import org.bukkit.attribute.*;import org.bukkit.potion.PotionEffectType;
/** Registry-backed types are resolved lazily, never while formatting a number in a unit test. */
public enum EffectType {
 DAMAGE_MULTIPLIER,ARROW_DAMAGE_MULTIPLIER,DAMAGE_REDUCTION,FALL_DAMAGE_REDUCTION,DODGE_CHANCE,FIRE_RESISTANCE,SELF_HEAL,
 ARMOR,ATTACK_SPEED,MOVEMENT_SPEED,KNOCKBACK_RESISTANCE,LUCK,BLOCK_REACH,MINING_SPEED,SAFE_FALL,
 NIGHT_VISION,WATER_BREATHING,HASTE,JUMP_BOOST,DOLPHINS_GRACE,PET_XP_MULTIPLIER,
 MAX_HEALTH,ATTACK_DAMAGE,REGENERATION,SPEED,RESISTANCE,ABSORPTION,STRENGTH,LIFESTEAL,CRITICAL_CHANCE,CRITICAL_DAMAGE,THORNS_CHANCE,THORNS_DAMAGE,FORTUNE,FIRE_ASPECT,POISON_CHANCE,POISON_AMPLIFIER,XP_MULTIPLIER;
 public enum Category{ATTRIBUTE,POTION,EVENT}public enum Stacking{ADD,MULTIPLY,MAX}
 public String key(){return name().toLowerCase(Locale.ROOT);}public String display(){return key().replace('_',' ');}
 public String suffix(){return "%";}public boolean supported(){return this==MAX_HEALTH||ordinal()<=PET_XP_MULTIPLIER.ordinal();}
 public Stacking stacking(){return this==DAMAGE_MULTIPLIER||this==ARROW_DAMAGE_MULTIPLIER||this==PET_XP_MULTIPLIER||this==XP_MULTIPLIER?Stacking.MULTIPLY:Stacking.ADD;}
 public double defaultValue(){return stacking()==Stacking.MULTIPLY?1:0;}
 public Category category(){return switch(this){case MAX_HEALTH,ARMOR,ATTACK_SPEED,MOVEMENT_SPEED,KNOCKBACK_RESISTANCE,LUCK,BLOCK_REACH,MINING_SPEED,SAFE_FALL->Category.ATTRIBUTE;case NIGHT_VISION,WATER_BREATHING,HASTE,JUMP_BOOST,DOLPHINS_GRACE->Category.POTION;default->Category.EVENT;};}
 public Attribute attribute(){String id=switch(this){case MAX_HEALTH->"max_health";case ARMOR->"armor";case ATTACK_SPEED->"attack_speed";case MOVEMENT_SPEED->"movement_speed";case KNOCKBACK_RESISTANCE->"knockback_resistance";case LUCK->"luck";case BLOCK_REACH->"block_interaction_range";case MINING_SPEED->"block_break_speed";case SAFE_FALL->"safe_fall_distance";default->null;};return id==null?null:Registry.ATTRIBUTE.get(NamespacedKey.minecraft(id));}
 public AttributeModifier.Operation operation(){return this==ATTACK_SPEED||this==MOVEMENT_SPEED||this==MINING_SPEED?AttributeModifier.Operation.ADD_SCALAR:AttributeModifier.Operation.ADD_NUMBER;}
 public PotionEffectType potion(){return category()==Category.POTION?Registry.MOB_EFFECT.get(NamespacedKey.minecraft(key())):null;}
 public String format(double n){
  if(this==MAX_HEALTH)return "+"+formatNumber(n/2.0)+" hearts";
  if(this==MOVEMENT_SPEED||this==ATTACK_SPEED||this==MINING_SPEED)return "+"+formatNumber(n*100.0)+"%";
  if(this==DAMAGE_REDUCTION||this==FALL_DAMAGE_REDUCTION||this==FIRE_RESISTANCE||this==DODGE_CHANCE||this==KNOCKBACK_RESISTANCE)return formatNumber(n*100.0)+"%";
  return stacking()==Stacking.MULTIPLY?"+"+formatNumber((n-1.0)*100.0)+"%":formatNumber(n);
 }
 public static String formatNumber(double n){if(!Double.isFinite(n))throw new IllegalArgumentException("Nonfinite display number");return java.math.BigDecimal.valueOf(n).setScale(2,java.math.RoundingMode.HALF_UP).stripTrailingZeros().toPlainString();}
 public static EffectType byKey(String key){if(key==null)return null;try{return valueOf(key.toUpperCase(Locale.ROOT));}catch(IllegalArgumentException e){return null;}}
}
