package net.ledok.eden_ld.mixin.vanish;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.ledok.eden_ld.hub.moderation.Vanish;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.SleepStatus;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** A vanished player counts like a spectator for "players sleeping" ({@link Vanish}). */
@Mixin(SleepStatus.class)
abstract class VanishSleepMixin {

    @WrapOperation(method = "update",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerPlayer;isSpectator()Z"))
    private boolean eden_ld$vanishedDontCount(ServerPlayer player, Operation<Boolean> original) {
        return original.call(player) || Vanish.isVanished(player);
    }
}
