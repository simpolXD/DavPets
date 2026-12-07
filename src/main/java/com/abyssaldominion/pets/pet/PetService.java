package com.abyssaldominion.pets.pet;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import com.abyssaldominion.pets.config.*;
import com.abyssaldominion.pets.data.*;
import com.abyssaldominion.pets.display.PetDisplayManager;
import com.abyssaldominion.pets.effect.*;
import com.abyssaldominion.pets.skill.*;
import com.abyssaldominion.pets.util.Sounds;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import org.bukkit.*;
import org.bukkit.entity.*;
import net.kyori.adventure.text.Component;

/** Main-thread service boundary. No automatic progression path bypasses the shared gate. */
public final class PetService {
    private final AbyssalPetsPlugin plugin;
    private final PetManager pets;
    private final PlayerDataStore store;
    private final Settings settings;
    private final Messages messages;
    private final PetEggService eggs;
    private final EffectEngine effects;
    private final SkillManager skills;
    private PetDisplayManager displays;
    private final TransactionGuard busy = new TransactionGuard();
    private final Map<UUID, UUID> sessions = new HashMap<>();
    private final Map<String, double[]> xpBuckets = new HashMap<>();
    private final long epochAnchor = System.currentTimeMillis(), nanoAnchor = System.nanoTime();

    public PetService(AbyssalPetsPlugin plugin, PetManager pets, PlayerDataStore store, Settings settings, Messages messages) {
        this.plugin = plugin;
        this.pets = pets;
        this.store = store;
        this.settings = settings;
        this.messages = messages;
        this.effects = new EffectEngine(plugin, this, settings);
        this.skills = new SkillManager(plugin, this, settings);
        this.eggs = new PetEggService(plugin);
    }

    public AbyssalPetsPlugin plugin() { return plugin; }
    public PetManager petManager() { return pets; }
    public PlayerDataStore store() { return store; }
    public Settings settings() { return settings; }
    public Messages messages() { return messages; }
    public PetEggService eggs() { return eggs; }
    public EffectEngine effects() { return effects; }
    public SkillManager skills() { return skills; }
    public PetDisplayManager displays() { return displays; }
    public void setDisplays(PetDisplayManager d) { displays = d; }

    /** Monotonic elapsed-time clock while running; persisted deadlines are epoch milliseconds. */
    public long now() { return epochAnchor + (System.nanoTime() - nanoAnchor) / 1_000_000L; }

    public PlayerProfile profile(Player player) {
        var p = store.loaded(player.getUniqueId());
        return p != null && p.ready() && !busy.busy(p.uuid()) ? p : null;
    }

    public PetData petData(Player player, Pet pet) {
        var p = profile(player);
        return p == null || pet == null ? null : p.pet(pet.id());
    }

    public boolean isActive(Player player, Pet pet) {
        var p = profile(player);
        return p != null && pet != null && p.hasPet(pet.id()) && p.isActive(pet.id());
    }

    public List<Pet> ownedPets(Player player) {
        var p = profile(player);
        return p == null ? List.of() : pets.all().stream().filter(x -> p.hasPet(x.id())).toList();
    }

    public List<Pet> activePets(Player player) {
        var p = profile(player);
        if (p == null) return List.of();
        var list = new ArrayList<Pet>();
        for (String id : p.activePetIds()) {
            var pet = pets.pet(id);
            if (pet != null && eligible(player, pet)) list.add(pet);
        }
        return List.copyOf(list);
    }

    public int activeCount(Player player) {
        var p = profile(player);
        return p == null ? 0 : p.activePetIds().size();
    }

    public int slotLimit(Player player) {
        int max = settings.maxSlots(), limit = settings.defaultSlots();
        String pattern = Objects.requireNonNullElse(settings.slotPermission(), "abyssalpets.slots.%s");
        for (int n = max; n >= 1; n--) {
            String permission = pattern.contains("%s") ? pattern.replace("%s", Integer.toString(n)) : pattern + n;
            if (player.hasPermission(permission)) {
                limit = n;
                break;
            }
        }
        return Math.max(0, Math.min(max, limit));
    }

    public boolean validGameMode(Player p) {
        return p.getGameMode() == GameMode.SURVIVAL || p.getGameMode() == GameMode.ADVENTURE;
    }

    private boolean mode(Player p) { return validGameMode(p); }

    public boolean baseEligible(Player p) {
        return p != null && p.isOnline() && !p.isDead() && profile(p) != null
                && p.hasPermission("abyssalpets.use") && mode(p)
                && !settings.isDisabledWorld(p.getWorld().getName());
    }

    public boolean eligible(Player player, Pet pet) {
        if (pet == null || !baseEligible(player)) return false;
        var p = profile(player);
        return p.hasPet(pet.id()) && p.isActive(pet.id())
                && p.activePetIds().indexOf(pet.id()) < slotLimit(player)
                && pet.activateConditions().test(player, p, this);
    }

    /**
     * Live revalidation for converting an owned pet (active or inactive) into a signed physical egg.
     * Returns null if eligible, or a human-readable block reason.
     */
    public String withdrawBlockReason(Player player, Pet pet) {
        if (player == null || !player.isOnline() || player.isDead()) return "player unavailable";
        if (pet == null) return "unknown pet";
        if (busy.busy(player.getUniqueId())) return "another pet transaction is in progress";
        var p = profile(player);
        if (p == null) return "pet profile is still loading";
        if (!player.hasPermission("abyssalpets.use") || !player.hasPermission("abyssalpets.egg.withdraw")) {
            return "missing permission";
        }
        if (!mode(player)) return "must be in Survival or Adventure mode";
        if (settings.isDisabledWorld(player.getWorld().getName())) return "disabled in this world";
        var data = p.pet(pet.id());
        if (data == null) return "you do not own this pet";
        if (!pet.spawnEgg().enabled() || !pet.spawnEgg().withdrawable()) {
            return "this pet cannot be converted into an egg";
        }
        int cost = pet.spawnEgg().withdrawCostTiers();
        if (cost < 0 || data.tier() <= cost) {
            return "requires Tier " + (cost + 1) + "+ (fee: " + cost + " Tiers)";
        }
        if (settings.blockWithdrawalInCombat() && skills.inCombat(player)) {
            return "cannot convert while in combat";
        }
        if (skills.hasActiveFlight(player)) {
            return "cannot convert while pet flight is active";
        }
        if (player.getInventory().firstEmpty() < 0) {
            return "inventory is full";
        }
        return null;
    }

    public String progressionReason(Player player) {
        var p = profile(player);
        return ProgressionPolicy.reason(settings.tieringEnabled(), settings.tieringRequirePermission(),
                player.hasPermission(settings.tieringPermission()), p != null,
                !settings.isDisabledWorld(player.getWorld().getName()), mode(player),
                p != null && p.resolvedTiering());
    }

    public boolean automaticAllowed(Player player, Pet pet) {
        return "enabled".equals(progressionReason(player)) && eligible(player, pet);
    }

    public boolean setTiering(Player player, boolean enabled) {
        var p = profile(player);
        if (p == null || !player.hasPermission("abyssalpets.tiering.toggle")) return false;
        p.tieringPreference(enabled);
        persist(player);
        return true;
    }

    /** Invoked only by the separately permission-checked admin command; null removes override. */
    public boolean adminTiering(Player player, Boolean enabled) {
        var p = profile(player);
        if (p == null) return false;
        p.adminTieringOverride(enabled);
        persist(player);
        return true;
    }

    public boolean manualSkill(Player player, String id) {
        return player.hasPermission("abyssalpets.skill.use") && skills.manual(player, id);
    }

    public Pet petByInput(String input) { return input == null ? null : pets.pet(input); }

    public UUID sessionToken(UUID uuid) { return sessions.get(uuid); }

    public void handleJoin(Player player) {
        // Do not load a new session over an earlier session's inventory escrow.
        if (busy.busy(player.getUniqueId())) {
            plugin.getServer().getScheduler().runTaskLater(plugin, () -> {
                if (player.isOnline()) handleJoin(player);
            }, 5);
            return;
        }
        skills.recoverPlayer(player);
        effects.recoverLegacyAttributes(player);
        UUID id = player.getUniqueId();
        UUID token = UUID.randomUUID();
        sessions.put(id, token);
        store.load(id, player.getName()).whenComplete((p, error) -> runMain(() -> {
            if (error != null) {
                messages.send(player, "loading");
                return;
            }
            if (!Objects.equals(sessions.get(id), token) || !player.isOnline()) return;
            if (p.revision() == 0) {
                p.tieringPreference(settings.tieringDefaultPlayerEnabled());
            }
            store.replace(p);
            p.name(player.getName());
            if (p.sessionOpen()) recoverCooldownFence(p);
            p.sessionOpen(true);
            p.markDirty();
            store.saveAsync(p).whenComplete((v, saveError) -> runMain(() -> {
                if (saveError != null) return;
                if (!Objects.equals(sessions.get(id), token) || !player.isOnline()) return;
                p.ready(true);
                for (String active : List.copyOf(p.activePetIds())) {
                    if (!pets.exists(active)) p.deactivate(active);
                }
                for (Pet pet : pets.all()) {
                    if (!pet.grantPermission().isBlank() && player.hasPermission(pet.grantPermission()) && !p.hasPet(pet.id())) {
                        var d = p.addPet(pet.id(), 1, 0);
                        d.claims().add("tier:1");
                    }
                }
                enforceSlotLimit(player);
                refresh(player);
                eggs.deliverPending(player, false);
                persist(player);
            }));
        }));
    }

    private void recoverCooldownFence(PlayerProfile p) {
        long time = now();
        long rescue = 300_000L;
        for (Pet pet : pets.all()) {
            for (PetSkill skill : pet.skills()) {
                if (!skill.enabled()) continue;
                long duration = skill.cooldownSeconds() * 1000L;
                String key = pet.id() + "/" + skill.id();
                p.cooldownUntil(key, Math.max(p.cooldownUntil(key), time + duration));
                var data = p.pet(pet.id());
                if (data != null) data.cooldowns().merge(key, time + duration, Math::max);
                if (skill.action() == SkillAction.RESURRECT) {
                    rescue = Math.max(rescue, duration);
                    if (data != null) data.rescueCooldownExpiry(Math.max(data.rescueCooldownExpiry(), time + duration));
                }
            }
        }
        p.azrathRescueExpiry(Math.max(p.azrathRescueExpiry(), time + rescue));
        plugin.getLogger().warning("Recovered interrupted pet session for " + p.uuid()
                + ". Conservative cooldown fences applied; no XP or rewards replayed.");
    }

    public void handleQuit(Player player) {
        sessions.remove(player.getUniqueId());
        skills.clear(player);
        effects.cleanup(player);
        if (displays != null) displays.removeAll(player);
        xpBuckets.keySet().removeIf(k -> k.startsWith(player.getUniqueId() + "/"));
        if (busy.busy(player.getUniqueId())) {
            var p = store.loaded(player.getUniqueId());
            if (p != null) p.ready(false);
        } else {
            store.unload(player.getUniqueId());
        }
    }

    public void onWorldChange(Player p) {
        skills.clear(p);
        refresh(p);
    }

    public void refresh(Player p) {
        effects.invalidate(p);
        effects.apply(p);
        if (displays != null) displays.refresh(p);
    }

    public boolean activate(Player player, Pet pet, boolean silent) {
        var p = profile(player);
        if (p == null || pet == null || !player.hasPermission("abyssalpets.use") || !p.hasPet(pet.id())) {
            return false;
        }
        var petVars = Map.of("pet", pet.name(), "pet_id", pet.id());
        if (!mode(player) || settings.isDisabledWorld(player.getWorld().getName())
                || !pet.activateConditions().test(player, p, this)) {
            if (!silent) send(player, "cannot-activate-pet", petVars);
            return false;
        }
        if (p.isActive(pet.id())) {
            if (!silent) send(player, "pet-already-active", petVars);
            return false;
        }
        if (p.activePetIds().size() >= slotLimit(player)) {
            if (!silent) send(player, "slots-full", Map.of(
                    "max", Integer.toString(slotLimit(player)),
                    "pet", pet.name(),
                    "pet_id", pet.id()));
            return false;
        }
        p.activate(pet.id());
        refresh(player);
        persist(player);
        if (!silent) send(player, "activated-pet", petVars);
        return true;
    }

    public boolean deactivate(Player player, Pet pet, boolean silent) {
        var p = profile(player);
        if (p == null || pet == null || !player.hasPermission("abyssalpets.use") || !p.deactivate(pet.id())) {
            return false;
        }
        skills.clear(player, pet.id());
        refresh(player);
        persist(player);
        if (!silent) send(player, "deactivated-pet", Map.of("pet", pet.name(), "pet_id", pet.id()));
        return true;
    }

    public boolean toggle(Player player, Pet pet) {
        return isActive(player, pet) ? deactivate(player, pet, false) : activate(player, pet, false);
    }

    public void deactivateAll(Player player, boolean silent) {
        var p = profile(player);
        if (p == null || !player.hasPermission("abyssalpets.use")) return;
        p.clearActive();
        skills.clear(player);
        refresh(player);
        persist(player);
        if (!silent) send(player, "deactivated-all", Map.of());
    }

    public void enforceSlotLimit(Player player) {
        var p = store.loaded(player.getUniqueId());
        if (p == null) return;
        boolean changed = false;
        var active = p.activePetIds();
        int limit = slotLimit(player);
        for (int i = active.size() - 1; i >= limit; i--) {
            String removedId = active.get(i);
            p.deactivate(removedId);
            skills.clear(player, removedId);
            changed = true;
        }
        if (changed) {
            effects.invalidate(player);
            effects.apply(player);
            if (displays != null) displays.refresh(player);
        }
    }

    public void checkConditions(Player player) {
        var p = profile(player);
        if (p == null) return;
        boolean changed = false;
        for (String id : p.activePetIds()) {
            var pet = pets.pet(id);
            if (pet == null || !player.hasPermission("abyssalpets.use") || !pet.activateConditions().test(player, p, this)) {
                p.deactivate(id);
                skills.clear(player, id);
                changed = true;
            }
        }
        enforceSlotLimit(player);
        if (changed) {
            refresh(player);
            persist(player);
        }
    }

    public AdoptResult adopt(Player player, Pet pet, int tier, double xp) {
        var p = profile(player);
        if (p == null) return AdoptResult.BUSY;
        if (pet == null || tier < 1 || tier > pet.maxTier() || !validXp(pet, tier, xp)) return AdoptResult.INVALID;
        var old = p.pet(pet.id());
        boolean newOwnership = old == null;
        if (old != null && (settings.eggConflict().equals("reject") || tier < old.tier()
                || tier == old.tier() && xp <= old.xp())) {
            return AdoptResult.ALREADY_OWNED;
        }
        if (old == null) {
            old = p.addPet(pet.id(), tier, xp);
            for (int n = 1; n <= tier; n++) old.claims().add("tier:" + n);
        } else {
            old.setTier(tier);
            old.setXp(xp);
            for (int n = 1; n <= tier; n++) old.claims().add("tier:" + n);
            p.markDirty();
        }
        refresh(player);
        persist(player);
        return newOwnership ? AdoptResult.NEW : AdoptResult.UPDATED;
    }

    public static boolean validXp(Pet pet, int tier, double xp) {
        long required = pet.levelCurve().requiredXp(tier);
        return Double.isFinite(xp) && xp >= 0 && xp <= PetData.MAX_XP && (required > 0 ? xp < required : xp == 0);
    }

    public void removePet(Player p, Pet pet) {
        var profile = profile(p);
        if (profile == null || pet == null) return;
        profile.removePet(pet.id());
        skills.clear(p, pet.id());
        refresh(p);
        persist(p);
    }

    public boolean withdraw(Player player, Pet pet) { return eggs.withdraw(player, pet); }
    public void giveEgg(Player player, Pet pet, int tier, double xp) { eggs.issue(player, pet, tier, xp); }

    public boolean beginTransaction(Player p) {
        return profile(p) != null && p.hasPermission("abyssalpets.use") && busy.begin(p.getUniqueId()) != null;
    }

    public UUID transactionToken(Player p) { return busy.token(p.getUniqueId()); }

    public boolean transactionMatches(Player p, UUID token) {
        return p != null && busy.matches(p.getUniqueId(), token);
    }

    public void endTransaction(Player p, UUID token, PlayerProfile replacement) {
        if (!busy.matches(p.getUniqueId(), token)) return;
        try {
            if (replacement != null) store.replace(replacement);
            if (!p.isOnline()) store.unload(p.getUniqueId());
        } finally {
            busy.finish(p.getUniqueId(), token);
        }
        if (p.isOnline()) refresh(p);
    }

    @Deprecated
    public void endTransaction(Player p, PlayerProfile replacement) {
        endTransaction(p, transactionToken(p), replacement);
    }

    public boolean transactionBusy(Player p) { return p != null && busy.busy(p.getUniqueId()); }

    public CompletableFuture<Void> persist(Player p) {
        var profile = store.loaded(p.getUniqueId());
        return profile == null
                ? CompletableFuture.failedFuture(new IllegalStateException("Profile unavailable"))
                : store.saveAsync(profile);
    }

    public void grantXp(Player player, Pet pet, double amount) { tryGrantXp(player, pet, amount); }

    public boolean tryGrantXp(Player player, Pet pet, double amount) {
        var data = petData(player, pet);
        if (data == null || data.tier() >= pet.maxTier() || !automaticAllowed(player, pet)
                || !validAward(amount) || !rateAllows(player, "admin", amount)) {
            return false;
        }
        applyXp(player, pet, amount);
        return true;
    }

    public void grantTrigger(Player player, Trigger trigger, double value) {
        if (!validAward(value) || !"enabled".equals(progressionReason(player))
                || !rateAllows(player, trigger.id(), value)) {
            return;
        }
        var profile = profile(player);
        if (profile == null) return;
        for (Pet pet : activePets(player)) {
            if (!automaticAllowed(player, pet)) continue;
            for (XpMethod method : pet.xpMethods()) {
                if (method.trigger() == trigger && method.conditions().test(player, profile, this)) {
                    double amount = value * method.multiplier() * effects.value(player, EffectType.PET_XP_MULTIPLIER);
                    if (validAward(amount)) applyXp(player, pet, amount);
                }
            }
        }
    }

    private boolean validAward(double n) {
        return Double.isFinite(n) && n > 0 && n <= settings.number("anti-farming.max-xp-per-award", 1000);
    }

    private boolean rateAllows(Player p, String source, double amount) {
        long second = now() / 1000L;
        String key = p.getUniqueId() + "/" + source;
        double[] bucket = xpBuckets.computeIfAbsent(key, k -> new double[]{second, 0});
        if (bucket[0] != second) {
            bucket[0] = second;
            bucket[1] = 0;
        }
        if (bucket[1] + amount > settings.number("anti-farming.max-xp-per-second", 1000)) return false;
        bucket[1] += amount;
        return true;
    }

    private void applyXp(Player player, Pet pet, double amount) {
        if (!automaticAllowed(player, pet)) return;
        var p = profile(player);
        var d = p.pet(pet.id());
        if (d == null || d.tier() >= pet.maxTier()) return;
        List<Integer> tiers = d.addXp(amount, pet.levelCurve());
        p.markDirty();
        boolean claimedAny = false;
        for (int tier : tiers) {
            String claim = "tier:" + tier;
            if (!d.claims().add(claim)) continue;
            claimedAny = true;
            p.markDirty();
            var row = ProfileCodec.snapshot(p);
            UUID instance = d.instanceId();
            store.submit(db -> db.claimReward(row, instance, claim)).whenComplete((fresh, error) -> runMain(() -> {
                if (error != null) {
                    p.ready(false);
                    plugin.getLogger().severe("Tier reward commit failed for " + p.uuid() + "; player state frozen, no reward replay.");
                    return;
                }
                if (Boolean.TRUE.equals(fresh)) tierUp(player, pet, tier);
            }));
        }
        // Only persist immediately on actual tier-up; incremental XP relies on periodic autosave & quit flush.
        if (!tiers.isEmpty()) {
            if (!claimedAny) persist(player);
            refresh(player);
        }
    }

    private void tierUp(Player player, Pet pet, int tier) {
        if (player.isOnline()) {
            var vars = placeholders(player, pet, petData(player, pet));
            vars.put("tier", Integer.toString(tier));
            vars.put("level", Integer.toString(tier));
            vars.put("pet_id", pet.id());
            if (settings.levelUpMessageEnabled()) {
                messages.sendLines(player, settings.levelUpMessageLines(), vars);
                List<String> custom = pet.tierUpMessagesFor(tier);
                if (!custom.isEmpty()) {
                    messages.sendLines(player, custom, vars);
                }
            }
            if (settings.levelUpSoundEnabled()) {
                Sounds.play(player, player.getLocation(), settings.levelUpSound(),
                        settings.levelUpVolume(), settings.levelUpPitch());
            }
        }
        for (Pet.LevelUpReward reward : pet.levelUpRewards()) {
            if (!reward.matches(tier)) continue;
            String value = reward.value()
                    .replace("%player%", player.getName())
                    .replace("%uuid%", player.getUniqueId().toString())
                    .replace("%pet_id%", pet.id())
                    .replace("%tier%", Integer.toString(tier))
                    .replace("%level%", Integer.toString(tier));
            if (value.indexOf('\n') >= 0 || value.indexOf('\r') >= 0 || value.indexOf('%') >= 0) {
                plugin.getLogger().warning("Rejected unsafe/unresolved tier reward for " + pet.id());
                continue;
            }
            if (reward.action().equals("message")) {
                if (player.isOnline()) player.sendMessage(Component.text(value));
            } else if (reward.action().equals("player_command")) {
                if (player.isOnline()) player.performCommand(value.startsWith("/") ? value.substring(1) : value);
            } else if (reward.action().equals("console_command") || reward.action().equals("run_command")) {
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), value.startsWith("/") ? value.substring(1) : value);
            }
        }
    }

    public boolean hasTrigger(Player p, Trigger trigger) {
        return activePets(p).stream().anyMatch(x -> x.xpMethods().stream().anyMatch(m -> m.trigger() == trigger));
    }

    public long cooldownUntil(Player player, String key) {
        var p = profile(player);
        return p == null ? Long.MAX_VALUE : p.cooldownUntil(key);
    }

    public long remainingCooldown(Player player, Pet pet, PetSkill skill) {
        var p = profile(player);
        if (p == null) return Long.MAX_VALUE;
        var d = p.pet(pet.id());
        if (d == null) return Long.MAX_VALUE;
        String key = pet.id() + "/" + skill.id();
        long expiry = Math.max(p.cooldownUntil(key), d.cooldowns().getOrDefault(key, 0L));
        if (skill.action() == SkillAction.RESURRECT) {
            expiry = Math.max(expiry, Math.max(p.azrathRescueExpiry(), d.rescueCooldownExpiry()));
        }
        return Math.max(0, expiry - now());
    }

    public boolean startCooldown(Player player, Pet pet, PetSkill skill) {
        return startCooldown(player, pet, skill, skill.cooldownSeconds());
    }

    public boolean startCooldown(Player player, Pet pet, PetSkill skill, int cooldownSeconds) {
        if (!eligible(player, pet) || remainingCooldown(player, pet, skill) > 0) return false;
        int effectiveSeconds = skill.action() == SkillAction.RESURRECT
                ? Math.max(300, cooldownSeconds)
                : Math.max(1, cooldownSeconds);
        var p = profile(player);
        var d = p.pet(pet.id());
        String key = pet.id() + "/" + skill.id();
        long expiry = Math.addExact(now(), Math.multiplyExact((long) effectiveSeconds, 1000L));
        p.cooldownUntil(key, expiry);
        d.cooldowns().put(key, expiry);
        p.markDirty();
        persist(player);
        return true;
    }

    /** Native totem checks occur at zero health, before the actual death path. */
    public boolean rescueEligible(Player player) {
        return player != null && player.isOnline() && profile(player) != null
                && player.hasPermission("abyssalpets.use") && mode(player)
                && !settings.isDisabledWorld(player.getWorld().getName());
    }

    public boolean rescueAvailable(Player player, Pet pet) {
        if (pet == null || !rescueEligible(player)) return false;
        var p = profile(player);
        var d = p.pet(pet.id());
        return d != null && p.isActive(pet.id()) && p.activePetIds().indexOf(pet.id()) < slotLimit(player)
                && pet.activateConditions().test(player, p, this)
                && Math.max(p.azrathRescueExpiry(), d.rescueCooldownExpiry()) <= now();
    }

    /** Accepted native event: mutate the reserved objects, never a newer UUID-keyed transaction. */
    public void commitReservedRescue(PlayerProfile p, Pet pet, PetData d, long expiry) {
        long until = Math.max(expiry, now() + 300_000L);
        p.azrathRescueExpiry(Math.max(p.azrathRescueExpiry(), until));
        d.rescueCooldownExpiry(Math.max(d.rescueCooldownExpiry(), until));
        for (var s : pet.skills()) {
            if (s.action() == SkillAction.RESURRECT) {
                String key = pet.id() + "/" + s.id();
                p.cooldownUntil(key, until);
                d.cooldowns().merge(key, until, Math::max);
            }
        }
        p.markDirty();
        store.saveAsync(p);
    }

    public boolean commitRescue(Player player, Pet pet, long expiry) {
        if (!rescueAvailable(player, pet)) return false;
        long until = Math.max(expiry, now() + 300_000L);
        var p = profile(player);
        var d = p.pet(pet.id());
        p.azrathRescueExpiry(until);
        d.rescueCooldownExpiry(until);
        for (var s : pet.skills()) {
            if (s.action() == SkillAction.RESURRECT) {
                String key = pet.id() + "/" + s.id();
                p.cooldownUntil(key, until);
                d.cooldowns().put(key, until);
            }
        }
        p.markDirty();
        persist(player);
        return true;
    }

    public Map<String, String> placeholders(Player player, Pet pet, PetData data) {
        var vars = new HashMap<String, String>();
        vars.put("player", Objects.requireNonNullElse(player.getName(), "Unknown"));
        vars.put("uuid", player.getUniqueId().toString());
        vars.put("pet", pet == null ? "" : pet.name());
        vars.put("pet_id", pet == null ? "" : pet.id());
        vars.put("active", Integer.toString(activeCount(player)));
        vars.put("max", Integer.toString(slotLimit(player)));
        vars.put("slots", Integer.toString(slotLimit(player)));
        if (pet != null && data != null && pet.levelCurve() != null) {
            vars.putAll(pet.formattedPlaceholders(data.tier()));
            vars.put("tier", Integer.toString(data.tier()));
            vars.put("level", Integer.toString(data.tier()));
            vars.put("max_tier", Integer.toString(pet.maxTier()));
            vars.put("max_level", Integer.toString(pet.maxTier()));
            long required = pet.levelCurve().requiredXp(data.tier());
            vars.put("description", pet.description());
            vars.put("current_xp", EffectType.formatNumber(data.xp()));
            vars.put("required_xp", required == 0 ? "MAX" : Long.toString(required));
            vars.put("percentage_progress", Long.toString(Math.round(data.progress(pet.levelCurve()) * 100)));
            vars.put("pet_lore", String.join("\n", pet.lore()));
            vars.put("effects", String.join("\n", pet.effectsDescriptionFor(data.tier(), settings)));
            vars.put("rewards", String.join("\n", pet.rewardsFor(data.tier())));
            vars.put("effects_summary", pet.effectsDescriptionFor(data.tier(), settings).stream().findFirst().orElse("None"));
            vars.put("tier_up_messages", String.join("\n", pet.tierUpMessagesFor(data.tier())));
            vars.put("level_up_messages", vars.get("tier_up_messages"));
        }
        return vars;
    }

    public void send(Player player, String key, Map<String, String> extra) {
        var vars = placeholders(player, null, null);
        vars.putAll(extra);
        messages.send(player, key, vars);
    }

    public void reload() {
        skills.clearAll();
        effects.invalidateAll();
        for (Player player : Bukkit.getOnlinePlayers()) {
            var p = store.loaded(player.getUniqueId());
            if (p == null) continue;
            for (String id : p.activePetIds()) {
                if (!pets.exists(id)) p.deactivate(id);
            }
            enforceSlotLimit(player);
            effects.apply(player);
            if (displays != null) displays.refresh(player);
        }
    }

    public void shutdown() {
        skills.shutdown();
        for (Player p : Bukkit.getOnlinePlayers()) effects.cleanup(p);
    }

    public void runMain(Runnable work) {
        if (Bukkit.isPrimaryThread()) work.run();
        else if (plugin.isEnabled()) Bukkit.getScheduler().runTask(plugin, work);
    }

    public enum AdoptResult { NEW, UPDATED, ALREADY_OWNED, LOWER_TIER, LOWER_LEVEL, INVALID, BUSY }
}
