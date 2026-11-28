package net.ledok.eden_ld.mixin.compat.voicechat;

import com.llamalad7.mixinextras.sugar.Local;
import net.ledok.eden_ld.hub.moderation.Vanish;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Simple Voice Chat's vanish check ({@link VoiceChatVanishMixin}) only covers player states; every voice packet
 * (proximity, whisper, group, spectator) goes out through this one method, sender first, receiver third. A vanished
 * sender's voice reaches only players who may see them (1.3.140 prod check; {@link Vanish}).
 * <p>
 * The full descriptor is pinned in intermediary names (Simple Voice Chat 2.6.27; it isn't on Eden's classpath, so
 * nothing remaps it): if the method changes, nothing matches and the mixin does nothing ({@code require = 0}).
 * Runs on voice chat's network thread: {@link Vanish#hides} is a set lookup while nobody is vanished.
 */
@Pseudo
@Mixin(targets = "de.maxhenkel.voicechat.voice.server.Server", remap = false)
abstract class VoiceChatAudioVanishMixin {

    @Inject(method = "sendSoundPacket(Lnet/minecraft/class_3222;Lde/maxhenkel/voicechat/voice/common/PlayerState;"
            + "Lnet/minecraft/class_3222;Lde/maxhenkel/voicechat/voice/common/PlayerState;"
            + "Lde/maxhenkel/voicechat/voice/server/ClientConnection;Lde/maxhenkel/voicechat/voice/common/SoundPacket;"
            + "Ljava/lang/String;)V",
            at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private void eden_ld$muteVanished(CallbackInfo ci,
                                      @Local(argsOnly = true, ordinal = 0) @Nullable ServerPlayer sender,
                                      @Local(argsOnly = true, ordinal = 1) ServerPlayer receiver) {
        if (sender != null && receiver != null && Vanish.hides(receiver, sender)) {
            ci.cancel();
        }
    }
}
