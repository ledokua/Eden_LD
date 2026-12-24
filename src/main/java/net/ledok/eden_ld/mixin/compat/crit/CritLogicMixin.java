package net.ledok.eden_ld.mixin.compat.crit;

import net.critical_strike.api.CriticalDamageSource;
import net.critical_strike.internal.CritLogic;
import net.critical_strike.internal.CriticalStriker;
import net.ledok.eden_ld.combat.OneCrit;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Critical Strike's melee and arrow crit uses the one crit ({@link OneCrit}): chance and multiplier from both mods'
 * attributes added up, instead of Critical Strike's own two. Its callers still decide when a hit may crit (a weapon in
 * hand, the main target only) and play the effects.
 */
@Pseudo
@Mixin(value = CritLogic.class, remap = false)
abstract class CritLogicMixin {

    @Inject(method = "modifyDamage", at = @At("HEAD"), cancellable = true)
    private static void eden_ld$oneCrit(CriticalStriker critter, DamageSource source, float amount,
                                        CallbackInfoReturnable<CritLogic.Result> cir) {
        if (!(critter instanceof LivingEntity entity)) {
            return;
        }
        if (!OneCrit.roll(entity)) {
            cir.setReturnValue(null);
            return;
        }
        float multiplier = (float) OneCrit.multiplier(entity);
        ((CriticalDamageSource) source).rng_setCriticalDamageMultiplier(multiplier);
        cir.setReturnValue(new CritLogic.Result(source, amount * multiplier));
    }
}
