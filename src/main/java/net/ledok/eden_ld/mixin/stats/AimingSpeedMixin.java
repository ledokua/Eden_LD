package net.ledok.eden_ld.mixin.stats;

import net.ledok.eden_ld.combat.PlayerStats;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.LocalPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * {@code eden_ld:aiming_speed} (Prisms stats, step 1): walking speed while drawing a bow or loading a crossbow × the
 * value, never above normal walking. Casting is Spell Engine Expansion_LD's part (0.3.14, same attribute by id), so it
 * isn't counted twice.
 * <p>
 * Vanilla slows a player using an item to 0.2 later in {@code aiStep}. Both multiply the input, so this multiplies it by
 * {@code min(1, 0.2 × aiming_speed) / 0.2} right after {@code Input.tick}; the order doesn't matter.
 */
@Mixin(LocalPlayer.class)
abstract class AimingSpeedMixin {

    @Shadow
    public Input input;

    /** Vanilla's slowdown for using an item ({@code LocalPlayer.aiStep}). */
    @Unique
    private static final double EDEN_LD$ITEM_SLOW = 0.2;

    @Inject(method = "aiStep", at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/Input;tick(ZF)V",
            shift = At.Shift.AFTER))
    private void eden_ld$aimingSpeed(CallbackInfo ci) {
        LocalPlayer player = (LocalPlayer) (Object) this;
        if (player.isPassenger() || !player.isUsingItem() || !PlayerStats.isAiming(player.getUseItem())) {
            return;
        }
        double aiming = PlayerStats.value(player, PlayerStats.AIMING_SPEED, 1);
        if (aiming == 1 || !(aiming >= 0)) {
            return;
        }
        float factor = (float) (Math.min(1.0, EDEN_LD$ITEM_SLOW * aiming) / EDEN_LD$ITEM_SLOW);
        input.leftImpulse *= factor;
        input.forwardImpulse *= factor;
    }
}
