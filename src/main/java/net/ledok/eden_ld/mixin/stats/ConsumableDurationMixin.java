package net.ledok.eden_ld.mixin.stats;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.ledok.eden_ld.combat.PlayerStats;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * {@code eden_ld:consumable_duration} (Prisms stats, step 1): effects a player gets from what they eat or drink last
 * × the value. While a food or drink finishes ({@code completeUsingItem}), every effect added to the eater is lengthened;
 * instant effects and endless ones stay as they are. That covers vanilla food, potions and modded food alike.
 */
@Mixin(LivingEntity.class)
abstract class ConsumableDurationMixin {

    /** The entity finishing a food or drink on this thread (server and integrated-client threads apart). */
    @Unique
    private static final ThreadLocal<LivingEntity> EDEN_LD$EATER = new ThreadLocal<>();

    @WrapOperation(method = "completeUsingItem", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/item/ItemStack;finishUsingItem(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/LivingEntity;)Lnet/minecraft/world/item/ItemStack;"))
    private ItemStack eden_ld$markEater(ItemStack stack, Level level, LivingEntity entity, Operation<ItemStack> original) {
        if (PlayerStats.CONSUMABLE_DURATION == null || !PlayerStats.isConsumable(stack)) {
            return original.call(stack, level, entity);
        }
        LivingEntity before = EDEN_LD$EATER.get();
        EDEN_LD$EATER.set(entity);
        try {
            return original.call(stack, level, entity);
        } finally {
            EDEN_LD$EATER.set(before);
        }
    }

    @ModifyVariable(method = "addEffect(Lnet/minecraft/world/effect/MobEffectInstance;Lnet/minecraft/world/entity/Entity;)Z",
            at = @At("HEAD"), argsOnly = true)
    private MobEffectInstance eden_ld$consumableDuration(MobEffectInstance effect, MobEffectInstance same, Entity source) {
        LivingEntity self = (LivingEntity) (Object) this;
        if (effect == null || EDEN_LD$EATER.get() != self || effect.getEffect().value().isInstantenous()
                || effect.isInfiniteDuration()) {
            return effect;
        }
        double factor = PlayerStats.value(self, PlayerStats.CONSUMABLE_DURATION, 1);
        if (!(factor >= 0) || factor == 1) {
            return effect;
        }
        int duration = (int) Math.max(1, Math.min(Integer.MAX_VALUE / 2.0, Math.round(effect.getDuration() * factor)));
        return new MobEffectInstance(effect.getEffect(), duration, effect.getAmplifier(), effect.isAmbient(),
                effect.isVisible(), effect.showIcon());
    }
}
