package com.abyssaldominion.pets.listener;

import com.abyssaldominion.pets.effect.EffectType;
import com.abyssaldominion.pets.pet.*;
import com.abyssaldominion.pets.protection.PetActionEvent;
import com.abyssaldominion.pets.skill.DamageContext;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;

/** Modifiers at HIGH; XP/procs observe final accepted outcomes at MONITOR. */
public final class CombatListener implements Listener {
    private record Credit(UUID owner,long at){}
    private final PetService service;private final Map<UUID,Credit> credits=new HashMap<>();
    public CombatListener(PetService service){this.service=service;}
    @EventHandler(priority=EventPriority.HIGH,ignoreCancelled=true)
    public void modify(EntityDamageEvent event){
        if(!Double.isFinite(event.getDamage())||event.getDamage()<=0)return;
        if(event instanceof EntityDamageByEntityEvent hit&&!DamageContext.active()&&event.getCause()!=EntityDamageEvent.DamageCause.THORNS){
            Player attacker=attacker(hit);
            if(attacker!=null&&hit.getEntity() instanceof LivingEntity target)service.skills().prepareHit(hit,attacker,target,hit.getDamager() instanceof Projectile?Trigger.ARROW_ATTACK:Trigger.MELEE_ATTACK);
        }
        if(!(event.getEntity() instanceof Player victim)||!service.baseEligible(victim))return;
        if(event.getCause()==EntityDamageEvent.DamageCause.FALL&&service.skills().flight().consumeFallGrace(victim)){event.setCancelled(true);return;}
        if(!service.skills().protection().allows(victim,victim,PetActionEvent.Action.HEAL))return;
        var effects=service.effects();double cap=service.settings().number("balance.reduction-cap",.35);
        double reduction=effects.value(victim,EffectType.DAMAGE_REDUCTION)+service.skills().wardReduction(victim);
        if(event.getCause()==EntityDamageEvent.DamageCause.FALL)reduction+=effects.value(victim,EffectType.FALL_DAMAGE_REDUCTION);
        if(Set.of("FIRE","FIRE_TICK","LAVA","HOT_FLOOR").contains(event.getCause().name()))reduction+=effects.value(victim,EffectType.FIRE_RESISTANCE);
        if(event instanceof EntityDamageByEntityEvent&&ThreadLocalRandom.current().nextDouble()<Math.min(.15,effects.value(victim,EffectType.DODGE_CHANCE))){event.setCancelled(true);return;}
        event.setDamage(event.getDamage()*(1-Math.clamp(reduction,0,cap)));
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void observe(EntityDamageEvent event){
        if(event instanceof EntityDamageByEntityEvent hit)service.skills().finishHit(hit);
        if(event.isCancelled()||event.getFinalDamage()<=0)return;
        Player attacker=event instanceof EntityDamageByEntityEvent hit?attacker(hit):null;
        Player victim=event.getEntity() instanceof Player p?p:null;
        service.skills().recordCombat(attacker);service.skills().recordCombat(victim);
        if(DamageContext.active()||event.getCause()==EntityDamageEvent.DamageCause.THORNS||!(event.getEntity() instanceof LivingEntity target))return;
        double applied=Math.min(event.getFinalDamage(),target.getHealth());if(applied<=0)return;
        boolean source=!(service.skills().summons().tagged(target))&&(!service.settings().bool("anti-farming.ignore-spawner-mobs",true)||!target.getScoreboardTags().contains("abyssalpets_spawner"));
        if(attacker!=null&&source&&service.skills().protection().allows(attacker,target,PetActionEvent.Action.DAMAGE)){
            if(credits.size()>=16384)credits.entrySet().removeIf(e->service.now()-e.getValue().at()>10000);
            if(credits.size()<16384)credits.put(target.getUniqueId(),new Credit(attacker.getUniqueId(),service.now()));
            Trigger trigger=((EntityDamageByEntityEvent)event).getDamager() instanceof Projectile?Trigger.ARROW_ATTACK:Trigger.MELEE_ATTACK;
            service.plugin().getServer().getScheduler().runTask(service.plugin(),()->{
                if(event.isCancelled())return;service.grantTrigger(attacker,trigger,applied);
                if(!target.isDead())service.skills().trigger(attacker,trigger,target);
            });
        }
        LivingEntity aggressor = null;
        if (event instanceof EntityDamageByEntityEvent hit) {
            if (hit.getDamager() instanceof Projectile shot && shot.getShooter() instanceof LivingEntity shooter) aggressor = shooter;
            else if (hit.getDamager() instanceof LivingEntity living) aggressor = living;
        }
        final LivingEntity sourceEntity = aggressor;
        if(victim!=null)service.plugin().getServer().getScheduler().runTask(service.plugin(),()->{
            if(event.isCancelled())return;service.grantTrigger(victim,Trigger.TAKE_DAMAGE,applied);service.skills().trigger(victim,Trigger.TAKE_DAMAGE,sourceEntity);
        });
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void death(EntityDeathEvent event){
        var entity=event.getEntity();Credit credit=credits.remove(entity.getUniqueId());
        if(entity instanceof Player p){service.skills().clear(p);service.effects().cleanup(p);if(service.displays()!=null)service.displays().removeAll(p);}
        if(DamageContext.active()||service.skills().summons().tagged(entity)||credit==null||service.now()-credit.at()>10000)return;
        Player killer=entity.getKiller();if(killer==null||!killer.getUniqueId().equals(credit.owner()))return;
        Trigger trigger=entity instanceof Player?Trigger.PLAYER_KILL:Trigger.MOB_KILL;
        service.grantTrigger(killer,trigger,1);service.skills().trigger(killer,trigger,null);
    }
    private Player attacker(EntityDamageByEntityEvent event){
        if(event.getDamager() instanceof Player p)return p;
        if(event.getDamager() instanceof Projectile projectile&&projectile.getShooter() instanceof Player p)return p;
        return null;
    }
}
