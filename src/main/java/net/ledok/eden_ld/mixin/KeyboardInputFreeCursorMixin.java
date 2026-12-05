package net.ledok.eden_ld.mixin;

import net.ledok.eden_ld.client.freecursor.FreeCursorController;
import net.minecraft.client.player.Input;
import net.minecraft.client.player.KeyboardInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** The free cursor's "movement while free" off (1.3.147): no walking, jumping or sneaking while the cursor is free. */
@Mixin(KeyboardInput.class)
public abstract class KeyboardInputFreeCursorMixin extends Input {

    @Inject(method = "tick", at = @At("TAIL"))
    private void eden_ld$freeCursorStill(boolean slow, float factor, CallbackInfo ci) {
        if (FreeCursorController.blocksMovement()) {
            up = false;
            down = false;
            left = false;
            right = false;
            forwardImpulse = 0;
            leftImpulse = 0;
            jumping = false;
            shiftKeyDown = false;
        }
    }
}
