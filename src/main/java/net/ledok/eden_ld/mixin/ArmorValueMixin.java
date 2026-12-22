package net.ledok.eden_ld.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Armor points round to the nearest whole point when a hair below it (1.3.178, LeDok 2026-12-22): vanilla cuts the armor
 * attribute down to a whole number, and percent debuffs leave float noise, so Shatter's 70 × 0.7 = 48.99999 became 48
 * instead of 49. A tolerance of 0.001 fixes that and changes nothing else.
 */
@Mixin(LivingEntity.class)
abstract class ArmorValueMixin {

    @ModifyExpressionValue(method = "getArmorValue", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;getAttributeValue(Lnet/minecraft/core/Holder;)D"))
    private double eden_ld$armorTolerance(double armor) {
        return armor + 0.001;
    }
}
