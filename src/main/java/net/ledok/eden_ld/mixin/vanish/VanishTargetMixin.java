package net.ledok.eden_ld.mixin.vanish;

import net.ledok.eden_ld.hub.moderation.Vanish;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Mobs don't pick a vanished player as a target (vanilla's targeting conditions and brain sensors ask this) and drop
 * one they had ({@link Vanish}).
 */
@Mixin(Player.class)
abstract class VanishTargetMixin {

    @Inject(method = "canBeSeenAsEnemy", at = @At("HEAD"), cancellable = true)
    private void eden_ld$notAnEnemy(CallbackInfoReturnable<Boolean> cir) {
        if (Vanish.isVanished((Player) (Object) this)) {
            cir.setReturnValue(false);
        }
    }
}
