package com.abyssaldominion.pets.listener;

import com.abyssaldominion.pets.pet.PetService;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockDispenseEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.*;
import org.bukkit.event.player.*;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;

/**
 * Cancels ALL vanilla spawn-egg / item-use / crafting behavior on candidate Pet Eggs,
 * deduplicates mainhand/offhand right-click execution per tick, and freezes inventory
 * escrow during async SQLite transactions.
 */
public final class EggListener implements Listener {
    private final PetService service;
    private final Map<UUID, Integer> lastRedeemTick = new HashMap<>();

    public EggListener(PetService service) {
        this.service = service;
    }

    // ---- Redemption & Vanilla Spawn-Egg / Item-Use Prevention ----

    @EventHandler(priority = EventPriority.HIGHEST)
    public void interact(PlayerInteractEvent event) {
        Player player = event.getPlayer();
        if (service.eggs().isBusy(player)) {
            event.setCancelled(true);
            return;
        }
        Action action = event.getAction();
        if (action != Action.RIGHT_CLICK_AIR && action != Action.RIGHT_CLICK_BLOCK) return;
        ItemStack item = event.getItem();
        if (!service.eggs().isCandidateEgg(item)) return;

        // Always cancel vanilla spawn-egg / block / item behavior even if another plugin set useItemInHand=DENY.
        event.setCancelled(true);
        event.setUseItemInHand(Event.Result.DENY);
        event.setUseInteractedBlock(Event.Result.DENY);

        EquipmentSlot hand = event.getHand();
        if (hand != EquipmentSlot.HAND && hand != EquipmentSlot.OFF_HAND) return;

        // Enforce single execution per player per server tick across HAND/OFF_HAND.
        int tick = Bukkit.getCurrentTick();
        Integer prev = lastRedeemTick.put(player.getUniqueId(), tick);
        if (prev != null && prev == tick) return;

        service.eggs().redeem(player, hand);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void interactEntity(PlayerInteractEntityEvent event) {
        Player player = event.getPlayer();
        if (service.eggs().isBusy(player)) {
            event.setCancelled(true);
            return;
        }
        ItemStack used = player.getInventory().getItem(event.getHand());
        if (service.eggs().isCandidateEgg(used)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void interactAtEntity(PlayerInteractAtEntityEvent event) {
        Player player = event.getPlayer();
        if (service.eggs().isBusy(player)) {
            event.setCancelled(true);
            return;
        }
        ItemStack used = player.getInventory().getItem(event.getHand());
        if (service.eggs().isCandidateEgg(used)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void blockPlace(BlockPlaceEvent event) {
        if (service.eggs().isBusy(event.getPlayer()) || service.eggs().isCandidateEgg(event.getItemInHand())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void dispense(BlockDispenseEvent event) {
        if (service.eggs().isCandidateEgg(event.getItem())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void consume(PlayerItemConsumeEvent event) {
        if (service.eggs().isBusy(event.getPlayer()) || service.eggs().isCandidateEgg(event.getItem())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void resurrect(EntityResurrectEvent event) {
        if (!(event.getEntity() instanceof Player player)) return;
        // Azrath's own handless reservation holds this same transaction lock.
        // Never clear a cancellation, or exempt some other busy player operation.
        if (service.eggs().isBusy(player) && !service.skills().ownsResurrectionReservation(event)) {
            event.setCancelled(true);
            return;
        }
        EquipmentSlot hand = event.getHand();
        if (hand != null && service.eggs().isCandidateEgg(player.getInventory().getItem(hand))) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void prepareCraft(PrepareItemCraftEvent event) {
        for (ItemStack item : event.getInventory().getMatrix()) {
            if (service.eggs().isCandidateEgg(item)) {
                event.getInventory().setResult(null);
                return;
            }
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void prepareAnvil(PrepareAnvilEvent event) {
        if (service.eggs().isCandidateEgg(event.getInventory().getFirstItem())
                || service.eggs().isCandidateEgg(event.getInventory().getSecondItem())) {
            event.setResult(null);
        }
    }

    // ---- Transaction Escrow Inventory Freeze ----

    @EventHandler(priority = EventPriority.HIGHEST)
    public void death(PlayerDeathEvent event) {
        if (service.eggs().isBusy(event.getEntity())) {
            event.setKeepInventory(true);
            event.getDrops().clear();
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void openInventory(InventoryOpenEvent event) {
        if (event.getPlayer() instanceof Player p && service.eggs().isBusy(p)) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void click(InventoryClickEvent e) {
        if (e.getWhoClicked() instanceof Player p && service.eggs().isBusy(p)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void creative(InventoryCreativeEvent e) {
        if (e.getWhoClicked() instanceof Player p && service.eggs().isBusy(p)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void drag(InventoryDragEvent e) {
        if (e.getWhoClicked() instanceof Player p && service.eggs().isBusy(p)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void swap(PlayerSwapHandItemsEvent e) {
        if (service.eggs().isBusy(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void slot(PlayerItemHeldEvent e) {
        if (service.eggs().isBusy(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void drop(PlayerDropItemEvent e) {
        if (service.eggs().isBusy(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void pickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p && service.eggs().isBusy(p)) e.setCancelled(true);
    }

    @EventHandler
    public void quit(PlayerQuitEvent e) {
        lastRedeemTick.remove(e.getPlayer().getUniqueId());
    }
}
