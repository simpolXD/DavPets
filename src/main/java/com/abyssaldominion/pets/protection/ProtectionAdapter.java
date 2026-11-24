package com.abyssaldominion.pets.protection;
import org.bukkit.Location;import org.bukkit.entity.*;
/** Register through Bukkit ServicesManager. Runs synchronously; exceptions deny the action. */
public interface ProtectionAdapter {String name();boolean allows(Player owner,LivingEntity target,Location location,PetActionEvent.Action action);}
