package net.ledok.eden_ld.mixin.vanish;

import net.ledok.eden_ld.hub.moderation.Vanish;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.projectile.Projectile;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Arrows, tridents, snowballs and other projectiles fly through a vanished player unless their shooter may see them
 * (1.3.140 review; {@link Vanish#hiddenFromAttacker}): nothing stops "on air" where they stand.
 */
@Mixin(Projectile.class)
abstract class VanishProjectileMixin {

    @Inject(method = "canHitEntity", at = @At("HEAD"), cancellable = true)
    private void eden_ld$passVanished(Entity target, CallbackInfoReturnable<Boolean> cir) {
        if (Vanish.hiddenFromAttacker(target, (Projectile) (Object) this)) {
            cir.setReturnValue(false);
        }
    }
}
