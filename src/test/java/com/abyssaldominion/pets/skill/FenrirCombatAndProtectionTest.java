package com.abyssaldominion.pets.skill;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import com.abyssaldominion.pets.config.Settings;
import com.abyssaldominion.pets.pet.Pet;
import com.abyssaldominion.pets.pet.PetService;
import com.abyssaldominion.pets.protection.PetActionEvent;
import com.abyssaldominion.pets.protection.ProtectionPolicy;
import com.destroystokyo.paper.entity.ai.MobGoals;
import java.util.*;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.block.Block;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.*;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.ServicesManager;
import org.bukkit.util.BoundingBox;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class FenrirCombatAndProtectionTest {

    private static AbyssalPetsPlugin mockPlugin(Server server) {
        var plugin = mock(AbyssalPetsPlugin.class);
        when(plugin.getName()).thenReturn("AbyssalDominionPets");
        when(plugin.namespace()).thenReturn("abyssaldominionpets");
        when(plugin.getServer()).thenReturn(server);
        return plugin;
    }

    private static Settings mockSettings() {
        var settings = mock(Settings.class);
        var raw = mock(ConfigurationSection.class);
        when(raw.getMapList(anyString())).thenReturn(List.of());
        when(settings.raw()).thenReturn(raw);
        when(settings.strings(anyString())).thenReturn(List.of());
        when(settings.integer(anyString(), anyInt())).thenAnswer(i -> i.getArgument(1));
        when(settings.number(anyString(), anyDouble())).thenAnswer(i -> i.getArgument(1));
        when(settings.bool(anyString(), anyBoolean())).thenAnswer(i -> i.getArgument(1));
        return settings;
    }

    private static PersistentDataContainer mockPdc() {
        Map<NamespacedKey, Object> backing = new HashMap<>();
        var pdc = mock(PersistentDataContainer.class);
        doAnswer(inv -> {
            backing.put(inv.getArgument(0), inv.getArgument(2));
            return null;
        }).when(pdc).set(any(NamespacedKey.class), any(), any());
        when(pdc.get(any(NamespacedKey.class), any())).thenAnswer(inv -> backing.get(inv.getArgument(0)));
        when(pdc.has(any(NamespacedKey.class))).thenAnswer(inv -> backing.containsKey(inv.getArgument(0)));
        when(pdc.has(any(NamespacedKey.class), any())).thenAnswer(inv -> backing.containsKey(inv.getArgument(0)));
        return pdc;
    }

    private static World mockWorld() {
        var world = mock(World.class);
        when(world.getName()).thenReturn("world");
        when(world.getUID()).thenReturn(UUID.randomUUID());
        when(world.getMinHeight()).thenReturn(-64);
        when(world.getMaxHeight()).thenReturn(320);
        when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(true);
        when(world.getPVP()).thenReturn(true);
        var solid = mock(Block.class);
        when(solid.isPassable()).thenReturn(false);
        var air = mock(Block.class);
        when(air.isPassable()).thenReturn(true);
        when(world.getBlockAt(anyInt(), anyInt(), anyInt())).thenAnswer(inv -> {
            int y = inv.getArgument(1);
            return y < 64 ? solid : air;
        });
        return world;
    }

    private static Player mockPlayer(UUID id, String name, World world, double x, double z) {
        var player = mock(Player.class);
        var pdc = mockPdc();
        when(player.getUniqueId()).thenReturn(id);
        when(player.getName()).thenReturn(name);
        when(player.getWorld()).thenReturn(world);
        when(player.getLocation()).thenAnswer(inv -> new Location(world, x, 64, z));
        when(player.isOnline()).thenReturn(true);
        when(player.isValid()).thenReturn(true);
        when(player.isDead()).thenReturn(false);
        when(player.isInvulnerable()).thenReturn(false);
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);
        when(player.getScoreboardTags()).thenReturn(Set.of());
        when(player.getPersistentDataContainer()).thenReturn(pdc);
        when(player.hasMetadata(anyString())).thenReturn(false);
        return player;
    }

    private static IronGolem mockGolem(World world) {
        var golem = mock(IronGolem.class);
        var pdc = mockPdc();
        when(golem.getUniqueId()).thenReturn(UUID.randomUUID());
        when(golem.getWorld()).thenReturn(world);
        when(golem.isValid()).thenReturn(true);
        when(golem.isDead()).thenReturn(false);
        when(golem.getPersistentDataContainer()).thenReturn(pdc);
        return golem;
    }

    @Test
    void protectionPolicyBlocksSelfOffensiveActionsAllowsSelfBeneficialAndRejectsNpc() {
        var server = mock(Server.class);
        var services = mock(ServicesManager.class);
        var pluginManager = mock(PluginManager.class);
        when(server.getServicesManager()).thenReturn(services);
        when(server.getPluginManager()).thenReturn(pluginManager);
        when(services.getRegistrations(any(Class.class))).thenReturn(List.of());

        var plugin = mockPlugin(server);
        var settings = mockSettings();
        var service = mock(PetService.class);
        when(service.plugin()).thenReturn(plugin);
        when(service.settings()).thenReturn(settings);
        when(service.baseEligible(any())).thenReturn(true);
        when(service.rescueEligible(any())).thenReturn(true);

        var world = mockWorld();
        var owner = mockPlayer(UUID.randomUUID(), "Owner", world, 0, 0);
        var npc = mockPlayer(UUID.randomUUID(), "ShopNpc", world, 3, 0);
        when(npc.hasMetadata("NPC")).thenReturn(true);
        var hostile = mock(Zombie.class);
        var hostilePdc = mockPdc();
        when(hostile.getUniqueId()).thenReturn(UUID.randomUUID());
        when(hostile.getWorld()).thenReturn(world);
        when(hostile.getLocation()).thenReturn(new Location(world, 4, 64, 0));
        when(hostile.isValid()).thenReturn(true);
        when(hostile.isDead()).thenReturn(false);
        when(hostile.isInvulnerable()).thenReturn(false);
        when(hostile.hasMetadata(anyString())).thenReturn(false);
        when(hostile.getScoreboardTags()).thenReturn(Set.of());
        when(hostile.getPersistentDataContainer()).thenReturn(hostilePdc);

        var policy = new ProtectionPolicy(service);

        for (var offensive : List.of(
                PetActionEvent.Action.DAMAGE,
                PetActionEvent.Action.DEBUFF,
                PetActionEvent.Action.KNOCKBACK,
                PetActionEvent.Action.SUMMON)) {
            assertFalse(policy.allows(owner, owner, offensive), "Self offensive must be denied: " + offensive);
            assertTrue(policy.reason().contains("cannot target self"));
        }

        for (var beneficial : List.of(
                PetActionEvent.Action.HEAL,
                PetActionEvent.Action.FLIGHT,
                PetActionEvent.Action.RESURRECT)) {
            assertTrue(policy.allows(owner, owner, beneficial), "Self beneficial must be allowed: " + beneficial);
        }

        assertFalse(policy.allows(owner, npc, PetActionEvent.Action.DAMAGE));
        assertTrue(policy.allows(owner, hostile, PetActionEvent.Action.DAMAGE));
        assertTrue(policy.allows(owner, hostile, PetActionEvent.Action.SUMMON));
    }

    @Test
    void summonControllerEnforcesZeroOwnerHarmMultiOwnerIsolationAndExternalVeto() {
        var server = mock(Server.class);
        var plugin = mockPlugin(server);
        var settings = mockSettings();
        var service = mock(PetService.class);
        var skills = mock(SkillManager.class);
        var protection = mock(ProtectionPolicy.class);
        when(service.plugin()).thenReturn(plugin);
        when(service.settings()).thenReturn(settings);
        when(service.now()).thenReturn(10_000L);
        when(skills.protection()).thenReturn(protection);
        when(protection.allows(any(), any(), any())).thenReturn(true);

        var world = mockWorld();
        var ownerA = mockPlayer(UUID.randomUUID(), "OwnerA", world, 0, 0);
        var ownerB = mockPlayer(UUID.randomUUID(), "OwnerB", world, 10, 0);
        var enemy = mock(Zombie.class);
        var enemyPdc = mockPdc();
        when(enemy.getUniqueId()).thenReturn(UUID.randomUUID());
        when(enemy.getWorld()).thenReturn(world);
        when(enemy.getLocation()).thenReturn(new Location(world, 3, 64, 0));
        when(enemy.isValid()).thenReturn(true);
        when(enemy.isDead()).thenReturn(false);
        when(enemy.getPersistentDataContainer()).thenReturn(enemyPdc);

        var fenrir = mock(Pet.class);
        when(fenrir.id()).thenReturn("fenrir");
        when(fenrir.nameComponent()).thenReturn(Component.text("Fenrir"));

        var spawned = new ArrayList<IronGolem>();
        when(world.spawn(any(Location.class), eq(IronGolem.class), any(Consumer.class))).thenAnswer(inv -> {
            IronGolem g = mockGolem(world);
            Consumer<IronGolem> init = inv.getArgument(2);
            init.accept(g);
            spawned.add(g);
            return g;
        });

        var mobGoals = mock(MobGoals.class);
        try (var bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getMobGoals).thenReturn(mobGoals);

            var controller = new SummonController(service, skills);

            // Zero owner harm: cannot start or target own owner
            assertFalse(controller.canStart(ownerA, ownerA));
            assertEquals(0, controller.start(ownerA, fenrir, ownerA, 5, 2.0, 30_000L));
            controller.onOwnerCombat(ownerA, ownerA);
            assertEquals(0, controller.activeCount());

            // Multi-owner simultaneous summons isolation
            assertEquals(2, controller.start(ownerA, fenrir, enemy, 2, 2.0, 30_000L));
            assertEquals(2, controller.start(ownerB, fenrir, enemy, 2, 2.0, 30_000L));
            assertEquals(4, controller.activeCount());
            assertEquals(2, controller.activeCount(ownerA.getUniqueId()));
            assertEquals(2, controller.activeCount(ownerB.getUniqueId()));
            assertEquals(ownerA.getUniqueId(), controller.ownerOf(spawned.get(0)));
            assertEquals(ownerB.getUniqueId(), controller.ownerOf(spawned.get(2)));
            assertTrue(controller.tagged(spawned.get(0)));
            verify(spawned.get(0)).setPlayerCreated(false);
            verify(spawned.get(0)).setAI(true);
            verify(mobGoals, times(4)).removeAllGoals(any(IronGolem.class));
            verify(mobGoals, times(4)).addGoal(any(IronGolem.class), eq(1), any());

            // External veto isolates per owner without uncancelling external event
            var cancelledHit = mock(EntityDamageByEntityEvent.class);
            when(cancelledHit.isCancelled()).thenReturn(true);
            when(cancelledHit.getEntity()).thenReturn(enemy);
            try (var ctx = DamageContext.enter(ownerA.getUniqueId(), enemy.getUniqueId(), "summon")) {
                controller.onSummonDamageOutcome(cancelledHit);
            }
            verify(cancelledHit, never()).setCancelled(false);
            assertTrue(controller.isVetoed(ownerA.getUniqueId(), enemy.getUniqueId()));
            assertFalse(controller.canStart(ownerA, enemy));
            assertFalse(controller.isVetoed(ownerB.getUniqueId(), enemy.getUniqueId()));

            // Clearing another pet id for ownerA leaves ownerA's Fenrir golems intact
            controller.clear(ownerA.getUniqueId(), "zephyros");
            assertEquals(2, controller.activeCount(ownerA.getUniqueId()));

            // Clearing ownerA's Fenrir removes ONLY ownerA's golems; ownerB's remain active
            controller.clear(ownerA.getUniqueId(), "fenrir");
            assertEquals(0, controller.activeCount(ownerA.getUniqueId()));
            assertEquals(2, controller.activeCount(ownerB.getUniqueId()));
            verify(spawned.get(0)).remove();
            verify(spawned.get(1)).remove();
            verify(spawned.get(2), never()).remove();

            // clearAll removes remaining summons
            controller.clearAll();
            assertEquals(0, controller.activeCount());
            verify(spawned.get(2)).remove();
            verify(spawned.get(3)).remove();
        }
    }

    @Test
    void boundingBoxEdgeDistanceAndResurrectionCooldownFloorWorkCorrectly() {
        var golemBox = new BoundingBox(0, 0, 0, 1.4, 2.7, 1.4);
        var ravagerBox = new BoundingBox(2.4, 0, 0, 4.35, 2.2, 1.95);
        assertEquals(1.0, SummonController.horizontalEdgeDistance(golemBox, ravagerBox), 1e-6);
        assertEquals(0.0, SummonController.verticalEdgeDistance(golemBox, ravagerBox), 1e-6);

        assertEquals(300_000L, ResurrectionController.enforceCooldownFloorMillis(1));
        assertEquals(300_000L, ResurrectionController.enforceCooldownFloorMillis(299));
        assertEquals(300_000L, ResurrectionController.enforceCooldownFloorMillis(300));
        assertEquals(420_000L, ResurrectionController.enforceCooldownFloorMillis(420));

        assertEquals(900, ResurrectionController.clampDurationTicks(60));
        assertEquals(400, ResurrectionController.clampDurationTicks(400));
        assertEquals(1200, ResurrectionController.clampDurationTicks(3000));
    }

    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.CsvSource({
        "lethal,true,true", "nonlethal,true,true", "arrow,true,true", "cancelled,true,false",
        "spawner,false,false", "protected,false,false", "cooldown,false,false",
        "unloaded,true,false", "disabled,false,false", "zero-outcome,true,false"
    })
    void ragnarokThunderOnAcceptedHit(String scenario, boolean bonus, boolean visual) {
        var server = mock(Server.class);
        var services = mock(ServicesManager.class);
        var pm = mock(PluginManager.class);
        var scheduler = mock(org.bukkit.scheduler.BukkitScheduler.class);
        var queued = new ArrayList<Runnable>();
        when(server.getServicesManager()).thenReturn(services);
        when(server.getPluginManager()).thenReturn(pm);
        when(server.getScheduler()).thenReturn(scheduler);
        when(services.getRegistrations(any(Class.class))).thenReturn(List.of());
        doAnswer(inv -> { queued.add(inv.getArgument(1)); return null; })
                .when(scheduler).runTask(any(org.bukkit.plugin.Plugin.class), any(Runnable.class));

        var plugin = mockPlugin(server);
        var settings = mockSettings();
        when(settings.skillsEnabled()).thenReturn(!scenario.equals("disabled"));
        when(settings.ignoreSpawnerMobs()).thenReturn(true);
        var service = mock(PetService.class);
        when(service.plugin()).thenReturn(plugin);
        when(service.settings()).thenReturn(settings);
        when(service.baseEligible(any())).thenReturn(true);
        when(service.effects()).thenReturn(mock(com.abyssaldominion.pets.effect.EffectEngine.class));
        var world = mockWorld();
        var owner = mockPlayer(UUID.randomUUID(), "Owner", world, 0, 0);
        var target = mock(Zombie.class);
        var impact = new Location(world, 2, 64, 0);
        when(target.getWorld()).thenReturn(world);
        when(target.getLocation()).thenReturn(impact);
        when(target.getUniqueId()).thenReturn(UUID.randomUUID());
        when(target.isValid()).thenReturn(true);
        when(target.getHealth()).thenReturn(5.0);
        when(target.getName()).thenReturn("Zombie");
        var targetPdc = mockPdc();
        when(target.getPersistentDataContainer()).thenReturn(targetPdc);
        when(target.getScoreboardTags()).thenReturn(switch(scenario) {
            case "spawner" -> Set.of("abyssalpets_spawner");
            case "protected" -> Set.of("abyssalpets_protected");
            default -> Set.of();
        });
        var yaml = new org.bukkit.configuration.file.YamlConfiguration();
        try (var input = getClass().getResourceAsStream("/pets/ragnarok.yml")) {
            yaml.load(new java.io.InputStreamReader(Objects.requireNonNull(input), java.nio.charset.StandardCharsets.UTF_8));
        } catch (Exception ex) { throw new AssertionError(ex); }
        var cfg = yaml.getConfigurationSection("skills.thunder");
        var live = PetSkill.load(cfg, "thunder", 5, 15, 25, 60, null, "ragnarok");
        assertEquals(20.40677966, live.chanceAt(32, 60), 0.00001);
        assertEquals(6, live.cooldownSecondsAt(32, 60));
        cfg.set("chance.min", 100);
        cfg.set("chance.max", 100);
        var skill = PetSkill.load(cfg, "thunder", 5, 15, 25, 60, null, "ragnarok");
        var pet = mock(Pet.class);
        when(pet.id()).thenReturn("ragnarok");
        when(pet.maxTier()).thenReturn(60);
        when(pet.skills()).thenReturn(List.of(skill));
        when(service.activePets(owner)).thenReturn(List.of(pet));
        when(service.eligible(owner, pet)).thenReturn(true);
        when(service.petData(owner, pet)).thenReturn(new com.abyssaldominion.pets.pet.PetData(32, 0));
        if (scenario.equals("cooldown")) when(service.remainingCooldown(owner, pet, skill)).thenReturn(5L);
        when(service.startCooldown(owner, pet, skill, 6)).thenReturn(true);
        var manager = new SkillManager(plugin, service, settings);
        var event = mock(EntityDamageByEntityEvent.class);
        when(event.getDamage()).thenReturn(2.0);
        when(event.getFinalDamage()).thenReturn(2.0);
        var trigger = scenario.equals("arrow") ? com.abyssaldominion.pets.pet.Trigger.ARROW_ATTACK
                : com.abyssaldominion.pets.pet.Trigger.MELEE_ATTACK;
        manager.prepareHit(event, owner, target, trigger);
        verify(event, times(bonus ? 1 : 0)).setDamage(doubleThat(x -> x > 5 && x < 5.1));
        if (scenario.equals("cancelled")) when(event.isCancelled()).thenReturn(true);
        if (scenario.equals("zero-outcome")) when(event.getFinalDamage()).thenReturn(0.0);
        manager.finishHit(event);
        if (scenario.equals("lethal")) when(target.isDead()).thenReturn(true);
        if (scenario.equals("unloaded")) when(world.isChunkLoaded(anyInt(), anyInt())).thenReturn(false);
        queued.forEach(Runnable::run);
        verify(world, times(visual ? 1 : 0)).strikeLightningEffect(impact);
        verify(world, never()).strikeLightning(any());
        verify(target, never()).damage(anyDouble(), any(Entity.class));
    }

    @Test
    void eggGuardAllowsOnlyAzrathsOwnBusyResurrectionEvent() {
        var service = mock(PetService.class);
        var eggs = mock(com.abyssaldominion.pets.pet.PetEggService.class);
        var skills = mock(SkillManager.class);
        var owner = mock(Player.class);
        when(service.eggs()).thenReturn(eggs);
        when(service.skills()).thenReturn(skills);
        when(eggs.isBusy(owner)).thenReturn(true);

        var listener = new com.abyssaldominion.pets.listener.EggListener(service);
        var authorized = new org.bukkit.event.entity.EntityResurrectEvent(owner, null);
        when(skills.ownsResurrectionReservation(authorized)).thenReturn(true);
        listener.resurrect(authorized);
        assertFalse(authorized.isCancelled());
        authorized.setCancelled(true);
        listener.resurrect(authorized);
        assertTrue(authorized.isCancelled(), "Must never override a separate protection veto");

        var unrelated = new org.bukkit.event.entity.EntityResurrectEvent(owner, null);
        listener.resurrect(unrelated);
        assertTrue(unrelated.isCancelled(), "Busy with an egg transaction is not an Azrath reservation");

        when(eggs.isBusy(owner)).thenReturn(false);
        var inventory = mock(org.bukkit.inventory.PlayerInventory.class);
        var physicalEgg = mock(org.bukkit.inventory.ItemStack.class);
        when(owner.getInventory()).thenReturn(inventory);
        when(inventory.getItem(org.bukkit.inventory.EquipmentSlot.HAND)).thenReturn(physicalEgg);
        when(eggs.isCandidateEgg(physicalEgg)).thenReturn(true);
        var itemEvent = new org.bukkit.event.entity.EntityResurrectEvent(owner, org.bukkit.inventory.EquipmentSlot.HAND);
        listener.resurrect(itemEvent);
        assertTrue(itemEvent.isCancelled(), "Signed pet eggs cannot work as physical totems");
    }
}
