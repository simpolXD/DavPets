package com.abyssaldominion.pets.protection;

import com.abyssaldominion.pets.pet.PetService;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.plugin.RegisteredServiceProvider;

/** Mandatory policy for every immediate and delayed restricted pet action. */
public final class ProtectionPolicy {
    public static final double MAX_ACTION_RANGE_SQUARED = 576.0; // 24 blocks
    private final PetService service;
    private final Set<String> warned = new HashSet<>();
    private String lastReason = "eligible";

    public ProtectionPolicy(PetService service) {
        this.service = service;
    }

    public String reason() {
        return lastReason;
    }

    private boolean deny(String why) {
        lastReason = why;
        return false;
    }

    public static boolean isOffensive(PetActionEvent.Action action) {
        return action == PetActionEvent.Action.DAMAGE
                || action == PetActionEvent.Action.DEBUFF
                || action == PetActionEvent.Action.KNOCKBACK
                || action == PetActionEvent.Action.SUMMON;
    }

    public List<ProtectionAdapter> adapters() {
        return service.plugin().getServer().getServicesManager().getRegistrations(ProtectionAdapter.class).stream()
                .map(RegisteredServiceProvider::getProvider).toList();
    }

    public boolean hasAdapter(String name) {
        return adapters().stream().anyMatch(a -> name.equalsIgnoreCase(a.name()));
    }

    public boolean check(Player owner, LivingEntity target, PetActionEvent.Action action) {
        return allows(owner, target, action);
    }

    public boolean allows(Player owner, LivingEntity target, PetActionEvent.Action action) {
        if (action == null) {
            return deny("missing action");
        }
        if (owner == null || !(action == PetActionEvent.Action.RESURRECT
                ? service.rescueEligible(owner) : service.baseEligible(owner))) {
            return deny("owner is not eligible");
        }
        if (target == null) {
            return deny("no eligible target");
        }
        boolean self = owner.getUniqueId().equals(target.getUniqueId());
        boolean offensive = isOffensive(action);
        if (self && offensive) {
            return deny("cannot target self with offensive action");
        }
        if (!self && (target.isDead() || !target.isValid() || target.isInvulnerable()
                || target.hasMetadata("NPC")
                || target instanceof ArmorStand
                || target instanceof AbstractVillager
                || (target instanceof Tameable tame && tame.isTamed())
                || target.getScoreboardTags().contains("abyssalpets_protected")
                || target.getPersistentDataContainer().has(new NamespacedKey(service.plugin(), "owned_entity")))) {
            return deny("target is protected");
        }
        if (!owner.getWorld().equals(target.getWorld())
                || owner.getLocation().distanceSquared(target.getLocation()) > MAX_ACTION_RANGE_SQUARED) {
            return deny("target is out of range/world");
        }
        if (offensive && owner.isInvulnerable()) {
            return deny("invulnerable owner cannot use offensive pet actions");
        }
        if (!self && target instanceof Player other) {
            if (other.getGameMode() == GameMode.CREATIVE
                    || other.getGameMode() == GameMode.SPECTATOR
                    || !other.isOnline()
                    || !isPvpEnabled(owner.getWorld())) {
                return deny("PvP is not permitted");
            }
            for (var board : List.of(owner.getScoreboard(), other.getScoreboard())) {
                if (board == null) continue;
                var team = board.getEntryTeam(owner.getName());
                if (team != null && team.hasEntry(other.getName()) && !team.allowFriendlyFire()) {
                    return deny("same-team friendly fire is disabled");
                }
            }
        }
        if (inSafeZone(owner.getLocation()) || (!self && inSafeZone(target.getLocation()))) {
            return deny("a participant is in a configured safe zone");
        }
        List<ProtectionAdapter> available = adapters();
        var names = new HashSet<String>();
        available.forEach(a -> names.add(a.name().toLowerCase(Locale.ROOT)));
        var required = new LinkedHashSet<>(service.settings().strings("protection.required"));
        for (String pluginName : service.settings().strings("protection.fail-closed-when-detected")) {
            var detected = service.plugin().getServer().getPluginManager().getPlugin(pluginName);
            if (detected != null && detected.isEnabled()) {
                required.add(pluginName);
            }
        }
        for (String requiredName : required) {
            if (!names.contains(requiredName.toLowerCase(Locale.ROOT))) {
                if (warned.size() < 128 && warned.add(requiredName)) {
                    service.plugin().getLogger().warning("Pet actions fail closed: required protection adapter '"
                            + requiredName + "' is unavailable. Register a ProtectionAdapter; see docs/INTEGRATIONS.md.");
                }
                return deny("required protection adapter unavailable: " + requiredName);
            }
        }
        for (var adapter : available) {
            try {
                if (!adapter.allows(owner, target, owner.getLocation(), action)
                        || (!self && !adapter.allows(owner, target, target.getLocation(), action))) {
                    return deny("denied by " + adapter.name());
                }
            } catch (RuntimeException | LinkageError e) {
                return deny("protection adapter failed: " + adapter.name());
            }
        }
        var event = new PetActionEvent(owner, target, action);
        service.plugin().getServer().getPluginManager().callEvent(event);
        if (event.isCancelled()) {
            return deny("denied by PetActionEvent policy");
        }
        lastReason = "eligible";
        return true;
    }

    @SuppressWarnings("deprecation")
    private static boolean isPvpEnabled(World world) {
        if (Bukkit.getServer() != null) {
            return Boolean.TRUE.equals(world.getGameRuleValue(GameRules.PVP));
        }
        return world.getPVP();
    }

    private boolean inSafeZone(Location at) {
        if (at == null || at.getWorld() == null) return false;
        for (Map<?, ?> zone : service.settings().raw().getMapList("protection.safe-zones")) {
            if (!at.getWorld().getName().equals(zone.get("world"))) continue;
            double x = at.getX(), y = at.getY(), z = at.getZ();
            if (x >= n(zone, "min-x") && x <= n(zone, "max-x")
                    && y >= n(zone, "min-y") && y <= n(zone, "max-y")
                    && z >= n(zone, "min-z") && z <= n(zone, "max-z")) {
                return true;
            }
        }
        return false;
    }

    private static double n(Map<?, ?> map, String key) {
        Object value = map.get(key);
        if (!(value instanceof Number n) || !Double.isFinite(n.doubleValue())) {
            throw new IllegalArgumentException("Invalid safe-zone coordinate " + key);
        }
        return n.doubleValue();
    }
}
