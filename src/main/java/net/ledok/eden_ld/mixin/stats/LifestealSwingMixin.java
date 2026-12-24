package net.ledok.eden_ld.mixin.stats;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.ledok.eden_ld.combat.Lifesteal;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;

/** A swing's lifesteal base ({@link Lifesteal#swingBase}): the charge is read before {@code attack} resets it. */
@Mixin(Player.class)
abstract class LifestealSwingMixin {

    @WrapMethod(method = "attack")
    private void eden_ld$swingBase(Entity target, Operation<Void> original) {
        Player player = (Player) (Object) this;
        if (player.level().isClientSide()) {
            original.call(target);
            return;
        }
        double strength = Lifesteal.swingStrength(player, player.getAttackStrengthScale(0.5F));
        double before = Lifesteal.begin(Lifesteal.swingBase(player, player.getMainHandItem(), strength));
        try {
            original.call(target);
        } finally {
            Lifesteal.end(before);
        }
    }
}
