package net.ledok.eden_ld.mixin.compat.asteorbar;

import com.afoxxvi.asteorbar.overlay.parts.SimpleBarOverlay;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.combat.GreyHealth;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Grey Health ({@link GreyHealth}) in AsteorBar's health bar: a silver part right after the red health. Shown only
 * while AsteorBar's second part is free (no absorption drawn there). Nothing happens without AsteorBar.
 */
@Pseudo
@Mixin(targets = "com.afoxxvi.asteorbar.overlay.parts.PlayerHealthOverlay", remap = false)
public abstract class HealthBarGreyMixin {

    @Inject(method = "getParameters", at = @At("RETURN"), remap = false, require = 0)
    private void eden_ld$grey(Player player, CallbackInfoReturnable<SimpleBarOverlay.Parameters> cir) {
        float grey = GreyHealth.grey(player);
        float max = player.getMaxHealth();
        SimpleBarOverlay.Parameters parameters = cir.getReturnValue();
        if (grey <= 0 || max <= 0 || parameters == null || parameters.secondValue > 0) {
            return;
        }
        double room = Math.max(0, parameters.capacity - parameters.value);
        parameters.secondValueOffset = parameters.value;
        parameters.secondValue = Math.min(room, grey / max * parameters.capacity);
        parameters.secondFillColor = EdenLD.CONFIG.combat.grey_health_color;
        parameters.secondFillAlpha = 1.0F;
    }
}
