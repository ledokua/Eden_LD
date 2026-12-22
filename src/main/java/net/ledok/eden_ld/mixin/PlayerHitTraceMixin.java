package net.ledok.eden_ld.mixin;

import net.ledok.eden_ld.combat.HitTrace;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Players have their own {@code actuallyHurt}: what of a hit is left after invulnerability frames ({@link HitTrace}). */
@Mixin(value = Player.class, priority = 2000)
public abstract class PlayerHitTraceMixin {

    @Inject(method = "actuallyHurt", at = @At("HEAD"))
    private void eden_ld$traceIframes(DamageSource source, float amount, CallbackInfo ci) {
        HitTrace.iframes((Player) (Object) this, amount);
    }
}
