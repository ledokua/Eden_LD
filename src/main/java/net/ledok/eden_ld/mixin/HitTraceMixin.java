package net.ledok.eden_ld.mixin;

import net.ledok.eden_ld.combat.HitTrace;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The damage trace's read-only hooks ({@link HitTrace}, 1.3.176). Late priority, so the RETURN hooks see what other
 * mods' hooks made of the value. Nothing here changes a value.
 */
@Mixin(value = LivingEntity.class, priority = 2000)
public abstract class HitTraceMixin {

    @Inject(method = "isDamageSourceBlocked", at = @At("RETURN"))
    private void eden_ld$traceBlocked(DamageSource source, CallbackInfoReturnable<Boolean> cir) {
        HitTrace.blocked((LivingEntity) (Object) this, cir.getReturnValueZ());
    }

    @Inject(method = "actuallyHurt", at = @At("HEAD"))
    private void eden_ld$traceIframes(DamageSource source, float amount, CallbackInfo ci) {
        HitTrace.iframes((LivingEntity) (Object) this, amount);
    }

    @Inject(method = "getDamageAfterArmorAbsorb", at = @At("HEAD"))
    private void eden_ld$traceArmorIn(DamageSource source, float amount, CallbackInfoReturnable<Float> cir) {
        HitTrace.armorIn((LivingEntity) (Object) this, amount);
    }

    @Inject(method = "getDamageAfterArmorAbsorb", at = @At("RETURN"))
    private void eden_ld$traceArmorOut(DamageSource source, float amount, CallbackInfoReturnable<Float> cir) {
        HitTrace.armorOut((LivingEntity) (Object) this, cir.getReturnValueF());
    }

    @Inject(method = "getDamageAfterMagicAbsorb", at = @At("HEAD"))
    private void eden_ld$traceMagicIn(DamageSource source, float amount, CallbackInfoReturnable<Float> cir) {
        HitTrace.magicIn((LivingEntity) (Object) this, amount);
    }

    @Inject(method = "getDamageAfterMagicAbsorb", at = @At("RETURN"))
    private void eden_ld$traceMagicOut(DamageSource source, float amount, CallbackInfoReturnable<Float> cir) {
        HitTrace.magicFinal((LivingEntity) (Object) this, cir.getReturnValueF());
    }

    @Inject(method = "hurt", at = @At("RETURN"))
    private void eden_ld$traceEnd(DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        HitTrace.end((LivingEntity) (Object) this, cir.getReturnValueZ());
    }
}
