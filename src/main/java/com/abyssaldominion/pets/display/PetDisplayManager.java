/*
 * Decompiled with CFR 0.152.
 * 
 * Could not load the following classes:
 *  org.bukkit.Bukkit
 *  org.bukkit.Color
 *  org.bukkit.Location
 *  org.bukkit.Material
 *  org.bukkit.NamespacedKey
 *  org.bukkit.Particle
 *  org.bukkit.Particle$DustOptions
 *  org.bukkit.Particle$DustTransition
 *  org.bukkit.World
 *  org.bukkit.block.data.BlockData
 *  org.bukkit.entity.Display$Billboard
 *  org.bukkit.entity.ItemDisplay
 *  org.bukkit.entity.ItemDisplay$ItemDisplayTransform
 *  org.bukkit.entity.Player
 *  org.bukkit.entity.TextDisplay
 *  org.bukkit.inventory.ItemStack
 *  org.bukkit.persistence.PersistentDataType
 *  org.bukkit.plugin.Plugin
 *  org.bukkit.scheduler.BukkitTask
 *  org.bukkit.util.Transformation
 *  org.joml.Quaternionf
 *  org.joml.Vector3f
 */
package com.abyssaldominion.pets.display;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import com.abyssaldominion.pets.config.Settings;
import com.abyssaldominion.pets.pet.Pet;
import com.abyssaldominion.pets.pet.PetData;
import com.abyssaldominion.pets.pet.PetService;
import com.abyssaldominion.pets.pet.PlayerProfile;
import com.abyssaldominion.pets.text.Text;
import com.abyssaldominion.pets.util.Items;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Display;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.util.Transformation;
import org.joml.Quaternionf;
import org.joml.Vector3f;

public final class PetDisplayManager {
    private final AbyssalPetsPlugin plugin;
    private final PetService service;
    private final Settings settings;
    private final NamespacedKey tagKey;
    private final Map<UUID, Map<String, PetDisplay>> displays = new HashMap<UUID, Map<String, PetDisplay>>();
    private final Map<String, TrailSpawn> particleCache = new HashMap<String, TrailSpawn>();
    private BukkitTask task;
    private int tick;

    public PetDisplayManager(AbyssalPetsPlugin plugin, PetService service, Settings settings) {
        this.plugin = plugin;
        this.service = service;
        this.settings = settings;
        this.tagKey = AbyssalPetsPlugin.compatibilityKey("pet_display");
    }

    public void start() {
        this.cleanupOrphans();
        this.restartTask();
    }

    public void reload() {
        this.removeAll();
        this.particleCache.clear();
        this.restartTask();
    }

    private void restartTask() {
        if (this.task != null) {
            this.task.cancel();
        }
        this.task = Bukkit.getScheduler().runTaskTimer((Plugin)this.plugin, this::tick, 40L, (long)this.settings.entityUpdateTicks());
    }

    public void stop() {
        if (this.task != null) {
            this.task.cancel();
            this.task = null;
        }
        this.removeAll();
    }

    public void refresh(Player player) {
        if (!this.settings.entityEnabled()) {
            this.removeAll(player);
            return;
        }
        PlayerProfile profile = this.service.profile(player);
        if (profile == null || profile.hidden() || this.settings.isDisabledWorld(player.getWorld().getName())) {
            this.removeAll(player);
            return;
        }
        List<Pet> active = this.service.activePets(player);
        if (active.isEmpty()) {
            this.removeAll(player);
            return;
        }
        Map<String, PetDisplay> current = this.displays.computeIfAbsent(player.getUniqueId(), ignored -> new HashMap<>());
        ArrayList<String> wanted = new ArrayList<String>(active.size());
        for (Pet pet : active) {
            wanted.add(pet.id());
        }
        for (Map.Entry<String, PetDisplay> entry : new ArrayList<>(current.entrySet())) {
            if (wanted.contains(entry.getKey())) continue;
            this.removeEntity((PetDisplay)entry.getValue());
            current.remove(entry.getKey());
        }
        for (Pet pet : active) {
            PetDisplay display = (PetDisplay)current.get(pet.id());
            if (display == null) {
                current.put(pet.id(), this.spawn(player, pet));
                continue;
            }
            this.updateHologram(display, player, pet);
        }
        if (current.isEmpty()) {
            this.displays.remove(player.getUniqueId());
        }
    }

    public void remove(Player player, String petId) {
        Map<String, PetDisplay> current = this.displays.get(player.getUniqueId());
        if (current == null) {
            return;
        }
        PetDisplay display = current.remove(petId);
        if (display != null) {
            this.removeEntity(display);
        }
        if (current.isEmpty()) {
            this.displays.remove(player.getUniqueId());
        }
    }

    public void removeAll(Player player) {
        Map<String, PetDisplay> current = this.displays.remove(player.getUniqueId());
        if (current == null) {
            return;
        }
        for (PetDisplay display : current.values()) {
            this.removeEntity(display);
        }
    }

    public void removeAll() {
        for (Map<String, PetDisplay> current : this.displays.values()) {
            for (PetDisplay display : current.values()) {
                this.removeEntity(display);
            }
        }
        this.displays.clear();
    }

    private void removeEntity(PetDisplay display) {
        if (display.itemDisplay != null && display.itemDisplay.isValid()) {
            display.itemDisplay.remove();
        }
        if (display.hologram != null && display.hologram.isValid()) {
            display.hologram.remove();
        }
    }

    private PetDisplay spawn(Player player, Pet pet) {
        World world = player.getWorld();
        Location location = player.getLocation();
        ItemStack item = this.textureItem(pet);
        double scale = this.settings.entityScale();
        ItemDisplay itemDisplay = (ItemDisplay)world.spawn(location, ItemDisplay.class, display -> {
            display.setItemStack(item);
            display.setBillboard(Display.Billboard.FIXED);
            display.setItemDisplayTransform(ItemDisplay.ItemDisplayTransform.NONE);
            display.setTeleportDuration(this.settings.entityUpdateTicks());
            display.setInterpolationDuration(this.settings.entityUpdateTicks());
            display.setInterpolationDelay(0);
            display.setTransformation(new Transformation(new Vector3f(0.0f, 0.0f, 0.0f), new Quaternionf(), new Vector3f((float)scale, (float)scale, (float)scale), new Quaternionf()));
            display.setPersistent(false);
            display.setInvulnerable(true);
            display.setSilent(true);
            display.getPersistentDataContainer().set(this.tagKey, PersistentDataType.STRING, pet.id());
        });
        TextDisplay hologram = null;
        if (this.settings.hologramEnabled()) {
            Location hologramLocation = location.clone().add(0.0, 0.45 + scale * 0.55, 0.0);
            hologram = (TextDisplay)world.spawn(hologramLocation, TextDisplay.class, display -> {
                display.setBillboard(Display.Billboard.CENTER);
                display.setSeeThrough(true);
                display.setShadowed(true);
                display.setDefaultBackground(false);
                display.setBackgroundColor(Color.fromARGB((int)0, (int)0, (int)0, (int)0));
                display.setTeleportDuration(this.settings.entityUpdateTicks());
                display.setPersistent(false);
                display.setInvulnerable(true);
                display.setSilent(true);
                display.getPersistentDataContainer().set(this.tagKey, PersistentDataType.STRING, "hologram");
            });
        }
        PetDisplay result = new PetDisplay(pet.id(), itemDisplay, hologram);
        this.updateHologram(result, player, pet);
        return result;
    }

    private void updateHologram(PetDisplay display, Player player, Pet pet) {
        int level;
        if (display.hologram == null) {
            return;
        }
        PetData data = this.service.petData(player, pet);
        int n = level = data == null ? 1 : data.tier();
        if (level == display.level && pet.name().equals(display.petName)) {
            return;
        }
        HashMap<String, String> placeholders = new HashMap<String, String>();
        placeholders.put("player", player.getName());
        placeholders.put("pet", pet.name());
        placeholders.put("level", Integer.toString(level));
        placeholders.put("pet_id", pet.id());
        placeholders.put("active", Integer.toString(this.service.activeCount(player)));
        placeholders.put("max", Integer.toString(this.service.slotLimit(player)));
        var components = new HashMap<String, net.kyori.adventure.text.Component>();
        placeholders.forEach((key, value) -> components.put(key, net.kyori.adventure.text.Component.text(value)));
        components.put("tier", net.kyori.adventure.text.Component.text(level));
        components.put("pet", pet.nameComponent());
        display.hologram.text(Text.template(this.settings.hologramName(), components));
        display.level = level;
        display.petName = pet.name();
    }

    private ItemStack textureItem(Pet pet) {
        String texture = pet.entityTexture();
        if (texture == null || texture.isBlank()) {
            texture = "item:player_head";
        }
        if (texture.startsWith("item:")) {
            return Items.parse(texture.substring("item:".length()), this.plugin.getLogger());
        }
        if (texture.startsWith("modelengine:") || texture.startsWith("bettermodel:")) {
            this.plugin.getLogger().warning("Pet '" + pet.id() + "' uses an unsupported model texture. Using a player head instead.");
            return Items.parse("player_head", this.plugin.getLogger());
        }
        if (texture.startsWith("player_head") || texture.contains(" ")) {
            return Items.parse(texture, this.plugin.getLogger());
        }
        return Items.parse("player_head texture:" + texture, this.plugin.getLogger());
    }

    private void tick() {
        ++this.tick;
        if (this.displays.isEmpty()) {
            return;
        }
        for (Player player : Bukkit.getOnlinePlayers()) {
            Map<String, PetDisplay> current = this.displays.get(player.getUniqueId());
            if (current == null || current.isEmpty() || !player.isOnline()) continue;
            List<Pet> active = this.service.activePets(player);
            if (active.size() != current.size()) {
                this.refresh(player);
                current = this.displays.get(player.getUniqueId());
                if (current == null) continue;
                active = this.service.activePets(player);
            }
            if (active.isEmpty() || this.settings.isDisabledWorld(player.getWorld().getName())) continue;
            int count = active.size();
            double yaw = Math.toRadians(player.getLocation().getYaw());
            double radius = Math.max(0.65, Math.hypot(this.settings.xOffset(), this.settings.zOffset()));
            double startAngle = Math.atan2(this.settings.xOffset(), this.settings.zOffset());
            double step = Math.PI * 2 / (double)count;
            for (int index = 0; index < count; ++index) {
                long gap;
                long now;
                Pet pet = active.get(index);
                PetDisplay display = current.get(pet.id());
                if (display == null || !display.itemDisplay.isValid()) continue;
                double angle = startAngle + step * (double)index;
                double localX = Math.sin(angle) * radius;
                double localZ = Math.cos(angle) * radius;
                double worldX = -Math.cos(yaw) * localX - Math.sin(yaw) * localZ;
                double worldZ = -Math.sin(yaw) * localX + Math.cos(yaw) * localZ;
                double bob = this.settings.bobbing() ? Math.sin((double)(this.tick + index * 7) * 0.32) * 0.09 * this.settings.bobbingIntensity() : 0.0;
                Location base = player.getLocation();
                Location target = base.clone().add(worldX, 0.9 + this.settings.yOffset() + bob, worldZ);
                display.itemDisplay.teleport(target);
                float spin = this.settings.rotation() ? (float)Math.toRadians((double)this.tick * this.settings.rotationSpeed() % 360.0) : 0.0f;
                double scale = this.settings.entityScale();
                display.itemDisplay.setTransformation(new Transformation(new Vector3f(0.0f, 0.0f, 0.0f), new Quaternionf().rotateY(spin), new Vector3f((float)scale, (float)scale, (float)scale), new Quaternionf()));
                if (display.hologram != null && display.hologram.isValid()) {
                    display.hologram.teleport(target.clone().add(0.0, 0.45 + scale * 0.55, 0.0));
                }
                if (!pet.trail().enabled() || (now = System.currentTimeMillis()) - display.lastTrail < (gap = (long)pet.trail().gapTicks() * 50L)) continue;
                display.lastTrail = now;
                this.spawnTrail(pet, target.clone().add(0.0, pet.trail().yOffset(), 0.0));
            }
        }
    }

    private void spawnTrail(Pet pet, Location location) {
        String key = this.normalizeParticleName(pet.trail().particle());
        TrailSpawn spawn = this.particleCache.computeIfAbsent(key, name -> this.resolveTrail((String)name, pet.id()));
        Particle particle = spawn.particle();
        World world = location.getWorld();
        if (particle == null || world == null) {
            return;
        }
        try {
            if (spawn.data() == null) {
                world.spawnParticle(particle, location, pet.trail().amount(), 0.05, 0.05, 0.05, 0.0);
            } else {
                world.spawnParticle(particle, location, pet.trail().amount(), 0.05, 0.05, 0.05, 0.0, spawn.data());
            }
        }
        catch (RuntimeException exception) {
            this.plugin.getLogger().warning("Could not spawn trail particle '" + key + "' for pet '" + pet.id() + "' (" + exception.getClass().getSimpleName() + (String)(exception.getMessage() == null ? "" : ": " + exception.getMessage()) + "). Falling back to FLAME.");
            this.particleCache.put(key, new TrailSpawn(Particle.FLAME, null));
            world.spawnParticle(Particle.FLAME, location, pet.trail().amount(), 0.05, 0.05, 0.05, 0.0);
        }
    }

    private TrailSpawn resolveTrail(String name, String petId) {
        Particle particle;
        try {
            particle = Particle.valueOf((String)name.toUpperCase(Locale.ROOT));
        }
        catch (IllegalArgumentException exception) {
            this.plugin.getLogger().warning("Unknown trail particle '" + name + "' for pet '" + petId + "'. The trail is disabled; use a valid Particle name such as FLAME or CLOUD.");
            return TrailSpawn.disabled();
        }
        Class dataType = particle.getDataType();
        if (dataType == Void.class || dataType == Void.TYPE) {
            return new TrailSpawn(particle, null);
        }
        Object data = this.defaultParticleData(dataType);
        if (data == null) {
            this.plugin.getLogger().warning("Trail particle '" + particle.name() + "' for pet '" + petId + "' requires " + dataType.getSimpleName() + " data, which is not supported. Falling back to FLAME.");
            return new TrailSpawn(Particle.FLAME, null);
        }
        return new TrailSpawn(particle, data);
    }

    private Object defaultParticleData(Class<?> dataType) {
        if (dataType == Float.class || dataType == Float.TYPE) {
            return Float.valueOf(1.0f);
        }
        if (dataType == Integer.class || dataType == Integer.TYPE) {
            return 1;
        }
        if (dataType == Boolean.class || dataType == Boolean.TYPE) {
            return true;
        }
        if (dataType == Color.class) {
            return Color.WHITE;
        }
        if (dataType == Particle.DustOptions.class) {
            return new Particle.DustOptions(Color.WHITE, 1.0f);
        }
        if (dataType == Particle.DustTransition.class) {
            return new Particle.DustTransition(Color.WHITE, Color.fromRGB((int)9133302), 1.0f);
        }
        if (BlockData.class.isAssignableFrom(dataType)) {
            return Material.STONE.createBlockData();
        }
        if (ItemStack.class.isAssignableFrom(dataType)) {
            return new ItemStack(Material.STONE);
        }
        return null;
    }

    private String normalizeParticleName(String name) {
        if (name == null) {
            return "";
        }
        String normalized = name.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        if (normalized.startsWith("MINECRAFT:")) {
            normalized = normalized.substring("MINECRAFT:".length());
        }
        return normalized;
    }

    private void cleanupOrphans() {
        int removed = 0;
        for (World world : Bukkit.getWorlds()) {
            for (ItemDisplay display : world.getEntitiesByClass(ItemDisplay.class)) {
                if (!display.getPersistentDataContainer().has(this.tagKey, PersistentDataType.STRING)) continue;
                display.remove();
                ++removed;
            }
            for (TextDisplay display : world.getEntitiesByClass(TextDisplay.class)) {
                if (!display.getPersistentDataContainer().has(this.tagKey, PersistentDataType.STRING)) continue;
                display.remove();
                ++removed;
            }
        }
        if (removed > 0) {
            this.plugin.getLogger().info("Removed " + removed + " leftover pet display entities.");
        }
    }

    private static final class PetDisplay {
        private final String petId;
        private final ItemDisplay itemDisplay;
        private final TextDisplay hologram;
        private int level;
        private String petName = "";
        private long lastTrail;

        private PetDisplay(String petId, ItemDisplay itemDisplay, TextDisplay hologram) {
            this.petId = petId;
            this.itemDisplay = itemDisplay;
            this.hologram = hologram;
        }
    }

    private record TrailSpawn(Particle particle, Object data) {
        private static TrailSpawn disabled() {
            return new TrailSpawn(null, null);
        }
    }
}

