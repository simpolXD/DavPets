/*
 * Decompiled with CFR 0.152.
 */
package com.abyssaldominion.pets.skill;

import java.util.Locale;

public enum SkillTarget {
    ENEMY("enemy"),
    SELF("self");

    private final String id;

    private SkillTarget(String id) {
        this.id = id;
    }

    public String id() {
        return this.id;
    }

    public static SkillTarget byId(String input) {
        if (input == null) {
            return null;
        }
        String normalized = input.trim().toLowerCase(Locale.ROOT);
        for (SkillTarget target : SkillTarget.values()) {
            if (!target.id.equals(normalized)) continue;
            return target;
        }
        return null;
    }
}

