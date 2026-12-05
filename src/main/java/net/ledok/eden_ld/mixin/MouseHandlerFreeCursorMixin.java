package net.ledok.eden_ld.mixin;

import net.ledok.eden_ld.client.freecursor.FreeCursorController;
import net.minecraft.client.MouseHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The free cursor (1.3.147): while it's on, mouse buttons go to Eden's click layer and never to the game (no attack,
 * use, pick, spell cast or weapon swing, and no re-grab on click), and nothing grabs the mouse again while no screen is
 * open. The scroll wheel is left alone (Create's Alt+scroll keeps working).
 */
@Mixin(MouseHandler.class)
public abstract class MouseHandlerFreeCursorMixin {

    @Inject(method = "onPress", at = @At("HEAD"), cancellable = true)
    private void eden_ld$freeCursorPress(long window, int button, int action, int modifiers, CallbackInfo ci) {
        if (FreeCursorController.interceptPress(window, button, action)) {
            ci.cancel();
        }
    }

    @Inject(method = "grabMouse", at = @At("HEAD"), cancellable = true)
    private void eden_ld$freeCursorKeepsReleased(CallbackInfo ci) {
        if (FreeCursorController.blocksGrab()) {
            ci.cancel();
        }
    }
}
