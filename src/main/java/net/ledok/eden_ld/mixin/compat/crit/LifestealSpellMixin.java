package net.ledok.eden_ld.mixin.compat.crit;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.ledok.eden_ld.combat.Lifesteal;
import net.minecraft.core.Holder;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.spell_engine.api.spell.Spell;
import net.spell_engine.internals.SpellExecution;
import net.spell_engine.internals.impact.SpellImpacts;
import net.spell_power.api.SpellSchool;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * A spell hit's lifesteal base: the held weapon's flat power of the spell's school (physical schools: the swing or
 * arrow base) × the impact's coefficient × channel, distance and charge. Every impact counts, cloud pulses too.
 */
@Pseudo
@Mixin(value = SpellImpacts.class, remap = false)
abstract class LifestealSpellMixin {

    @WrapOperation(method = "performImpact", at = @At(value = "INVOKE", remap = true,
            target = "Lnet/minecraft/world/entity/Entity;hurt(Lnet/minecraft/world/damagesource/DamageSource;F)Z"))
    private static boolean eden_ld$spellBase(Entity target, DamageSource source, float amount, Operation<Boolean> original,
                                             @Local(argsOnly = true) Holder<Spell> spellEntry,
                                             @Local(argsOnly = true) Spell.Impact impact,
                                             @Local(argsOnly = true) SpellExecution.ImpactContext context) {
        if (!(source.getEntity() instanceof Player player) || impact.action == null || impact.action.damage == null) {
            return original.call(target, source, amount);
        }
        SpellSchool school = impact.school != null ? impact.school : spellEntry.value().school;
        double strength = impact.action.damage.spell_power_coefficient * context.total(spellEntry);
        double base = switch (school == null ? SpellSchool.Archetype.MAGIC : school.archetype) {
            case MELEE -> Lifesteal.swingBase(player, player.getMainHandItem(), 1.0);
            case ARCHERY -> Lifesteal.arrowBase(player.getMainHandItem(), 3.0F);
            case MAGIC -> Lifesteal.spellBase(player.getMainHandItem(), school == null ? null : school.attributeEntry);
        };
        double before = Lifesteal.begin(base * strength);
        try {
            return original.call(target, source, amount);
        } finally {
            Lifesteal.end(before);
        }
    }
}
