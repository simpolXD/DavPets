/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  org.bukkit.Bukkit
 *  org.bukkit.entity.AnimalTamer
 *  org.bukkit.entity.HumanEntity
 *  org.bukkit.entity.Item
 *  org.bukkit.entity.LivingEntity
 *  org.bukkit.entity.Player
 *  org.bukkit.event.EventHandler
 *  org.bukkit.event.EventPriority
 *  org.bukkit.event.Listener
 *  org.bukkit.event.block.BlockBreakEvent
 *  org.bukkit.event.block.BlockDropItemEvent
 *  org.bukkit.event.enchantment.EnchantItemEvent
 *  org.bukkit.event.entity.EntityBreedEvent
 *  org.bukkit.event.entity.EntityTameEvent
 *  org.bukkit.event.inventory.CraftItemEvent
 *  org.bukkit.event.player.PlayerChangedWorldEvent
 *  org.bukkit.event.player.PlayerFishEvent
 *  org.bukkit.event.player.PlayerFishEvent$State
 *  org.bukkit.event.player.PlayerItemConsumeEvent
 *  org.bukkit.event.player.PlayerJoinEvent
 *  org.bukkit.event.player.PlayerMoveEvent
 *  org.bukkit.event.player.PlayerQuitEvent
 *  org.bukkit.event.player.PlayerRespawnEvent
 *  org.bukkit.event.player.PlayerShearEntityEvent
 *  org.bukkit.inventory.ItemStack
 *  org.bukkit.plugin.Plugin
 */
package com.abyssaldominion.pets.listener;

import com.abyssaldominion.pets.effect.EffectType;
import com.abyssaldominion.pets.pet.PetService;
import com.abyssaldominion.pets.pet.Trigger;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.entity.AnimalTamer;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockDropItemEvent;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.entity.EntityBreedEvent;
import org.bukkit.event.entity.EntityTameEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerFishEvent;
import org.bukkit.event.player.PlayerItemConsumeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerShearEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

public final class GameplayListener
implements Listener {
    private final PetService service;
    private final Map<UUID, Double> travelled = new HashMap<UUID, Double>();

    public GameplayListener(PetService service) {
        this.service = service;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        this.service.handleJoin(event.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        this.service.handleQuit(event.getPlayer());
        this.travelled.remove(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent event) {
        Bukkit.getScheduler().runTask((Plugin)this.service.effects().plugin(), () -> {
            if (event.getPlayer().isOnline()) {
                this.service.refresh(event.getPlayer());
            }
        });
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        this.service.onWorldChange(event.getPlayer());
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void onBlockBreak(BlockBreakEvent event) {
        this.service.grantTrigger(event.getPlayer(), Trigger.BLOCK_BREAK, 1.0);
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void onBlockDrops(BlockDropItemEvent event) {
        Player player = event.getPlayer();
        double fortune = Math.max(0.0, this.service.effects().value(player, EffectType.FORTUNE));
        if (fortune <= 0.0) {
            return;
        }
        double chance = Math.min(1.0, fortune);
        for (Item itemEntity : new ArrayList<>(event.getItems())) {
            if (Math.random() >= chance) continue;
            ItemStack stack = itemEntity.getItemStack().clone();
            player.getWorld().dropItemNaturally(event.getBlock().getLocation().add(0.5, 0.4, 0.5), stack);
        }
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void onFish(PlayerFishEvent event) {
        if (event.getState() == PlayerFishEvent.State.CAUGHT_FISH) {
            this.service.grantTrigger(event.getPlayer(), Trigger.FISHING, 1.0);
        }
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void onCraft(CraftItemEvent event) {
        HumanEntity humanEntity = event.getWhoClicked();
        if (humanEntity instanceof Player) {
            Player player = (Player)humanEntity;
            this.service.grantTrigger(player, Trigger.CRAFTING, 1.0);
        }
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void onEnchant(EnchantItemEvent event) {
        this.service.grantTrigger(event.getEnchanter(), Trigger.ENCHANTING, Math.max(1, event.getExpLevelCost()));
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void onBreed(EntityBreedEvent event) {
        LivingEntity livingEntity = event.getBreeder();
        if (livingEntity instanceof Player) {
            Player player = (Player)livingEntity;
            this.service.grantTrigger(player, Trigger.BREEDING, 1.0);
        }
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void onTame(EntityTameEvent event) {
        AnimalTamer animalTamer = event.getOwner();
        if (animalTamer instanceof Player) {
            Player player = (Player)animalTamer;
            this.service.grantTrigger(player, Trigger.TAMING, 1.0);
        }
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void onShear(PlayerShearEntityEvent event) {
        this.service.grantTrigger(event.getPlayer(), Trigger.SHEAR, 1.0);
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void onConsume(PlayerItemConsumeEvent event) {
        this.service.grantTrigger(event.getPlayer(), Trigger.CONSUME, 1.0);
    }

    @EventHandler(priority=EventPriority.MONITOR, ignoreCancelled=true)
    public void onMove(PlayerMoveEvent event) {
        Player player = event.getPlayer();
        if (event.getFrom().getWorld() != event.getTo().getWorld()) {
            this.travelled.remove(player.getUniqueId());
            return;
        }
        if (!this.service.hasTrigger(player, Trigger.TRAVEL)) {
            return;
        }
        double distance = event.getFrom().distance(event.getTo());
        if (distance <= 0.0) {
            return;
        }
        double total = this.travelled.getOrDefault(player.getUniqueId(), 0.0) + distance;
        if (total >= 10.0) {
            this.travelled.put(player.getUniqueId(), 0.0);
            this.service.grantTrigger(player, Trigger.TRAVEL, total);
        } else {
            this.travelled.put(player.getUniqueId(), total);
        }
    }
}

