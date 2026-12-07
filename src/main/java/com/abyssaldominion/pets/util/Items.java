package com.abyssaldominion.pets.util;

import com.abyssaldominion.pets.text.Text;
import java.lang.reflect.Method;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.logging.Logger;
import java.util.regex.*;
import org.bukkit.*;
import org.bukkit.inventory.*;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

public final class Items {
    private Items() {}

    private static final Pattern TEXTURE = Pattern.compile("texture:(\\S+)");
    private static final Pattern NAME = Pattern.compile("name:\"([^\"]*)\"");
    private static final Pattern URL = Pattern.compile("\"url\"\\s*:\\s*\"([^\"]+)\"");
    private static final Pattern CUSTOM_MODEL_DATA = Pattern.compile("custom-model-data:(-?[0-9]{1,10})\\b");
    private static final Pattern ITEM_MODEL = Pattern.compile("item-model:([a-z0-9_.-]+:[a-z0-9_./-]+)");
    private static final Pattern FALLBACK = Pattern.compile("fallback:([a-zA-Z0-9_]+)");
    private static final Pattern ORAXEN_ID = Pattern.compile("[a-zA-Z0-9_.:-]{1,128}");

    public static ItemStack parse(String spec, Logger logger) {
        return parse(spec, Material.TURTLE_EGG, logger);
    }

    public static ItemStack parse(String spec, Material defaultFallback, Logger logger) {
        if (spec == null || spec.isBlank() || spec.length() > 16384) {
            throw new IllegalArgumentException("Invalid item specification");
        }
        String trimmed = spec.trim();
        String first = trimmed.split("\\s+", 2)[0];
        ItemStack item;
        if (first.toLowerCase(Locale.ROOT).startsWith("oraxen:")) {
            String oraxenId = first.substring(7);
            if (!ORAXEN_ID.matcher(oraxenId).matches()) {
                throw new IllegalArgumentException("Invalid Oraxen item ID: " + oraxenId);
            }
            item = resolveOraxen(oraxenId, logger);
            if (item == null) {
                Material fallback = resolveFallbackMaterial(trimmed, defaultFallback);
                if (logger != null) {
                    logger.warning("Oraxen item '" + oraxenId + "' unavailable; falling back to " + fallback.name());
                }
                item = new ItemStack(fallback);
            }
        } else {
            if (first.toLowerCase(Locale.ROOT).startsWith("item:")) {
                first = first.substring(5);
            }
            Material material;
            try {
                material = Material.valueOf(first.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("Unknown material " + first, e);
            }
            if (material.isAir() || !material.isItem()) {
                throw new IllegalArgumentException("Material is not a usable item");
            }
            item = new ItemStack(material);
        }

        var meta = item.getItemMeta();
        if (meta != null) {
            var texture = TEXTURE.matcher(trimmed);
            if (texture.find()) {
                if (!(meta instanceof SkullMeta head)) {
                    throw new IllegalArgumentException("Texture requires player_head");
                }
                applyTexture(head, texture.group(1));
            }
            var cmd = CUSTOM_MODEL_DATA.matcher(trimmed);
            if (cmd.find()) {
                meta.setCustomModelData(Integer.parseInt(cmd.group(1)));
            }
            var model = ITEM_MODEL.matcher(trimmed);
            if (model.find()) {
                NamespacedKey key = NamespacedKey.fromString(model.group(1));
                if (key == null) {
                    throw new IllegalArgumentException("Invalid item-model key: " + model.group(1));
                }
                meta.setItemModel(key);
            }
            var name = NAME.matcher(trimmed);
            if (name.find()) {
                meta.displayName(Text.color(name.group(1)));
            }
            item.setItemMeta(meta);
        }
        return item;
    }

    private static Material resolveFallbackMaterial(String spec, Material defaultFallback) {
        var m = FALLBACK.matcher(spec);
        if (m.find()) {
            try {
                Material candidate = Material.valueOf(m.group(1).toUpperCase(Locale.ROOT));
                if (!candidate.isAir() && candidate.isItem()) {
                    return candidate;
                }
            } catch (IllegalArgumentException ignored) {
                // Fall through to defaultFallback.
            }
        }
        return defaultFallback != null && !defaultFallback.isAir() && defaultFallback.isItem()
                ? defaultFallback : Material.TURTLE_EGG;
    }

    private static ItemStack resolveOraxen(String itemId, Logger logger) {
        try {
            if (Bukkit.getServer() == null) {
                return null;
            }
            var pm = Bukkit.getPluginManager();
            if (pm == null || !pm.isPluginEnabled("Oraxen")) {
                return null;
            }
            Class<?> oraxenItems = Class.forName("io.th0rgal.oraxen.api.OraxenItems");
            Method getById = oraxenItems.getMethod("getItemById", String.class);
            Object builder = getById.invoke(null, itemId);
            if (builder == null) {
                return null;
            }
            Method build = builder.getClass().getMethod("build");
            Object built = build.invoke(builder);
            if (built instanceof ItemStack stack && !stack.getType().isAir()) {
                ItemStack copy = stack.clone();
                copy.setAmount(1);
                return copy;
            }
            return null;
        } catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
            if (logger != null) {
                logger.warning("Failed to resolve Oraxen item '" + itemId + "': " + e.getMessage());
            }
            return null;
        }
    }

    /** Enforces non-stackability via Paper's max-stack-size item component. */
    public static void applyNonStackable(ItemMeta meta) {
        if (meta == null) {
            return;
        }
        meta.setMaxStackSize(1);
    }

    public static ItemStack nonStackable(ItemStack item) {
        if (item == null || item.getType().isAir()) {
            return item;
        }
        item.setAmount(1);
        ItemMeta meta = item.getItemMeta();
        if (meta != null) {
            applyNonStackable(meta);
            item.setItemMeta(meta);
        }
        return item;
    }

    public static void applyTexture(SkullMeta meta, String base64) {
        try {
            if (base64.length() > 8192) {
                throw new IllegalArgumentException("Oversized head texture");
            }
            String json = new String(Base64.getDecoder().decode(base64), StandardCharsets.UTF_8).replace("\\/", "/");
            var m = URL.matcher(json);
            if (!m.find()) {
                throw new IllegalArgumentException("Head texture missing URL");
            }
            URI uri = URI.create(m.group(1));
            if (!Set.of("http", "https").contains(uri.getScheme())
                    || !"textures.minecraft.net".equals(uri.getHost())
                    || uri.getUserInfo() != null || uri.getPort() != -1
                    || !uri.getPath().matches("/texture/[a-fA-F0-9]{32,128}")
                    || uri.getQuery() != null || uri.getFragment() != null) {
                throw new IllegalArgumentException("Only Mojang texture hashes are allowed");
            }
            var profile = Bukkit.createProfile(UUID.randomUUID());
            var textures = profile.getTextures();
            textures.setSkin(uri.toURL());
            profile.setTextures(textures);
            meta.setPlayerProfile(profile);
        } catch (Exception e) {
            throw new IllegalArgumentException("Invalid player-head texture", e);
        }
    }

    public static ItemStack withText(ItemStack item, String name, List<String> lore, Map<String, String> values) {
        return withText(item, name, lore, values, List.of());
    }

    public static ItemStack withText(ItemStack item, String name, List<String> lore, Map<String, String> values, List<String> palette) {
        var result = item.clone();
        var meta = result.getItemMeta();
        if (name != null) {
            meta.displayName(Text.color(name, values));
        }
        if (lore != null) {
            meta.lore(Text.color(lore, values));
        }
        result.setItemMeta(meta);
        return result;
    }

    public static ItemStack withGlow(ItemStack item, boolean glow) {
        var result = item.clone();
        var meta = result.getItemMeta();
        meta.setEnchantmentGlintOverride(glow);
        result.setItemMeta(meta);
        return result;
    }

    public static ItemStack withLore(ItemStack item, List<String> lore, Map<String, String> values) {
        return withText(item, null, lore, values);
    }
}
