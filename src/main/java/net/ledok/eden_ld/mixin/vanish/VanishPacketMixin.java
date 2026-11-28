package net.ledok.eden_ld.mixin.vanish;

import net.ledok.eden_ld.hub.moderation.Vanish;
import net.minecraft.network.PacketSendListener;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tab list entries of vanished players never reach players who may not see them: every player info update (the list a
 * joining player gets, joins, latency, game mode and name updates) loses those entries on the way out ({@link Vanish}).
 */
@Mixin(ServerCommonPacketListenerImpl.class)
abstract class VanishPacketMixin {

    @Shadow
    public abstract void send(Packet<?> packet, @Nullable PacketSendListener listener);

    @Inject(method = "send(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketSendListener;)V",
            at = @At("HEAD"), cancellable = true)
    private void eden_ld$dropVanishedEntries(Packet<?> packet, @Nullable PacketSendListener listener, CallbackInfo ci) {
        if (!(packet instanceof ClientboundPlayerInfoUpdatePacket info)
                || !((Object) this instanceof ServerGamePacketListenerImpl game) || game.player == null) {
            return;
        }
        ClientboundPlayerInfoUpdatePacket shown = Vanish.filterInfo(game.player, info);
        if (shown != info) {
            ci.cancel();
            if (shown != null) {
                // Holds nobody hidden any more: passes this check unchanged.
                send(shown, listener);
            }
        }
    }
}
