package com.abyssaldominion.pets.listener;

import com.abyssaldominion.pets.pet.PetService;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;

/** Cancels vanilla spawn-egg use and freezes exact inventory escrow during async commits. */
public final class EggListener implements Listener {
    private final PetService service;
    public EggListener(PetService service){this.service=service;}
    @EventHandler(priority=EventPriority.HIGHEST)
    public void interact(PlayerInteractEvent event){
        if(service.transactionBusy(event.getPlayer())){event.setCancelled(true);return;}
        if(event.getAction()!=Action.RIGHT_CLICK_AIR&&event.getAction()!=Action.RIGHT_CLICK_BLOCK)return;
        if(!service.eggs().isCandidate(event.getItem()))return;
        boolean denied=event.useItemInHand()==Event.Result.DENY;
        event.setCancelled(true);
        if(denied||event.getHand()==null)return;
        service.eggs().redeem(event.getPlayer(),event.getHand());
    }
    @EventHandler(priority=EventPriority.HIGHEST)public void click(InventoryClickEvent e){if(e.getWhoClicked() instanceof Player p&&service.transactionBusy(p))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST)public void creative(InventoryCreativeEvent e){if(e.getWhoClicked() instanceof Player p&&service.transactionBusy(p))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST)public void drag(InventoryDragEvent e){if(e.getWhoClicked() instanceof Player p&&service.transactionBusy(p))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST)public void swap(PlayerSwapHandItemsEvent e){if(service.transactionBusy(e.getPlayer()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST)public void slot(PlayerItemHeldEvent e){if(service.transactionBusy(e.getPlayer()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST)public void drop(PlayerDropItemEvent e){if(service.transactionBusy(e.getPlayer()))e.setCancelled(true);}
    @EventHandler(priority=EventPriority.HIGHEST)public void pickup(EntityPickupItemEvent e){if(e.getEntity() instanceof Player p&&service.transactionBusy(p))e.setCancelled(true);}
}
