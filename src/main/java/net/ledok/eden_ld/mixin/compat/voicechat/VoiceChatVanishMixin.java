package net.ledok.eden_ld.mixin.compat.voicechat;

import net.ledok.eden_ld.hub.moderation.Vanish;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Simple Voice Chat asks this one method whether {@code viewer} can see {@code target} before it sends a player's voice
 * state (name, connected); it only knows the "vanish" mod. Eden's vanish answers too (1.3.140 review; {@link Vanish}).
 * Their audio is muted by {@link VoiceChatAudioVanishMixin}. Simple Voice Chat isn't on Eden's classpath: the target is
 * named as in production ({@code ServerPlayer} parameters remap with the handler). Does nothing without it.
 */
@Pseudo
@Mixin(targets = "de.maxhenkel.voicechat.integration.vanish.VanishIntegration", remap = false)
abstract class VoiceChatVanishMixin {

    @Inject(method = "canSee", at = @At("HEAD"), cancellable = true, remap = false, require = 0)
    private static void eden_ld$edenVanish(ServerPlayer viewer, ServerPlayer target, CallbackInfoReturnable<Boolean> cir) {
        if (Vanish.hides(viewer, target)) {
            cir.setReturnValue(false);
        }
    }
}
