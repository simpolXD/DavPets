package com.abyssaldominion.pets.pet;

import java.util.*;

/** Main-thread owned progression and transferable, server-issued instance state. */
public final class PetData {
    public static final double MAX_XP = 9_000_000_000_000_000d;
    private int tier;
    private double xp;
    private final UUID instanceId;
    private long rescueCooldownExpiry;
    private final Map<String, Long> cooldowns = new LinkedHashMap<>();
    private final Set<String> claims = new LinkedHashSet<>();

    public PetData(int tier, double xp) { this(tier, xp, UUID.randomUUID(), 0); }
    public PetData(int tier, double xp, UUID instanceId, long rescueExpiry) {
        setTier(tier); setXp(xp);
        this.instanceId = Objects.requireNonNull(instanceId, "instance-id");
        rescueCooldownExpiry(rescueExpiry);
    }
    public int tier() { return tier; }
    @Deprecated public int level() { return tier(); }
    public double xp() { return xp; }
    public UUID instanceId() { return instanceId; }
    public long rescueCooldownExpiry() { return rescueCooldownExpiry; }
    public void rescueCooldownExpiry(long value) {
        if (value < 0) throw new IllegalArgumentException("Negative rescue expiry");
        rescueCooldownExpiry = value;
    }
    public Map<String, Long> cooldowns() { return cooldowns; }
    public Set<String> claims() { return claims; }
    public void setTier(int value) {
        if (value < 1 || value > 1000) throw new IllegalArgumentException("Tier must be 1..1000");
        tier = value;
    }
    @Deprecated public void setLevel(int value) { setTier(value); }
    public void setXp(double value) {
        if (!Double.isFinite(value) || value < 0 || value > MAX_XP)
            throw new IllegalArgumentException("XP must be finite and 0.." + MAX_XP);
        xp = value;
    }
    public PetData copy() {
        var copy = new PetData(tier, xp, instanceId, rescueCooldownExpiry);
        copy.cooldowns.putAll(cooldowns); copy.claims.addAll(claims);
        return copy;
    }
    public List<Integer> addXp(double amount, LevelCurve curve) {
        Objects.requireNonNull(curve, "curve");
        if (!Double.isFinite(amount) || amount < 0 || amount > MAX_XP || xp > MAX_XP - amount)
            throw new IllegalArgumentException("Invalid or overflowing XP award");
        if (amount == 0 || tier >= curve.maxTier()) return List.of();
        xp += amount;
        var reached = new ArrayList<Integer>();
        while (tier < curve.maxTier() && reached.size() < 1000) {
            long required = curve.requiredXp(tier);
            if (required <= 0) throw new IllegalArgumentException("Nonpositive XP requirement at tier " + tier);
            if (xp < required) break;
            xp -= required; reached.add(++tier);
        }
        if (tier >= curve.maxTier()) xp = 0;
        return List.copyOf(reached);
    }
    public double progress(LevelCurve curve) {
        long required = curve.requiredXp(tier);
        return required <= 0 ? 1 : Math.max(0, Math.min(1, xp / required));
    }
}
