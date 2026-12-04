package com.abyssaldominion.pets.skill;

import com.abyssaldominion.pets.pet.*;
import java.util.*;
import java.util.logging.Logger;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.potion.PotionEffectType;

/** Immutable numeric definition; registry-backed Bukkit values resolve only in a running server. */
public final class PetSkill {
    private final boolean enabled;
    private final String id,name,description,trigger;
    private final boolean manual;
    private final double minChance,maxChance,amount,amountMax,drainFraction,ward,wardMax;
    private final int cooldownSeconds,durationTicks,amplifier,maxTargets;
    private final double radius;
    private final SkillAction action;
    private final SkillTarget target;
    private final String potionName;
    private final String message,particleName,sound;

    public PetSkill(boolean enabled,String id,String name,String description,Trigger trigger,
            double minChance,double maxChance,int cooldownSeconds,SkillAction action,SkillTarget target,
            String potionName,int durationTicks,int amplifier,double amount,double amountMax,double drainFraction,
            String message,String particleName,String sound,boolean manual,double radius,int maxTargets,
            double ward,double wardMax){
        this.enabled=enabled;this.id=id;this.name=name;this.description=description;this.trigger=trigger!=null?trigger.name():"";
        this.manual=manual;this.minChance=minChance;this.maxChance=maxChance;this.cooldownSeconds=cooldownSeconds;
        this.action=action;this.target=target;this.potionName=potionName;this.durationTicks=durationTicks;this.amplifier=amplifier;
        this.amount=amount;this.amountMax=amountMax;this.drainFraction=drainFraction;this.message=message;
        this.particleName=particleName;this.sound=sound;this.radius=radius;this.maxTargets=maxTargets;
        this.ward=ward;this.wardMax=wardMax;
    }
    public static PetSkill disabled(){return new PetSkill(false,"","","",null,0,0,25,SkillAction.DAMAGE,SkillTarget.SELF,"",60,0,0,0,0,"","","",false,3,5,0,0);}
    public static PetSkill load(ConfigurationSection s,double min,double max,int cooldown,int maxTier,Logger log,String pet){
        return load(s,s==null?"main":s.getString("id","main"),min,max,cooldown,maxTier,log,pet);
    }
    public static PetSkill load(ConfigurationSection s,String key,double min,double max,int cooldown,int maxTier,Logger log,String pet){
        if(s==null||!s.getBoolean("enabled",true))return disabled();
        if(key==null||!key.matches("[a-z0-9_]{1,64}"))throw new IllegalArgumentException(pet+": invalid skill ID");
        String kind=s.getString("type",s.getString("action",""));
        SkillAction action=SkillAction.byId(kind);
        if(action==null)throw new IllegalArgumentException(pet+"/"+key+": unsupported skill action '"+kind+"'");
        String rawTrigger=s.getString("trigger","melee_attack");
        boolean manual=s.getBoolean("manual",false)||rawTrigger.equals("manual");
        Trigger trigger=Trigger.byId(rawTrigger);
        if(trigger==null&&!rawTrigger.equals("manual")&&!(action==SkillAction.RESURRECT&&rawTrigger.equals("resurrect")))
            throw new IllegalArgumentException(pet+"/"+key+": unknown trigger '"+rawTrigger+"'");
        if(action==SkillAction.RESURRECT&&manual)throw new IllegalArgumentException("Resurrection is automatic, not a manual skill");
        double low=number(s,"chance.min",min,0,100),high=number(s,"chance.max",max,0,100);
        if(low>high)throw new IllegalArgumentException(pet+"/"+key+": minimum probability exceeds maximum");
        int cd=integer(s,"cooldown-seconds",action==SkillAction.RESURRECT?300:cooldown,action==SkillAction.RESURRECT?300:1,86400);
        int ticks=s.contains("duration-ticks")?integer(s,"duration-ticks",60,1,action==SkillAction.GOLEMS?600:200):(int)Math.round(number(s,"duration-seconds",3,.05,action==SkillAction.GOLEMS?30:10)*20);
        int amp=integer(s,"amplifier",0,0,1);
        double limit=action==SkillAction.RESURRECT?20:4;
        double amount=number(s,"amount",0,0,limit),top=number(s,"amount-max",amount,0,limit);
        if(top<amount)throw new IllegalArgumentException(pet+"/"+key+": amount-max must be at least amount");
        double radius=number(s,"radius",3,.1,4),ward=number(s,"ward",0,0,.35),wardMax=number(s,"ward-max",ward,0,.35);
        if(wardMax<ward)throw new IllegalArgumentException("ward-max must be at least ward");
        boolean self=Set.of(SkillAction.HEAL,SkillAction.FLIGHT,SkillAction.RESURRECT,SkillAction.WARD).contains(action);
        SkillTarget t=SkillTarget.byId(s.getString("target",self?"self":"enemy"));
        if(t==null||(self&&t!=SkillTarget.SELF))throw new IllegalArgumentException(pet+"/"+key+": invalid skill target");
        String potion=s.getString("effect",s.getString("potion","")).toLowerCase(Locale.ROOT);
        if(action==SkillAction.POTION&&!Set.of("glowing","darkness","weakness","slowness","speed","night_vision","regeneration","fire_resistance").contains(potion))
            throw new IllegalArgumentException("Unsupported potion '"+potion+"'");
        String particle=s.getString("particle","");
        if (!particle.isBlank()) {
            final Particle value;
            try { value = Particle.valueOf(particle.toUpperCase(Locale.ROOT)); }
            catch (IllegalArgumentException e) { throw new IllegalArgumentException(pet+"/"+key+": invalid particle '"+particle+"'",e); }
            if (value.getDataType()!=Void.class && !(value==Particle.DRAGON_BREATH && value.getDataType()==Float.class))
                throw new IllegalArgumentException(pet+"/"+key+": particle '"+particle+"' requires unsupported data");
        }
        String sound=s.getString("sound","");validateSound(sound);
        String name=s.getString("name",key),description=s.getString("description","");
        if(name.length()>128||description.length()>1024)throw new IllegalArgumentException("Oversized skill text");
        return new PetSkill(true,key,name,description,trigger,low,high,cd,action,t,potion,ticks,amp,amount,top,
                number(s,"drain-fraction",.25,0,.5),s.getString("message","%pet% — %skill%"),particle,sound,manual,
                (double)radius,integer(s,"max-targets",5,1,5),(double)ward,(double)wardMax);
    }
    public static double number(ConfigurationSection s,String key,double fallback,double min,double max){
        Object raw=s.get(key);double n;
        if(raw==null)n=fallback;else if(raw instanceof Number v)n=v.doubleValue();else throw new IllegalArgumentException(key+" must be numeric");
        if(!Double.isFinite(n)||n<min||n>max)throw new IllegalArgumentException(key+" must be finite and "+min+".."+max);
        return n;
    }
    private static int integer(ConfigurationSection s,String key,int fallback,int min,int max){
        double n=number(s,key,fallback,min,max);
        if(n!=Math.rint(n))throw new IllegalArgumentException(key+" must be an integer");
        return(int)n;
    }
    private static final class SoundSymbols {
        static final Set<String> VALUES = load();
        private static Set<String> load() {
            try (var stream = PetSkill.class.getResourceAsStream("/sound-symbols.txt")) {
                if (stream == null) throw new IllegalStateException("Missing exact-API sound validation resource");
                return new java.io.BufferedReader(new java.io.InputStreamReader(stream, java.nio.charset.StandardCharsets.UTF_8))
                        .lines().filter(line -> !line.isBlank() && !line.startsWith("#"))
                        .collect(java.util.stream.Collectors.toUnmodifiableSet());
            } catch (java.io.IOException e) { throw new IllegalStateException("Cannot read sound symbols", e); }
        }
    }
    public static void validateSound(String sound){
        if (sound == null || sound.isBlank()) return;
        if (!SoundSymbols.VALUES.contains(sound.toUpperCase(Locale.ROOT)))
            throw new IllegalArgumentException("Unknown sound '"+sound+"'; use an exact target API Sound symbol");
    }
    public boolean enabled(){return enabled;}
    public String id(){return id;}
    public String name(){return name;}
    public String description(){return description;}
    public String trigger(){return trigger;}
    public boolean manual(){return manual;}
    public double minChance(){return minChance;}
    public double maxChance(){return maxChance;}
    public int cooldownSeconds(){return cooldownSeconds;}
    public SkillAction action(){return action;}
    public SkillTarget target(){return target;}
    public String potionName(){return potionName;}
    public int durationTicks(){return durationTicks;}
    public int amplifier(){return amplifier;}
    public double amount(){return amount;}
    public double amountMax(){return amountMax;}
    public double drainFraction(){return drainFraction;}
    public String message(){return message;}
    public String particleName(){return particleName;}
    public String sound(){return sound;}
    public double radius(){return radius;}
    public int maxTargets(){return maxTargets;}
    public double ward(){return ward;}
    public double wardMax(){return wardMax;}
    public double chanceAt(int tier,int maxTier){double f=maxTier<=1?0:Math.clamp((tier-1d)/(maxTier-1d),0,1);return minChance+(maxChance-minChance)*f;}
    public double amountAt(int tier,int maxTier){double f=maxTier<=1?0:Math.clamp((tier-1d)/(maxTier-1d),0,1);return amount+(amountMax-amount)*f;}
    public double wardAt(int tier,int maxTier){double f=maxTier<=1?0:Math.clamp((tier-1d)/(maxTier-1d),0,1);return ward+(wardMax-ward)*f;}
}
