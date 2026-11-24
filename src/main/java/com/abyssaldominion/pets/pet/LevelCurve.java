package com.abyssaldominion.pets.pet;
import com.abyssaldominion.pets.util.Expression;import java.util.*;import java.util.logging.Logger;import org.bukkit.configuration.ConfigurationSection;
/** Historical class name retained; values and canonical configuration are Tier based. */
public final class LevelCurve {
 private final int maxTier;private final long[] requirements;
 private LevelCurve(int maxTier,long[] requirements){this.maxTier=maxTier;this.requirements=requirements;}
 static LevelCurve fallback(){return new LevelCurve(1,new long[1]);}
 public static String key(ConfigurationSection s,String canonical,String legacy,Logger log){if(s.contains(legacy)){if(s.contains(canonical)){log.warning(canonical+" wins over deprecated "+legacy);return canonical;}log.warning("Deprecated "+legacy+"; use "+canonical);return legacy;}return canonical;}
 public static LevelCurve parse(ConfigurationSection s,Logger log,String id){
  String listKey=key(s,"tier-xp-requirements","level-xp-requirements",log);var list=s.getList(listKey,List.of());
  int inferred=list.isEmpty()?60:list.size()+(listKey.equals("tier-xp-requirements")?1:0);String maxKey=key(s,"max-tier","max-level",log);int max=s.getInt(maxKey,inferred);if(max<1||max>1000)throw new IllegalArgumentException(id+": max-tier must be 1..1000");
  long[] values=new long[max];
  if(!list.isEmpty()){
   if(list.size()<max-1||list.size()>1000)throw new IllegalArgumentException(id+": XP requirements must cover every nonmaximum Tier");
   for(int tier=1;tier<max;tier++){Object raw=list.get(tier-1);if(!(raw instanceof Number n)||!Double.isFinite(n.doubleValue())||n.doubleValue()!=n.longValue()||n.longValue()<1||n.longValue()>9_000_000_000_000_000L)throw new IllegalArgumentException(id+": invalid Tier XP requirement "+tier);values[tier]=n.longValue();}
  }else{
   String f=key(s,"tier-xp-formula","xp-formula",log);Expression formula=Expression.parseSafe(s.getString(f,"50 * %tier% ^ 1.6"),50,log,id+" XP curve");
   for(int tier=1;tier<max;tier++){double value=formula.eval(tier);if(value<1||value>9e15)throw new IllegalArgumentException(id+": XP curve outside 1..9e15 at Tier "+tier);values[tier]=Math.round(value);}
  }return new LevelCurve(max,values);
 }
 public long requiredXp(int tier){if(tier<1||tier>1000)throw new IllegalArgumentException("Invalid Tier");return tier>=maxTier?0:requirements[tier];}
 public int maxTier(){return maxTier;}@Deprecated public int maxLevel(){return maxTier;}public boolean isMaxTier(int tier){return tier>=maxTier;}@Deprecated public boolean isMaxLevel(int tier){return isMaxTier(tier);}
}
