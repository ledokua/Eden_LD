package net.ledok.eden_ld.mixin.vanish;

import net.ledok.eden_ld.hub.moderation.Vanish;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A mob isn't given a vanished player as its target by other paths either (revenge, mod AI) ({@link Vanish}). */
@Mixin(Mob.class)
abstract class VanishMobTargetMixin {

    @Inject(method = "setTarget", at = @At("HEAD"), cancellable = true)
    private void eden_ld$noVanishedTarget(LivingEntity target, CallbackInfo ci) {
        if (Vanish.isVanished(target)) {
            ci.cancel();
        }
    }
}
