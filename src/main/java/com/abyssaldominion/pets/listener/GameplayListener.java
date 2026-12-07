package com.abyssaldominion.pets.listener;

import com.abyssaldominion.pets.pet.PetService;
import com.abyssaldominion.pets.pet.Trigger;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.entity.AnimalTamer;
import org.bukkit.entity.HumanEntity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.enchantment.EnchantItemEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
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

public final class GameplayListener implements Listener {
    private static final int MAX_PLACED_BLOCKS = 16_384;

    private record BlockKey(UUID worldId, int x, int y, int z) {}

    private final PetService service;
    private final Map<UUID, Double> travelled = new HashMap<>();
    private final Set<BlockKey> placedBlocks = Collections.newSetFromMap(new LinkedHashMap<>(256, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<BlockKey, Boolean> eldest) {
            return size() > MAX_PLACED_BLOCKS;
        }
    });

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
        Bukkit.getScheduler().runTask(this.service.plugin(), () -> {
            if (event.getPlayer().isOnline()) {
                this.service.refresh(event.getPlayer());
            }
        });
    }

    @EventHandler
    public void onWorldChange(PlayerChangedWorldEvent event) {
        this.service.onWorldChange(event.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCreatureSpawn(CreatureSpawnEvent event) {
        if (event.getSpawnReason() == CreatureSpawnEvent.SpawnReason.SPAWNER) {
            event.getEntity().addScoreboardTag("abyssalpets_spawner");
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockPlace(BlockPlaceEvent event) {
        if (!this.service.settings().bool("anti-farming.ignore-placed-blocks", true)) {
            return;
        }
        var block = event.getBlockPlaced();
        this.placedBlocks.add(new BlockKey(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockBreak(BlockBreakEvent event) {
        var block = event.getBlock();
        boolean wasPlaced = this.placedBlocks.remove(
                new BlockKey(block.getWorld().getUID(), block.getX(), block.getY(), block.getZ()));
        if (wasPlaced && this.service.settings().bool("anti-farming.ignore-placed-blocks", true)) {
            return;
        }
        this.service.grantTrigger(event.getPlayer(), Trigger.BLOCK_BREAK, 1.0);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onFish(PlayerFishEvent event) {
        if (event.getState() == PlayerFishEvent.State.CAUGHT_FISH) {
            this.service.grantTrigger(event.getPlayer(), Trigger.FISHING, 1.0);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onCraft(CraftItemEvent event) {
        HumanEntity humanEntity = event.getWhoClicked();
        if (humanEntity instanceof Player player) {
            this.service.grantTrigger(player, Trigger.CRAFTING, 1.0);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onEnchant(EnchantItemEvent event) {
        this.service.grantTrigger(event.getEnchanter(), Trigger.ENCHANTING, Math.max(1, event.getExpLevelCost()));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreed(EntityBreedEvent event) {
        LivingEntity livingEntity = event.getBreeder();
        if (livingEntity instanceof Player player) {
            this.service.grantTrigger(player, Trigger.BREEDING, 1.0);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTame(EntityTameEvent event) {
        AnimalTamer animalTamer = event.getOwner();
        if (animalTamer instanceof Player player) {
            this.service.grantTrigger(player, Trigger.TAMING, 1.0);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onShear(PlayerShearEntityEvent event) {
        this.service.grantTrigger(event.getPlayer(), Trigger.SHEAR, 1.0);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onConsume(PlayerItemConsumeEvent event) {
        this.service.grantTrigger(event.getPlayer(), Trigger.CONSUME, 1.0);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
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
