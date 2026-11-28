package net.ledok.eden_ld.mixin.vanish;

import net.ledok.eden_ld.hub.moderation.Vanish;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.block.entity.ShulkerBoxBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A shulker box opened by a vanished player doesn't open its lid or play its sound for anyone (1.3.140 review;
 * {@link Vanish#opensSilently}); a close that would take the count below zero is skipped.
 */
@Mixin(ShulkerBoxBlockEntity.class)
abstract class VanishShulkerMixin {

    @Shadow
    private int openCount;

    @Inject(method = "startOpen", at = @At("HEAD"), cancellable = true)
    private void eden_ld$silentOpen(Player player, CallbackInfo ci) {
        if (Vanish.opensSilently(player)) {
            ci.cancel();
        }
    }

    @Inject(method = "stopOpen", at = @At("HEAD"), cancellable = true)
    private void eden_ld$silentClose(Player player, CallbackInfo ci) {
        if (!player.isSpectator() && (openCount <= 0 || Vanish.opensSilently(player))) {
            ci.cancel();
        }
    }
}
