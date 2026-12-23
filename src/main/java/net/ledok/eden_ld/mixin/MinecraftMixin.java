package net.ledok.eden_ld.mixin;

import net.ledok.eden_ld.client.chat.EmojiFont;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.font.FontManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Reaches the game's FontManager for Eden's runtime emoji font ({@link EmojiFont}), and tells the chat's new look
 * when the screen changes. (EMI's rejoin fix moved to Fixes_LD.)
 */
@Mixin(Minecraft.class)
public abstract class MinecraftMixin implements EmojiFont.MinecraftFonts {

    @Shadow
    @Final
    private FontManager fontManager;

    @Shadow
    public net.minecraft.client.gui.screens.Screen screen;

    @Override
    public FontManager eden_ld$fontManager() {
        return fontManager;
    }

    /** Eden's outdated-pack screen instead of the plain disconnect screen (1.3.180). */
    @org.spongepowered.asm.mixin.injection.ModifyVariable(method = "setScreen", at = @At("HEAD"), argsOnly = true)
    private net.minecraft.client.gui.screens.Screen eden_ld$outdatedScreen(net.minecraft.client.gui.screens.Screen next) {
        return net.ledok.eden_ld.client.clientcheck.ClientCheckClient.replace(next);
    }

    /** The chat's new look decides here whether a closing chat fades out (see ChatLook). */
    @Inject(method = "setScreen", at = @At("HEAD"))
    private void eden_ld$screenChanging(net.minecraft.client.gui.screens.Screen next, CallbackInfo ci) {
        net.ledok.eden_ld.client.chat.ui.ChatLook.screenChanging(screen, next);
    }
}
