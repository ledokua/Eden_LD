package net.ledok.eden_ld.mixin.vanish;

import net.ledok.eden_ld.hub.moderation.Vanish;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * {@code /op} and {@code /deop} resend the player's op level through here: the vanish node falls back to op level 2,
 * so whether they may see vanished staff is asked again (1.3.140 review; {@link Vanish#opLevelChanged}).
 */
@Mixin(PlayerList.class)
abstract class VanishOpMixin {

    @Inject(method = "sendPlayerPermissionLevel(Lnet/minecraft/server/level/ServerPlayer;)V", at = @At("RETURN"))
    private void eden_ld$recheckViewer(ServerPlayer player, CallbackInfo ci) {
        Vanish.opLevelChanged(player);
    }
}
