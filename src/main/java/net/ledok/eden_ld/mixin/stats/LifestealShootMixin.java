package net.ledok.eden_ld.mixin.stats;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.ledok.eden_ld.combat.Lifesteal;
import net.ledok.eden_ld.combat.LifestealArrow;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.ProjectileWeaponItem;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** Stamps a player's bow or crossbow arrow with its lifesteal base: the weapon's ranged damage × the draw. */
@Mixin(ProjectileWeaponItem.class)
abstract class LifestealShootMixin {

    @WrapOperation(method = "shoot", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/server/level/ServerLevel;addFreshEntity(Lnet/minecraft/world/entity/Entity;)Z"))
    private boolean eden_ld$stamp(ServerLevel level, Entity projectile, Operation<Boolean> original,
                                  @Local(argsOnly = true) ItemStack weapon, @Local(argsOnly = true, ordinal = 0) float velocity) {
        if (projectile instanceof LifestealArrow arrow && ((net.minecraft.world.entity.projectile.Projectile) projectile)
                .getOwner() instanceof Player) {
            arrow.eden_ld$setLifestealBase(Lifesteal.arrowBase(weapon, velocity));
        }
        return original.call(level, projectile);
    }
}
