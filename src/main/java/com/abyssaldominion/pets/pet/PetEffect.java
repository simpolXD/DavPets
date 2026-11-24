/*
 * Decompiled with CFR 0.152.
 */
package com.abyssaldominion.pets.pet;

import com.abyssaldominion.pets.effect.EffectType;
import com.abyssaldominion.pets.util.Expression;

public record PetEffect(EffectType type, Expression value) {
    public double valueAt(int level) {
        return this.value.eval(level);
    }
}

