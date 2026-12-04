package com.abyssaldominion.pets.skill;

import com.abyssaldominion.pets.pet.*;
import com.abyssaldominion.pets.protection.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityResurrectEvent;

/** Native Paper virtual-totem flow. LOWEST opens the default no-item cancellation only;
 * later policy handlers can deny it. Ambiguous external LOWEST handlers fail closed. */
public final class ResurrectionController implements Listener {
    private record Reservation(Player player,PlayerProfile profile,Pet pet,PetData data,PetSkill skill,UUID token){}
    private final Map<EntityResurrectEvent,Reservation> reservations=new IdentityHashMap<>();
    private final Set<UUID> owners=new HashSet<>();
    private final PetService service;private final SkillManager skills;
    public ResurrectionController(PetService service,SkillManager skills){this.service=service;this.skills=skills;}
    @EventHandler(priority=EventPriority.LOWEST)
    public void begin(EntityResurrectEvent event){
        if(!(event.getEntity() instanceof Player player)||event.getHand()!=null||!event.isCancelled()
                ||!service.settings().skillsEnabled()||owners.contains(player.getUniqueId()))return;
        var cause=player.getLastDamageCause();
        if(cause!=null&&Set.of("VOID","KILL","SUICIDE").contains(cause.getCause().name()))return;
        // Another LOWEST handler's intentional cancellation is indistinguishable from Paper's
        // initial cancellation. Without an explicit policy adapter do not override it.
        for(var listener:EntityResurrectEvent.getHandlerList().getRegisteredListeners())
            if(listener.getPlugin()!=service.plugin()&&listener.getPriority()==EventPriority.LOWEST
                    &&!skills.protection().hasAdapter(listener.getPlugin().getName()))return;
        var profile=service.profile(player);if(profile==null)return;
        for(Pet pet:service.petManager().all())for(PetSkill skill:pet.skills()){
            if(skill.action()!=SkillAction.RESURRECT||!service.rescueAvailable(player,pet)
                    ||!skills.protection().allows(player,player,PetActionEvent.Action.RESURRECT))continue;
            PetData data=profile.pet(pet.id());if(data==null||!service.beginTransaction(player))return;
            owners.add(player.getUniqueId());reservations.put(event,new Reservation(player,profile,pet,data,skill,service.transactionToken(player)));
            event.setCancelled(false);return;
        }
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void outcome(EntityResurrectEvent event){
        var r=reservations.remove(event);if(r==null)return;
        owners.remove(r.player().getUniqueId());
        // No event mutation here. Inspected Paper bytecode unconditionally performs the native
        // health=1 / death-protection branch after an accepted event; no inventory hand is present.
        try{if(!event.isCancelled())service.commitReservedRescue(r.profile(),r.pet(),r.data(),service.now()+r.skill().cooldownSeconds()*1000L);}
        finally{service.endTransaction(r.player(),r.token(),null);}
        if(event.isCancelled())return;
        service.plugin().getServer().getScheduler().runTask(service.plugin(),()->{
            var player=r.player();if(!player.isOnline()||player.isDead()||player.getHealth()<=0)return;
            player.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.REGENERATION,900,1));
            player.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.ABSORPTION,100,1));
            player.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.FIRE_RESISTANCE,800,0));
            double target=r.skill().amountAt(r.data().tier(),r.pet().maxTier());
            skills.heal(player,Math.max(0,target-player.getHealth()));
            skills.feedback(player,player,r.pet(),r.skill());
        });
    }
}
