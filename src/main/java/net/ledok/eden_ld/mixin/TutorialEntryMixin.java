package net.ledok.eden_ld.mixin;

import net.ledok.eden_ld.tutorial.Tutorial;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.portal.DimensionTransition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Players not in the tutorial can't go into its dimension by any route: waystones, /tp, portals (1.3.156). Every
 * cross-dimension move of a player goes through changeDimension; refusing it there returns null, as vanilla does when
 * a move can't happen.
 */
@Mixin(ServerPlayer.class)
public abstract class TutorialEntryMixin {

    @Inject(method = "changeDimension", at = @At("HEAD"), cancellable = true)
    private void eden_ld$keepOutOfTutorial(DimensionTransition transition, CallbackInfoReturnable<Entity> cir) {
        if (!Tutorial.mayEnter((ServerPlayer) (Object) this, transition.newLevel().dimension())) {
            cir.setReturnValue(null);
        }
    }
}
