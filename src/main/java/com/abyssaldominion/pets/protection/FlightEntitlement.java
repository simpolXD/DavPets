package com.abyssaldominion.pets.protection;
import org.bukkit.entity.Player;
/** An external flight provider must report CURRENT entitlement, not a cached permission snapshot. */
public interface FlightEntitlement {boolean allowsFlight(Player player);}
