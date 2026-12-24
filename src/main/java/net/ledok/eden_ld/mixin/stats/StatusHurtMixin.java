package net.ledok.eden_ld.mixin.stats;

import net.ledok.eden_ld.combat.PlayerStatuses;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Player statuses ({@link PlayerStatuses}, 1.3.187): vanilla's own fire and wither ticks on players stop while Eden deals
 * them; wither and poison add their time up to the status's longest; other mods' bleed effects become Bleeding.
 */
@Mixin(LivingEntity.class)
abstract class StatusHurtMixin {

    @Inject(method = "hurt", at = @At("HEAD"), cancellable = true)
    private void eden_ld$vanillaTick(DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        if (PlayerStatuses.stopsVanillaTick((LivingEntity) (Object) this, source)) {
            cir.setReturnValue(false);
        }
    }

    @Inject(method = "addEffect(Lnet/minecraft/world/effect/MobEffectInstance;Lnet/minecraft/world/entity/Entity;)Z",
            at = @At("HEAD"), cancellable = true)
    private void eden_ld$convertBleed(MobEffectInstance instance, @Nullable Entity source,
                                      CallbackInfoReturnable<Boolean> cir) {
        LivingEntity self = (LivingEntity) (Object) this;
        MobEffectInstance bleeding = PlayerStatuses.convertedBleed(self, instance);
        if (bleeding != null) {
            cir.setReturnValue(self.addEffect(bleeding, source));
        }
    }

    @ModifyVariable(method = "addEffect(Lnet/minecraft/world/effect/MobEffectInstance;Lnet/minecraft/world/entity/Entity;)Z",
            at = @At("HEAD"), argsOnly = true)
    private MobEffectInstance eden_ld$statusTime(MobEffectInstance instance,
                                                 @com.llamalad7.mixinextras.sugar.Local(argsOnly = true) @Nullable Entity source) {
        return PlayerStatuses.incoming((LivingEntity) (Object) this, instance, source);
    }
}
