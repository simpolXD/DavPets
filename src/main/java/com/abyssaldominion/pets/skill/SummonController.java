package com.abyssaldominion.pets.skill;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import com.abyssaldominion.pets.pet.*;
import com.abyssaldominion.pets.protection.PetActionEvent;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.persistence.PersistentDataType;

/** AI-disabled tagged spirits; the controller owns movement and every attributed attack. */
public final class SummonController implements Listener {
    private static final class Spirit {
        final Player owner;final Pet pet;final PetSkill skill;final Mob body;final long expiry;final LivingEntity target;long nextAttack;
        Spirit(Player owner,Pet pet,PetSkill skill,Mob body,long expiry,LivingEntity target){this.owner=owner;this.pet=pet;this.skill=skill;this.body=body;this.expiry=expiry;this.target=target;}
    }
    private final Map<UUID,Spirit> spirits=new LinkedHashMap<>();
    private final PetService service;private final SkillManager skills;
    private final NamespacedKey marker,ownerKey,expiryKey;
    public SummonController(PetService service,SkillManager skills){this.service=service;this.skills=skills;marker=AbyssalPetsPlugin.compatibilityKey("owned_entity");ownerKey=AbyssalPetsPlugin.compatibilityKey("spirit_owner");expiryKey=AbyssalPetsPlugin.compatibilityKey("spirit_expiry");}
    public boolean tagged(Entity entity){return "spirit".equals(entity.getPersistentDataContainer().get(marker,PersistentDataType.STRING));}
    public boolean canStart(Player p,LivingEntity target){return spirits.size()<service.settings().integer("summons.server-limit",64)
            &&spirits.values().stream().filter(s->s.owner.getUniqueId().equals(p.getUniqueId())).count()<service.settings().integer("summons.owner-limit",2)
            &&skills.protection().allows(p,target,PetActionEvent.Action.SUMMON);}
    public boolean start(Player owner,Pet pet,PetSkill skill,LivingEntity target){
        if(!canStart(owner,target))return false;int count=Math.min(skill.action()==SkillAction.GOLEMS?5:2,service.settings().integer("summons.owner-limit",5));long expiry=service.now()+skill.durationTicks()*50L;int made=0;
        for(int i=0;i<count&&spirits.size()<service.settings().integer("summons.server-limit",64);i++){
            if(spirits.values().stream().filter(s->s.owner.getUniqueId().equals(owner.getUniqueId())).count()>=count)break;
            var at=owner.getLocation().add(Math.cos(i*2*Math.PI/count)*1.6,0,Math.sin(i*2*Math.PI/count)*1.6);
            if(!at.getWorld().isChunkLoaded(at.getBlockX()>>4,at.getBlockZ()>>4))continue;
            Class<? extends Mob> species=skill.action()==SkillAction.GOLEMS?IronGolem.class:Wolf.class;
            Mob wolf=at.getWorld().spawn(at,species,w->{
                w.setAI(false);w.setInvulnerable(true);w.setCollidable(false);w.setPersistent(false);w.setCanPickupItems(false);
                if(w instanceof Wolf animal){animal.setTamed(false);animal.setBreed(false);}
                if(w instanceof IronGolem golem){golem.setPlayerCreated(true);golem.setTarget(target);}w.setSilent(true);w.setGlowing(true);
                w.customName(pet.nameComponent());w.setCustomNameVisible(true);
                w.getPersistentDataContainer().set(marker,PersistentDataType.STRING,"spirit");
                w.getPersistentDataContainer().set(ownerKey,PersistentDataType.STRING,owner.getUniqueId().toString());
                w.getPersistentDataContainer().set(expiryKey,PersistentDataType.LONG,expiry);
            });
            if(!wolf.isValid())continue;spirits.put(wolf.getUniqueId(),new Spirit(owner,pet,skill,wolf,expiry,target));made++;
        }
        return made>0;
    }
    public void tick(){
        for(var spirit:List.copyOf(spirits.values())){
            Player owner=spirit.owner;LivingEntity target=spirit.target;Mob wolf=spirit.body;
            if(service.now()>=spirit.expiry||!wolf.isValid()||!service.eligible(owner,spirit.pet)
                    ||!skills.protection().allows(owner,target,PetActionEvent.Action.DAMAGE)||!wolf.getWorld().equals(target.getWorld())){remove(wolf.getUniqueId());continue;}
            var at=wolf.getLocation();var delta=target.getLocation().toVector().subtract(at.toVector());
            if(delta.lengthSquared()<=3.1){
                if(service.now()>=spirit.nextAttack){spirit.nextAttack=service.now()+1000;PetData data=service.petData(owner,spirit.pet);
                    if(data!=null)skills.damage(owner,target,spirit.skill.amountAt(data.tier(),spirit.pet.maxTier()),"summon");}
            }else{
                var next=at.add(delta.normalize().multiply(.45));
                if(next.getWorld().isChunkLoaded(next.getBlockX()>>4,next.getBlockZ()>>4)&&next.getBlock().isPassable())wolf.teleport(next);
            }
        }
    }
    private void remove(UUID id){var spirit=spirits.remove(id);if(spirit!=null)spirit.body.remove();}
    public void clear(Player p){for(var s:List.copyOf(spirits.values()))if(s.owner.getUniqueId().equals(p.getUniqueId()))remove(s.body.getUniqueId());}
    public void clearAll(){for(UUID id:List.copyOf(spirits.keySet()))remove(id);}
    public void recover(){for(World w:service.plugin().getServer().getWorlds())for(Entity e:w.getEntities())if(tagged(e)&&!spirits.containsKey(e.getUniqueId()))e.remove();}
    @EventHandler public void loaded(EntitiesLoadEvent event){for(Entity e:event.getEntities())if(tagged(e)&&!spirits.containsKey(e.getUniqueId()))e.remove();}
    @EventHandler(priority=EventPriority.HIGHEST) public void death(EntityDeathEvent event){if(tagged(event.getEntity())){event.getDrops().clear();event.setDroppedExp(0);spirits.remove(event.getEntity().getUniqueId());}}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void breed(EntityBreedEvent event){if(tagged(event.getMother())||tagged(event.getFather()))event.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST,ignoreCancelled=true) public void tame(EntityTameEvent event){if(tagged(event.getEntity()))event.setCancelled(true);}
    public int activeCount(){return spirits.size();}
}
