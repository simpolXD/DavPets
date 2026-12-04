package com.abyssaldominion.pets.skill;
import java.util.Locale;
public enum SkillAction {
 DISINTEGRATE,SUPPRESS_FIRE,CRIPPLE,THUNDER,GOLEMS,SIPHON,POTION,DAMAGE,HEAL,IGNITE,KNOCKBACK,LIGHTNING,DRAIN,AOE,SUMMON,FLIGHT,RESURRECT,WARD;
 public String id(){return name().toLowerCase(Locale.ROOT);}public static SkillAction byId(String value){if(value==null)return null;try{return valueOf(value.toUpperCase(Locale.ROOT));}catch(IllegalArgumentException e){return null;}}
}
