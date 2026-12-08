package net.ledok.eden_ld.mixin.ghost;

import net.ledok.eden_ld.world.ghost.GhostPlayers;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** After a logout or a respawn: the old player object must be left in no level ({@link GhostPlayers}). */
@Mixin(PlayerList.class)
abstract class PlayerListGhostMixin {

    @Inject(method = "remove", at = @At("TAIL"))
    private void eden_ld$checkGhostsAfterLeave(ServerPlayer player, CallbackInfo ci) {
        GhostPlayers.afterLeave(player, "logout");
    }

    @Inject(method = "respawn", at = @At("RETURN"))
    private void eden_ld$checkGhostsAfterRespawn(ServerPlayer old, boolean keepEverything, Entity.RemovalReason reason,
            CallbackInfoReturnable<ServerPlayer> cir) {
        GhostPlayers.afterLeave(old, "respawn");
    }
}
