package net.ledok.eden_ld.mixin.vanish;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import com.llamalad7.mixinextras.sugar.Local;
import net.ledok.eden_ld.hub.moderation.Vanish;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * A vanished staff member's join line is held back (viewers get a quiet note), and sounds and level events they make
 * reach only players who may see them ({@link Vanish}): those sent "except" them (steps, blocks, ...), and sounds sent
 * to everyone that are theirs ({@link Vanish#hidesSound}: attack, eating, item break, ...).
 */
@Mixin(PlayerList.class)
abstract class VanishPlayerListMixin {

    @WrapWithCondition(method = "placeNewPlayer",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/server/players/PlayerList;broadcastSystemMessage(Lnet/minecraft/network/chat/Component;Z)V"))
    private boolean eden_ld$silentVanishedJoin(PlayerList list, Component message, boolean overlay,
                                               Connection connection, ServerPlayer player, CommonListenerCookie cookie) {
        return !Vanish.suppressJoinLine(player);
    }

    @WrapWithCondition(method = "broadcast",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/server/network/ServerGamePacketListenerImpl;send(Lnet/minecraft/network/protocol/Packet;)V"))
    private boolean eden_ld$vanishedSounds(ServerGamePacketListenerImpl connection, Packet<?> packet,
                                           @Local(argsOnly = true) @Nullable Player source,
                                           @Local(argsOnly = true, ordinal = 0) double x,
                                           @Local(argsOnly = true, ordinal = 1) double y,
                                           @Local(argsOnly = true, ordinal = 2) double z) {
        if (source != null) {
            return !Vanish.hides(connection.player, source);
        }
        // Played for everyone (attack, eating, item break, ...): still theirs when it comes from where they stand.
        return !Vanish.hidesSound(connection.player, packet, x, y, z);
    }
}
