package com.abyssaldominion.pets.protection;
import org.bukkit.entity.*;import org.bukkit.event.*;
/** Explicit integration policy BEFORE any damage, heal, summon, flight or virtual resurrection. */
public final class PetActionEvent extends Event implements Cancellable {
 public enum Action{DAMAGE,DEBUFF,KNOCKBACK,HEAL,SUMMON,FLIGHT,RESURRECT}
 private static final HandlerList HANDLERS=new HandlerList();private final Player owner;private final LivingEntity target;private final Action action;private boolean cancelled;
 public PetActionEvent(Player owner,LivingEntity target,Action action){this.owner=owner;this.target=target;this.action=action;}public Player getOwner(){return owner;}public LivingEntity getTarget(){return target;}public Action getAction(){return action;}public boolean isCancelled(){return cancelled;}public void setCancelled(boolean value){cancelled=value;}public HandlerList getHandlers(){return HANDLERS;}public static HandlerList getHandlerList(){return HANDLERS;}
}
