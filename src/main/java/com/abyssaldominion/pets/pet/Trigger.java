/*
 * Decompiled with CFR 0.152.
 */
package com.abyssaldominion.pets.pet;

import java.util.Locale;

public enum Trigger {
    ATTACK_HIT("attack_hit"),
    MELEE_ATTACK("melee_attack"),
    ARROW_ATTACK("arrow_attack"),
    MOB_KILL("mob_kill"),
    PLAYER_KILL("player_kill"),
    BLOCK_BREAK("block_break"),
    FISHING("fishing"),
    CRAFTING("craft"),
    ENCHANTING("enchant"),
    BREEDING("breed"),
    TAMING("tame"),
    TAKE_DAMAGE("take_damage"),
    TRAVEL("travel"),
    CONSUME("consume"),
    SHEAR("shear");

    private final String id;

    private Trigger(String id) {
        this.id = id;
    }

    public String id() {
        return this.id;
    }

    public static Trigger byId(String input) {
        if (input == null) {
            return null;
        }
        String normalized = input.trim().toLowerCase(Locale.ROOT);
        for (Trigger trigger : Trigger.values()) {
            if (!trigger.id.equals(normalized)) continue;
            return trigger;
        }
        return null;
    }
}

