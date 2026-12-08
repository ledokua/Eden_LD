package net.ledok.eden_ld.mixin.ghost;

import net.ledok.eden_ld.world.ghost.GhostPlayers;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Before a player is added to a level (join, dimension change, respawn): a stale entry of the same player there is
 * purged, so vanilla's duplicate branch doesn't remove the arriving player itself ({@link GhostPlayers}).
 */
@Mixin(ServerLevel.class)
abstract class ServerLevelGhostMixin {

    @Inject(method = "addPlayer", at = @At("HEAD"))
    private void eden_ld$purgeGhost(ServerPlayer player, CallbackInfo ci) {
        GhostPlayers.beforeAdd((ServerLevel) (Object) this, player);
    }
}
