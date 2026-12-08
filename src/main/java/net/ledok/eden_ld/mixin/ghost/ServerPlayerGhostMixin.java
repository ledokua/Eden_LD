package net.ledok.eden_ld.mixin.ghost;

import net.ledok.eden_ld.world.ghost.GhostPlayers;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.portal.DimensionTransition;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** After a dimension change: the player must be left in no level but its own ({@link GhostPlayers}). */
@Mixin(ServerPlayer.class)
abstract class ServerPlayerGhostMixin {

    @Inject(method = "changeDimension", at = @At("RETURN"))
    private void eden_ld$checkGhosts(DimensionTransition transition, CallbackInfoReturnable<Entity> cir) {
        if (cir.getReturnValue() != null) {
            GhostPlayers.afterDimensionChange((ServerPlayer) (Object) this);
        }
    }
}
