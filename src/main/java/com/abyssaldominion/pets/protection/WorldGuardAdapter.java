package com.abyssaldominion.pets.protection;

import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.bukkit.WorldGuardPlugin;
import com.sk89q.worldguard.protection.flags.Flags;
import com.sk89q.worldguard.protection.flags.StateFlag;
import org.bukkit.Location;
import org.bukkit.entity.Ambient;
import org.bukkit.entity.Enemy;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;

/** WorldGuard 7 region policy aligned with WorldGuard's own entity/PvP/custom-spawn rules. */
public final class WorldGuardAdapter implements ProtectionAdapter {
    @Override
    public String name() {
        return "WorldGuard";
    }

    @Override
    public boolean allows(Player owner, LivingEntity target, Location location, PetActionEvent.Action action) {
        if (owner == null || target == null || location == null || location.getWorld() == null || action == null) {
            return false;
        }
        boolean offensive = ProtectionPolicy.isOffensive(action);
        boolean self = owner.getUniqueId().equals(target.getUniqueId());
        if (self) {
            return !offensive;
        }
        if (!offensive) {
            return true;
        }
        var query = WorldGuard.getInstance().getPlatform().getRegionContainer().createQuery();
        var at = BukkitAdapter.adapt(location);
        var ownerAt = BukkitAdapter.adapt(owner.getLocation());
        var actor = WorldGuardPlugin.inst().wrapPlayer(owner);

        // Do not allow offensive actions launched from inside an invincible safe zone.
        if (query.queryState(ownerAt, actor, Flags.INVINCIBILITY) == StateFlag.State.ALLOW) {
            return false;
        }

        if (target instanceof Player other) {
            var defender = WorldGuardPlugin.inst().wrapPlayer(other);
            var targetAt = BukkitAdapter.adapt(other.getLocation());
            // Check defender invincibility at target's own location, never owner's location.
            if (query.queryState(targetAt, defender, Flags.INVINCIBILITY) == StateFlag.State.ALLOW) {
                return false;
            }
            if (query.queryState(at, actor, Flags.PVP) == StateFlag.State.DENY
                    || query.queryState(at, defender, Flags.PVP) == StateFlag.State.DENY) {
                return false;
            }
            return query.testBuild(targetAt, actor, Flags.PVP);
        }

        // Matches WorldGuard RegionProtectionListener: hostile and ambient mobs are not gated by
        // DAMAGE_ANIMALS or BUILD; only non-hostile/passive entities require DAMAGE_ANIMALS.
        if (target instanceof Enemy || target instanceof Ambient) {
            return true;
        }
        return query.testBuild(at, actor, Flags.DAMAGE_ANIMALS);
    }
}
