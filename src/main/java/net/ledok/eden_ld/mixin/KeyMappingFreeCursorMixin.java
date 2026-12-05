package net.ledok.eden_ld.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import net.ledok.eden_ld.client.freecursor.FreeCursorController;
import net.minecraft.client.KeyMapping;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Map;

/**
 * Vanilla gives a key's presses to one mapping only (the last one put in its key map). Eden's free-cursor key is read
 * raw from the keyboard (1.3.147) and needs no presses, so when it shares a key with another mapping (Left Alt with
 * Create's alt modifier) the other one keeps the key: Eden's never takes it from them.
 */
@Mixin(KeyMapping.class)
public abstract class KeyMappingFreeCursorMixin {

    @Shadow
    @Final
    private static Map<String, KeyMapping> ALL;

    @Shadow
    @Final
    private static Map<InputConstants.Key, KeyMapping> MAP;

    @Inject(method = "resetMapping", at = @At("TAIL"))
    private static void eden_ld$freeCursorYields(CallbackInfo ci) {
        KeyMapping eden = FreeCursorController.key;
        if (eden == null) {
            return;
        }
        for (KeyMapping other : ALL.values()) {
            if (other != eden && other.same(eden) && !other.isUnbound()
                    && MAP.get(net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper.getBoundKeyOf(other)) == eden) {
                MAP.put(net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper.getBoundKeyOf(other), other);
                return;
            }
        }
    }
}
