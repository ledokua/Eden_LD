package net.ledok.eden_ld.mixin.stats;

import net.ledok.eden_ld.combat.PlayerStats;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * {@code eden_ld:consumable_speed} (Prisms stats, step 1): eating and drinking take their time ÷ the value. Both sides
 * read the synced attribute, so the client's animation and the server's finish agree.
 */
@Mixin(ItemStack.class)
abstract class ConsumableSpeedMixin {

    @Inject(method = "getUseDuration", at = @At("RETURN"), cancellable = true)
    private void eden_ld$consumableSpeed(LivingEntity entity, CallbackInfoReturnable<Integer> cir) {
        if (entity != null && PlayerStats.CONSUMABLE_SPEED != null && PlayerStats.isConsumable((ItemStack) (Object) this)) {
            int ticks = cir.getReturnValueI();
            int changed = PlayerStats.consumeTicks(entity, ticks);
            if (changed != ticks) {
                cir.setReturnValue(changed);
            }
        }
    }
}
