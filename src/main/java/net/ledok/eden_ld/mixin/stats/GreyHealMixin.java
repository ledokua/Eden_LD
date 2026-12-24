package net.ledok.eden_ld.mixin.stats;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.ledok.eden_ld.combat.GreyHealth;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;

/** Grey Health ({@link GreyHealth#healed}): every heal uses up grey first, by the health it really gave. */
@Mixin(LivingEntity.class)
abstract class GreyHealMixin {

    @WrapMethod(method = "heal")
    private void eden_ld$greyFirst(float amount, Operation<Void> original) {
        if (!((Object) this instanceof ServerPlayer player)) {
            original.call(amount);
            return;
        }
        float before = player.getHealth();
        // Bleeding (1.3.187): heals give half.
        original.call(net.ledok.eden_ld.combat.PlayerStatuses.heal(player, amount));
        float gained = player.getHealth() - before;
        if (gained > 0) {
            GreyHealth.healed(player, gained);
        }
    }
}
