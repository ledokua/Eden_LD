package net.ledok.eden_ld.mixin.vanish;

import net.ledok.eden_ld.hub.moderation.Vanish;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Effects from someone who may not see a vanished player (a splash or lingering potion, a mob's or spell's area
 * effect) don't land on them (1.3.140 review; {@link Vanish#hiddenFromAttacker}). Damage is held back in
 * {@code Vanish} (ALLOW_DAMAGE).
 */
@Mixin(LivingEntity.class)
abstract class VanishEffectMixin {

    @Inject(method = "addEffect(Lnet/minecraft/world/effect/MobEffectInstance;Lnet/minecraft/world/entity/Entity;)Z",
            at = @At("HEAD"), cancellable = true)
    private void eden_ld$noEffectFromNonViewers(MobEffectInstance effect, @Nullable Entity source,
                                                 CallbackInfoReturnable<Boolean> cir) {
        if (source != null && Vanish.hiddenFromAttacker((LivingEntity) (Object) this, source)) {
            cir.setReturnValue(false);
        }
    }
}
