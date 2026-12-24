package net.ledok.eden_ld.mixin.stats;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.ledok.eden_ld.combat.PerfectDodge;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;

/**
 * Perfect dodges ({@link PerfectDodge#incoming}): wraps the whole {@code hurt}, Combat Roll's cancelling HEAD inject
 * included, so a hit is seen before the roll's protection cancels it.
 */
@Mixin(LivingEntity.class)
abstract class PerfectDodgeMixin {

    @WrapMethod(method = "hurt")
    private boolean eden_ld$perfectDodge(DamageSource source, float amount, Operation<Boolean> original) {
        if ((Object) this instanceof ServerPlayer player) {
            PerfectDodge.incoming(player, source);
        }
        return original.call(source, amount);
    }
}
