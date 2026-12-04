package com.abyssaldominion.pets.skill;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import com.abyssaldominion.pets.config.Settings;
import com.abyssaldominion.pets.effect.EffectType;
import com.abyssaldominion.pets.pet.*;
import com.abyssaldominion.pets.protection.*;
import com.abyssaldominion.pets.text.Text;
import com.abyssaldominion.pets.util.Sounds;
import java.util.*;
import java.util.*;import java.util.concurrent.ThreadLocalRandom;import java.util.Locale;
import net.kyori.adventure.text.Component;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.HandlerList;
import org.bukkit.event.entity.*;
import org.bukkit.potion.PotionEffect;

/** Main-thread coordinator. Cooldown authority is persistent, not in this runtime. */
public final class SkillManager implements org.bukkit.event.Listener {
    private record Proc(Pet pet, PetSkill skill) {}
    private record HitPlan(Player owner, LivingEntity victim, List<Proc> procs, double siphon, double marginalHealthLoss) {}
    private record Ward(String pet, long until, double reduction) {}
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

    private String key(Player p, Pet pet, PetSkill s) {
        return p.getUniqueId() + "/" + pet.id() + "/" + s.id();
    }

    private boolean available(Player p, Pet pet, PetSkill s) {
        return settings.skillsEnabled() && service.eligible(p, pet)
                && service.remainingCooldown(p, pet, s) == 0
                && !reserved.contains(key(p, pet, s));
    }

    private boolean rolls(Player p, Pet pet, PetSkill s) {
        var d = service.petData(p, pet);
        return d != null && ThreadLocalRandom.current().nextDouble(100) < s.chanceAt(d.tier(), pet.maxTier());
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
        double requested = passive;
        double siphon = 0;
        for (Pet pet : service.activePets(owner)) {
            for (PetSkill s : pet.skills()) {
                if ((s.action() == SkillAction.SIPHON || s.action() == SkillAction.DAMAGE || s.action() == SkillAction.LIGHTNING)
                        && (Objects.equals(s.trigger(), trigger.name()) || s.trigger().equals("ATTACK_HIT")) && available(owner, pet, s) && rolls(owner, pet, s)) {
                    reserved.add(key(owner, pet, s));
                    procs.add(new Proc(pet, s));
                    if (s.action() == SkillAction.SIPHON) siphon += s.amountAt(service.petData(owner,pet).tier(),pet.maxTier());
                    else requested += s.amountAt(service.petData(owner, pet).tier(), pet.maxTier());
                }
            }
        }
        double actual = passive + siphon + (requested > passive ? takeBudget(owner, target, requested - passive) : 0);
        if (actual <= passive) {
            for (var proc : procs) reserved.remove(key(owner, proc.pet(), proc.skill()));
            procs.clear();
        }
        double baseDamage = event.getDamage();
        if (actual > siphon) event.setDamage(baseDamage + actual - siphon);
        double withoutSiphon = Math.min(target.getHealth(), Math.max(0, event.getFinalDamage()));
        if (siphon > 0) event.setDamage(baseDamage + actual);
        double marginal = Math.max(0, Math.min(target.getHealth(), event.getFinalDamage()) - withoutSiphon);
        if (!procs.isEmpty()) hits.put(event, new HitPlan(owner, target, List.copyOf(procs), siphon, marginal));
    }

    /** MONITOR: observe outcome, release reservations, never modify the event. */
    public void finishHit(EntityDamageByEntityEvent event) {
        var hit = hits.remove(event);
        if (hit == null) return;
        for (var proc : hit.procs()) {
            reserved.remove(key(hit.owner(), proc.pet(), proc.skill()));
            if (event.isCancelled() || event.getFinalDamage() <= 0
                    || !service.startCooldown(hit.owner(), proc.pet(), proc.skill())) continue;
            double transferred = hit.siphon() > 0 ? Math.min(event.getFinalDamage(), hit.marginalHealthLoss())
                    * proc.skill().amountAt(service.petData(hit.owner(), proc.pet()).tier(), proc.pet().maxTier()) / hit.siphon() : 0;
            plugin.getServer().getScheduler().runTask(plugin, () -> {
                if (!service.eligible(hit.owner(), proc.pet())) return;
                if (proc.skill().action() == SkillAction.SIPHON) heal(hit.owner(), transferred);
                if (proc.skill().action() == SkillAction.LIGHTNING
                        && protection.allows(hit.owner(), hit.victim(), PetActionEvent.Action.DAMAGE)) {
                    hit.victim().getWorld().strikeLightningEffect(hit.victim().getLocation());
                }
                feedback(hit.owner(), hit.victim(), proc.pet(), proc.skill());
            });
        }
    }

    public void trigger(Player owner, LivingEntity enemy, Trigger trigger) { trigger(owner, trigger, enemy); }

    public void trigger(Player owner, Trigger trigger, LivingEntity enemy) {
        if (DamageContext.active() || owner == null || trigger == null || !settings.skillsEnabled()) return;
        for (Pet pet : service.activePets(owner)) {
            for (PetSkill s : pet.skills()) {
                if (!(Objects.equals(s.trigger(), trigger.name()) || s.trigger().equals("ATTACK_HIT") && (trigger == Trigger.MELEE_ATTACK || trigger == Trigger.ARROW_ATTACK))
                        || s.action() == SkillAction.RESURRECT
                        || s.action() == SkillAction.SIPHON
                        || s.action() == SkillAction.DAMAGE
                        || s.action() == SkillAction.LIGHTNING
                        || !available(owner, pet, s) || !rolls(owner, pet, s)) continue;
                execute(owner, enemy, pet, s);
            }
        }
    }

    public boolean manual(Player owner, String id) {
        Pet pet = service.petByInput(id);
        if (!owner.hasPermission("abyssalpets.skill.use") || pet == null || !service.eligible(owner, pet)) return false;
        LivingEntity target = aim(owner);
        for (PetSkill s : pet.skills()) {
            if (s.manual() && s.action() != SkillAction.RESURRECT && available(owner, pet, s)) {
                return execute(owner, target, pet, s);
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

    private boolean execute(Player owner, LivingEntity enemy, Pet pet, PetSkill s) {
        LivingEntity target = s.target() == SkillTarget.SELF ? owner : enemy;
        if (!available(owner, pet, s) || !protection.allows(owner, target, policy(s))) return false;
        if (s.action() == SkillAction.FLIGHT && !flight.canStart(owner)) return false;
        if ((s.action() == SkillAction.SUMMON || s.action() == SkillAction.GOLEMS) && !summons.canStart(owner, enemy)) return false;
        String key = key(owner, pet, s);
        if (!reserved.add(key)) return false;
        try {
            if (!service.startCooldown(owner, pet, s)) return false;
            var d = service.petData(owner, pet);
            if (d == null) return false;
            double amount = s.amountAt(d.tier(), pet.maxTier());
            switch (s.action()) {
                case DISINTEGRATE -> {
                    var equipment = target.getEquipment();
                    if (equipment != null) {
                        for (var slot : List.of(org.bukkit.inventory.EquipmentSlot.HEAD, org.bukkit.inventory.EquipmentSlot.CHEST,
                                org.bukkit.inventory.EquipmentSlot.LEGS, org.bukkit.inventory.EquipmentSlot.FEET)) {
                            var item = equipment.getItem(slot);
                            if (item.getItemMeta() instanceof org.bukkit.inventory.meta.Damageable meta && !meta.isUnbreakable()) {
                                int maximum = meta.hasMaxDamage() ? meta.getMaxDamage() : item.getType().getMaxDurability();
                                if (maximum <= 0) continue;
                                long wear = (long) meta.getDamage() + Math.round(amount);
                                if (wear >= maximum) equipment.setItem(slot, null);
                                else { meta.setDamage((int) wear); item.setItemMeta(meta); equipment.setItem(slot, item); }
                            }
                        }
                    }
                }
                case SUPPRESS_FIRE -> {
                    var type = org.bukkit.potion.PotionEffectType.FIRE_RESISTANCE;
                    var prior = target.getPotionEffect(type);
                    target.removePotionEffect(type);
                    if (prior != null && (prior.isInfinite() || prior.getDuration() > s.durationTicks())) {
                        var remaining = prior.isInfinite() ? -1 : prior.getDuration() - s.durationTicks();
                        plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                            var data = target.getPersistentDataContainer();
                            if (!target.isValid() || data.getOrDefault(lockKey(),org.bukkit.persistence.PersistentDataType.LONG,0L) > service.now()+50) return;
                            data.remove(lockKey());
                            target.addPotionEffect(new PotionEffect(type, remaining, prior.getAmplifier(), prior.isAmbient(), prior.hasParticles(), prior.hasIcon()));
                        }, s.durationTicks());
                    }
                    target.getPersistentDataContainer().set(lockKey(), org.bukkit.persistence.PersistentDataType.LONG, service.now()+50L*s.durationTicks());
                }
                case CRIPPLE -> {
                    for (var type : List.of(org.bukkit.potion.PotionEffectType.SLOWNESS, org.bukkit.potion.PotionEffectType.WEAKNESS, org.bukkit.potion.PotionEffectType.BLINDNESS))
                        addPotion(target, type, s.durationTicks(), s.amplifier());
                }
                case THUNDER -> {
                    var bolt = target.getWorld().strikeLightning(target.getLocation());
                    bolt.setFlashCount(0);
                    bolt.getPersistentDataContainer().set(boltKey(), org.bukkit.persistence.PersistentDataType.STRING, owner.getUniqueId().toString());
                    bolt.getPersistentDataContainer().set(AbyssalPetsPlugin.compatibilityKey("victim"), org.bukkit.persistence.PersistentDataType.STRING,target.getUniqueId().toString());
                    bolt.getPersistentDataContainer().set(AbyssalPetsPlugin.compatibilityKey("scale"), org.bukkit.persistence.PersistentDataType.DOUBLE,amount);
                }
                case SkillAction.HEAL -> heal(owner, amount);
                case SkillAction.WARD -> {
                    heal(owner, amount);
                    wards.computeIfAbsent(owner.getUniqueId(), k -> new ArrayList<>())
                            .add(new Ward(pet.id(), service.now() + s.durationTicks() * 50L,
                                    s.wardAt(d.tier(), pet.maxTier())));
                }
                case SkillAction.POTION -> {
                    addPotion(target, Registry.MOB_EFFECT.get(NamespacedKey.minecraft(s.potionName())),
                            (int) s.durationTicks(), (int) s.amplifier());
                    if (s.potionName().equals("darkness")) {
                        addPotion(target, org.bukkit.potion.PotionEffectType.WEAKNESS,
                                (int) s.durationTicks(), 0);
                    }
                }
                case SkillAction.IGNITE -> {
                    if (burns.size() < 1024) {
                        int pulses = Math.max(1, Math.min(3, (int) (s.durationTicks() / 20 - 1)));
                        burns.put(owner.getUniqueId() + "/" + enemy.getUniqueId(),
                                new Burn(owner, pet, d, enemy, amount, service.now(), pulses));
                    }
                }
                case SkillAction.AOE -> {
                    int scanned = 0;
                    int hits = 0;
                    var victims = new ArrayList<LivingEntity>();
                    victims.add(enemy);
                    for (Entity e : enemy.getNearbyEntities(s.radius(), s.radius(), s.radius())) {
                        if (++scanned > 64) break;
                        if (e instanceof LivingEntity living) victims.add(living);
                    }
                    for (var victim : victims) {
                        if (hits >= s.maxTargets()) break;
                        if (victim.getLocation().distanceSquared(enemy.getLocation()) <= s.radius() * s.radius()
                                && protection.allows(owner, victim, PetActionEvent.Action.DAMAGE)) {
                            damage(owner, victim, amount, "aoe");
                            hits++;
                        }
                    }
                }
                case SkillAction.KNOCKBACK -> {
                    var delta = enemy.getLocation().toVector().subtract(owner.getLocation().toVector());
                    if (delta.lengthSquared() > .001) {
                        enemy.setVelocity(enemy.getVelocity()
                                .add(delta.normalize().multiply(Math.min(1, amount)).setY(.25)));
                    }
                }
                case SkillAction.DAMAGE -> damage(owner, enemy, amount, "strike");
                case SkillAction.LIGHTNING -> {
                    enemy.getWorld().strikeLightningEffect(enemy.getLocation());
                    damage(owner, enemy, amount, "lightning");
                }
                case SkillAction.DRAIN -> {
                    double dealt = damage(owner, enemy, amount, "drain");
                    if (dealt > 0) heal(owner, Math.min(2, dealt * s.drainFraction()));
                }
                case SkillAction.GOLEMS, SUMMON -> { if (!summons.start(owner, pet, s, enemy)) return false; }
                case SkillAction.FLIGHT -> { if (!flight.start(owner, pet, s)) return false; }
                case SkillAction.RESURRECT -> throw new IllegalStateException("Resurrection cannot be cast");
            }
            feedback(owner, target, pet, s);
            return true;
        } finally {
            reserved.remove(key);
        }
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

    private void addPotion(LivingEntity target, org.bukkit.potion.PotionEffectType type, int duration, int amplifier) {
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

    public boolean inCombat(Player p) {
        return combat.getOrDefault(p.getUniqueId(), 0L) > service.now();
    }

    public void feedback(Player owner, LivingEntity target, Pet pet, PetSkill s) {
        if (!owner.isOnline()) return;
        if (s.particleName() != null && target != null && target.isValid()) {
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
                            "cooldown", Component.text(s.cooldownSeconds() + "s"))));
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
        budget.prune(now);
    }

    private NamespacedKey lockKey() { return AbyssalPetsPlugin.compatibilityKey("fire_lock_until"); }
    private NamespacedKey boltKey() { return AbyssalPetsPlugin.compatibilityKey("thunder_owner"); }
    @org.bukkit.event.EventHandler(ignoreCancelled=true)
    public void potionChange(EntityPotionEffectEvent event) {
        if (event.getNewEffect()==null || event.getNewEffect().getType()!=org.bukkit.potion.PotionEffectType.FIRE_RESISTANCE) return;
        var data=event.getEntity().getPersistentDataContainer();
        if (data.getOrDefault(lockKey(),org.bukkit.persistence.PersistentDataType.LONG,0L)>service.now()) event.setCancelled(true);
        else data.remove(lockKey());
    }
    @org.bukkit.event.EventHandler(priority=org.bukkit.event.EventPriority.LOW,ignoreCancelled=true)
    public void thunderDamage(EntityDamageByEntityEvent event) {
        if (!(event.getDamager() instanceof LightningStrike bolt)) return;
        var data=bolt.getPersistentDataContainer();
        var owner=data.get(boltKey(),org.bukkit.persistence.PersistentDataType.STRING);
        if (owner==null) return;
        if (!(event.getEntity() instanceof LivingEntity target) || target.getUniqueId().toString().equals(owner)
            || !target.getUniqueId().toString().equals(data.get(AbyssalPetsPlugin.compatibilityKey("victim"),org.bukkit.persistence.PersistentDataType.STRING))
            || !protection.allows(Bukkit.getPlayer(UUID.fromString(owner)),target,PetActionEvent.Action.DAMAGE)) event.setCancelled(true);
        else event.setDamage(event.getDamage()*data.getOrDefault(AbyssalPetsPlugin.compatibilityKey("scale"),org.bukkit.persistence.PersistentDataType.DOUBLE,1d));
    }
    @org.bukkit.event.EventHandler(ignoreCancelled=true)
    public void thunderFire(org.bukkit.event.block.BlockIgniteEvent event) {
        if (event.getIgnitingEntity() instanceof LightningStrike bolt && bolt.getPersistentDataContainer().has(boltKey())) event.setCancelled(true);
    }
    public void recoverPlayer(Player p) { flight.recover(p); }

    public void clear(Player p) {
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
