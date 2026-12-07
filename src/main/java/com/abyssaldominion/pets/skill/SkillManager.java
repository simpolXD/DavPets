package com.abyssaldominion.pets.skill;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import com.abyssaldominion.pets.config.Settings;
import com.abyssaldominion.pets.effect.EffectType;
import com.abyssaldominion.pets.pet.*;
import com.abyssaldominion.pets.protection.*;
import com.abyssaldominion.pets.text.Text;
import com.abyssaldominion.pets.util.Sounds;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.*;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.entity.*;
import org.bukkit.event.player.PlayerItemDamageEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/** Main-thread coordinator. Cooldown authority is persistent, not in this runtime. */
public final class SkillManager implements org.bukkit.event.Listener {
    private record Proc(Pet pet, PetSkill skill, PetSkill.Resolved resolved, double allocatedBonus) {}
    private record HitPlan(Player owner, LivingEntity victim, List<Proc> procs, double siphonAllocated, double marginalHealthLoss) {}
    private record Ward(String pet, long until, double reduction) {}
    private record SavedFireResistance(long lockUntil, PotionEffect prior, long capturedAt) {}

    private static final class Burn {
        final Player owner;
        final String pet;
        final UUID instance;
        final UUID target;
        final double amount;
        int remaining;
        long next;

        Burn(Player owner, Pet pet, PetData data, LivingEntity target, double amount, long now, int pulses) {
            this.owner = owner;
            this.pet = pet.id();
            this.instance = data.instanceId();
            this.target = target.getUniqueId();
            this.amount = amount;
            this.remaining = pulses;
            this.next = now + 1000;
        }
    }

    private final AbyssalPetsPlugin plugin;
    private final PetService service;
    private final Settings settings;
    private final ProtectionPolicy protection;
    private final BonusBudget budget = new BonusBudget();
    private final Map<EntityDamageByEntityEvent, HitPlan> hits = new IdentityHashMap<>();
    private final Set<String> reserved = new HashSet<>();
    private final Map<UUID, List<Ward>> wards = new HashMap<>();
    private final Map<String, Burn> burns = new HashMap<>();
    private final Map<UUID, Long> combat = new HashMap<>();
    private final Map<UUID, SavedFireResistance> fireLocks = new HashMap<>();
    private final FlightController flight;
    private final SummonController summons;
    private final ResurrectionController resurrection;
    private boolean started;

    public SkillManager(AbyssalPetsPlugin plugin, PetService service, Settings settings) {
        this.plugin = plugin;
        this.service = service;
        this.settings = settings;
        protection = new ProtectionPolicy(service);
        flight = new FlightController(service, this);
        summons = new SummonController(service, this);
        resurrection = new ResurrectionController(service, this);
    }

    public void start() {
        if (started) return;
        started = true;
        var events = plugin.getServer().getPluginManager();
        events.registerEvents(this, plugin);
        events.registerEvents(summons, plugin);
        events.registerEvents(resurrection, plugin);
        summons.recover();
    }

    public ProtectionPolicy protection() { return protection; }
    public FlightController flight() { return flight; }
    public SummonController summons() { return summons; }

    public boolean ownsResurrectionReservation(org.bukkit.event.entity.EntityResurrectEvent event) {
        return resurrection.ownsReservation(event);
    }

    private String key(Player p, Pet pet, PetSkill s) {
        return p.getUniqueId() + "/" + pet.id() + "/" + s.id();
    }

    private boolean available(Player p, Pet pet, PetSkill s) {
        return settings.skillsEnabled() && service.eligible(p, pet)
                && service.remainingCooldown(p, pet, s) == 0
                && !reserved.contains(key(p, pet, s));
    }

    private PetSkill.Resolved resolve(Player owner, Pet pet, PetSkill s) {
        PetData d = service.petData(owner, pet);
        if (d == null) return null;
        PetTierStats stats = pet.resolveAt(d.tier(), settings);
        PetSkill.Resolved resolved = stats == null ? null : stats.skill(s);
        return resolved != null ? resolved : s.resolveAt(d.tier(), pet.maxTier(), settings);
    }

    private boolean rolls(PetSkill.Resolved resolved) {
        return resolved != null && ThreadLocalRandom.current().nextDouble(100) < resolved.chance();
    }

    private static boolean isHitThunder(PetSkill skill) {
        return skill.action() == SkillAction.THUNDER && skill.target() == SkillTarget.ENEMY
                && switch (skill.trigger()) {
                    case "ATTACK_HIT", "MELEE_ATTACK", "ARROW_ATTACK" -> true;
                    default -> false;
                };
    }

    /** HIGH: bonus participates in the original armored, cancellable and invulnerability-aware hit. */
    public void prepareHit(EntityDamageByEntityEvent event, Player owner, LivingEntity target, Trigger trigger) {
        if (DamageContext.active() || event.getFinalDamage() <= 0
                || !protection.allows(owner, target, PetActionEvent.Action.DAMAGE)) {
            return;
        }
        double passive = event.getDamage()
                * Math.max(0, service.effects().value(owner, trigger == Trigger.ARROW_ATTACK
                        ? EffectType.ARROW_DAMAGE_MULTIPLIER : EffectType.DAMAGE_MULTIPLIER) - 1);
        var procs = new ArrayList<Proc>();
        double otherBonusAllocated = 0;
        double siphonAllocated = 0;
        for (Pet pet : service.activePets(owner)) {
            for (PetSkill s : pet.skills()) {
                boolean hitThunder = isHitThunder(s);
                if (hitThunder && (summons.tagged(target)
                        || settings.ignoreSpawnerMobs() && target.getScoreboardTags().contains("abyssalpets_spawner"))) {
                    continue;
                }
                if ((hitThunder || s.action() == SkillAction.SIPHON || s.action() == SkillAction.DAMAGE || s.action() == SkillAction.LIGHTNING)
                        && (Objects.equals(s.trigger(), trigger.name()) || s.trigger().equals("ATTACK_HIT"))
                        && available(owner, pet, s)) {
                    PetSkill.Resolved resolved = resolve(owner, pet, s);
                    if (resolved == null || !rolls(resolved)) continue;
                    // Route ALL hit bonus damage (including SIPHON) through BonusBudget + PvP scaling.
                    // A budget-starved proc receives 0 and never enters procs or burns its cooldown.
                    double allocated = takeBudget(owner, target, resolved.amount());
                    if (allocated <= 0) continue;
                    reserved.add(key(owner, pet, s));
                    procs.add(new Proc(pet, s, resolved, allocated));
                    if (s.action() == SkillAction.SIPHON) {
                        siphonAllocated += allocated;
                    } else {
                        otherBonusAllocated += allocated;
                    }
                }
            }
        }
        double baseDamage = event.getDamage();
        double nonSiphonBonus = passive + otherBonusAllocated;
        if (nonSiphonBonus > 0) {
            event.setDamage(baseDamage + nonSiphonBonus);
        }
        double withoutSiphon = Math.min(target.getHealth(), Math.max(0, event.getFinalDamage()));
        if (siphonAllocated > 0) {
            event.setDamage(baseDamage + nonSiphonBonus + siphonAllocated);
        }
        double marginal = Math.max(0, Math.min(target.getHealth(), event.getFinalDamage()) - withoutSiphon);
        if (!procs.isEmpty()) {
            hits.put(event, new HitPlan(owner, target, List.copyOf(procs), siphonAllocated, marginal));
        }
    }

    /** MONITOR: observe outcome, release reservations, never modify the event. */
    public void finishHit(EntityDamageByEntityEvent event) {
        var hit = hits.remove(event);
        if (hit == null) return;
        for (var proc : hit.procs()) {
            reserved.remove(key(hit.owner(), proc.pet(), proc.skill()));
            if (event.isCancelled() || event.getFinalDamage() <= 0
                    || !service.startCooldown(hit.owner(), proc.pet(), proc.skill(), proc.resolved().cooldownSeconds())) {
                continue;
            }
            double transferred = hit.siphonAllocated() > 0 && proc.skill().action() == SkillAction.SIPHON
                    ? Math.min(event.getFinalDamage(), hit.marginalHealthLoss())
                            * (proc.allocatedBonus() / hit.siphonAllocated())
                    : 0;
            // Capture the approved hit location before a lethal hit removes the entity.
            var thunderAt = isHitThunder(proc.skill()) ? hit.victim().getLocation() : null;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (event.isCancelled() || !service.eligible(hit.owner(), proc.pet())) return;
                if (thunderAt != null) {
                    if (!hit.owner().getWorld().equals(thunderAt.getWorld())
                            || !thunderAt.getWorld().isChunkLoaded(thunderAt.getBlockX() >> 4, thunderAt.getBlockZ() >> 4)
                            || (!hit.victim().isDead()
                                && !protection.allows(hit.owner(), hit.victim(), PetActionEvent.Action.DAMAGE))) {
                        return;
                    }
                    thunderAt.getWorld().strikeLightningEffect(thunderAt);
                }
                if (proc.skill().action() == SkillAction.SIPHON) {
                    heal(hit.owner(), transferred);
                }
                if (proc.skill().action() == SkillAction.LIGHTNING
                        && protection.allows(hit.owner(), hit.victim(), PetActionEvent.Action.DAMAGE)) {
                    hit.victim().getWorld().strikeLightningEffect(hit.victim().getLocation());
                }
                feedback(hit.owner(), hit.victim(), proc.pet(), proc.skill(), proc.resolved().cooldownSeconds());
            });
        }
    }

    public void trigger(Player owner, LivingEntity enemy, Trigger trigger) { trigger(owner, trigger, enemy); }

    public void trigger(Player owner, Trigger trigger, LivingEntity enemy) {
        if (DamageContext.active() || owner == null || trigger == null || !settings.skillsEnabled()) return;
        for (Pet pet : service.activePets(owner)) {
            for (PetSkill s : pet.skills()) {
                if (!(Objects.equals(s.trigger(), trigger.name())
                        || s.trigger().equals("ATTACK_HIT") && (trigger == Trigger.MELEE_ATTACK || trigger == Trigger.ARROW_ATTACK))
                        || s.action() == SkillAction.RESURRECT
                        || s.action() == SkillAction.SIPHON
                        || s.action() == SkillAction.DAMAGE
                        || s.action() == SkillAction.LIGHTNING
                        || isHitThunder(s)
                        || !available(owner, pet, s)) {
                    continue;
                }
                PetSkill.Resolved resolved = resolve(owner, pet, s);
                if (resolved == null || !rolls(resolved)) continue;
                execute(owner, enemy, pet, s, resolved);
            }
        }
    }

    public boolean manual(Player owner, String id) {
        Pet pet = service.petByInput(id);
        if (!owner.hasPermission("abyssalpets.skill.use") || pet == null || !service.eligible(owner, pet)) return false;
        LivingEntity target = aim(owner);
        for (PetSkill s : pet.skills()) {
            if (s.manual() && s.action() != SkillAction.RESURRECT && available(owner, pet, s)) {
                PetSkill.Resolved resolved = resolve(owner, pet, s);
                if (resolved == null) return false;
                return execute(owner, target, pet, s, resolved);
            }
        }
        return false;
    }

    private LivingEntity aim(Player owner) {
        var hit = owner.getWorld().rayTraceEntities(
                owner.getEyeLocation(), owner.getEyeLocation().getDirection(), 12, .5,
                e -> e instanceof LivingEntity && !e.getUniqueId().equals(owner.getUniqueId()));
        return hit != null && hit.getHitEntity() instanceof LivingEntity living ? living : null;
    }

    private PetActionEvent.Action policy(PetSkill s) {
        return switch (s.action()) {
            case HEAL, WARD -> PetActionEvent.Action.HEAL;
            case POTION -> s.target() == SkillTarget.SELF ? PetActionEvent.Action.HEAL : PetActionEvent.Action.DEBUFF;
            case KNOCKBACK -> PetActionEvent.Action.KNOCKBACK;
            case SUMMON, GOLEMS -> PetActionEvent.Action.SUMMON;
            case FLIGHT -> PetActionEvent.Action.FLIGHT;
            case RESURRECT -> PetActionEvent.Action.RESURRECT;
            default -> PetActionEvent.Action.DAMAGE;
        };
    }

    private boolean execute(Player owner, LivingEntity enemy, Pet pet, PetSkill s, PetSkill.Resolved r) {
        LivingEntity target = s.target() == SkillTarget.SELF ? owner : enemy;
        if (r == null || !available(owner, pet, s) || !protection.allows(owner, target, policy(s))) return false;
        if (s.action() == SkillAction.FLIGHT && !flight.canStart(owner)) return false;
        if ((s.action() == SkillAction.SUMMON || s.action() == SkillAction.GOLEMS) && !summons.canStart(owner, enemy)) return false;
        var d = service.petData(owner, pet);
        if (d == null) return false;
        String key = key(owner, pet, s);
        if (!reserved.add(key)) return false;
        try {
            if (s.action() == SkillAction.GOLEMS || s.action() == SkillAction.SUMMON) {
                int spawned = summons.start(owner, pet, enemy, r.summonCount(), r.amount(), r.durationTicks() * 50L);
                if (spawned <= 0) return false;
                service.startCooldown(owner, pet, s, r.cooldownSeconds());
                feedback(owner, target, pet, s, r.cooldownSeconds());
                return true;
            }
            if (s.action() == SkillAction.FLIGHT) {
                if (!flight.start(owner, pet, s)) return false;
                service.startCooldown(owner, pet, s, r.cooldownSeconds());
                feedback(owner, target, pet, s, r.cooldownSeconds());
                return true;
            }
            if (!service.startCooldown(owner, pet, s, r.cooldownSeconds())) return false;
            double amount = r.amount();
            int durationTicks = r.durationTicks();
            int amplifier = r.amplifier();
            switch (s.action()) {
                case DISINTEGRATE -> applyDisintegrate(target, Math.max(1, (int) Math.round(amount)));
                case SUPPRESS_FIRE -> applyFireSuppression(target, durationTicks);
                case CRIPPLE -> {
                    for (var effect : s.crippleEffects()) {
                        var type = switch (effect) {
                            case SLOWNESS -> PotionEffectType.SLOWNESS;
                            case WEAKNESS -> PotionEffectType.WEAKNESS;
                            case BLINDNESS -> PotionEffectType.BLINDNESS;
                        };
                        addPotion(target, type, durationTicks, amplifier);
                    }
                }
                case THUNDER -> {
                    // Visual-only lightning + owner-attributed damage after hurt i-frame window.
                    // Prevents fire, creeper charge, villager->witch, and item-frame griefing.
                    final double thunderDamage = amount;
                    plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                        if (!service.eligible(owner, pet) || !target.isValid() || target.isDead()
                                || !protection.allows(owner, target, PetActionEvent.Action.DAMAGE)) {
                            return;
                        }
                        target.getWorld().strikeLightningEffect(target.getLocation());
                        damage(owner, target, thunderDamage, "thunder");
                    }, Math.max(1L, target.getNoDamageTicks() / 2L + 1L));
                }
                case HEAL -> heal(owner, amount);
                case WARD -> {
                    heal(owner, amount);
                    wards.computeIfAbsent(owner.getUniqueId(), k -> new ArrayList<>())
                            .add(new Ward(pet.id(), service.now() + durationTicks * 50L, r.ward()));
                }
                case POTION -> {
                    addPotion(target, Registry.MOB_EFFECT.get(NamespacedKey.minecraft(s.potionName())),
                            durationTicks, amplifier);
                    if (s.potionName().equals("darkness")) {
                        addPotion(target, PotionEffectType.WEAKNESS, durationTicks, 0);
                    }
                }
                case IGNITE -> {
                    if (burns.size() < 1024) {
                        int pulses = Math.max(1, Math.min(3, durationTicks / 20 - 1));
                        burns.put(owner.getUniqueId() + "/" + enemy.getUniqueId(),
                                new Burn(owner, pet, d, enemy, amount, service.now(), pulses));
                    }
                }
                case AOE -> {
                    int scanned = 0;
                    int hitsLanded = 0;
                    var victims = new ArrayList<LivingEntity>();
                    if (!enemy.getUniqueId().equals(owner.getUniqueId()) && !summons.tagged(enemy)) {
                        victims.add(enemy);
                    }
                    double radius = r.radius();
                    for (Entity e : enemy.getNearbyEntities(radius, radius, radius)) {
                        if (++scanned > 64) break;
                        if (e instanceof LivingEntity living
                                && !living.getUniqueId().equals(owner.getUniqueId())
                                && !living.getUniqueId().equals(enemy.getUniqueId())
                                && !summons.tagged(living)) {
                            victims.add(living);
                        }
                    }
                    for (var victim : victims) {
                        if (hitsLanded >= r.maxTargets()) break;
                        if (victim.getLocation().distanceSquared(enemy.getLocation()) <= radius * radius
                                && protection.allows(owner, victim, PetActionEvent.Action.DAMAGE)) {
                            damage(owner, victim, amount, "aoe");
                            hitsLanded++;
                        }
                    }
                }
                case KNOCKBACK -> {
                    if (!enemy.getUniqueId().equals(owner.getUniqueId())) {
                        var delta = enemy.getLocation().toVector().subtract(owner.getLocation().toVector());
                        if (delta.lengthSquared() > .001) {
                            enemy.setVelocity(enemy.getVelocity()
                                    .add(delta.normalize().multiply(Math.min(1, amount)).setY(.25)));
                        }
                    }
                }
                case DAMAGE -> damage(owner, enemy, amount, "strike");
                case LIGHTNING -> {
                    enemy.getWorld().strikeLightningEffect(enemy.getLocation());
                    damage(owner, enemy, amount, "lightning");
                }
                case DRAIN -> {
                    double dealt = damage(owner, enemy, amount, "drain");
                    if (dealt > 0) heal(owner, Math.min(2, dealt * s.drainFraction()));
                }
                case SIPHON -> {
                    double dealt = damage(owner, enemy, amount, "siphon");
                    if (dealt > 0) heal(owner, dealt);
                }
                case GOLEMS, SUMMON, FLIGHT -> throw new IllegalStateException("Handled before cooldown");
                case RESURRECT -> throw new IllegalStateException("Resurrection cannot be cast");
            }
            feedback(owner, target, pet, s, r.cooldownSeconds());
            return true;
        } finally {
            reserved.remove(key);
        }
    }

    private void applyDisintegrate(LivingEntity target, int rawWear) {
        var equipment = target.getEquipment();
        if (equipment == null) return;
        for (var slot : List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET)) {
            ItemStack item = equipment.getItem(slot);
            if (item == null || item.getType().isAir()) continue;
            if (!(item.getItemMeta() instanceof Damageable meta) || meta.isUnbreakable()) continue;
            int maximum = meta.hasMaxDamage() ? meta.getMaxDamage() : item.getType().getMaxDurability();
            if (maximum <= 0) continue;

            int unbreaking = item.getEnchantmentLevel(Enchantment.UNBREAKING);
            int appliedWear = 0;
            for (int i = 0; i < rawWear; i++) {
                if (unbreaking <= 0 || ThreadLocalRandom.current().nextInt(unbreaking + 1) == 0) {
                    appliedWear++;
                }
            }
            if (appliedWear <= 0) continue;

            if (target instanceof Player victimPlayer) {
                var damageEvent = new PlayerItemDamageEvent(victimPlayer, item, appliedWear, appliedWear);
                plugin.getServer().getPluginManager().callEvent(damageEvent);
                if (damageEvent.isCancelled() || damageEvent.getDamage() <= 0) continue;
                appliedWear = damageEvent.getDamage();
            }

            long wear = (long) meta.getDamage() + appliedWear;
            if (wear >= maximum) {
                equipment.setItem(slot, null);
            } else {
                meta.setDamage((int) wear);
                item.setItemMeta(meta);
                equipment.setItem(slot, item);
            }
        }
    }

    private void applyFireSuppression(LivingEntity target, int durationTicks) {
        var type = PotionEffectType.FIRE_RESISTANCE;
        long now = service.now();
        long newLockUntil = now + 50L * durationTicks;
        UUID targetId = target.getUniqueId();
        SavedFireResistance existing = fireLocks.get(targetId);
        long effectiveLockUntil;
        if (existing != null && existing.lockUntil() > now) {
            // Re-triggered while already suppressed: extend lock WITHOUT clobbering original prior effect.
            effectiveLockUntil = Math.max(existing.lockUntil(), newLockUntil);
            fireLocks.put(targetId, new SavedFireResistance(effectiveLockUntil, existing.prior(), existing.capturedAt()));
        } else {
            effectiveLockUntil = newLockUntil;
            PotionEffect prior = target.getPotionEffect(type);
            fireLocks.put(targetId, new SavedFireResistance(effectiveLockUntil, prior, now));
        }
        target.removePotionEffect(type);
        target.getPersistentDataContainer().set(lockKey(), PersistentDataType.LONG, effectiveLockUntil);

        long delayTicks = Math.max(1L, (effectiveLockUntil - now + 49L) / 50L);
        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
            SavedFireResistance current = fireLocks.get(targetId);
            if (current == null || current.lockUntil() > service.now() + 50L) {
                return;
            }
            fireLocks.remove(targetId);
            if (!target.isValid()) return;
            var pdc = target.getPersistentDataContainer();
            if (pdc.getOrDefault(lockKey(), PersistentDataType.LONG, 0L) > service.now() + 50L) {
                return;
            }
            pdc.remove(lockKey());
            PotionEffect prior = current.prior();
            if (prior == null) return;
            if (prior.isInfinite()) {
                target.addPotionEffect(new PotionEffect(type, -1, prior.getAmplifier(),
                        prior.isAmbient(), prior.hasParticles(), prior.hasIcon()));
            } else {
                int elapsedTicks = (int) Math.max(0L, (service.now() - current.capturedAt()) / 50L);
                int remaining = prior.getDuration() - elapsedTicks;
                if (remaining > 0) {
                    target.addPotionEffect(new PotionEffect(type, remaining, prior.getAmplifier(),
                            prior.isAmbient(), prior.hasParticles(), prior.hasIcon()));
                }
            }
        }, delayTicks);
    }

    private double takeBudget(Player owner, LivingEntity target, double amount) {
        boolean pvp = target instanceof Player;
        double scale = pvp ? settings.number("balance.pvp-scaling", .5) : 1;
        return budget.take(owner.getUniqueId(), target.getUniqueId(), service.now(), amount * scale,
                settings.number(pvp ? "balance.pvp-bonus-per-victim-hp" : "balance.bonus-per-victim-hp",
                        pvp ? 2 : 4),
                settings.integer("balance.bonus-window-millis", 1000));
    }

    public double damage(Player owner, LivingEntity target, double amount, String source) {
        if (!protection.allows(owner, target, PetActionEvent.Action.DAMAGE)) return 0;
        double allowed = takeBudget(owner, target, amount);
        if (allowed <= 0) return 0;
        double before = target.getHealth();
        try (var context = DamageContext.enter(owner.getUniqueId(), target.getUniqueId(), source)) {
            target.damage(allowed, owner);
        }
        return Math.max(0, Math.min(before, before - target.getHealth()));
    }

    public void heal(Player owner, double amount) {
        if (Double.isFinite(amount) && amount > 0
                && protection.allows(owner, owner, PetActionEvent.Action.HEAL)) {
            owner.heal(Math.min(4, amount), EntityRegainHealthEvent.RegainReason.CUSTOM);
        }
    }

    private void addPotion(LivingEntity target, PotionEffectType type, int duration, int amplifier) {
        if (type == null) return;
        var old = target.getPotionEffect(type);
        if (old != null && (old.getAmplifier() > amplifier || (old.getAmplifier() == amplifier && old.getDuration() >= duration))) {
            return;
        }
        target.addPotionEffect(new PotionEffect(type, duration, amplifier, false, true, true));
    }

    public double wardReduction(Player p) {
        double sum = 0;
        for (var ward : wards.getOrDefault(p.getUniqueId(), List.of())) {
            if (ward.until() > service.now() && service.eligible(p, service.petManager().pet(ward.pet()))) {
                sum += ward.reduction();
            }
        }
        return Math.min(settings.number("balance.reduction-cap", .35), sum);
    }

    public void recordCombat(Player p) {
        if (p != null) combat.put(p.getUniqueId(), service.now() + settings.integer("flight.combat-seconds", 10) * 1000L);
    }

    public void onOwnerCombat(Player owner, LivingEntity opponent) {
        if (owner == null) return;
        recordCombat(owner);
        if (opponent != null && !owner.getUniqueId().equals(opponent.getUniqueId())) {
            summons.onOwnerCombat(owner, opponent);
        }
    }

    public boolean inCombat(Player p) {
        return p != null && combat.getOrDefault(p.getUniqueId(), 0L) > service.now();
    }

    public boolean hasActiveFlight(Player owner) {
        if (owner == null || flight.activeCount() <= 0) return false;
        return owner.getPersistentDataContainer().has(
                new NamespacedKey(plugin, "flight_lease"), PersistentDataType.LONG);
    }

    public void feedback(Player owner, LivingEntity target, Pet pet, PetSkill s) {
        feedback(owner, target, pet, s, s.cooldownSeconds());
    }

    public void feedback(Player owner, LivingEntity target, Pet pet, PetSkill s, int cooldownSeconds) {
        if (!owner.isOnline()) return;
        if (s.particleName() != null && !s.particleName().isBlank() && target != null && target.isValid()) {
            try {
                var particle = Particle.valueOf(s.particleName().toUpperCase(Locale.ROOT));
                Object data = particle == Particle.DRAGON_BREATH ? Float.valueOf(1.0f) : null;
                target.getWorld().spawnParticle(particle, target.getLocation().add(0, 1, 0), 8, .2, .25, .2, .01, data);
            } catch (IllegalArgumentException e) {
                // Unknown particle name - skip particle emission
            }
        }
        Sounds.play(owner, owner.getLocation(), s.sound(), .7f, 1);
        if (settings.skillAnnounce()) {
            owner.sendActionBar(Text.template(s.message(),
                    Map.of("pet", pet.nameComponent(),
                            "skill", Component.text(s.name()),
                            "target", Component.text(target == null ? "" : target.getName()),
                            "cooldown", Component.text(cooldownSeconds + "s"))));
        }
    }

    public void tick() {
        flight.tick();
        summons.tick();
        long now = service.now();
        for (var entry : List.copyOf(burns.entrySet())) {
            var burn = entry.getValue();
            var pet = service.petManager().pet(burn.pet);
            var d = service.petData(burn.owner, pet);
            Entity entity = plugin.getServer().getEntity(burn.target);
            if (burn.remaining <= 0 || d == null || !d.instanceId().equals(burn.instance)
                    || !service.eligible(burn.owner, pet) || !(entity instanceof LivingEntity target)
                    || !protection.allows(burn.owner, target, PetActionEvent.Action.DAMAGE)) {
                burns.remove(entry.getKey());
                continue;
            }
            if (now >= burn.next) {
                damage(burn.owner, target, burn.amount, "burn");
                burn.remaining--;
                burn.next = now + 1000;
                target.getWorld().spawnParticle(Particle.FLAME, target.getLocation().add(0, .5, 0), 3, .2f, .2f, .2f, 0);
            }
        }
        wards.values().forEach(list -> list.removeIf(w -> w.until() <= now));
        wards.entrySet().removeIf(e -> e.getValue().isEmpty());
        combat.entrySet().removeIf(e -> e.getValue() <= now);
        fireLocks.entrySet().removeIf(e -> e.getValue().lockUntil() + 10_000L <= now);
        budget.prune(now);
    }

    private NamespacedKey lockKey() { return new NamespacedKey(plugin, "fire_lock_until"); }

    @EventHandler(ignoreCancelled = true)
    public void potionChange(EntityPotionEffectEvent event) {
        if (event.getNewEffect() == null || event.getNewEffect().getType() != PotionEffectType.FIRE_RESISTANCE) return;
        var data = event.getEntity().getPersistentDataContainer();
        if (data.getOrDefault(lockKey(), PersistentDataType.LONG, 0L) > service.now()) {
            event.setCancelled(true);
        } else {
            data.remove(lockKey());
        }
    }

    public void recoverPlayer(Player p) { flight.recover(p); }

    /** Clears only the specified pet's active summons/wards/burns without disturbing other active pets. */
    public void clear(Player owner, String petId) {
        if (owner == null || petId == null) return;
        summons.clear(owner.getUniqueId(), petId);
        List<Ward> list = wards.get(owner.getUniqueId());
        if (list != null) {
            list.removeIf(w -> petId.equals(w.pet()));
            if (list.isEmpty()) wards.remove(owner.getUniqueId());
        }
        burns.entrySet().removeIf(e -> e.getValue().owner.getUniqueId().equals(owner.getUniqueId())
                && petId.equals(e.getValue().pet));
    }

    public void clear(Player p) {
        if (p == null) return;
        flight.clear(p);
        summons.clear(p);
        wards.remove(p.getUniqueId());
        burns.entrySet().removeIf(e -> e.getValue().owner.getUniqueId().equals(p.getUniqueId()));
    }

    public void clearAll() {
        flight.clearAll();
        summons.clearAll();
        wards.clear();
        burns.clear();
        fireLocks.clear();
        hits.clear();
        reserved.clear();
    }

    public void shutdown() {
        clearAll();
        HandlerList.unregisterAll(this);
        HandlerList.unregisterAll(resurrection);
        HandlerList.unregisterAll(summons);
        started = false;
    }
}
