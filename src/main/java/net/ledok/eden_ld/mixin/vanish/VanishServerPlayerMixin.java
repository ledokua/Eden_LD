package net.ledok.eden_ld.mixin.vanish;

import net.ledok.eden_ld.hub.moderation.Vanish;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A vanished player isn't broadcast to players who may not see them: vanilla's tracker
 * ({@code ChunkMap.TrackedEntity#updatePlayer}) then never pairs them (no spawn, no updates) and unpairs them when
 * they vanish ({@link Vanish}).
 */
@Mixin(ServerPlayer.class)
abstract class VanishServerPlayerMixin {

    @Inject(method = "broadcastToPlayer", at = @At("HEAD"), cancellable = true)
    private void eden_ld$hideVanished(ServerPlayer viewer, CallbackInfoReturnable<Boolean> cir) {
        if (Vanish.hides(viewer, (ServerPlayer) (Object) this)) {
            cir.setReturnValue(false);
        }
    }
}
