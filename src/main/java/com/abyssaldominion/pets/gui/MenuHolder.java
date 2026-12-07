package com.abyssaldominion.pets.gui;

import java.util.*;
import org.bukkit.inventory.*;

/** Server-owned inventory capability, bound to its exact viewer, owner, generation, and optional commit snapshot. */
public final class MenuHolder implements InventoryHolder {
    public enum Type { PETS, TIERS, CONVERT_LIST, CONFIRM }

    public enum Action {
        PET, PREVIOUS, NEXT, CLOSE, BACK, HIDE, DEACTIVATE, TIERING,
        MANUAL, WITHDRAW, CONFIRM, CANCEL, CONVERT_MENU, CLAIM_EGGS
    }

    public record Entry(Action action, String pet) {}

    private final Type type;
    private final UUID viewer, target, session = UUID.randomUUID();
    private final int page;
    private final String petId;
    private final long expectedRevision;
    private final UUID expectedInstanceId;
    private final int expectedTier;
    private final double expectedXp;
    private Inventory inventory;
    private final Map<Integer, Entry> actions = new HashMap<>();

    public MenuHolder(Type type, UUID viewer, UUID target, int page, String petId) {
        this(type, viewer, target, page, petId, -1L, null, 0, 0.0);
    }

    public MenuHolder(
            Type type,
            UUID viewer,
            UUID target,
            int page,
            String petId,
            long expectedRevision,
            UUID expectedInstanceId,
            int expectedTier,
            double expectedXp
    ) {
        this.type = type;
        this.viewer = Objects.requireNonNull(viewer);
        this.target = Objects.requireNonNull(target);
        this.page = page;
        this.petId = petId;
        this.expectedRevision = expectedRevision;
        this.expectedInstanceId = expectedInstanceId;
        this.expectedTier = expectedTier;
        this.expectedXp = expectedXp;
    }

    public void inventory(Inventory value) {
        if (inventory != null) throw new IllegalStateException("Already bound");
        inventory = value;
    }

    public Inventory getInventory() { return inventory; }
    public Type type() { return type; }
    public UUID viewer() { return viewer; }
    public UUID target() { return target; }
    public UUID session() { return session; }
    public int page() { return page; }
    public String petId() { return petId; }
    public long expectedRevision() { return expectedRevision; }
    public UUID expectedInstanceId() { return expectedInstanceId; }
    public int expectedTier() { return expectedTier; }
    public double expectedXp() { return expectedXp; }
    public boolean editable() { return viewer.equals(target); }

    public void action(int slot, Action action, String id) {
        if (actions.putIfAbsent(slot, new Entry(action, id)) != null) {
            throw new IllegalArgumentException("Overlapping GUI action slot");
        }
    }

    public Entry action(int slot) { return actions.get(slot); }
}
