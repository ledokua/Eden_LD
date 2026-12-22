package net.ledok.eden_ld.mixin;

import net.ledok.eden_ld.combat.SpellArmor;

import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.combat.CombatTag;
import net.ledok.eden_ld.combat.DamageReduction;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * A player's damage reduction ({@link DamageReduction}) after armor, effects and enchantments; and less healing for a
 * player in PvP combat ({@code combat.json} {@code pvp_healing_received}): spells, potions, regeneration and lifesteal all
 * heal through here.
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityDamageReductionMixin {

    @Inject(method = "getDamageAfterMagicAbsorb", at = @At("RETURN"), cancellable = true)
    private void eden_ld$damageReduction(DamageSource source, float amount, CallbackInfoReturnable<Float> cir) {
        float vanilla = cir.getReturnValueF();
        if ((Object) this instanceof Player player && !player.level().isClientSide()) {
            float reduced = SpellArmor.cap(player, vanilla, DamageReduction.apply(player, source, vanilla));
            float pvp = net.ledok.eden_ld.combat.PvpDamage.apply(player, source, reduced);
            net.ledok.eden_ld.combat.HitTrace.eden(player, vanilla, reduced, pvp);
            cir.setReturnValue(pvp);
        } else if (net.ledok.eden_ld.combat.TargetDummies.reduces((LivingEntity) (Object) this)) {
            // Dummmmmmy's target dummy shows what a mob's hit would do to you: no PvP share.
            float reduced = SpellArmor.cap((LivingEntity) (Object) this, vanilla,
                    DamageReduction.apply((LivingEntity) (Object) this, source, vanilla, false));
            net.ledok.eden_ld.combat.HitTrace.eden((LivingEntity) (Object) this, vanilla, reduced, reduced);
            cir.setReturnValue(reduced);
        } else {
            if ((Object) this instanceof SpellArmor.State state) {
                state.eden_ld$clearArmor();
            }
            net.ledok.eden_ld.combat.HitTrace.eden((LivingEntity) (Object) this, vanilla, vanilla, vanilla);
        }
    }

    @ModifyVariable(method = "heal", at = @At("HEAD"), argsOnly = true)
    private float eden_ld$pvpHealing(float amount) {
        if ((Object) this instanceof Player player && !player.level().isClientSide() && amount > 0
                && CombatTag.millisLeft(player.getUUID()) > 0) {
            return (float) (amount * EdenLD.CONFIG.combat.pvp_healing_received);
        }
        return amount;
    }
}
