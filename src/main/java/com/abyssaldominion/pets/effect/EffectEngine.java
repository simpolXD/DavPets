package com.abyssaldominion.pets.effect;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import com.abyssaldominion.pets.config.Settings;
import com.abyssaldominion.pets.pet.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.attribute.*;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffect;

/** Bounded pet-only totals. No base attributes, absorption, or permanent health are granted. */
public final class EffectEngine {
    private final AbyssalPetsPlugin plugin;private final PetService service;private final Settings settings;
    private final Map<EffectType,NamespacedKey> keys=new EnumMap<>(EffectType.class);
    private final Map<UUID,Long> nextHeal=new HashMap<>();
    public EffectEngine(AbyssalPetsPlugin plugin,PetService service,Settings settings){this.plugin=plugin;this.service=service;this.settings=settings;for(var type:EffectType.values())keys.put(type,AbyssalPetsPlugin.compatibilityKey("pet_"+type.key()));}
    private EnumMap<EffectType,Double> compute(Player player){
        var totals=new EnumMap<EffectType,Double>(EffectType.class);
        for(Pet pet:service.activePets(player)){
            var data=service.petData(player,pet);if(data==null)continue;var vars=pet.effectVariables(data.tier());
            for(PetEffect effect:pet.effects()){
                double value=effect.value().eval(vars);if(!Double.isFinite(value))continue;
                totals.merge(effect.type(),value,(a,b)->switch(effect.type().stacking()){case ADD->a+b;case MAX->Math.max(a,b);case MULTIPLY->a*b;});
            }
        }
        totals.replaceAll((type,value)->cap(type,value));return totals;
    }
    private double cap(EffectType type,double value){
        double max=switch(type){
            case DAMAGE_MULTIPLIER,ARROW_DAMAGE_MULTIPLIER->1+settings.number("balance.passive-damage-cap",.30);
            case DAMAGE_REDUCTION,FIRE_RESISTANCE,FALL_DAMAGE_REDUCTION->settings.number("balance.reduction-cap",.35);
            case DODGE_CHANCE->settings.number("balance.dodge-cap",.15);
            case MOVEMENT_SPEED->settings.number("balance.movement-cap",.25);
            case MAX_HEALTH->20;case ARMOR->4;case KNOCKBACK_RESISTANCE->.20;case ATTACK_SPEED,MINING_SPEED->.15;case SAFE_FALL->3;case PET_XP_MULTIPLIER->2;
            default->1;
        };return Math.clamp(value,type.defaultValue(),max);
    }
    public double value(Player player,EffectType type){return compute(player).getOrDefault(type,type.defaultValue());}
    public void invalidate(Player p){}public void invalidateAll(){} // Eligibility is deliberately not cached across operations.
    public void apply(Player p){applyAttributes(p);applyPotions(p);}
    public void applyAttributes(Player p){
        var totals=compute(p);
        for(var type:EffectType.values()){
            if(type.category()!=EffectType.Category.ATTRIBUTE)continue;Attribute attribute=type.attribute();if(attribute==null)continue;
            var instance=p.getAttribute(attribute);if(instance==null)continue;var key=keys.get(type);
            double amount=totals.getOrDefault(type,0d);var old=instance.getModifier(key);
            if(old!=null&&Math.abs(old.getAmount()-amount)<.000001)continue;
            if(old!=null)instance.removeModifier(key);
            if(amount>.000001)instance.addTransientModifier(new AttributeModifier(key,amount,type.operation()));
            if(type==EffectType.MAX_HEALTH && p.getHealth()>instance.getValue())p.setHealth(instance.getValue());
        }
    }
    public void applyPotions(Player p){
        if(!service.baseEligible(p))return;var totals=compute(p);
        for(var type:EffectType.values())if(type.category()==EffectType.Category.POTION&&totals.getOrDefault(type,0d)>0){
            var potion=type.potion();if(potion==null)continue;int amplifier=Math.min(1,Math.max(0,(int)Math.floor(totals.get(type))-1));var old=p.getPotionEffect(potion);
            if(old==null||old.getAmplifier()<amplifier||old.getAmplifier()==amplifier&&old.getDuration()<80)
                p.addPotionEffect(new PotionEffect(potion,260,amplifier,true,false,true));
        }
    }
    public void refreshPotions(){
        for(Player p:plugin.getServer().getOnlinePlayers()){
            apply(p);if(!service.baseEligible(p))continue;
            if(service.now()>=nextHeal.getOrDefault(p.getUniqueId(),0L)){
                nextHeal.put(p.getUniqueId(),service.now()+10000);double hp=value(p,EffectType.SELF_HEAL);if(hp>0)service.skills().heal(p,hp);
            }
        }
    }
    public void clearAttributes(Player p){
        for(var type:EffectType.values())if(type.category()==EffectType.Category.ATTRIBUTE){var attr=type.attribute();if(attr==null)continue;var instance=p.getAttribute(attr);if(instance!=null&&instance.getModifier(keys.get(type))!=null){instance.removeModifier(keys.get(type));if(type==EffectType.MAX_HEALTH && p.getHealth()>instance.getValue())p.setHealth(instance.getValue());}}
    }
    /** Remove only the old plugin's named persistent bonuses, never lifesteal's base maximum. */
    public void recoverLegacyAttributes(Player p){
        for(String id:List.of("max_health","attack_damage")){
            var attr=Registry.ATTRIBUTE.get(NamespacedKey.minecraft(id));if(attr==null)continue;var instance=p.getAttribute(attr);var key=AbyssalPetsPlugin.compatibilityKey("pet_"+id);
            if(instance!=null&&instance.getModifier(key)!=null){instance.removeModifier(key);if(id.equals("max_health")&&p.getHealth()>instance.getValue())p.setHealth(Math.max(.01,instance.getValue()));}
        }
    }
    public void cleanup(Player p){clearAttributes(p);nextHeal.remove(p.getUniqueId());}
    public NamespacedKey key(EffectType type){return keys.get(type);}public AbyssalPetsPlugin plugin(){return plugin;}
}
