package com.abyssaldominion.pets.skill;

import com.abyssaldominion.pets.pet.*;
import com.abyssaldominion.pets.protection.PetActionEvent;
import com.destroystokyo.paper.entity.ai.Goal;
import com.destroystokyo.paper.entity.ai.GoalKey;
import com.destroystokyo.paper.entity.ai.GoalType;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.vehicle.VehicleEnterEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BoundingBox;

/**
 * Hybrid native-AI + server-authoritative summon controller for Fenrir companion golems.
 * Uses native Paper Pathfinder navigation while enforcing server-owned target selection,
 * strict zero-owner-harm guards, and external plugin cancellation respect.
 */
public final class SummonController implements Listener {
    private static final long TARGET_EXPIRY_MS = 10_000L;
    private static final long VETO_SUPPRESSION_MS = 5_000L;
    private static final long ATTACK_COOLDOWN_MS = 1_200L;
    private static final long ATTACK_STAGGER_MS = 250L;
    private static final double MAX_COMBAT_RANGE_SQ = 24.0 * 24.0;
    private static final double LEASH_TELEPORT_DIST_SQ = 18.0 * 18.0;
    private static final double FOLLOW_START_DIST_SQ = 3.5 * 3.5;
    private static final double MELEE_REACH_HORIZONTAL = 2.2;
    private static final double MELEE_REACH_VERTICAL = 2.5;
    private static final double CHASE_SPEED = 1.25;
    private static final double FOLLOW_SPEED = 1.1;

    private static final class Spirit {
        final UUID golemId;
        final IronGolem entity;
        final UUID ownerId;
        final String petId;
        UUID targetId;
        long targetExpiry;
        final long summonExpiry;
        long nextAttack;
        final double damage;

        Spirit(UUID golemId, IronGolem entity, UUID ownerId, String petId,
                UUID targetId, long targetExpiry, long summonExpiry, long nextAttack, double damage) {
            this.golemId = golemId;
            this.entity = entity;
            this.ownerId = ownerId;
            this.petId = petId;
            this.targetId = targetId;
            this.targetExpiry = targetExpiry;
            this.summonExpiry = summonExpiry;
            this.nextAttack = nextAttack;
            this.damage = damage;
        }
    }

    private final Map<UUID, Spirit> spirits = new LinkedHashMap<>();
    private final Map<UUID, Map<UUID, Long>> vetoedTargets = new HashMap<>();
    private final PetService service;
    private final SkillManager skills;
    private final NamespacedKey marker;
    private final NamespacedKey ownerKey;
    private final NamespacedKey petKey;
    private final NamespacedKey expiryKey;
    private final GoalKey<IronGolem> goalKey;

    public SummonController(PetService service, SkillManager skills) {
        this.service = service;
        this.skills = skills;
        this.marker = new NamespacedKey(service.plugin(), "owned_entity");
        this.ownerKey = new NamespacedKey(service.plugin(), "spirit_owner");
        this.petKey = new NamespacedKey(service.plugin(), "spirit_pet");
        this.expiryKey = new NamespacedKey(service.plugin(), "spirit_expiry");
        this.goalKey = GoalKey.of(IronGolem.class, new NamespacedKey(service.plugin(), "fenrir_companion"));
    }

    public boolean tagged(Entity entity) {
        return entity != null
                && "spirit".equals(entity.getPersistentDataContainer().get(marker, PersistentDataType.STRING));
    }

    public UUID ownerOf(Entity entity) {
        if (entity == null) return null;
        Spirit spirit = spirits.get(entity.getUniqueId());
        if (spirit != null) return spirit.ownerId;
        String raw = entity.getPersistentDataContainer().get(ownerKey, PersistentDataType.STRING);
        if (raw == null) return null;
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private int ownerLimit() {
        return Math.max(1, service.settings().integer("summons.owner-limit", 5));
    }

    private int serverLimit() {
        return Math.max(1, service.settings().integer("summons.server-limit", 32));
    }

    private int countForOwner(UUID ownerId) {
        int count = 0;
        for (Spirit spirit : spirits.values()) {
            if (spirit.ownerId.equals(ownerId)) count++;
        }
        return count;
    }

    public boolean canStart(Player owner, LivingEntity target) {
        if (owner == null || target == null || owner.getUniqueId().equals(target.getUniqueId())) {
            return false;
        }
        if (tagged(target) || isVetoed(owner.getUniqueId(), target.getUniqueId())) {
            return false;
        }
        return spirits.size() < serverLimit()
                && countForOwner(owner.getUniqueId()) < ownerLimit()
                && skills.protection().allows(owner, target, PetActionEvent.Action.SUMMON);
    }

    /** Spawns up to requestedCount server-owned companion golems; returns number actually spawned. */
    public int start(Player owner, Pet pet, LivingEntity target, int requestedCount, double damage, long durationMs) {
        if (owner == null || pet == null || target == null
                || owner.getUniqueId().equals(target.getUniqueId())
                || requestedCount <= 0 || durationMs <= 0
                || !Double.isFinite(damage) || damage <= 0) {
            return 0;
        }
        if (!canStart(owner, target)) {
            return 0;
        }
        int ownerRemaining = ownerLimit() - countForOwner(owner.getUniqueId());
        int serverRemaining = serverLimit() - spirits.size();
        int count = Math.min(requestedCount, Math.min(ownerRemaining, serverRemaining));
        if (count <= 0) {
            return 0;
        }
        long now = service.now();
        long summonExpiry = now + durationMs;
        long targetExpiry = now + TARGET_EXPIRY_MS;
        int made = 0;
        for (int i = 0; i < count && spirits.size() < serverLimit(); i++) {
            Location spawnAt = findSafeSpawnLocation(owner.getLocation(), i, count);
            if (spawnAt == null || spawnAt.getWorld() == null
                    || !spawnAt.getWorld().isChunkLoaded(spawnAt.getBlockX() >> 4, spawnAt.getBlockZ() >> 4)) {
                continue;
            }
            IronGolem golem = spawnAt.getWorld().spawn(spawnAt, IronGolem.class, g -> {
                g.setAI(true);
                g.setAware(true);
                g.setPlayerCreated(false);
                g.setPersistent(false);
                g.setRemoveWhenFarAway(false);
                g.setCanPickupItems(false);
                g.setCollidable(false);
                g.setInvulnerable(true);
                g.setSilent(false);
                g.setGlowing(true);
                g.customName(pet.nameComponent());
                g.setCustomNameVisible(true);
                var pdc = g.getPersistentDataContainer();
                pdc.set(marker, PersistentDataType.STRING, "spirit");
                pdc.set(ownerKey, PersistentDataType.STRING, owner.getUniqueId().toString());
                pdc.set(petKey, PersistentDataType.STRING, pet.id());
                pdc.set(expiryKey, PersistentDataType.LONG, summonExpiry);
            });
            if (!golem.isValid()) {
                continue;
            }
            Bukkit.getMobGoals().removeAllGoals(golem);
            golem.setTarget(null);
            Spirit spirit = new Spirit(
                    golem.getUniqueId(),
                    golem,
                    owner.getUniqueId(),
                    pet.id(),
                    target.getUniqueId(),
                    targetExpiry,
                    summonExpiry,
                    now + (long) i * ATTACK_STAGGER_MS,
                    damage
            );
            spirits.put(golem.getUniqueId(), spirit);
            Bukkit.getMobGoals().addGoal(golem, 1, new CompanionGoal(golem));
            made++;
        }
        return made;
    }

    public int start(Player owner, Pet pet, LivingEntity target, double damage, long durationMs) {
        return start(owner, pet, target, 5, damage, durationMs);
    }

    /** Backwards-compatible overload for callers passing PetSkill directly. */
    public boolean start(Player owner, Pet pet, PetSkill skill, LivingEntity target) {
        if (owner == null || pet == null || skill == null || target == null) {
            return false;
        }
        PetData data = service.petData(owner, pet);
        double dmg = data != null ? skill.amountAt(data.tier(), pet.maxTier()) : skill.amount();
        int requested = skill.action() == SkillAction.GOLEMS ? 5 : 2;
        return start(owner, pet, target, requested, dmg, skill.durationTicks() * 50L) > 0;
    }

    /**
     * Feeds an owner's legitimate combat event (attacked target or hostile attacker) to active spirits.
     * Never scans for arbitrary bystanders.
     */
    public void onOwnerCombat(Player owner, LivingEntity opponent) {
        if (owner == null || opponent == null
                || owner.getUniqueId().equals(opponent.getUniqueId())
                || tagged(opponent)) {
            return;
        }
        UUID ownerId = owner.getUniqueId();
        if (countForOwner(ownerId) == 0) {
            return;
        }
        UUID opponentId = opponent.getUniqueId();
        if (isVetoed(ownerId, opponentId)) {
            return;
        }
        if (!skills.protection().allows(owner, opponent, PetActionEvent.Action.DAMAGE)) {
            return;
        }
        long expiry = service.now() + TARGET_EXPIRY_MS;
        for (Spirit spirit : spirits.values()) {
            if (spirit.ownerId.equals(ownerId)) {
                spirit.targetId = opponentId;
                spirit.targetExpiry = expiry;
            }
        }
    }

    /** Records a short suppression window when an external plugin cancels summon damage on a target. */
    public void onExternalVeto(UUID ownerId, UUID targetId) {
        if (ownerId == null || targetId == null) return;
        long until = service.now() + VETO_SUPPRESSION_MS;
        vetoedTargets.computeIfAbsent(ownerId, k -> new HashMap<>()).put(targetId, until);
        for (Spirit spirit : spirits.values()) {
            if (spirit.ownerId.equals(ownerId) && targetId.equals(spirit.targetId)) {
                spirit.targetId = null;
                spirit.targetExpiry = 0L;
            }
        }
    }

    public boolean isVetoed(UUID ownerId, UUID targetId) {
        if (ownerId == null || targetId == null) return false;
        Map<UUID, Long> perOwner = vetoedTargets.get(ownerId);
        if (perOwner == null) return false;
        Long until = perOwner.get(targetId);
        if (until == null) return false;
        if (until <= service.now()) {
            perOwner.remove(targetId);
            if (perOwner.isEmpty()) vetoedTargets.remove(ownerId);
            return false;
        }
        return true;
    }

    /** Periodic safety enforcement for expiry, owner eligibility, world changes, and leash range. */
    public void tick() {
        long now = service.now();
        pruneVetoes(now);
        for (Spirit spirit : List.copyOf(spirits.values())) {
            IronGolem golem = spirit.entity;
            Player owner = Bukkit.getPlayer(spirit.ownerId);
            Pet pet = service.petManager().pet(spirit.petId);
            if (now >= spirit.summonExpiry
                    || !golem.isValid()
                    || owner == null || !owner.isOnline() || owner.isDead()
                    || !service.eligible(owner, pet)
                    || !golem.getWorld().equals(owner.getWorld())) {
                remove(spirit.golemId);
                continue;
            }
            if (golem.getLocation().distanceSquared(owner.getLocation()) > LEASH_TELEPORT_DIST_SQ) {
                teleportNearOwner(golem, owner);
            }
            // Validate current target expiry/eligibility even if entity AI was throttled.
            resolveValidTarget(spirit, owner, now);
        }
    }

    private void pruneVetoes(long now) {
        var it = vetoedTargets.entrySet().iterator();
        while (it.hasNext()) {
            var map = it.next().getValue();
            map.entrySet().removeIf(e -> e.getValue() <= now);
            if (map.isEmpty()) it.remove();
        }
    }

    private LivingEntity resolveValidTarget(Spirit spirit, Player owner, long now) {
        UUID targetId = spirit.targetId;
        if (targetId == null) return null;
        if (now >= spirit.targetExpiry || targetId.equals(spirit.ownerId) || isVetoed(spirit.ownerId, targetId)) {
            spirit.targetId = null;
            spirit.targetExpiry = 0L;
            return null;
        }
        Entity raw = Bukkit.getEntity(targetId);
        if (!(raw instanceof LivingEntity target)
                || !target.isValid()
                || target.isDead()
                || tagged(target)
                || target.getUniqueId().equals(owner.getUniqueId())
                || !owner.getWorld().equals(target.getWorld())
                || !spirit.entity.getWorld().equals(target.getWorld())
                || owner.getLocation().distanceSquared(target.getLocation()) > MAX_COMBAT_RANGE_SQ
                || !skills.protection().allows(owner, target, PetActionEvent.Action.DAMAGE)) {
            spirit.targetId = null;
            spirit.targetExpiry = 0L;
            return null;
        }
        return target;
    }

    private void teleportNearOwner(IronGolem golem, Player owner) {
        Location dest = findSafeSpawnLocation(owner.getLocation(), 0, 1);
        if (dest != null && dest.getWorld() != null
                && dest.getWorld().isChunkLoaded(dest.getBlockX() >> 4, dest.getBlockZ() >> 4)) {
            golem.getPathfinder().stopPathfinding();
            golem.teleport(dest);
        }
    }

    private Location findSafeSpawnLocation(Location origin, int index, int total) {
        if (origin == null || origin.getWorld() == null) return null;
        World world = origin.getWorld();
        int count = Math.max(1, total);
        double baseAngle = (index * 2.0 * Math.PI) / count;
        double[] radii = {2.0, 1.4, 2.5};
        for (double radius : radii) {
            for (int attempt = 0; attempt < 4; attempt++) {
                double angle = baseAngle + attempt * (Math.PI / 2.0);
                double x = origin.getX() + Math.cos(angle) * radius;
                double z = origin.getZ() + Math.sin(angle) * radius;
                int bx = Location.locToBlock(x);
                int bz = Location.locToBlock(z);
                if (!world.isChunkLoaded(bx >> 4, bz >> 4)) continue;
                for (int dy : new int[]{0, 1, -1, 2, -2}) {
                    int by = origin.getBlockY() + dy;
                    if (by <= world.getMinHeight() + 1 || by >= world.getMaxHeight() - 3) continue;
                    var below = world.getBlockAt(bx, by - 1, bz);
                    var feet = world.getBlockAt(bx, by, bz);
                    var mid = world.getBlockAt(bx, by + 1, bz);
                    var head = world.getBlockAt(bx, by + 2, bz);
                    if (!below.isPassable() && feet.isPassable() && mid.isPassable() && head.isPassable()) {
                        return new Location(world, bx + 0.5, by, bz + 0.5, origin.getYaw(), 0f);
                    }
                }
            }
        }
        return origin.clone();
    }

    static double horizontalEdgeDistance(BoundingBox a, BoundingBox b) {
        double dx = Math.max(0.0, Math.max(a.getMinX() - b.getMaxX(), b.getMinX() - a.getMaxX()));
        double dz = Math.max(0.0, Math.max(a.getMinZ() - b.getMaxZ(), b.getMinZ() - a.getMaxZ()));
        return Math.hypot(dx, dz);
    }

    static double verticalEdgeDistance(BoundingBox a, BoundingBox b) {
        return Math.max(0.0, Math.max(a.getMinY() - b.getMaxY(), b.getMinY() - a.getMaxY()));
    }

    private final class CompanionGoal implements Goal<IronGolem> {
        private final IronGolem golem;
        private int repathCounter;

        CompanionGoal(IronGolem golem) {
            this.golem = golem;
        }

        @Override
        public boolean shouldActivate() {
            return golem.isValid() && spirits.containsKey(golem.getUniqueId());
        }

        @Override
        public boolean shouldStayActive() {
            return shouldActivate();
        }

        @Override
        public void stop() {
            golem.getPathfinder().stopPathfinding();
        }

        @Override
        public void tick() {
            Spirit spirit = spirits.get(golem.getUniqueId());
            if (spirit == null || !golem.isValid()) {
                remove(golem.getUniqueId());
                return;
            }
            long now = service.now();
            Player owner = Bukkit.getPlayer(spirit.ownerId);
            Pet pet = service.petManager().pet(spirit.petId);
            if (now >= spirit.summonExpiry
                    || owner == null || !owner.isOnline() || owner.isDead()
                    || !service.eligible(owner, pet)
                    || !golem.getWorld().equals(owner.getWorld())) {
                remove(spirit.golemId);
                return;
            }
            double ownerDistSq = golem.getLocation().distanceSquared(owner.getLocation());
            if (ownerDistSq > LEASH_TELEPORT_DIST_SQ) {
                teleportNearOwner(golem, owner);
                return;
            }
            LivingEntity target = resolveValidTarget(spirit, owner, now);
            if (target != null) {
                golem.lookAt(target);
                BoundingBox golemBox = golem.getBoundingBox();
                BoundingBox targetBox = target.getBoundingBox();
                double horizDist = horizontalEdgeDistance(golemBox, targetBox);
                double vertDist = verticalEdgeDistance(golemBox, targetBox);
                if (horizDist > 1.0 && (++repathCounter >= 4 || !golem.getPathfinder().hasPath())) {
                    repathCounter = 0;
                    golem.getPathfinder().moveTo(target, CHASE_SPEED);
                }
                if (horizDist <= MELEE_REACH_HORIZONTAL
                        && vertDist <= MELEE_REACH_VERTICAL
                        && now >= spirit.nextAttack
                        && target.getNoDamageTicks() <= target.getMaximumNoDamageTicks() / 2) {
                    // Belt-and-suspenders zero-owner-harm invariant before attack.
                    if (target.getUniqueId().equals(owner.getUniqueId())) {
                        spirit.targetId = null;
                        return;
                    }
                    golem.playEffect(EntityEffect.ENTITY_ATTACK);
                    golem.getWorld().playSound(golem.getLocation(), Sound.ENTITY_IRON_GOLEM_ATTACK, 0.8f, 1.0f);
                    spirit.nextAttack = now + ATTACK_COOLDOWN_MS;
                    skills.damage(owner, target, spirit.damage, "summon");
                }
            } else {
                if (ownerDistSq > FOLLOW_START_DIST_SQ) {
                    if (++repathCounter >= 6 || !golem.getPathfinder().hasPath()) {
                        repathCounter = 0;
                        golem.getPathfinder().moveTo(owner, FOLLOW_SPEED);
                    }
                } else {
                    golem.getPathfinder().stopPathfinding();
                }
            }
        }

        @Override
        public GoalKey<IronGolem> getKey() {
            return goalKey;
        }

        @Override
        public EnumSet<GoalType> getTypes() {
            return EnumSet.of(GoalType.MOVE, GoalType.LOOK, GoalType.TARGET);
        }
    }

    private void remove(UUID id) {
        Spirit spirit = spirits.remove(id);
        if (spirit != null && spirit.entity != null) {
            spirit.entity.remove();
        }
    }

    public void clear(Player p) {
        if (p != null) {
            clear(p.getUniqueId());
        }
    }

    public void clear(UUID ownerId) {
        if (ownerId == null) return;
        vetoedTargets.remove(ownerId);
        for (Spirit s : List.copyOf(spirits.values())) {
            if (s.ownerId.equals(ownerId)) {
                remove(s.golemId);
            }
        }
    }

    public void clear(UUID ownerId, String petId) {
        if (ownerId == null || petId == null) return;
        for (Spirit s : List.copyOf(spirits.values())) {
            if (s.ownerId.equals(ownerId) && petId.equals(s.petId)) {
                remove(s.golemId);
            }
        }
    }

    public void clearAll() {
        vetoedTargets.clear();
        for (UUID id : List.copyOf(spirits.keySet())) {
            remove(id);
        }
    }

    public void recover() {
        for (World w : service.plugin().getServer().getWorlds()) {
            for (Entity e : w.getEntities()) {
                if (tagged(e) && !spirits.containsKey(e.getUniqueId())) {
                    e.remove();
                }
            }
        }
    }

    @EventHandler
    public void loaded(EntitiesLoadEvent event) {
        for (Entity e : event.getEntities()) {
            if (tagged(e) && !spirits.containsKey(e.getUniqueId())) {
                e.remove();
            }
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onTarget(EntityTargetEvent event) {
        if (tagged(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onTargetLiving(EntityTargetLivingEntityEvent event) {
        if (tagged(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDamageByEntity(EntityDamageByEntityEvent event) {
        if (tagged(event.getDamager()) && !DamageContext.active()) {
            event.setCancelled(true);
            return;
        }
        if (tagged(event.getEntity())) {
            event.setCancelled(true);
            return;
        }
        if (event.getEntity() instanceof Player victim && DamageContext.active()) {
            var attr = DamageContext.current();
            if (attr != null && "summon".equals(attr.source()) && victim.getUniqueId().equals(attr.owner())) {
                event.setCancelled(true);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onSummonDamageOutcome(EntityDamageByEntityEvent event) {
        if (!event.isCancelled() || !DamageContext.active()) return;
        var attr = DamageContext.current();
        if (attr != null && "summon".equals(attr.source()) && event.getEntity() instanceof LivingEntity victim) {
            onExternalVeto(attr.owner(), victim.getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDamage(EntityDamageEvent event) {
        if (tagged(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPortal(EntityPortalEvent event) {
        if (tagged(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onInteract(PlayerInteractEntityEvent event) {
        if (tagged(event.getRightClicked())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onLeash(PlayerLeashEntityEvent event) {
        if (tagged(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onVehicleEnter(VehicleEnterEvent event) {
        if (tagged(event.getEntered())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void death(EntityDeathEvent event) {
        if (tagged(event.getEntity())) {
            event.getDrops().clear();
            event.setDroppedExp(0);
            spirits.remove(event.getEntity().getUniqueId());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void breed(EntityBreedEvent event) {
        if (tagged(event.getMother()) || tagged(event.getFather())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void tame(EntityTameEvent event) {
        if (tagged(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    public int activeCount() {
        return spirits.size();
    }

    public int activeCount(UUID ownerId) {
        return ownerId == null ? 0 : countForOwner(ownerId);
    }
}
