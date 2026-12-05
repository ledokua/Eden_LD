package net.ledok.eden_ld.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import net.ledok.eden_ld.client.freecursor.FreeCursorController;
import net.minecraft.client.KeyboardHandler;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * The free cursor's key presses as they happen (1.3.147), whatever mapping vanilla gives them to: a toggle tap shorter
 * than a client tick still counts. Nothing is cancelled.
 */
@Mixin(KeyboardHandler.class)
public abstract class KeyboardHandlerFreeCursorMixin {

    @Inject(method = "keyPress", at = @At("HEAD"))
    private void eden_ld$freeCursorKey(long window, int key, int scancode, int action, int modifiers, CallbackInfo ci) {
        FreeCursorController.onRawInput(window, InputConstants.Type.KEYSYM, key, scancode, action);
    }
}
