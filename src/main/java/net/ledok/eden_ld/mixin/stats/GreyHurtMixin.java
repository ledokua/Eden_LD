package net.ledok.eden_ld.mixin.stats;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.ledok.eden_ld.combat.GreyHealth;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;

/** Grey Health ({@link GreyHealth#hurt}): the health a hit really took, after armor and absorption. */
@Mixin(Player.class)
abstract class GreyHurtMixin {

    @WrapMethod(method = "actuallyHurt")
    private void eden_ld$greyHealth(DamageSource source, float amount, Operation<Void> original) {
        if (!((Object) this instanceof ServerPlayer player)) {
            original.call(source, amount);
            return;
        }
        float before = player.getHealth();
        original.call(source, amount);
        GreyHealth.hurt(player, source, Math.max(0, before - player.getHealth()));
    }
}
