package net.ledok.eden_ld.mixin.compat.crit;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Vanilla's crit arrows are off for players (LeDok 2026-12-24): a fully drawn shot no longer adds a random 0 to
 * (damage / 2 + 2), so the one crit is the only crit. The crit particles of the arrow in flight stay. A full-draw
 * bonus may come back later with the Critical Strike rework.
 */
@Mixin(AbstractArrow.class)
abstract class CritArrowMixin {

    @ModifyExpressionValue(method = "onHitEntity", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/projectile/AbstractArrow;isCritArrow()Z"))
    private boolean eden_ld$noVanillaCrit(boolean crit) {
        return crit && !(((AbstractArrow) (Object) this).getOwner() instanceof Player);
    }
}
