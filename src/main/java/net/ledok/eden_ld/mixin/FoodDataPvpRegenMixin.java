package net.ledok.eden_ld.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.ledok.eden_ld.combat.PvpRegen;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Natural regeneration after damage ({@link PvpRegen}, {@code combat.json} {@code pvp_regen} and {@code combat_regen}):
 * both of vanilla's heals in FoodData#tick (saturation, and a full hunger bar) are shrunk. The exhaustion vanilla adds
 * right after stays full in the PvP window; under combat_regen alone it shrinks with the heal (1.3.145). Arenas_LD
 * wraps the same heal call for its run stats; the wraps chain.
 */
@Mixin(FoodData.class)
public abstract class FoodDataPvpRegenMixin {

    /** The share of the next exhaustion in this tick to charge (heal given / heal meant), 1 = full. */
    @Unique
    private float eden_ld$costScale = 1;

    @WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/player/Player;heal(F)V"))
    private void eden_ld$pvpRegen(Player player, float amount, Operation<Void> original) {
        float heal = PvpRegen.naturalHeal(player, amount);
        eden_ld$costScale = heal < amount && amount > 0 && !PvpRegen.fullCost() ? heal / amount : 1;
        original.call(player, heal);
    }

    @WrapOperation(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/food/FoodData;addExhaustion(F)V"))
    private void eden_ld$regenCost(FoodData self, float exhaustion, Operation<Void> original) {
        float scale = eden_ld$costScale;
        eden_ld$costScale = 1;
        original.call(self, exhaustion * scale);
    }
}
