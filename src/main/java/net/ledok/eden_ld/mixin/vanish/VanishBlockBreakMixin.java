package net.ledok.eden_ld.mixin.vanish;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.ledok.eden_ld.hub.moderation.Vanish;
import net.minecraft.core.BlockPos;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Block cracking by a vanished staff member reaches only players who may see them ({@link Vanish}). */
@Mixin(ServerLevel.class)
abstract class VanishBlockBreakMixin {

    @WrapWithCondition(method = "destroyBlockProgress",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;send(Lnet/minecraft/network/protocol/Packet;)V"))
    private boolean eden_ld$vanishedCracking(ServerGamePacketListenerImpl connection, Packet<?> packet,
                                             int breakerId, BlockPos pos, int progress) {
        return !Vanish.hidesBreaker(connection.player, breakerId);
    }
}
