package com.abyssaldominion.pets.pet;

import java.util.*;
import java.util.regex.Pattern;

/** Mutable on the Paper main thread only. IO receives a deep serialized snapshot. */
public final class PlayerProfile {
    private static final Pattern ID = Pattern.compile("[a-z0-9_]{1,64}");
    private final UUID uuid;
    private String name;
    private final Map<String, PetData> pets = new LinkedHashMap<>();
    private final List<String> active = new ArrayList<>();
    private final Map<String, Long> cooldowns = new LinkedHashMap<>();
    private boolean hidden;
    private boolean tieringPreference = true;
    private Boolean adminTieringOverride;
    private long azrathRescueExpiry;
    private boolean sessionOpen;
    private boolean ready;
    private long revision;
    private long savedRevision;

    public PlayerProfile(UUID uuid, String name) { this.uuid = Objects.requireNonNull(uuid); this.name = Objects.requireNonNullElse(name, "Unknown"); }
    public UUID uuid() { return uuid; }
    public String name() { return name; }
    public void name(String name) { if (!Objects.equals(this.name, name)) { this.name = Objects.requireNonNull(name); markDirty(); } }
    public Map<String, PetData> pets() { return pets; }
    public Collection<String> ownedPetIds() { return List.copyOf(pets.keySet()); }
    public PetData pet(String id) { return pets.get(id); }
    public boolean hasPet(String id) { return pets.containsKey(id); }
    public PetData addPet(String id, int tier, double xp) { return addPet(id, tier, xp, UUID.randomUUID(), 0); }
    public PetData addPet(String id, int tier, double xp, UUID instance, long rescueUntil) {
        requireId(id); var data = new PetData(tier, xp, instance, rescueUntil); pets.put(id, data); markDirty(); return data;
    }
    public PetData removePet(String id) {
        active.remove(id); var removed = pets.remove(id); if (removed != null) markDirty(); return removed;
    }
    public List<String> activePetIds() { return List.copyOf(active); }
    public boolean isActive(String id) { return active.contains(id); }
    public boolean activate(String id) {
        requireId(id); if (!pets.containsKey(id) || active.contains(id)) return false;
        active.add(id); markDirty(); return true;
    }
    public boolean deactivate(String id) { if (!active.remove(id)) return false; markDirty(); return true; }
    public void clearActive() { if (!active.isEmpty()) { active.clear(); markDirty(); } }
    public boolean hidden() { return hidden; }
    public void hidden(boolean v) { if (hidden != v) { hidden = v; markDirty(); } }
    public boolean tieringPreference() { return tieringPreference; }
    public void tieringPreference(boolean v) { if (tieringPreference != v) { tieringPreference = v; markDirty(); } }
    public Boolean adminTieringOverride() { return adminTieringOverride; }
    public void adminTieringOverride(Boolean v) { if (!Objects.equals(adminTieringOverride, v)) { adminTieringOverride = v; markDirty(); } }
    public boolean resolvedTiering() { return adminTieringOverride != null ? adminTieringOverride : tieringPreference; }
    public long azrathRescueExpiry() { return azrathRescueExpiry; }
    public void azrathRescueExpiry(long v) { if (v < 0) throw new IllegalArgumentException("Negative cooldown"); if (azrathRescueExpiry != v) { azrathRescueExpiry = v; markDirty(); } }
    public Map<String, Long> cooldowns() { return cooldowns; }
    public long cooldownUntil(String key) { return cooldowns.getOrDefault(key, 0L); }
    public void cooldownUntil(String key, long expiry) {
        if (key == null || key.length() > 128 || expiry < 0) throw new IllegalArgumentException("Invalid cooldown");
        cooldowns.put(key, expiry); markDirty();
    }
    public boolean sessionOpen() { return sessionOpen; }
    public void sessionOpen(boolean v) { if (sessionOpen != v) { sessionOpen = v; markDirty(); } }
    public boolean ready() { return ready; }
    public void ready(boolean v) { ready = v; }
    public long revision() { return revision; }
    public boolean dirty() { return revision > savedRevision; }
    public void markDirty() { revision = Math.addExact(revision, 1); }
    public void clean() { savedRevision = revision; }
    public void saved(long writtenRevision) { savedRevision = Math.max(savedRevision, Math.min(writtenRevision, revision)); }
    public void restoreRevision(long value) { if (value < 0) throw new IllegalArgumentException("Negative revision"); revision = value; savedRevision = value; }
    public PlayerProfile copy() {
        var p = new PlayerProfile(uuid, name);
        pets.forEach((k,v) -> p.pets.put(k, v.copy())); p.active.addAll(active); p.cooldowns.putAll(cooldowns);
        p.hidden = hidden; p.tieringPreference = tieringPreference; p.adminTieringOverride = adminTieringOverride;
        p.azrathRescueExpiry = azrathRescueExpiry; p.sessionOpen = sessionOpen; p.ready = ready;
        p.revision = revision; p.savedRevision = savedRevision; return p;
    }
    public static void requireId(String id) { if (id == null || !ID.matcher(id).matches()) throw new IllegalArgumentException("Unsafe pet ID: expected [a-z0-9_]{1,64}"); }
}
