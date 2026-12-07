package com.abyssaldominion.pets.skill;

import com.abyssaldominion.pets.pet.*;
import com.abyssaldominion.pets.protection.*;
import java.util.*;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.entity.EntityRegainHealthEvent;
import org.bukkit.event.entity.EntityResurrectEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * Native Paper virtual-totem flow. LOWEST opens the default no-item cancellation only;
 * later policy handlers can deny it. Ambiguous external LOWEST handlers fail closed.
 */
public final class ResurrectionController implements Listener {
    public static final long MIN_COOLDOWN_MS = 300_000L;
    public static final double MAX_RESURRECT_HEAL_HP = 20.0;
    public static final int DEFAULT_DURATION_TICKS = 900;
    public static final int MIN_DURATION_TICKS = 200;
    public static final int MAX_DURATION_TICKS = 1200;

    private record Reservation(Player player, PlayerProfile profile, Pet pet, PetData data, PetSkill skill, UUID token) {}

    private final Map<EntityResurrectEvent, Reservation> reservations = new IdentityHashMap<>();
    private final Set<UUID> owners = new HashSet<>();
    private final PetService service;
    private final SkillManager skills;

    public ResurrectionController(PetService service, SkillManager skills) {
        this.service = service;
        this.skills = skills;
    }

    public static long enforceCooldownFloorMillis(int cooldownSeconds) {
        return Math.max(MIN_COOLDOWN_MS, Math.multiplyExact((long) Math.max(0, cooldownSeconds), 1000L));
    }

    public static int clampDurationTicks(int rawTicks) {
        if (rawTicks < MIN_DURATION_TICKS) {
            return DEFAULT_DURATION_TICKS;
        }
        return Math.clamp(rawTicks, MIN_DURATION_TICKS, MAX_DURATION_TICKS);
    }

    static boolean passesChance(double percent, double roll) {
        return roll < percent;
    }

    private PetSkill.Resolved resolve(Pet pet, int tier, PetSkill skill) {
        PetTierStats stats = pet.resolveAt(tier, service.settings());
        PetSkill.Resolved resolved = stats == null ? null : stats.skill(skill);
        return resolved != null ? resolved : skill.resolveAt(tier, pet.maxTier(), service.settings());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void begin(EntityResurrectEvent event) {
        if (!(event.getEntity() instanceof Player player) || event.getHand() != null || !event.isCancelled()
                || !service.settings().skillsEnabled() || owners.contains(player.getUniqueId())) {
            return;
        }
        var cause = player.getLastDamageCause();
        if (cause != null && Set.of("VOID", "KILL", "SUICIDE").contains(cause.getCause().name())) {
            return;
        }
        // Another LOWEST handler's intentional cancellation is indistinguishable from Paper's
        // initial cancellation. Without an explicit policy adapter do not override it.
        for (var listener : EntityResurrectEvent.getHandlerList().getRegisteredListeners()) {
            if (listener.getPlugin() != service.plugin() && listener.getPriority() == EventPriority.LOWEST
                    && !skills.protection().hasAdapter(listener.getPlugin().getName())) {
                return;
            }
        }
        var profile = service.profile(player);
        if (profile == null) return;
        for (Pet pet : service.petManager().all()) {
            for (PetSkill skill : pet.skills()) {
                if (skill.action() != SkillAction.RESURRECT || !service.rescueAvailable(player, pet)
                        || !skills.protection().allows(player, player, PetActionEvent.Action.RESURRECT)) {
                    continue;
                }
                PetData data = profile.pet(pet.id());
                if (data == null) continue;
                double chance = resolve(pet, data.tier(), skill).chance();
                if (!passesChance(chance, ThreadLocalRandom.current().nextDouble(100.0))) continue;
                if (!service.beginTransaction(player)) return;
                owners.add(player.getUniqueId());
                reservations.put(event, new Reservation(player, profile, pet, data, skill, service.transactionToken(player)));
                event.setCancelled(false);
                return;
            }
        }
    }

    boolean ownsReservation(EntityResurrectEvent event) {
        return event.getHand() == null && reservations.containsKey(event);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void outcome(EntityResurrectEvent event) {
        var r = reservations.remove(event);
        if (r == null) return;
        owners.remove(r.player().getUniqueId());
        // No event mutation here. Inspected Paper bytecode unconditionally performs the native
        // health=1 / death-protection branch after an accepted event; no inventory hand is present.
        PetSkill.Resolved resolved = resolve(r.pet(), r.data().tier(), r.skill());
        long cooldownMs = enforceCooldownFloorMillis(resolved.cooldownSeconds());
        try {
            if (!event.isCancelled()) {
                service.commitReservedRescue(r.profile(), r.pet(), r.data(), service.now() + cooldownMs);
            }
        } finally {
            service.endTransaction(r.player(), r.token(), null);
        }
        if (event.isCancelled()) return;
        double healTarget = resolved.amount();
        int durationTicks = clampDurationTicks(resolved.durationTicks());
        int resolvedCooldown = (int) Math.max(300L, cooldownMs / 1000L);
        service.plugin().getServer().getScheduler().runTask(service.plugin(), () -> {
            applyPostResurrect(r.player(), r.pet(), r.skill(), healTarget, durationTicks, resolvedCooldown);
        });
    }

    /** Applies tier-scaled post-resurrection healing (up to 20 HP) and bounded vanilla buffs. */
    public void applyPostResurrect(Player player, Pet pet, PetSkill skill, double healAmount, int durationTicks) {
        applyPostResurrect(player, pet, skill, healAmount, durationTicks,
                skill == null ? 300 : Math.max(300, skill.cooldownSeconds()));
    }

    public void applyPostResurrect(Player player, Pet pet, PetSkill skill, double healAmount, int durationTicks, int cooldownSeconds) {
        if (player == null || !player.isOnline() || player.isDead() || player.getHealth() <= 0) {
            return;
        }
        int regenTicks = clampDurationTicks(durationTicks);
        int fireResTicks = Math.clamp((int) Math.round(regenTicks * 0.9), MIN_DURATION_TICKS, MAX_DURATION_TICKS);
        int absorptionTicks = Math.clamp(regenTicks / 6, 80, 200);
        player.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, regenTicks, 1));
        player.addPotionEffect(new PotionEffect(PotionEffectType.ABSORPTION, absorptionTicks, 1));
        player.addPotionEffect(new PotionEffect(PotionEffectType.FIRE_RESISTANCE, fireResTicks, 0));
        double cappedTarget = Double.isFinite(healAmount) ? Math.clamp(healAmount, 0.0, MAX_RESURRECT_HEAL_HP) : 0.0;
        double delta = Math.max(0.0, cappedTarget - player.getHealth());
        if (delta > 0.0 && skills.protection().allows(player, player, PetActionEvent.Action.HEAL)) {
            player.heal(delta, EntityRegainHealthEvent.RegainReason.CUSTOM);
        }
        if (pet != null && skill != null) {
            skills.feedback(player, player, pet, skill, Math.max(300, cooldownSeconds));
        }
    }
}
