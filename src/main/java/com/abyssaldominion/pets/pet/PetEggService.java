package com.abyssaldominion.pets.pet;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import com.abyssaldominion.pets.data.*;
import com.abyssaldominion.pets.util.Items;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.*;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.*;
import org.bukkit.persistence.PersistentDataType;

/** Signed serials + authoritative SQLite v3 ledger + operation-ID fenced escrow. */
public final class PetEggService {
    private final AbyssalPetsPlugin plugin;
    private final NamespacedKey idKey, tierKey, legacyTierKey, xpKey, serialKey, payloadKey, signatureKey, schemaKey;
    private final EggSigner signer;
    private final Set<UUID> delivering = new HashSet<>();

    public PetEggService(AbyssalPetsPlugin plugin) {
        this.plugin = plugin;
        idKey = new NamespacedKey(plugin, "pet_id");
        tierKey = new NamespacedKey(plugin, "pet_tier");
        legacyTierKey = new NamespacedKey(plugin, "pet_level");
        xpKey = new NamespacedKey(plugin, "pet_xp");
        serialKey = new NamespacedKey(plugin, "egg_serial");
        payloadKey = new NamespacedKey(plugin, "egg_payload");
        signatureKey = new NamespacedKey(plugin, "egg_signature");
        schemaKey = new NamespacedKey(plugin, "egg_schema");
        try {
            boolean hasEggs = plugin.store().submit(db -> db.eggCount() > 0).join();
            signer = EggSigner.loadOrCreate(plugin.getDataFolder().toPath().resolve("egg-signing.key"), hasEggs);
        } catch (Exception e) {
            throw new IllegalStateException("Cannot initialize egg signing. Restore matching key/ledger backup.", e);
        }
    }

    private PetService service() { return plugin.service(); }

    public boolean isBusy(Player player) { return service().transactionBusy(player); }

    public boolean isCandidate(ItemStack item) { return isCandidateEgg(item); }

    public boolean isCandidateEgg(ItemStack item) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return false;
        var pdc = item.getItemMeta().getPersistentDataContainer();
        return pdc.has(idKey) || pdc.has(payloadKey) || pdc.has(signatureKey) || pdc.has(serialKey) || pdc.has(schemaKey);
    }

    public boolean isEgg(ItemStack item) {
        try {
            inspect(item);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    public EggPayload inspect(ItemStack item) {
        if (item == null || item.getAmount() != 1 || !item.hasItemMeta()) {
            throw new IllegalArgumentException("Use one unstacked, server-issued egg");
        }
        var pdc = item.getItemMeta().getPersistentDataContainer();
        if (!Objects.equals(pdc.get(schemaKey, PersistentDataType.INTEGER), 2)) {
            throw new IllegalArgumentException("Unverifiable legacy egg: keep it and request audited administrator conversion");
        }
        byte[] bytes = pdc.get(payloadKey, PersistentDataType.BYTE_ARRAY);
        String signature = pdc.get(signatureKey, PersistentDataType.STRING);
        if (!signer.verify(bytes, signature)) {
            throw new IllegalArgumentException("Egg authenticity check failed; item retained");
        }
        var p = EggPayload.decode(bytes);
        String taggedSerial = pdc.get(serialKey, PersistentDataType.STRING);
        if (taggedSerial != null && !taggedSerial.equals(p.serial().toString())) {
            throw new IllegalArgumentException("Egg serial does not match its signed payload");
        }
        if (!Objects.equals(p.petId(), pdc.get(idKey, PersistentDataType.STRING))
                || !Objects.equals(p.tier(), pdc.get(tierKey, PersistentDataType.INTEGER))
                || !Objects.equals(p.tier(), pdc.get(legacyTierKey, PersistentDataType.INTEGER))
                || !Objects.equals(p.xp(), pdc.get(xpKey, PersistentDataType.DOUBLE))) {
            throw new IllegalArgumentException("Egg state does not match its signed data");
        }
        var pet = plugin.petManager().pet(p.petId());
        if (pet == null || !pet.id().equals(p.petId()) || p.tier() > pet.maxTier()
                || !PetService.validXp(pet, p.tier(), p.xp())) {
            throw new IllegalArgumentException("Egg species/Tier/XP is not valid in the current definitions");
        }
        return p;
    }

    public String petId(ItemStack item) { return inspect(item).petId(); }
    public int tier(ItemStack item) { return inspect(item).tier(); }
    @Deprecated public int level(ItemStack item) { return tier(item); }
    public double xp(ItemStack item) { return inspect(item).xp(); }
    public String displayName(Pet pet) { return pet.name(); }

    private ItemStack buildEggItem(Pet pet, EggPayload payload) {
        ItemStack item = Items.parse(pet.spawnEgg().itemSpec(), Material.TURTLE_EGG, plugin.getLogger());
        item.setAmount(1);
        var meta = item.getItemMeta();
        if (meta == null) throw new IllegalArgumentException("Egg material has no item metadata");
        Items.applyNonStackable(meta);
        meta.displayName(Component.empty().decoration(TextDecoration.ITALIC, false)
                .append(pet.nameComponent()).append(Component.text(" Pet Egg")));
        meta.lore(PetLoreFormatter.toComponents(
                PetLoreFormatter.eggLore(pet, payload.tier(), payload.xp(), plugin.settings(), plugin.messages())));
        byte[] encoded = payload.encode();
        var c = meta.getPersistentDataContainer();
        c.set(schemaKey, PersistentDataType.INTEGER, 2);
        c.set(idKey, PersistentDataType.STRING, payload.petId());
        c.set(tierKey, PersistentDataType.INTEGER, payload.tier());
        c.set(legacyTierKey, PersistentDataType.INTEGER, payload.tier());
        c.set(xpKey, PersistentDataType.DOUBLE, payload.xp());
        c.set(serialKey, PersistentDataType.STRING, payload.serial().toString());
        c.set(payloadKey, PersistentDataType.BYTE_ARRAY, encoded);
        c.set(signatureKey, PersistentDataType.STRING, signer.sign(encoded));
        item.setItemMeta(meta);
        return item;
    }

    private EggPayload payload(Pet pet, PetData data, PlayerProfile owner) {
        var cds = new LinkedHashMap<>(data.cooldowns());
        if (owner != null) {
            owner.cooldowns().forEach((k, v) -> {
                if (k.startsWith(pet.id() + "/")) cds.merge(k, v, Math::max);
            });
        }
        long rescue = owner == null ? data.rescueCooldownExpiry()
                : Math.max(data.rescueCooldownExpiry(), owner.azrathRescueExpiry());
        return new EggPayload(UUID.randomUUID(), pet.id(), data.tier(), data.xp(),
                data.instanceId(), rescue, cds, data.claims());
    }

    // ---- Console-Only & Admin Durable Inbox Grants ----

    /** Console-only external/crate egg grant. Works offline, when busy, or when inventory is full. */
    public CompletableFuture<Ledger.GrantResult> grantFromConsole(
            CommandSender sender,
            UUID targetUuid,
            String targetName,
            Pet pet,
            int tier,
            String source,
            String externalGrantId
    ) {
        var s = service();
        if (!(sender instanceof ConsoleCommandSender || sender instanceof RemoteConsoleCommandSender)) {
            s.messages().send(sender, "egg-grant-console-only");
            return CompletableFuture.completedFuture(null);
        }
        if (targetUuid == null || pet == null || !pet.spawnEgg().enabled()
                || tier < 1 || tier > pet.maxTier() || !PetService.validXp(pet, tier, 0.0)) {
            s.messages().send(sender, "operation-rejected", Map.of("reason", "invalid target, pet, or tier"));
            return CompletableFuture.completedFuture(null);
        }
        var data = new PetData(tier, 0.0);
        for (int n = 1; n <= tier; n++) data.claims().add("tier:" + n);
        var egg = payload(pet, data, null);
        // Validate cosmetic item parsing before committing anything to SQLite.
        buildEggItem(pet, egg);
        String normSource = (source == null || source.isBlank()) ? "console" : source.trim();
        String opId = UUID.randomUUID().toString();
        String displayTarget = targetName == null || targetName.isBlank() ? targetUuid.toString() : targetName;

        return plugin.store().grantEgg(
                egg.serial().toString(), egg, normSource, externalGrantId,
                "CONSOLE", "CONSOLE", targetUuid, opId
        ).whenComplete((result, error) -> s.runMain(() -> {
            if (error != null) {
                plugin.getLogger().log(Level.SEVERE,
                        "Console egg grant failed target=" + targetUuid + " pet=" + pet.id() + " source=" + normSource, error);
                s.messages().send(sender, "operation-failed");
                return;
            }
            if (!result.created()) {
                s.messages().send(sender, "egg-grant-duplicate", Map.of(
                        "grant_id", Objects.requireNonNullElse(externalGrantId, ""),
                        "source", normSource,
                        "serial", result.row().serial()));
                return;
            }
            s.messages().send(sender, "egg-grant-created", Map.of(
                    "pet", pet.name(),
                    "pet_id", pet.id(),
                    "tier", Integer.toString(tier),
                    "serial", result.row().serial(),
                    "player", displayTarget));
            plugin.getLogger().info("Console granted pet egg serial=" + result.row().serial()
                    + " pet=" + pet.id() + " tier=" + tier + " target=" + targetUuid
                    + " source=" + normSource + (externalGrantId != null ? " grantId=" + externalGrantId : ""));
            Player online = Bukkit.getPlayer(targetUuid);
            if (online != null && online.isOnline()) {
                deliverPending(online, false);
            }
        }));
    }

    /** Admin durable inbox grant (works online or offline, full inventory queues for /pets claim). */
    public CompletableFuture<Ledger.GrantResult> issueToPlayer(
            CommandSender actor,
            UUID targetUuid,
            String targetName,
            Pet pet,
            int tier,
            double xp
    ) {
        var s = service();
        if (targetUuid == null || pet == null || !pet.spawnEgg().enabled()
                || tier < 1 || tier > pet.maxTier() || !PetService.validXp(pet, tier, xp)) {
            s.messages().send(actor, "operation-rejected", Map.of("reason", "invalid target, pet, tier, or XP"));
            return CompletableFuture.completedFuture(null);
        }
        var data = new PetData(tier, xp);
        for (int n = 1; n <= tier; n++) data.claims().add("tier:" + n);
        var egg = payload(pet, data, null);
        buildEggItem(pet, egg);
        String actorType = (actor instanceof ConsoleCommandSender || actor instanceof RemoteConsoleCommandSender) ? "CONSOLE" : "ADMIN";
        String actorId = actor instanceof Player p ? p.getUniqueId().toString() : actor.getName();
        String opId = UUID.randomUUID().toString();
        String displayTarget = targetName == null || targetName.isBlank() ? targetUuid.toString() : targetName;

        return plugin.store().grantEgg(
                egg.serial().toString(), egg, "ADMIN", null, actorType, actorId, targetUuid, opId
        ).whenComplete((result, error) -> s.runMain(() -> {
            if (error != null) {
                plugin.getLogger().log(Level.SEVERE, "Admin egg issuance failed target=" + targetUuid, error);
                s.messages().send(actor, "operation-failed");
                return;
            }
            s.messages().send(actor, "egg-grant-created", Map.of(
                    "pet", pet.name(),
                    "pet_id", pet.id(),
                    "tier", Integer.toString(tier),
                    "serial", result.row().serial(),
                    "player", displayTarget));
            plugin.getLogger().info("Issued pet egg serial=" + result.row().serial()
                    + " pet=" + pet.id() + " tier=" + tier + " target=" + targetUuid + " actor=" + actor.getName());
            Player online = Bukkit.getPlayer(targetUuid);
            if (online != null && online.isOnline()) {
                deliverPending(online, false);
            }
        }));
    }

    public void issue(Player player, Pet pet, int tier, double xp) {
        if (player == null) return;
        issueToPlayer(Bukkit.getConsoleSender(), player.getUniqueId(), player.getName(), pet, tier, xp);
    }

    // ---- Pet-to-Egg Conversion (Withdrawal) ----

    public boolean withdraw(Player player, Pet pet) {
        return withdraw(player, pet, -1L, null);
    }

    public boolean withdraw(Player player, Pet pet, long expectedRevision, UUID expectedInstanceId) {
        var s = service();
        String block = s.withdrawBlockReason(player, pet);
        if (block != null) {
            sendWithdrawBlock(player, pet, block);
            return false;
        }
        var original = s.profile(player);
        var old = original.pet(pet.id());
        if (expectedRevision >= 0 && original.revision() != expectedRevision) {
            s.messages().send(player, "egg-withdraw-ineligible", Map.of(
                    "pet", pet.name(), "pet_id", pet.id(), "reason", "pet state changed; reopen confirmation"));
            return false;
        }
        if (expectedInstanceId != null && !expectedInstanceId.equals(old.instanceId())) {
            s.messages().send(player, "egg-withdraw-ineligible", Map.of(
                    "pet", pet.name(), "pet_id", pet.id(), "reason", "pet instance changed; reopen confirmation"));
            return false;
        }

        int cost = pet.spawnEgg().withdrawCostTiers();
        var transfer = old.copy();
        double fraction = old.progress(pet.levelCurve());
        transfer.setTier(old.tier() - cost);
        if (cost > 0) {
            long req = pet.levelCurve().requiredXp(transfer.tier());
            transfer.setXp(transfer.tier() >= pet.maxTier() || req <= 0
                    ? 0.0 : Math.min(Math.nextDown((double) req), fraction * req));
        }

        var egg = payload(pet, transfer, original);
        // Validate item creation BEFORE committing any ownership mutation.
        final ItemStack eggItem = buildEggItem(pet, egg);

        long expected = original.revision();
        var candidate = original.copy();
        // Single revision bump (removePet already calls markDirty).
        candidate.removePet(pet.id());
        final var candidateRow = ProfileCodec.snapshot(candidate);

        if (!s.beginTransaction(player)) {
            s.messages().send(player, "egg-claim-busy");
            return false;
        }
        final UUID token = s.transactionToken(player);
        final String opId = token.toString();
        final String serial = egg.serial().toString();

        plugin.store().withdraw(candidateRow, expected, serial, egg, opId).whenComplete((row, error) -> s.runMain(() -> {
            if (!s.transactionMatches(player, token)) {
                plugin.getLogger().warning("Stale withdrawal callback ignored for op=" + opId + " serial=" + serial);
                return;
            }
            if (error != null) {
                s.endTransaction(player, token, null);
                failure(player, "withdrawal", error);
                return;
            }
            // Confirmed SQLite commit: retire pet, install committed profile, then deliver egg.
            s.skills().clear(player, pet.id());
            s.endTransaction(player, token, candidate);
            plugin.getLogger().info("Withdrew instance=" + old.instanceId() + " serial=" + serial
                    + " owner=" + player.getUniqueId() + " pet=" + pet.id() + " tierFee=" + cost);

            if (player.isOnline()) {
                int slot = player.getInventory().firstEmpty();
                if (slot >= 0) {
                    player.getInventory().setItem(slot, eggItem);
                    player.saveData();
                    plugin.store().delivered(serial, player.getUniqueId(), opId).whenComplete((v, ackErr) -> {
                        if (ackErr != null) {
                            plugin.getLogger().log(Level.WARNING,
                                    "Egg delivery ack failed for serial=" + serial + "; same serial remains safely in inbox.", ackErr);
                        }
                    });
                    s.messages().send(player, "pet-withdrawn", Map.of("pet", pet.name(), "pet_id", pet.id()));
                    return;
                }
            }
            plugin.store().markPendingClaim(serial, player.getUniqueId(), opId, "inventory-full-or-offline");
            if (player.isOnline()) {
                s.messages().send(player, "egg-withdraw-queued", Map.of("pet", pet.name(), "pet_id", pet.id()));
                s.messages().send(player, "egg-claim-inventory-full");
            }
        }));
        return true;
    }

    private void sendWithdrawBlock(Player player, Pet pet, String reason) {
        var s = service();
        String petName = pet == null ? "" : pet.name();
        String petId = pet == null ? "" : pet.id();
        var vars = Map.of("pet", petName, "pet_id", petId, "reason", reason);
        if (reason.contains("combat")) {
            s.messages().send(player, "egg-withdraw-combat", vars);
        } else if (reason.contains("inventory is full")) {
            s.messages().send(player, "egg-withdraw-inventory-full", vars);
        } else if (reason.contains("cannot be converted")) {
            s.messages().send(player, "egg-withdraw-disabled", vars);
        } else {
            s.messages().send(player, "egg-withdraw-ineligible", vars);
        }
    }

    // ---- Physical Egg Redemption ----

    public void redeem(Player player, EquipmentSlot hand) {
        var s = service();
        if (hand != EquipmentSlot.HAND && hand != EquipmentSlot.OFF_HAND) return;
        if (!player.hasPermission("abyssalpets.use") || !player.hasPermission("abyssalpets.egg.redeem")) {
            s.messages().send(player, "no-permission");
            return;
        }
        if (s.transactionBusy(player)) {
            s.messages().send(player, "egg-claim-busy");
            return;
        }
        if (!s.baseEligible(player)) {
            s.messages().send(player, s.profile(player) == null ? "loading" : "egg-redeem-conditions",
                    Map.of("pet", "", "pet_id", ""));
            return;
        }

        ItemStack held = player.getInventory().getItem(hand);
        final EggPayload egg;
        try {
            egg = inspect(held);
        } catch (IllegalArgumentException e) {
            s.messages().send(player, "egg-redeem-invalid", Map.of("reason", e.getMessage()));
            return;
        }

        var original = s.profile(player);
        var pet = plugin.petManager().pet(egg.petId());
        if (pet == null) {
            s.messages().send(player, "egg-redeem-invalid", Map.of("reason", "unknown pet species"));
            return;
        }
        var petVars = Map.of("pet", pet.name(), "pet_id", pet.id());
        if (original.hasPet(pet.id())) {
            s.messages().send(player, "cannot-spawn-pet", petVars);
            return;
        }

        final boolean autoActivate = plugin.settings().autoActivateOnUnlock();
        if (autoActivate) {
            int active = original.activePetIds().size();
            int max = s.slotLimit(player);
            if (active >= max) {
                s.messages().send(player, "egg-redeem-slots-full", Map.of(
                        "pet", pet.name(), "pet_id", pet.id(),
                        "active", Integer.toString(active), "max", Integer.toString(max)));
                return;
            }
            if (!pet.activateConditions().test(player, original, s)) {
                s.messages().send(player, "egg-redeem-conditions", petVars);
                return;
            }
        }

        final String serial = egg.serial().toString();
        final String encoded = egg.encoded();
        final long expectedRev = original.revision();
        if (!s.beginTransaction(player)) {
            s.messages().send(player, "egg-claim-busy");
            return;
        }
        final UUID token = s.transactionToken(player);
        final String opId = token.toString();

        plugin.store().prepareRedeem(serial, encoded, player.getUniqueId(), opId).whenComplete((reserved, error) -> s.runMain(() -> {
            if (!s.transactionMatches(player, token)) {
                return;
            }
            if (error != null) {
                s.endTransaction(player, token, null);
                failure(player, "redemption reservation", error);
                return;
            }
            if (reserved == null) {
                s.endTransaction(player, token, null);
                s.messages().send(player, "egg-redeem-spent");
                return;
            }

            // Live main-thread revalidation while inventory is frozen under TransactionGuard.
            PlayerProfile liveProfile = plugin.store().loaded(player.getUniqueId());
            String staleReason = revalidateBeforeRedeemCommit(player, hand, liveProfile, expectedRev, pet, serial, encoded, autoActivate);
            if (staleReason != null) {
                plugin.store().abortRedeem(serial, opId, staleReason).whenComplete((v, abortErr) -> s.runMain(() -> {
                    s.endTransaction(player, token, null);
                    if (player.isOnline()) {
                        s.messages().send(player, "operation-rejected", Map.of("reason", staleReason));
                    }
                }));
                return;
            }

            // Build candidate profile with adopted pet (+ auto-activate in the same atomic commit!).
            var candidate = liveProfile.copy();
            var adopted = new PetData(egg.tier(), egg.xp(), egg.instanceId(),
                    Math.max(egg.rescueUntil(), liveProfile.azrathRescueExpiry()));
            adopted.cooldowns().putAll(egg.cooldowns());
            adopted.claims().addAll(egg.claims());
            candidate.pets().put(pet.id(), adopted);
            candidate.azrathRescueExpiry(Math.max(candidate.azrathRescueExpiry(), adopted.rescueCooldownExpiry()));
            if (autoActivate) {
                candidate.activate(pet.id());
            }
            // Guarantee exactly one clean revision advance from expectedRev.
            candidate.restoreRevision(expectedRev);
            candidate.markDirty();
            final var candidateRow = ProfileCodec.snapshot(candidate);

            // Commit REDEEMED + adopted profile FIRST; remove physical egg ONLY AFTER confirmed commit.
            plugin.store().finishRedeem(candidateRow, expectedRev, serial, opId).whenComplete((committed, commitErr) -> s.runMain(() -> {
                if (!s.transactionMatches(player, token)) {
                    return;
                }
                if (commitErr != null) {
                    s.endTransaction(player, token, null);
                    // Item was never removed from inventory, so release REDEEMING reservation cleanly.
                    plugin.store().abortRedeem(serial, opId, "commit-failed").whenComplete((v, abortErr) -> {
                        if (abortErr != null) {
                            plugin.getLogger().log(Level.SEVERE,
                                    "Failed to abort REDEEMING reservation after commit failure for serial=" + serial, abortErr);
                        }
                    });
                    failure(player, "redemption commit", commitErr);
                    return;
                }

                // Confirmed SQLite commit: install profile, then remove ONLY the exact validated egg token!
                s.endTransaction(player, token, candidate);
                if (player.isOnline()) {
                    removeExactEggToken(player, hand, serial);
                    player.saveData();
                    s.messages().send(player, autoActivate ? "egg-redeemed-active" : "egg-redeemed-inactive", Map.of(
                            "pet", pet.name(), "pet_id", pet.id(), "tier", Integer.toString(egg.tier())));
                }
                plugin.getLogger().info("Redeemed pet egg serial=" + serial + " owner=" + player.getUniqueId()
                        + " pet=" + pet.id() + " tier=" + egg.tier() + " instance=" + egg.instanceId()
                        + " autoActivated=" + autoActivate);
            }));
        }));
    }

    private String revalidateBeforeRedeemCommit(
            Player player,
            EquipmentSlot hand,
            PlayerProfile liveProfile,
            long expectedRev,
            Pet pet,
            String serial,
            String encoded,
            boolean autoActivate
    ) {
        var s = service();
        if (!player.isOnline() || player.isDead()) return "player no longer available";
        if (!player.hasPermission("abyssalpets.use") || !player.hasPermission("abyssalpets.egg.redeem")) {
            return "missing permission";
        }
        if (!s.validGameMode(player) || plugin.settings().isDisabledWorld(player.getWorld().getName())) {
            return "invalid mode or disabled world";
        }
        if (liveProfile == null || liveProfile.revision() != expectedRev) {
            return "profile state changed during redemption";
        }
        if (liveProfile.hasPet(pet.id())) {
            return "pet already owned";
        }
        ItemStack current = player.getInventory().getItem(hand);
        try {
            EggPayload liveEgg = inspect(current);
            if (!liveEgg.serial().toString().equals(serial) || !liveEgg.encoded().equals(encoded)) {
                return "held egg changed";
            }
        } catch (IllegalArgumentException e) {
            return "held egg no longer valid";
        }
        if (autoActivate) {
            if (liveProfile.activePetIds().size() >= s.slotLimit(player)) {
                return "active pet slots full";
            }
            if (!pet.activateConditions().test(player, liveProfile, s)) {
                return "activation conditions no longer met";
            }
        }
        return null;
    }

    private void removeExactEggToken(Player player, EquipmentSlot preferredHand, String serial) {
        PlayerInventory inv = player.getInventory();
        ItemStack handItem = inv.getItem(preferredHand);
        if (matchesSerial(handItem, serial)) {
            if (handItem.getAmount() <= 1) {
                inv.setItem(preferredHand, null);
            } else {
                handItem.setAmount(handItem.getAmount() - 1);
                inv.setItem(preferredHand, handItem);
            }
            return;
        }
        // Fallback: scan ONLY for exact matching serial; never remove a different item.
        for (int slot = 0; slot < inv.getSize(); slot++) {
            ItemStack item = inv.getItem(slot);
            if (matchesSerial(item, serial)) {
                if (item.getAmount() <= 1) {
                    inv.setItem(slot, null);
                } else {
                    item.setAmount(item.getAmount() - 1);
                    inv.setItem(slot, item);
                }
                return;
            }
        }
        plugin.getLogger().warning("Committed redemption for serial=" + serial
                + " but physical token was no longer in inventory; serial is permanently REDEEMED.");
    }

    private boolean matchesSerial(ItemStack item, String serial) {
        if (item == null || item.getType().isAir() || !item.hasItemMeta()) return false;
        try {
            return inspect(item).serial().toString().equals(serial);
        } catch (IllegalArgumentException e) {
            // Check raw serial tag if stack size was >1 due to external dupe.
            var pdc = item.getItemMeta().getPersistentDataContainer();
            String tagged = pdc.get(serialKey, PersistentDataType.STRING);
            if (serial.equals(tagged)) return true;
            byte[] bytes = pdc.get(payloadKey, PersistentDataType.BYTE_ARRAY);
            String sig = pdc.get(signatureKey, PersistentDataType.STRING);
            if (bytes != null && signer.verify(bytes, sig)) {
                try {
                    return EggPayload.decode(bytes).serial().toString().equals(serial);
                } catch (IllegalArgumentException ignored) {
                    return false;
                }
            }
            return false;
        }
    }

    // ---- Pending Delivery / Recovery Inbox ----

    public void deliverPending(Player player) {
        deliverPending(player, false);
    }

    public void deliverPending(Player player, boolean manualClaim) {
        var s = service();
        if (player == null || !player.isOnline()) return;
        UUID uuid = player.getUniqueId();
        if (s.transactionBusy(player)) {
            if (manualClaim) s.messages().send(player, "egg-claim-busy");
            return;
        }
        if (!delivering.add(uuid)) {
            if (manualClaim) s.messages().send(player, "egg-claim-busy");
            return;
        }
        final UUID sessionToken = s.sessionToken(uuid);
        final String opId = UUID.randomUUID().toString();

        plugin.store().pendingEggs(uuid).whenComplete((rows, error) -> s.runMain(() -> {
            if (error != null) {
                delivering.remove(uuid);
                failure(player, "inbox lookup", error);
                return;
            }
            Player live = Bukkit.getPlayer(uuid);
            if (live == null || !live.isOnline() || !Objects.equals(s.sessionToken(uuid), sessionToken)) {
                delivering.remove(uuid);
                return;
            }
            if (s.transactionBusy(live)) {
                delivering.remove(uuid);
                if (manualClaim) s.messages().send(live, "egg-claim-busy");
                return;
            }
            if (rows.isEmpty()) {
                delivering.remove(uuid);
                if (manualClaim) s.messages().send(live, "egg-claim-none");
                return;
            }

            var toAck = new ArrayList<String>();
            var toMarkClaim = new ArrayList<String>();
            int deliveredCount = 0;
            boolean inventoryFull = false;
            try {
                for (var row : rows) {
                    EggPayload egg = EggPayload.decode(Base64.getDecoder().decode(row.payload()));
                    var pet = plugin.petManager().pet(egg.petId());
                    if (pet == null) {
                        plugin.getLogger().warning("Pending egg serial=" + row.serial()
                                + " references unavailable species=" + egg.petId() + "; kept in inbox.");
                        continue;
                    }
                    boolean present = false;
                    for (var invItem : live.getInventory().getContents()) {
                        if (matchesSerial(invItem, row.serial())) {
                            present = true;
                            break;
                        }
                    }
                    if (!present) {
                        int slot = live.getInventory().firstEmpty();
                        if (slot < 0) {
                            inventoryFull = true;
                            if (Ledger.STATE_PENDING_DELIVERY.equals(row.state())) {
                                toMarkClaim.add(row.serial());
                            }
                            continue;
                        }
                        live.getInventory().setItem(slot, buildEggItem(pet, egg));
                        deliveredCount++;
                    }
                    toAck.add(row.serial());
                }
                if (deliveredCount > 0) {
                    // Single batched native persistence flush before acknowledging ledger delivery.
                    live.saveData();
                }
            } catch (Exception e) {
                failure(live, "egg delivery", e);
            }

            var futures = new ArrayList<CompletableFuture<?>>();
            for (String ser : toAck) {
                futures.add(plugin.store().delivered(ser, uuid, opId));
            }
            for (String ser : toMarkClaim) {
                futures.add(plugin.store().markPendingClaim(ser, uuid, opId, "inventory-full"));
            }

            final int finalDelivered = deliveredCount;
            final boolean finalFull = inventoryFull;
            CompletableFuture.allOf(futures.toArray(CompletableFuture[]::new)).whenComplete((v, ackErr) -> s.runMain(() -> {
                delivering.remove(uuid);
                if (ackErr != null) {
                    failure(live, "delivery acknowledgement", ackErr);
                    return;
                }
                if (!live.isOnline()) return;
                if (finalDelivered > 0) {
                    s.messages().send(live, "egg-claim-delivered", Map.of("count", Integer.toString(finalDelivered)));
                }
                if (finalFull) {
                    s.messages().send(live, "egg-claim-inventory-full");
                } else if (manualClaim && finalDelivered == 0) {
                    s.messages().send(live, "egg-claim-none");
                }
            }));
        }));
    }

    // ---- Audited Legacy Unsigned Egg Conversion ----

    /** Explicit administrator approval only; unsigned clones cannot be distinguished. */
    public void convertLegacy(Player player, CommandSender actor) {
        if (!actor.hasPermission("abyssalpets.admin.legacy-eggs")) {
            tell(actor, "Explicit abyssalpets.admin.legacy-eggs permission is required.");
            return;
        }
        ItemStack held = player.getInventory().getItemInMainHand();
        if (!isCandidate(held) || isEgg(held) || held.getAmount() != 1
                || player.getGameMode() == GameMode.CREATIVE || player.getGameMode() == GameMode.SPECTATOR) {
            tell(actor, "Hold one unsigned legacy egg in the player's main hand in survival/adventure.");
            return;
        }
        try {
            var pdc = held.getItemMeta().getPersistentDataContainer();
            String oldId = pdc.get(idKey, PersistentDataType.STRING);
            PlayerProfile.requireId(oldId);
            if (pdc.has(schemaKey) || pdc.has(payloadKey) || pdc.has(signatureKey)) {
                throw new IllegalArgumentException("Malformed signed eggs are not eligible for legacy conversion");
            }
            Integer tier = pdc.get(legacyTierKey, PersistentDataType.INTEGER);
            Double xp = pdc.get(xpKey, PersistentDataType.DOUBLE);
            if (tier == null || xp == null || tier < 1 || tier > 1000 || !Double.isFinite(xp) || xp < 0) {
                throw new IllegalArgumentException("Legacy Tier/XP malformed");
            }
            var pet = plugin.petManager().pet(oldId);
            if (pet == null || tier > pet.maxTier()) {
                throw new IllegalArgumentException("Legacy species/Tier not mapped");
            }
            Path definition = plugin.getDataFolder().toPath().resolve("legacy-definitions").resolve(oldId + ".yml");
            if (!Files.isRegularFile(definition)) {
                throw new IllegalArgumentException("Matching legacy-definitions/" + oldId + ".yml is required from offline migration");
            }
            var y = new YamlConfiguration();
            y.load(definition.toFile());
            var curve = LevelCurve.parse(y, plugin.getLogger(), oldId);
            long oldReq = curve.requiredXp(tier);
            if (oldReq > 0 && xp >= oldReq || oldReq == 0 && xp != 0) {
                throw new IllegalArgumentException("Legacy XP outside its recorded curve");
            }
            double fraction = oldReq == 0 ? 0 : xp / oldReq;
            long newReq = pet.levelCurve().requiredXp(tier);
            var data = new PetData(tier, newReq == 0 ? 0 : Math.min(Math.nextDown((double) newReq), fraction * newReq));
            for (int n = 1; n <= tier; n++) data.claims().add("tier:" + n);
            var profile = service().profile(player);
            if (profile == null) return;
            data.rescueCooldownExpiry(Math.max(profile.azrathRescueExpiry(), service().now() + 300_000L));
            var egg = payload(pet, data, profile);
            var exact = held.clone();
            final ItemStack signedItem = buildEggItem(pet, egg);

            if (!service().beginTransaction(player)) return;
            final UUID token = service().transactionToken(player);
            final String opId = token.toString();
            final String serial = egg.serial().toString();
            String actorId = actor instanceof Player p ? p.getUniqueId().toString() : actor.getName();

            plugin.store().grantEgg(serial, egg, "LEGACY_CONVERT", null, "ADMIN", actorId, player.getUniqueId(), opId)
                    .whenComplete((res, e) -> service().runMain(() -> {
                        if (e != null) {
                            service().endTransaction(player, token, null);
                            failure(player, "legacy conversion", e);
                            return;
                        }
                        if (player.isOnline() && exact.equals(player.getInventory().getItemInMainHand())) {
                            player.getInventory().setItemInMainHand(signedItem);
                            player.saveData();
                            plugin.store().delivered(serial, player.getUniqueId(), opId);
                        } else {
                            plugin.store().markPendingClaim(serial, player.getUniqueId(), opId, "legacy-hand-changed");
                        }
                        service().endTransaction(player, token, null);
                        plugin.getLogger().warning("AUDIT legacy egg converted by " + actor.getName()
                                + " recipient=" + player.getUniqueId() + " old=" + oldId
                                + " canonical=" + pet.id() + " serial=" + serial
                                + ". Unsigned clone provenance cannot be verified.");
                        tell(actor, "Legacy conversion recorded; old unsigned clones cannot be distinguished. No automatic legacy acceptance is enabled.");
                    }));
        } catch (Exception e) {
            tell(actor, "Legacy conversion refused: " + e.getMessage());
        }
    }

    private void tell(CommandSender p, String text) {
        if (!(p instanceof Player player) || player.isOnline()) p.sendMessage(Component.text(text));
    }

    private void failure(Player player, String phase, Throwable error) {
        plugin.getLogger().log(Level.SEVERE,
                "Pet " + phase + " failed for " + player.getUniqueId() + ". Recoverable state retained.", error);
        if (player.isOnline()) {
            service().messages().send(player, "operation-failed");
        }
    }
}
