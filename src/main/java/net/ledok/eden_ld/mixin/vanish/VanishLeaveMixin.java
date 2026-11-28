package net.ledok.eden_ld.mixin.vanish;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import net.ledok.eden_ld.hub.moderation.Vanish;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;

/** A vanished staff member's leave line is held back; viewers get a quiet note ({@link Vanish}). */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class VanishLeaveMixin {

    @Shadow
    public ServerPlayer player;

    @WrapWithCondition(method = "removePlayerFromWorld",
            at = @At(value = "INVOKE",
                    target = "Lnet/minecraft/server/players/PlayerList;broadcastSystemMessage(Lnet/minecraft/network/chat/Component;Z)V"))
    private boolean eden_ld$silentVanishedLeave(PlayerList list, Component message, boolean overlay) {
        return !Vanish.suppressLeaveLine(player);
    }
}
