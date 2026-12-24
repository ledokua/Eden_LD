package net.ledok.eden_ld.mixin.stats;

import net.ledok.eden_ld.combat.PlayerStatuses;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** Burning ({@link PlayerStatuses}, 1.3.187): a player's fire lasts at most Burning's {@code max_seconds}. */
@Mixin(Entity.class)
abstract class StatusFireMixin {

    @org.spongepowered.asm.mixin.Shadow
    public abstract int getRemainingFireTicks();

    @ModifyVariable(method = "setRemainingFireTicks", at = @At("HEAD"), argsOnly = true)
    private int eden_ld$burningCap(int ticks) {
        if (!((Object) this instanceof LivingEntity living)) {
            return ticks;
        }
        if (ticks > getRemainingFireTicks()) {
            PlayerStatuses.litBy(living); // whose level burns them (Remnant's level scaling)
        }
        return PlayerStatuses.fireTicks(living, ticks);
    }
}
