package com.abyssaldominion.pets.command;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import com.abyssaldominion.pets.config.*;
import com.abyssaldominion.pets.data.Ledger;
import com.abyssaldominion.pets.effect.EffectType;
import com.abyssaldominion.pets.pet.*;
import com.abyssaldominion.suite.RpgMessages;
import java.time.Instant;
import java.util.*;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.*;
import org.bukkit.entity.Player;

public final class AdminCommand implements CommandExecutor, TabCompleter {
    private static final List<String> SUBCOMMANDS = List.of(
            "reload", "give", "take", "xp", "egg", "grantegg",
            "activate", "deactivate", "list", "slots", "validate",
            "version", "help", "tiering", "convertegg"
    );
    private static final List<String> EGG_ACTIONS = List.of(
            "give", "inspect", "list", "audit", "deliver", "recover", "revoke"
    );

    private final AbyssalPetsPlugin plugin;
    private final PetService service;
    private final Messages messages;

    private static boolean isConsole(CommandSender sender) {
        return sender instanceof ConsoleCommandSender || sender instanceof RemoteConsoleCommandSender;
    }

    public AdminCommand(AbyssalPetsPlugin plugin, PetService service) {
        this.plugin = plugin;
        this.service = service;
        this.messages = service.messages();
    }

    private boolean canUse(CommandSender sender, String sub) {
        if (sub.equals("version") || sub.equals("help")) return sender.hasPermission("abyssalpets." + sub);
        if (sub.equals("convertegg")) return sender.hasPermission("abyssalpets.admin.legacy-eggs");
        if (sub.equals("grantegg")) return isConsole(sender);
        if (sub.equals("egg")) {
            return sender.hasPermission("abyssalpets.admin.egg")
                    || sender.hasPermission("abyssalpets.admin")
                    || sender.hasPermission("abyssalpets.admin.egg.recover")
                    || sender.hasPermission("abyssalpets.admin.egg.revoke")
                    || sender.hasPermission("abyssalpets.admin.egg.audit");
        }
        return sender.hasPermission("abyssalpets.admin." + sub) || sender.hasPermission("abyssalpets.admin");
    }

    private boolean hasEggPerm(CommandSender sender, String specific) {
        return sender.hasPermission("abyssalpets.admin")
                || sender.hasPermission("abyssalpets.admin.egg")
                || (specific != null && sender.hasPermission(specific));
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        String sub = args.length == 0 ? "help" : args[0].toLowerCase(Locale.ROOT);
        if (!SUBCOMMANDS.contains(sub)) {
            messages.sendRaw(sender, "invalid-command");
            return true;
        }
        if (sub.equals("grantegg")) {
            handleGrantEgg(sender, args);
            return true;
        }
        if (!canUse(sender, sub)) {
            messages.send(sender, "no-permission");
            return true;
        }
        try {
            switch (sub) {
                case "version" -> RpgMessages.brandedVersion(sender, plugin, "DavPets");
                case "help" -> messages.sendRawLines(sender, messages.lines("admin-help"), Map.of());
                case "reload" -> {
                    long started = System.nanoTime();
                    plugin.reloadAll();
                    messages.send(sender, "reloaded", Map.of(
                            "count", Integer.toString(plugin.petManager().all().size()),
                            "time", Long.toString((System.nanoTime() - started) / 1_000_000L)));
                }
                case "list" -> {
                    for (Pet pet : plugin.petManager().all()) {
                        sender.sendMessage(RpgMessages.brandedMessage("DavPets", pet.id() + " — ")
                                .append(pet.nameComponent())
                                .append(Component.text(" · Max Tier " + pet.maxTier()))
                                .font(RpgMessages.FONT));
                    }
                }
                case "validate" -> {
                    var candidate = new Settings(plugin);
                    var definitions = plugin.petManager().prepare(candidate);
                    plugin.messages().prepare();
                    messages.send(sender, "validate-ok", Map.of("pets", Integer.toString(definitions.pets().size())));
                }
                case "slots" -> {
                    Player target = args.length >= 2 ? target(sender, args[1]) : sender instanceof Player p ? p : null;
                    if (target != null) {
                        messages.send(sender, "slots-info", Map.of(
                                "player", target.getName(),
                                "active", Integer.toString(service.activeCount(target)),
                                "max", Integer.toString(service.slotLimit(target))));
                    } else if (args.length < 2) {
                        messages.send(sender, "not-player");
                    }
                }
                case "tiering" -> tiering(sender, args);
                case "convertegg" -> {
                    if (args.length != 2) {
                        messages.send(sender, "usage-convertegg");
                        break;
                    }
                    Player target = target(sender, args[1]);
                    if (target != null) service.eggs().convertLegacy(target, sender);
                }
                case "egg" -> handleEgg(sender, args);
                default -> mutate(sender, sub, args);
            }
        } catch (IllegalArgumentException e) {
            messages.send(sender, "operation-rejected",
                    Map.of("reason", Objects.requireNonNullElse(e.getMessage(), "invalid input")));
        } catch (RuntimeException e) {
            plugin.getLogger().log(java.util.logging.Level.SEVERE, "Pet administrative operation failed: " + sub, e);
            messages.send(sender, "operation-failed");
        }
        return true;
    }

    // ---- Console-Only Crate / External Egg Grant ----

    private void handleGrantEgg(CommandSender sender, String[] args) {
        if (!isConsole(sender)) {
            messages.send(sender, "egg-grant-console-only");
            return;
        }
        if (args.length < 3) {
            messages.sendRaw(sender, "usage-grantegg");
            return;
        }
        ResolvedTarget resolved = resolveTargetOnlineOrOffline(args[1]);
        if (resolved == null) {
            messages.send(sender, "invalid-player", Map.of("player", args[1]));
            return;
        }
        Pet pet = service.petByInput(args[2]);
        if (pet == null) {
            messages.send(sender, "invalid-pet", Map.of("pet", args[2]));
            return;
        }
        int tier = 1;
        if (args.length >= 4) {
            try {
                tier = Integer.parseInt(args[3]);
            } catch (NumberFormatException e) {
                messages.send(sender, "invalid-tier");
                return;
            }
        }
        if (tier < 1 || tier > pet.maxTier()) {
            messages.send(sender, "invalid-tier");
            return;
        }
        String source = args.length >= 5 ? args[4] : "console";
        String grantId = args.length >= 6 ? args[5] : null;
        service.eggs().grantFromConsole(sender, resolved.uuid(), resolved.name(), pet, tier, source, grantId);
    }

    // ---- Admin Egg Management & Recovery ----

    private void handleEgg(CommandSender sender, String[] args) {
        if (args.length < 2) {
            messages.sendRaw(sender, "usage-egg");
            return;
        }
        String action = args[1].toLowerCase(Locale.ROOT);
        if (!EGG_ACTIONS.contains(action)) {
            // Backwards-compatible legacy syntax: /abyssalpets egg <player> <pet> [tier]
            if (!hasEggPerm(sender, null)) {
                messages.send(sender, "no-permission");
                return;
            }
            if (args.length < 3) {
                messages.sendRaw(sender, "usage-egg");
                return;
            }
            eggGive(sender, args[1], args[2], args.length >= 4 ? args[3] : null);
            return;
        }
        switch (action) {
            case "give" -> {
                if (!hasEggPerm(sender, null)) { messages.send(sender, "no-permission"); return; }
                if (args.length < 4) { messages.sendRaw(sender, "usage-egg"); return; }
                eggGive(sender, args[2], args[3], args.length >= 5 ? args[4] : null);
            }
            case "inspect" -> {
                if (!hasEggPerm(sender, "abyssalpets.admin.egg.audit")) { messages.send(sender, "no-permission"); return; }
                if (args.length < 3) { messages.sendRaw(sender, "usage-egg"); return; }
                String serial = args[2];
                service.store().inspectEgg(serial).whenComplete((row, err) -> service.runMain(() -> {
                    if (err != null) { messages.send(sender, "operation-failed"); return; }
                    if (row == null) { messages.send(sender, "egg-not-found", Map.of("serial", serial)); return; }
                    sender.sendMessage(RpgMessages.brandedMessage("DavPets",
                            "Egg " + row.serial() + " [" + row.state() + "] pet=" + row.petId()
                                    + " T" + row.tier() + " xp=" + EffectType.formatNumber(row.xp())
                                    + " source=" + row.source()
                                    + (row.externalGrantId() != null ? " ext=" + row.externalGrantId() : "")
                                    + " owner=" + Objects.toString(row.ownerUuid(), "-")
                                    + " issuedTo=" + Objects.toString(row.issuedToUuid(), "-")
                                    + " redeemedBy=" + Objects.toString(row.redeemedByUuid(), "-")
                                    + " created=" + Instant.ofEpochMilli(row.createdAt())));
                }));
            }
            case "list" -> {
                if (!hasEggPerm(sender, "abyssalpets.admin.egg.audit")) { messages.send(sender, "no-permission"); return; }
                UUID filterOwner = null;
                String filterState = null;
                if (args.length >= 3 && !args[2].equalsIgnoreCase("all")) {
                    ResolvedTarget rt = resolveTargetOnlineOrOffline(args[2]);
                    if (rt == null) { messages.send(sender, "invalid-player", Map.of("player", args[2])); return; }
                    filterOwner = rt.uuid();
                }
                if (args.length >= 4) {
                    filterState = args[3].toUpperCase(Locale.ROOT);
                }
                final String stateLabel = filterState;
                service.store().listEggs(filterOwner, filterState, 25).whenComplete((rows, err) -> service.runMain(() -> {
                    if (err != null) {
                        messages.send(sender, "operation-rejected", Map.of("reason", Objects.toString(err.getMessage(), "query failed")));
                        return;
                    }
                    if (rows.isEmpty()) {
                        sender.sendMessage(RpgMessages.brandedMessage("DavPets", "No matching eggs found"
                                + (stateLabel != null ? " in state " + stateLabel : "") + "."));
                        return;
                    }
                    for (Ledger.EggRow row : rows) {
                        sender.sendMessage(RpgMessages.brandedMessage("DavPets",
                                row.serial() + " · " + row.state() + " · " + row.petId()
                                        + " T" + row.tier() + " · src=" + row.source()));
                    }
                }));
            }
            case "audit" -> {
                if (!hasEggPerm(sender, "abyssalpets.admin.egg.audit")) { messages.send(sender, "no-permission"); return; }
                if (args.length < 3) { messages.sendRaw(sender, "usage-egg"); return; }
                String query = args[2];
                ResolvedTarget rt = resolveTargetOnlineOrOffline(query);
                service.store().auditForSerial(query, 20).whenComplete((serialRows, err) -> {
                    if (err == null && !serialRows.isEmpty()) {
                        service.runMain(() -> sendAuditRows(sender, serialRows));
                    } else if (rt != null) {
                        service.store().auditForPlayer(rt.uuid(), 20).whenComplete((playerRows, pErr) -> service.runMain(() -> {
                            if (pErr != null) { messages.send(sender, "operation-failed"); return; }
                            if (playerRows.isEmpty()) {
                                sender.sendMessage(RpgMessages.brandedMessage("DavPets", "No audit records found for " + query + "."));
                                return;
                            }
                            sendAuditRows(sender, playerRows);
                        }));
                    } else {
                        service.runMain(() -> messages.send(sender, "egg-not-found", Map.of("serial", query)));
                    }
                });
            }
            case "deliver" -> {
                if (!hasEggPerm(sender, "abyssalpets.admin.egg.recover")) { messages.send(sender, "no-permission"); return; }
                if (args.length < 3) { messages.sendRaw(sender, "usage-egg"); return; }
                Player p = target(sender, args[2]);
                if (p == null) return;
                service.eggs().deliverPending(p, true);
                messages.send(sender, "admin-done", Map.of("player", p.getName(), "pet", "egg inbox"));
                audit(sender, "egg-deliver", p, "");
            }
            case "recover" -> {
                if (!hasEggPerm(sender, "abyssalpets.admin.egg.recover")) { messages.send(sender, "no-permission"); return; }
                if (args.length >= 3) {
                    String serial = args[2];
                    String actorType = isConsole(sender) ? "CONSOLE" : "ADMIN";
                    String actorId = sender instanceof Player p ? p.getUniqueId().toString() : sender.getName();
                    service.store().recoverSerial(serial, actorType, actorId, "admin-recover")
                            .whenComplete((row, err) -> service.runMain(() -> {
                                if (err != null) {
                                    messages.send(sender, "operation-rejected", Map.of("reason", Objects.toString(err.getMessage(), "recover failed")));
                                    return;
                                }
                                messages.send(sender, "egg-recovered", Map.of("count", "1"));
                                plugin.getLogger().info("Admin " + sender.getName() + " recovered serial=" + serial + " -> " + row.state());
                            }));
                } else {
                    service.store().recoverAsync().whenComplete((count, err) -> service.runMain(() -> {
                        if (err != null) { messages.send(sender, "operation-failed"); return; }
                        messages.send(sender, "egg-recovered", Map.of("count", Integer.toString(count)));
                        plugin.getLogger().info("Admin " + sender.getName() + " ran egg recovery; recovered=" + count);
                    }));
                }
            }
            case "revoke" -> {
                if (!hasEggPerm(sender, "abyssalpets.admin.egg.revoke")) { messages.send(sender, "no-permission"); return; }
                if (args.length < 3) { messages.sendRaw(sender, "usage-egg"); return; }
                String serial = args[2];
                String reason = args.length >= 4
                        ? String.join(" ", Arrays.copyOfRange(args, 3, args.length))
                        : "admin-revoked";
                String actorType = isConsole(sender) ? "CONSOLE" : "ADMIN";
                String actorId = sender instanceof Player p ? p.getUniqueId().toString() : sender.getName();
                service.store().revokeEgg(serial, actorType, actorId, reason).whenComplete((row, err) -> service.runMain(() -> {
                    if (err != null) {
                        messages.send(sender, "operation-rejected", Map.of("reason", Objects.toString(err.getMessage(), "cannot revoke")));
                        return;
                    }
                    messages.send(sender, "egg-revoked", Map.of("serial", serial));
                    plugin.getLogger().info("Admin " + sender.getName() + " revoked serial=" + serial + " reason=" + reason);
                }));
            }
            default -> messages.sendRaw(sender, "usage-egg");
        }
    }

    private void eggGive(CommandSender sender, String targetArg, String petArg, String tierArg) {
        ResolvedTarget resolved = resolveTargetOnlineOrOffline(targetArg);
        if (resolved == null) {
            messages.send(sender, "invalid-player", Map.of("player", targetArg));
            return;
        }
        Pet pet = service.petByInput(petArg);
        if (pet == null) {
            messages.send(sender, "invalid-pet", Map.of("pet", petArg));
            return;
        }
        int tier = tierArg != null ? Integer.parseInt(tierArg) : 1;
        if (tier < 1 || tier > pet.maxTier()) {
            throw new IllegalArgumentException("Tier must be 1.." + pet.maxTier());
        }
        service.eggs().issueToPlayer(sender, resolved.uuid(), resolved.name(), pet, tier, 0.0);
    }

    private void sendAuditRows(CommandSender sender, List<Ledger.AuditRow> rows) {
        for (Ledger.AuditRow r : rows) {
            sender.sendMessage(RpgMessages.brandedMessage("DavPets",
                    "#" + r.id() + " " + Instant.ofEpochMilli(r.ts()) + " " + r.event()
                            + " serial=" + r.serial()
                            + " " + Objects.toString(r.fromState(), "-") + "->" + Objects.toString(r.toState(), "-")
                            + " actor=" + r.actorType() + ":" + Objects.toString(r.actorId(), "-")
                            + (r.details() != null ? " (" + r.details() + ")" : "")));
        }
    }

    private record ResolvedTarget(UUID uuid, String name) {}

    private ResolvedTarget resolveTargetOnlineOrOffline(String input) {
        if (input == null || input.isBlank()) return null;
        Player online = Bukkit.getPlayerExact(input);
        if (online != null) {
            return new ResolvedTarget(online.getUniqueId(), online.getName());
        }
        try {
            UUID parsed = UUID.fromString(input.trim());
            OfflinePlayer offline = Bukkit.getOfflinePlayer(parsed);
            String name = offline.getName() != null ? offline.getName() : parsed.toString();
            return new ResolvedTarget(parsed, name);
        } catch (IllegalArgumentException ignored) {
            // Try cached offline player lookup by username.
        }
        OfflinePlayer cached = Bukkit.getOfflinePlayerIfCached(input);
        if (cached != null) {
            return new ResolvedTarget(cached.getUniqueId(),
                    cached.getName() != null ? cached.getName() : input);
        }
        return null;
    }

    private Player target(CommandSender sender, String name) {
        Player p = Bukkit.getPlayerExact(name);
        if (p == null) messages.send(sender, "invalid-player", Map.of("player", name));
        return p;
    }

    private void mutate(CommandSender sender, String sub, String[] args) {
        int needed = sub.equals("xp") ? 4 : 3;
        if (args.length < needed) {
            messages.sendRaw(sender, "usage-" + sub);
            return;
        }
        Player p = target(sender, args[1]);
        if (p == null) return;
        var profile = service.profile(p);
        if (profile == null) {
            messages.send(sender, "loading");
            return;
        }
        if (sub.equals("xp")) {
            double amount = Double.parseDouble(args[3]);
            if (!Double.isFinite(amount) || amount <= 0
                    || amount > service.settings().number("anti-farming.max-xp-per-award", 1000)) {
                messages.send(sender, "invalid-xp");
                return;
            }
            List<Pet> selected;
            if (Set.of("all", "current").contains(args[2].toLowerCase(Locale.ROOT))) {
                selected = service.activePets(p);
            } else {
                Pet one = service.petByInput(args[2]);
                if (one == null) {
                    messages.send(sender, "invalid-pet", Map.of("pet", args[2]));
                    return;
                }
                selected = List.of(one);
            }
            int changed = 0;
            for (var pet : selected) {
                if (service.tryGrantXp(p, pet, amount)) changed++;
            }
            if (changed == 0) {
                messages.send(sender, "xp-paused", Map.of("reason", service.progressionReason(p)));
            } else {
                messages.send(sender, "xp-applied", Map.of(
                        "player", p.getName(),
                        "count", Integer.toString(changed),
                        "xp", EffectType.formatNumber(amount)));
                audit(sender, sub, p, args[2]);
            }
            return;
        }
        if (sub.equals("deactivate") && args[2].equalsIgnoreCase("all")) {
            service.deactivateAll(p, true);
            messages.send(sender, "admin-done", Map.of("player", p.getName(), "pet", "all"));
            return;
        }
        Pet pet = service.petByInput(args[2]);
        if (pet == null) {
            messages.send(sender, "invalid-pet", Map.of("pet", args[2]));
            return;
        }
        var vars = Map.of("player", p.getName(), "pet", pet.name(), "pet_id", pet.id());
        switch (sub) {
            case "give" -> {
                int tier = args.length >= 4 ? Integer.parseInt(args[3]) : 1;
                if (tier < 1 || tier > pet.maxTier()) {
                    throw new IllegalArgumentException("Tier must be 1.." + pet.maxTier());
                }
                var result = service.adopt(p, pet, tier, 0);
                if (result == PetService.AdoptResult.NEW || result == PetService.AdoptResult.UPDATED) {
                    messages.send(sender, "gave-pet", Map.of(
                            "player", p.getName(), "pet", pet.name(),
                            "pet_id", pet.id(), "tier", Integer.toString(tier)));
                    audit(sender, sub, p, pet.id());
                } else {
                    messages.send(sender, "operation-rejected", Map.of("reason", result.name()));
                }
            }
            case "take" -> {
                if (!profile.hasPet(pet.id())) {
                    messages.send(sender, "doesnt-have-pet", vars);
                    return;
                }
                service.removePet(p, pet);
                messages.send(sender, "took-pet", vars);
                audit(sender, sub, p, pet.id());
            }
            case "activate", "deactivate" -> {
                boolean changed = sub.equals("activate")
                        ? service.activate(p, pet, true)
                        : service.deactivate(p, pet, true);
                messages.send(sender, changed ? "admin-done" : "skill-unavailable", vars);
                if (changed) audit(sender, sub, p, pet.id());
            }
            default -> messages.send(sender, "invalid-command");
        }
    }

    private void tiering(CommandSender sender, String[] args) {
        if (args.length != 3 || !Set.of("on", "off", "reset", "status").contains(args[2])) {
            messages.send(sender, "usage-admin-tiering");
            return;
        }
        Player p = target(sender, args[1]);
        if (p == null) return;
        if (service.profile(p) == null) {
            messages.send(sender, "loading");
            return;
        }
        if (!args[2].equals("status")) {
            if (!service.adminTiering(p, args[2].equals("reset") ? null : args[2].equals("on"))) {
                messages.send(sender, "loading");
                return;
            }
            audit(sender, "tiering-" + args[2], p, "");
        }
        var profile = service.profile(p);
        messages.send(sender, "tiering-status", Map.of(
                "reason", service.progressionReason(p),
                "preference", Boolean.toString(profile.tieringPreference()),
                "override", Objects.toString(profile.adminTieringOverride(), "none")));
    }

    private void audit(CommandSender actor, String action, Player target, String pet) {
        plugin.getLogger().info("Pet admin action=" + action + " actor=" + actor.getName()
                + " target=" + target.getUniqueId() + " pet=" + pet);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (args.length == 1) {
            return SUBCOMMANDS.stream()
                    .filter(s -> canUse(sender, s) && s.startsWith(args[0].toLowerCase(Locale.ROOT)))
                    .toList();
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (args.length < 2 || !SUBCOMMANDS.contains(sub) || !canUse(sender, sub)) return List.of();
        var out = new ArrayList<String>();
        if (sub.equals("egg")) {
            if (args.length == 2) {
                if (hasEggPerm(sender, null)) out.add("give");
                if (hasEggPerm(sender, "abyssalpets.admin.egg.audit")) out.addAll(List.of("inspect", "list", "audit"));
                if (hasEggPerm(sender, "abyssalpets.admin.egg.recover")) out.addAll(List.of("deliver", "recover"));
                if (hasEggPerm(sender, "abyssalpets.admin.egg.revoke")) out.add("revoke");
            } else if (args.length == 3 && Set.of("give", "list", "audit", "deliver").contains(args[1].toLowerCase(Locale.ROOT))) {
                if (args[1].equalsIgnoreCase("list")) out.add("all");
                for (Player p : Bukkit.getOnlinePlayers()) out.add(p.getName());
            } else if (args.length == 4 && args[1].equalsIgnoreCase("give")) {
                out.addAll(plugin.petManager().ids());
            } else if (args.length == 4 && args[1].equalsIgnoreCase("list")) {
                out.addAll(List.of("PENDING_DELIVERY", "PENDING_CLAIM", "ISSUED", "REDEEMING", "REDEEMED", "REVOKED"));
            }
        } else if (sub.equals("grantegg")) {
            if (args.length == 2) for (Player p : Bukkit.getOnlinePlayers()) out.add(p.getName());
            if (args.length == 3) out.addAll(plugin.petManager().ids());
        } else {
            if (args.length == 2 && !Set.of("reload", "list", "validate", "version", "help").contains(sub)) {
                for (Player p : Bukkit.getOnlinePlayers()) out.add(p.getName());
            }
            if (args.length == 3) {
                if (sub.equals("tiering")) out.addAll(List.of("on", "off", "reset", "status"));
                else if (Set.of("give", "take", "xp", "activate", "deactivate").contains(sub)) {
                    out.addAll(plugin.petManager().ids());
                    if (sub.equals("xp")) out.add("current");
                    if (sub.equals("deactivate")) out.add("all");
                }
            }
        }
        String prefix = args[args.length - 1].toLowerCase(Locale.ROOT);
        return out.stream().filter(s -> s.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }
}
