package com.abyssaldominion.pets.skill;

import com.abyssaldominion.pets.AbyssalPetsPlugin;
import com.abyssaldominion.pets.config.Settings;
import com.abyssaldominion.pets.effect.EffectEngine;
import com.abyssaldominion.pets.pet.*;
import com.abyssaldominion.pets.protection.ProtectionPolicy;
import java.util.*;
import org.bukkit.entity.*;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.junit.jupiter.api.Test;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SkillTriggerRegressionTest {
    @Test void parsedMeleeTriggerActuallyPreparesTheBonusStrike() {
        try (var protection = mockConstruction(ProtectionPolicy.class,
                     (mock, context) -> when(mock.allows(any(), any(), any())).thenReturn(true));
             var flight = mockConstruction(FlightController.class);
             var summons = mockConstruction(SummonController.class);
             var resurrection = mockConstruction(ResurrectionController.class)) {
            var plugin = mock(AbyssalPetsPlugin.class);
            var service = mock(PetService.class);
            var settings = mock(Settings.class);
            var effects = mock(EffectEngine.class);
            var owner = mock(Player.class);
            var victim = mock(LivingEntity.class);
            var pet = mock(Pet.class);
            var event = mock(EntityDamageByEntityEvent.class);
            var skill = new PetSkill(true, "strike", "Strike", "", Trigger.MELEE_ATTACK,
                    100, 100, 22, SkillAction.DAMAGE, SkillTarget.ENEMY, "", 60, 0,
                    1, 3, 0, "", "", "", false, 3, 5, 0, 0);
            when(owner.getUniqueId()).thenReturn(UUID.randomUUID());
            when(victim.getUniqueId()).thenReturn(UUID.randomUUID());
            when(settings.skillsEnabled()).thenReturn(true);
            when(settings.number(anyString(), anyDouble())).thenAnswer(i -> i.getArgument(1));
            when(settings.integer(anyString(), anyInt())).thenAnswer(i -> i.getArgument(1));
            when(service.now()).thenReturn(1000L);
            when(service.effects()).thenReturn(effects);
            when(effects.value(any(), any())).thenReturn(1d);
            when(service.activePets(owner)).thenReturn(List.of(pet));
            when(service.eligible(owner, pet)).thenReturn(true);
            when(service.petData(owner, pet)).thenReturn(new PetData(60, 0));
            when(pet.id()).thenReturn("shadowfang");
            when(pet.maxTier()).thenReturn(60);
            when(pet.skills()).thenReturn(List.of(skill));
            when(event.getFinalDamage()).thenReturn(2d);
            when(event.getDamage()).thenReturn(2d);
            new SkillManager(plugin, service, settings).prepareHit(event, owner, victim, Trigger.MELEE_ATTACK);
            verify(event).setDamage(5d);
        }
    }
}
