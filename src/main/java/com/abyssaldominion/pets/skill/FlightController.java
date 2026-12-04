package com.abyssaldominion.pets.skill;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import com.abyssaldominion.pets.pet.*;
import com.abyssaldominion.pets.protection.*;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;

/** Only leases created while allowFlight=false are owned here. Never reset an external grant. */
public final class FlightController {
    private record Lease(Player player,String pet,long expiry,UUID world){}
    private final PetService service;private final SkillManager skills;
    private final Map<UUID,Lease> leases=new HashMap<>();private final Map<UUID,Long> fallGrace=new HashMap<>();
    private final NamespacedKey marker;
    public FlightController(PetService service,SkillManager skills){this.service=service;this.skills=skills;marker=AbyssalPetsPlugin.compatibilityKey("flight_lease");}
    public boolean canStart(Player p){
        return p.hasPermission("abyssalpets.flight")&&!p.getAllowFlight()&&!leases.containsKey(p.getUniqueId())
                &&(!service.settings().bool("flight.deny-in-combat",true)||!skills.inCombat(p))
                &&!unsupportedCmi()&&skills.protection().allows(p,p,PetActionEvent.Action.FLIGHT);
    }
    private boolean unsupportedCmi(){return service.settings().bool("flight.deny-if-cmi-without-adapter",true)
            &&service.plugin().getServer().getPluginManager().isPluginEnabled("CMI")
            &&service.plugin().getServer().getServicesManager().getRegistrations(FlightEntitlement.class).isEmpty();}
    public boolean start(Player p,Pet pet,PetSkill skill){
        if(!canStart(p))return false;long until=service.now()+skill.durationTicks()*50L;
        leases.put(p.getUniqueId(),new Lease(p,pet.id(),until,p.getWorld().getUID()));
        p.getPersistentDataContainer().set(marker,PersistentDataType.LONG,until);
        p.setAllowFlight(true);p.setFlying(true);return true;
    }
    private boolean external(Player p){
        if(p.getGameMode()==GameMode.CREATIVE||p.getGameMode()==GameMode.SPECTATOR)return true;
        for(String permission:service.settings().strings("flight.external-flight-permissions"))if(p.hasPermission(permission))return true;
        for(var provider:service.plugin().getServer().getServicesManager().getRegistrations(FlightEntitlement.class))
            try{if(provider.getProvider().allowsFlight(p))return true;}catch(RuntimeException e){return true;}
        // Unknown CMI state is not permission to remove its flight. New leases are refused above.
        return unsupportedCmi();
    }
    public void recover(Player p){if(p.getPersistentDataContainer().has(marker,PersistentDataType.LONG)&&!leases.containsKey(p.getUniqueId()))revoke(p);}
    private void revoke(Player p){
        p.getPersistentDataContainer().remove(marker);
        if(!external(p)){p.setFlying(false);p.setAllowFlight(false);}
        p.setFallDistance(0);fallGrace.put(p.getUniqueId(),service.now()+2000);
    }
    public void clear(Player p){if(leases.remove(p.getUniqueId())!=null)revoke(p);}
    public void clearAll(){for(var lease:List.copyOf(leases.values()))clear(lease.player());}
    public boolean consumeFallGrace(Player p){Long until=fallGrace.remove(p.getUniqueId());return until!=null&&until>=service.now();}
    public void tick(){
        for(var lease:List.copyOf(leases.values())){
            Player p=lease.player();Pet pet=service.petManager().pet(lease.pet());
            if(service.now()>=lease.expiry()||!p.isOnline()||p.isDead()||!p.getWorld().getUID().equals(lease.world())
                    ||!p.hasPermission("abyssalpets.flight")||!service.eligible(p,pet)
                    ||service.settings().bool("flight.deny-in-combat",true)&&skills.inCombat(p)
                    ||!skills.protection().allows(p,p,PetActionEvent.Action.FLIGHT))clear(p);
        }
        fallGrace.entrySet().removeIf(e->e.getValue()<service.now());
    }
    public int activeCount(){return leases.size();}
}
