package com.abyssaldominion.pets.gui;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import com.abyssaldominion.pets.config.*;
import com.abyssaldominion.pets.effect.EffectType;
import com.abyssaldominion.pets.pet.*;
import com.abyssaldominion.pets.skill.PetSkill;
import com.abyssaldominion.pets.text.Text;
import com.abyssaldominion.pets.util.Items;
import java.util.*;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.*;
import org.bukkit.*;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;

/** All inventory traffic is cancelled; only exact server-owned, current-session actions execute. */
public final class GuiManager implements Listener {
    private final AbyssalPetsPlugin plugin;
    private final PetService service;
    private final PetManager pets;
    private final Settings settings;
    private final Messages messages;
    private final Map<UUID, UUID> sessions = new HashMap<>();

    public GuiManager(AbyssalPetsPlugin plugin, PetService service, PetManager pets, Settings settings, Messages messages) {
        this.plugin = plugin;
        this.service = service;
        this.pets = pets;
        this.settings = settings;
        this.messages = messages;
    }

    public PetService service() { return service; }

    private boolean allowed(Player viewer, Player owner) {
        return viewer.hasPermission("abyssalpets.use")
                && (viewer.getUniqueId().equals(owner.getUniqueId()) || viewer.hasPermission("abyssalpets.viewothers"));
    }

    private Inventory create(MenuHolder holder, int rows, String title, Map<String, String> vars) {
        var inventory = Bukkit.createInventory(holder, rows * 9, Text.color(title, vars));
        holder.inventory(inventory);
        return inventory;
    }

    private void show(Player viewer, MenuHolder holder) {
        sessions.put(viewer.getUniqueId(), holder.session());
        viewer.openInventory(holder.getInventory());
    }

    private String label(String key, String fallback, Map<String, String> vars) {
        return Text.applyPlaceholders(messages.getString(key, fallback), vars);
    }

    private String label(String key, String fallback) {
        return messages.getString(key, fallback);
    }

    private Component body(String text) {
        return Component.text(text, NamedTextColor.GRAY)
                .decoration(TextDecoration.ITALIC, false)
                .decoration(TextDecoration.BOLD, false);
    }

    private Component accent(String text, NamedTextColor color) {
        return Component.text(text, color)
                .decoration(TextDecoration.ITALIC, false)
                .decoration(TextDecoration.BOLD, false);
    }

    private ItemStack item(Material material, Component name, List<Component> lore) {
        var item = new ItemStack(material);
        var meta = item.getItemMeta();
        meta.displayName(name.decoration(TextDecoration.ITALIC, false));
        meta.lore(lore);
        item.setItemMeta(meta);
        return item;
    }

    private void button(MenuHolder h, int slot, Material material, String name, MenuHolder.Action action, String pet) {
        h.getInventory().setItem(slot, item(material, body(name), List.of()));
        h.action(slot, action, pet);
    }

    // ---- Main /pets Menu ----

    public void openPets(Player viewer, Player owner, int page) {
        if (!allowed(viewer, owner)) {
            messages.send(viewer, "no-permission");
            return;
        }
        var profile = service.profile(owner);
        if (profile == null) {
            messages.send(viewer, "loading");
            return;
        }
        int rows = Math.clamp(settings.integer("gui.rows", 6), 3, 6);
        int capacity = (rows - 1) * 9;
        var list = new ArrayList<>(pets.all());
        int pages = Math.max(1, (list.size() + capacity - 1) / capacity);
        int current = Math.clamp(page, 1, pages);
        var holder = new MenuHolder(MenuHolder.Type.PETS, viewer.getUniqueId(), owner.getUniqueId(), current, null);
        var inventory = create(holder, rows, settings.string("gui.title", "DavPets") + " (%page%/%max_page%)",
                Map.of("page", Integer.toString(current), "max_page", Integer.toString(pages), "player", owner.getName()));

        for (int i = 0; i < capacity && (current - 1) * capacity + i < list.size(); i++) {
            Pet pet = list.get((current - 1) * capacity + i);
            PetData data = profile.pet(pet.id());
            boolean active = data != null && profile.isActive(pet.id());
            List<Component> lore = PetLoreFormatter.toComponents(
                    PetLoreFormatter.menuLore(pet, data, active, holder.editable(), settings, messages));
            var icon = Items.parse(pet.iconSpec(), Material.PAPER, plugin.getLogger());
            var meta = icon.getItemMeta();
            meta.displayName(Text.template(settings.string("gui.pet-icon.name", "%pet% · Tier %tier%"),
                    Map.of("pet", pet.nameComponent(),
                            "tier", Component.text(data == null ? "—" : Integer.toString(data.tier())))));
            meta.lore(lore);
            meta.setEnchantmentGlintOverride(active);
            icon.setItemMeta(meta);
            inventory.setItem(i, icon);
            holder.action(i, MenuHolder.Action.PET, pet.id());
        }

        button(holder, capacity, Material.ARROW, label("gui.previous", "Previous"), MenuHolder.Action.PREVIOUS, null);
        button(holder, capacity + 1, Material.ARROW, label("gui.next", "Next"), MenuHolder.Action.NEXT, null);
        button(holder, capacity + 2, Material.ENDER_EYE,
                profile.hidden() ? label("gui.show-displays", "Show displays") : label("gui.hide-displays", "Hide displays"),
                MenuHolder.Action.HIDE, null);
        button(holder, capacity + 3, Material.BARRIER, label("gui.deactivate-all", "Deactivate all"), MenuHolder.Action.DEACTIVATE, null);
        button(holder, capacity + 4, Material.EXPERIENCE_BOTTLE,
                label("gui.tiering-toggle", "Tier progression: %reason%", Map.of("reason", service.progressionReason(owner))),
                MenuHolder.Action.TIERING, null);
        if (holder.editable()) {
            button(holder, capacity + 5, Material.TURTLE_EGG, label("gui.eggs-menu", "Convert Pet to Egg"), MenuHolder.Action.CONVERT_MENU, null);
            button(holder, capacity + 6, Material.CHEST, label("gui.claim-eggs", "Claim Pending Eggs"), MenuHolder.Action.CLAIM_EGGS, null);
        }
        button(holder, capacity + 8, Material.OAK_DOOR, label("gui.close", "Close"), MenuHolder.Action.CLOSE, null);
        show(viewer, holder);
    }

    // ---- Dedicated Pet-to-Egg Conversion Menu ----

    public void openConvertMenu(Player player, int page) {
        if (!player.hasPermission("abyssalpets.use")) {
            messages.send(player, "no-permission");
            return;
        }
        var profile = service.profile(player);
        if (profile == null) {
            messages.send(player, "loading");
            return;
        }
        var owned = service.ownedPets(player);
        int rows = Math.clamp(settings.integer("gui.rows", 6), 3, 6);
        int capacity = (rows - 1) * 9;
        int pages = Math.max(1, (owned.size() + capacity - 1) / capacity);
        int current = Math.clamp(page, 1, pages);
        var holder = new MenuHolder(MenuHolder.Type.CONVERT_LIST, player.getUniqueId(), player.getUniqueId(), current, null);
        var inventory = create(holder, rows, label("gui.convert-title", "DavPets · Pet Eggs") + " (%page%/%max_page%)",
                Map.of("page", Integer.toString(current), "max_page", Integer.toString(pages)));

        for (int i = 0; i < capacity && (current - 1) * capacity + i < owned.size(); i++) {
            Pet pet = owned.get((current - 1) * capacity + i);
            PetData data = profile.pet(pet.id());
            if (data == null) continue;
            int fee = pet.spawnEgg().withdrawCostTiers();
            int resultTier = Math.max(1, data.tier() - fee);
            String block = service.withdrawBlockReason(player, pet);

            var lore = new ArrayList<Component>();
            lore.add(body("Current: Tier " + data.tier() + " / " + pet.maxTier()
                    + " (XP: " + EffectType.formatNumber(data.xp()) + ")"));
            lore.add(body(label("gui.confirm-fee", "Fee: %fee% pet Tiers", Map.of("fee", Integer.toString(fee)))));
            if (data.tier() > fee) {
                lore.add(body("Resulting Egg: Tier " + resultTier + " / " + pet.maxTier()));
            }
            if (profile.isActive(pet.id())) {
                lore.add(accent("Currently active — will be unequipped.", NamedTextColor.YELLOW));
            }
            lore.add(body(label("gui.confirm-warning", "Pet is unequipped and retired into one signed egg.")));
            if (block == null) {
                lore.add(accent(label("gui.convert-eligible", "Click to open confirmation"), NamedTextColor.GREEN));
            } else {
                lore.add(accent(label("gui.convert-ineligible", "Unavailable: %reason%", Map.of("reason", block)), NamedTextColor.RED));
            }

            var icon = Items.parse(pet.spawnEgg().itemSpec(), Material.TURTLE_EGG, plugin.getLogger());
            var meta = icon.getItemMeta();
            meta.displayName(Text.template("%pet% · Tier %tier%",
                    Map.of("pet", pet.nameComponent(), "tier", Component.text(data.tier()))));
            meta.lore(lore);
            meta.setEnchantmentGlintOverride(block == null);
            icon.setItemMeta(meta);
            inventory.setItem(i, icon);
            holder.action(i, MenuHolder.Action.WITHDRAW, pet.id());
        }

        button(holder, capacity, Material.ARROW, label("gui.previous", "Previous"), MenuHolder.Action.PREVIOUS, null);
        button(holder, capacity + 1, Material.ARROW, label("gui.next", "Next"), MenuHolder.Action.NEXT, null);
        button(holder, capacity + 2, Material.OAK_DOOR, label("gui.back-to-pets", "Back to DavPets"), MenuHolder.Action.BACK, null);
        button(holder, capacity + 6, Material.CHEST, label("gui.claim-eggs", "Claim Pending Eggs"), MenuHolder.Action.CLAIM_EGGS, null);
        button(holder, capacity + 8, Material.BARRIER, label("gui.close", "Close"), MenuHolder.Action.CLOSE, null);
        show(player, holder);
    }

    // ---- Tier Progression Menu ----

    public void openTiers(Player viewer, Player owner, String id, int page) {
        if (!allowed(viewer, owner)) {
            messages.send(viewer, "no-permission");
            return;
        }
        var pet = pets.pet(id);
        var profile = service.profile(owner);
        if (pet == null || profile == null || !profile.hasPet(pet.id())) {
            messages.send(viewer, "loading");
            return;
        }
        var data = profile.pet(pet.id());
        int rows = Math.clamp(settings.integer("tier-gui.rows", 6), 3, 6);
        int capacity = (rows - 1) * 9;
        int pages = Math.max(1, (pet.maxTier() + capacity - 1) / capacity);
        int current = Math.clamp(page, 1, pages);
        boolean tierAsAmount = settings.bool("tier-gui.tier-as-amount", false);
        var h = new MenuHolder(MenuHolder.Type.TIERS, viewer.getUniqueId(), owner.getUniqueId(), current, pet.id());
        create(h, rows, settings.string("tier-gui.title", "DavPets · Tier Progression") + " (%page%/%max_page%)",
                Map.of("page", Integer.toString(current), "max_page", Integer.toString(pages)));

        for (int i = 0; i < capacity; i++) {
            int tier = (current - 1) * capacity + i + 1;
            if (tier > pet.maxTier()) break;
            List<Component> lore = PetLoreFormatter.toComponents(
                    PetLoreFormatter.tierComparisonLines(pet, tier, settings, messages));
            var pane = item(tier <= data.tier() ? Material.LIME_STAINED_GLASS_PANE : Material.GRAY_STAINED_GLASS_PANE,
                    Text.template("%pet% · Tier %tier%", Map.of("pet", pet.nameComponent(), "tier", Component.text(tier))),
                    lore);
            if (tierAsAmount) pane.setAmount(Math.clamp(tier, 1, 64));
            h.getInventory().setItem(i, pane);
        }

        button(h, capacity, Material.ARROW, label("gui.previous", "Previous"), MenuHolder.Action.PREVIOUS, null);
        button(h, capacity + 1, Material.ARROW, label("gui.next", "Next"), MenuHolder.Action.NEXT, null);
        button(h, capacity + 2, Material.OAK_DOOR, label("gui.back-to-pets", "Back to DavPets"), MenuHolder.Action.BACK, null);

        // Hide manual-skill button unless this pet actually defines a manual skill.
        boolean hasManual = pet.skills().stream().anyMatch(PetSkill::manual);
        if (hasManual) {
            var cooldowns = new ArrayList<Component>();
            String readyLabel = label("gui.cooldown-ready", "Ready");
            for (var skill : pet.skills()) {
                long rem = service.remainingCooldown(owner, pet, skill);
                String status = rem <= 0 ? readyLabel : EffectType.formatNumber(Math.ceil(rem / 1000d)) + "s";
                cooldowns.add(body(skill.name() + ": " + status));
            }
            var manual = item(Material.BLAZE_POWDER, body(label("gui.manual-skill", "Use manual skill")), cooldowns);
            h.getInventory().setItem(capacity + 4, manual);
            h.action(capacity + 4, MenuHolder.Action.MANUAL, pet.id());
        }

        if (h.editable() && pet.spawnEgg().enabled() && pet.spawnEgg().withdrawable()) {
            button(h, capacity + 6, Material.TURTLE_EGG, label("gui.withdraw-button", "Convert to Pet Egg"),
                    MenuHolder.Action.WITHDRAW, pet.id());
        }
        button(h, capacity + 8, Material.BARRIER, label("gui.close", "Close"), MenuHolder.Action.CLOSE, null);
        show(viewer, h);
    }

    @Deprecated
    public void openLevels(Player v, Player t, String id, int page) { openTiers(v, t, id, page); }

    // ---- Explicit Confirmation Screen (Revision + Instance Bound) ----

    public void openConfirm(Player player, Pet pet) {
        if (player != null && pet != null) {
            openConfirm(player, player, pet.id());
        }
    }

    public void openConfirm(Player viewer, Player owner, String id) {
        if (!allowed(viewer, owner) || !viewer.getUniqueId().equals(owner.getUniqueId())) {
            messages.send(viewer, "read-only");
            return;
        }
        var pet = pets.pet(id);
        var profile = service.profile(owner);
        if (pet == null || profile == null) return;
        String block = service.withdrawBlockReason(owner, pet);
        if (block != null) {
            messages.send(owner, "egg-withdraw-ineligible",
                    Map.of("pet", pet.name(), "pet_id", pet.id(), "reason", block));
            return;
        }
        var data = profile.pet(pet.id());
        if (data == null) return;

        int fee = pet.spawnEgg().withdrawCostTiers();
        int resultTier = data.tier() - fee;
        double fraction = data.progress(pet.levelCurve());
        double resultXp = data.xp();
        if (fee > 0) {
            long req = pet.levelCurve().requiredXp(resultTier);
            resultXp = resultTier >= pet.maxTier() || req <= 0
                    ? 0.0 : Math.min(Math.nextDown((double) req), fraction * req);
        }

        var h = new MenuHolder(MenuHolder.Type.CONFIRM, viewer.getUniqueId(), owner.getUniqueId(), 1, pet.id(),
                profile.revision(), data.instanceId(), data.tier(), data.xp());
        create(h, 3, label("gui.confirm-title", "DavPets · Confirm Egg"), Map.of());

        var preview = Items.parse(pet.spawnEgg().itemSpec(), Material.TURTLE_EGG, plugin.getLogger());
        var meta = preview.getItemMeta();
        meta.displayName(Component.empty().decoration(TextDecoration.ITALIC, false)
                .append(pet.nameComponent()).append(Component.text(" Pet Egg")));
        var details = new ArrayList<Component>();
        details.add(body("Current: Tier " + data.tier() + " / " + pet.maxTier()
                + " (XP: " + EffectType.formatNumber(data.xp()) + ")"));
        details.add(body("Resulting Egg: Tier " + resultTier + " / " + pet.maxTier()
                + " (XP: " + EffectType.formatNumber(resultXp) + ")"));
        details.add(body(label("gui.confirm-fee", "Fee: %fee% pet Tiers", Map.of("fee", Integer.toString(fee)))));
        if (profile.isActive(pet.id())) {
            details.add(accent("Active pet will be unequipped immediately.", NamedTextColor.YELLOW));
        }
        details.add(accent(label("gui.confirm-warning", "Pet is unequipped and retired into one signed egg."), NamedTextColor.GOLD));
        meta.lore(details);
        preview.setItemMeta(meta);
        h.getInventory().setItem(13, preview);

        h.getInventory().setItem(11, item(Material.LIME_STAINED_GLASS_PANE,
                accent(label("gui.confirm-button", "Confirm Conversion"), NamedTextColor.GREEN), List.of()));
        h.action(11, MenuHolder.Action.CONFIRM, pet.id());

        h.getInventory().setItem(15, item(Material.RED_STAINED_GLASS_PANE,
                accent(label("gui.cancel-button", "Cancel"), NamedTextColor.RED), List.of()));
        h.action(15, MenuHolder.Action.CANCEL, null);

        show(viewer, h);
    }

    // ---- Click & Session Handling ----

    @EventHandler(priority = EventPriority.HIGHEST)
    public void click(InventoryClickEvent event) {
        if (!(event.getView().getTopInventory().getHolder() instanceof MenuHolder holder)) return;
        event.setCancelled(true);
        if (!(event.getWhoClicked() instanceof Player viewer)
                || !Set.of(ClickType.LEFT, ClickType.RIGHT, ClickType.SHIFT_LEFT, ClickType.SHIFT_RIGHT).contains(event.getClick())) {
            return;
        }
        boolean top = event.getClickedInventory() == holder.getInventory()
                && event.getView().getTopInventory() == holder.getInventory();
        if (!MenuSessionPolicy.valid(viewer.getUniqueId(), holder.viewer(), holder.session(),
                sessions.get(viewer.getUniqueId()), top, event.getRawSlot(), holder.getInventory().getSize())) {
            return;
        }
        var action = holder.action(event.getRawSlot());
        if (action == null) return;
        ClickType click = event.getClick();
        plugin.getServer().getScheduler().runTask(plugin, () -> {
            if (!holder.session().equals(sessions.get(viewer.getUniqueId()))
                    || viewer.getOpenInventory().getTopInventory() != holder.getInventory()) {
                return;
            }
            Player owner = plugin.getServer().getPlayer(holder.target());
            if (owner == null || !allowed(viewer, owner)) return;
            dispatch(viewer, owner, holder, action, click);
        });
    }

    private void dispatch(Player viewer, Player owner, MenuHolder h, MenuHolder.Entry e, ClickType click) {
        switch (e.action()) {
            case CLOSE -> { viewer.closeInventory(); return; }
            case BACK -> { openPets(viewer, owner, 1); return; }
            case CANCEL -> {
                if (h.editable()) openConvertMenu(owner, 1);
                else openPets(viewer, owner, 1);
                return;
            }
            case PREVIOUS, NEXT -> {
                int page = h.page() + (e.action() == MenuHolder.Action.NEXT ? 1 : -1);
                if (h.type() == MenuHolder.Type.TIERS) openTiers(viewer, owner, h.petId(), page);
                else if (h.type() == MenuHolder.Type.CONVERT_LIST) openConvertMenu(owner, page);
                else openPets(viewer, owner, page);
                return;
            }
            case PET -> {
                if (click == ClickType.RIGHT) {
                    openTiers(viewer, owner, e.pet(), 1);
                    return;
                }
            }
            default -> {}
        }
        if (!h.editable() || !viewer.getUniqueId().equals(owner.getUniqueId())) {
            messages.send(viewer, "read-only");
            return;
        }
        if (service.profile(owner) == null) {
            messages.send(viewer, "loading");
            return;
        }
        var pet = pets.pet(e.pet());
        switch (e.action()) {
            case PET -> {
                if (pet == null) return;
                if (click.isShiftClick()) {
                    openConfirm(viewer, owner, pet.id());
                    return;
                }
                service.toggle(owner, pet);
                openPets(viewer, owner, h.page());
            }
            case HIDE -> {
                var p = service.profile(owner);
                p.hidden(!p.hidden());
                service.persist(owner);
                service.refresh(owner);
                openPets(viewer, owner, h.page());
            }
            case DEACTIVATE -> {
                service.deactivateAll(owner, false);
                openPets(viewer, owner, h.page());
            }
            case TIERING -> {
                var p = service.profile(owner);
                if (!service.setTiering(owner, !p.tieringPreference())) messages.send(viewer, "no-permission");
                openPets(viewer, owner, h.page());
            }
            case MANUAL -> {
                if (!service.manualSkill(owner, e.pet())) messages.send(viewer, "skill-unavailable");
                openTiers(viewer, owner, e.pet(), h.page());
            }
            case CONVERT_MENU -> openConvertMenu(owner, 1);
            case CLAIM_EGGS -> {
                viewer.closeInventory();
                if (!owner.hasPermission("abyssalpets.egg.claim")) {
                    messages.send(owner, "no-permission");
                } else {
                    service.eggs().deliverPending(owner, true);
                }
            }
            case WITHDRAW -> openConfirm(viewer, owner, e.pet());
            case CONFIRM -> {
                viewer.closeInventory();
                if (pet != null) {
                    service.eggs().withdraw(owner, pet, h.expectedRevision(), h.expectedInstanceId());
                }
            }
            default -> {}
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void drag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof MenuHolder) e.setCancelled(true);
    }

    @EventHandler
    public void close(InventoryCloseEvent e) {
        if (e.getInventory().getHolder() instanceof MenuHolder h) {
            sessions.remove(e.getPlayer().getUniqueId(), h.session());
        }
    }

    public void closeAll() {
        for (Player p : plugin.getServer().getOnlinePlayers()) {
            if (p.getOpenInventory().getTopInventory().getHolder() instanceof MenuHolder) p.closeInventory();
        }
        sessions.clear();
    }
}
