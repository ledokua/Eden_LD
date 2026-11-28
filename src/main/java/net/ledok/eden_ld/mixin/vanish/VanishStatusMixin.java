package net.ledok.eden_ld.mixin.vanish;

import net.ledok.eden_ld.hub.moderation.Vanish;
import net.minecraft.network.protocol.status.ServerStatus;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The server list's player count and sample leave vanished staff out ({@link Vanish}). */
@Mixin(MinecraftServer.class)
abstract class VanishStatusMixin {

    @Inject(method = "buildPlayerStatus", at = @At("RETURN"), cancellable = true)
    private void eden_ld$withoutVanished(CallbackInfoReturnable<ServerStatus.Players> cir) {
        ServerStatus.Players players = cir.getReturnValue();
        ServerStatus.Players shown = Vanish.statusPlayers(players);
        if (shown != players) {
            cir.setReturnValue(shown);
        }
    }
}
