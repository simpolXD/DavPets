package com.abyssaldominion.pets.command;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import com.abyssaldominion.pets.config.Messages;
import com.abyssaldominion.suite.RpgMessages;
import com.abyssaldominion.pets.gui.GuiManager;
import com.abyssaldominion.pets.pet.PetService;
import java.util.*;
import org.bukkit.Bukkit;
import org.bukkit.command.*;
import org.bukkit.entity.Player;

public final class PetsCommand implements CommandExecutor, TabCompleter {
    private final AbyssalPetsPlugin plugin;
    private final GuiManager gui;
    private final Messages messages;
    private final PetService service;

    public PetsCommand(AbyssalPetsPlugin plugin, GuiManager gui, Messages messages) {
        this.plugin = plugin;
        this.gui = gui;
        this.messages = messages;
        this.service = gui.service();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1 && args[0].equalsIgnoreCase("version")) {
            if (!sender.hasPermission("abyssalpets.version")) messages.send(sender, "no-permission");
            else RpgMessages.brandedVersion(sender, plugin, "DavPets");
            return true;
        }
        if (!(sender instanceof Player p)) {
            messages.send(sender, "not-player");
            return true;
        }
        if (!p.hasPermission("abyssalpets.use")) {
            messages.send(p, "no-permission");
            return true;
        }
        if (args.length == 0) {
            gui.openPets(p, p, 1);
            return true;
        }
        String sub = args[0].toLowerCase(Locale.ROOT);
        if (sub.equals("eggs") || sub.equals("withdraw")) {
            gui.openConvertMenu(p, 1);
            return true;
        }
        if (sub.equals("claim")) {
            if (!p.hasPermission("abyssalpets.egg.claim")) {
                messages.send(p, "no-permission");
                return true;
            }
            service.eggs().deliverPending(p, true);
            return true;
        }
        if (sub.equals("tiering")) {
            String state = args.length == 2 ? args[1].toLowerCase(Locale.ROOT) : "status";
            if (!Set.of("on", "off", "status").contains(state)) {
                messages.send(p, "usage-tiering");
                return true;
            }
            if (!state.equals("status") && !service.setTiering(p, state.equals("on"))) {
                messages.send(p, p.hasPermission("abyssalpets.tiering.toggle") ? "loading" : "no-permission");
                return true;
            }
            var profile = service.profile(p);
            messages.send(p, "tiering-status", Map.of(
                    "reason", service.progressionReason(p),
                    "preference", profile == null ? "unavailable" : Boolean.toString(profile.tieringPreference()),
                    "override", profile == null ? "unavailable" : Objects.toString(profile.adminTieringOverride(), "none")));
            return true;
        }
        if (sub.equals("skill")) {
            if (args.length != 2) {
                messages.send(p, "usage-skill");
                return true;
            }
            if (!service.manualSkill(p, args[1])) messages.send(p, "skill-unavailable");
            return true;
        }
        if (sub.equals("help")) {
            messages.sendLines(p, messages.lines("player-help"), Map.of());
            return true;
        }
        if (sub.equals("hide") || sub.equals("show")) {
            var profile = service.profile(p);
            if (profile == null) {
                messages.send(p, "loading");
                return true;
            }
            profile.hidden(sub.equals("hide"));
            service.persist(p);
            service.refresh(p);
            messages.send(p, profile.hidden() ? "pet-hidden" : "pet-shown");
            return true;
        }
        if (!p.hasPermission("abyssalpets.viewothers")) {
            messages.send(p, "no-permission");
            return true;
        }
        Player target = Bukkit.getPlayerExact(args[0]);
        if (target == null) {
            messages.send(p, "invalid-player", Map.of("player", args[0]));
        } else {
            gui.openPets(p, target, 1);
        }
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        if (!sender.hasPermission("abyssalpets.use")) {
            return args.length == 1 && sender.hasPermission("abyssalpets.version")
                    && "version".startsWith(args[0].toLowerCase(Locale.ROOT)) ? List.of("version") : List.of();
        }
        var result = new ArrayList<String>();
        if (args.length == 1) {
            result.addAll(List.of("eggs", "claim", "tiering", "skill", "hide", "show", "help"));
            if (sender.hasPermission("abyssalpets.version")) result.add("version");
            if (sender.hasPermission("abyssalpets.viewothers")) {
                for (Player p : Bukkit.getOnlinePlayers()) result.add(p.getName());
            }
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("tiering")) {
            result.add("status");
            if (sender.hasPermission("abyssalpets.tiering.toggle")) result.addAll(List.of("on", "off"));
        }
        if (args.length == 2 && args[0].equalsIgnoreCase("skill")
                && sender.hasPermission("abyssalpets.skill.use") && sender instanceof Player p) {
            for (var pet : service.activePets(p)) {
                if (pet.skills().stream().anyMatch(s -> s.manual())) result.add(pet.id());
            }
        }
        String prefix = args.length == 0 ? "" : args[args.length - 1].toLowerCase(Locale.ROOT);
        return result.stream().filter(x -> x.toLowerCase(Locale.ROOT).startsWith(prefix)).toList();
    }
}
