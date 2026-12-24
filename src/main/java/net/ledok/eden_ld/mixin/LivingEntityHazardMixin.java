package net.ledok.eden_ld.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.WrapWithCondition;
import com.llamalad7.mixinextras.sugar.Local;
import net.ledok.eden_ld.combat.SpellArmor;
import net.ledok.eden_ld.world.Hazards;
import net.minecraft.core.Holder;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyVariable;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hazards scale with health ({@link Hazards}): the damage a hazard deals is set as it arrives, armor leaves
 * it alone (unless its rule says {@code "armor": true}), and enchantments and effects still reduce it. Also remembers what the PvP rule needs: whether
 * another player set this one alight, or gave them their poison or wither.
 */
@Mixin(LivingEntity.class)
public abstract class LivingEntityHazardMixin implements Hazards.HazardState, SpellArmor.State {

    @Unique
    private boolean eden_ld$pvpFire;
    @Unique
    private boolean eden_ld$pvpPoison;
    @Unique
    private boolean eden_ld$pvpWither;
    /** Work order A2 (1.3.177): what the armor step saw this hit, for {@link SpellArmor}. */
    @Unique
    private float eden_ld$armorIn;
    @Unique
    private boolean eden_ld$armorApplied;
    @Unique
    private boolean eden_ld$spellArmor;

    @ModifyVariable(method = "hurt", at = @At("HEAD"), argsOnly = true)
    private float eden_ld$hazardDamage(float amount, @Local(argsOnly = true) DamageSource source) {
        float scaled = Hazards.scale((LivingEntity) (Object) this, source, amount);
        // Corroded (1.3.187): +10% damage taken.
        scaled = net.ledok.eden_ld.combat.PlayerStatuses.taken((LivingEntity) (Object) this, scaled);
        // Damage trace (1.3.176): starts here, where the hit arrives, before anything changes it but our own rule.
        net.ledok.eden_ld.combat.HitTrace.begin((LivingEntity) (Object) this, source, amount, scaled);
        return scaled;
    }

    /**
     * Armor doesn't reduce hazards (nor wears down from them): a 90%-armor tank can't sit in lava. A rule with
     * {@code "armor": true} (falls, 1.3.123) goes through armor like an ordinary hit instead, also where vanilla lets the
     * type through armor: the armor wears and absorbs as vanilla's own path does for other damage.
     * <p>
     * Review finding 56: this changes vanilla's own "bypasses armor" check instead of replacing the method, so the rest of
     * its body still runs for armor-flagged hazards: {@code hurtArmor}, then the {@code CombatRules} call that Effective
     * Armor Formula redirects (its curve, not vanilla's), and the hooks other mods put there (Aquamirae's armor, Arenas'
     * blocked-by-armor stats).
     */
    @ModifyExpressionValue(method = "getDamageAfterArmorAbsorb", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/damagesource/DamageSource;is(Lnet/minecraft/tags/TagKey;)Z"))
    private boolean eden_ld$hazardArmor(boolean bypassesArmor, @Local(argsOnly = true) DamageSource source) {
        LivingEntity self = (LivingEntity) (Object) this;
        boolean ignores = Hazards.ignoresArmor(self, source);
        boolean bypass = ignores || bypassesArmor && !Hazards.armorReduces(self, source);
        // Work order A2 (1.3.177, spells_meet_armor): a direct spell hit on a player or target dummy goes through armor.
        if (bypass && !ignores && SpellArmor.meetsArmor(self, source)) {
            bypass = false;
            eden_ld$spellArmor = true;
        }
        eden_ld$armorApplied = !bypass;
        net.ledok.eden_ld.combat.HitTrace.armorBypassed(self, bypass);
        return bypass;
    }

    @Inject(method = "getDamageAfterArmorAbsorb", at = @At("HEAD"))
    private void eden_ld$armorStart(DamageSource source, float amount, CallbackInfoReturnable<Float> cir) {
        eden_ld$armorIn = amount;
        eden_ld$armorApplied = false;
        eden_ld$spellArmor = false;
    }

    /** Spell hits that meet armor don't wear it down unless {@code spell_armor_wears} (beams hit many times a second). */
    @WrapWithCondition(method = "getDamageAfterArmorAbsorb", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/entity/LivingEntity;hurtArmor(Lnet/minecraft/world/damagesource/DamageSource;F)V"))
    private boolean eden_ld$spellArmorWear(LivingEntity self, DamageSource source, float amount) {
        return !eden_ld$spellArmor || SpellArmor.wears();
    }

    /** Armor's PvP share ({@code armor_pvp_share}, 1.3.177): only part of armor's reduction works against a player's hit. */
    @Inject(method = "getDamageAfterArmorAbsorb", at = @At("RETURN"), cancellable = true)
    private void eden_ld$armorPvpShare(DamageSource source, float amount, CallbackInfoReturnable<Float> cir) {
        if (eden_ld$armorApplied) {
            float out = cir.getReturnValueF();
            float shared = SpellArmor.pvpShare((LivingEntity) (Object) this, source, amount, out);
            if (shared != out) {
                cir.setReturnValue(shared);
            }
        }
    }

    @Override
    public float eden_ld$armorIn() {
        return eden_ld$armorIn;
    }

    @Override
    public boolean eden_ld$armorApplied() {
        return eden_ld$armorApplied;
    }

    @Override
    public boolean eden_ld$spellArmor() {
        return eden_ld$spellArmor;
    }

    @Override
    public void eden_ld$clearArmor() {
        eden_ld$armorApplied = false;
        eden_ld$spellArmor = false;
    }

    @Inject(method = "addEffect(Lnet/minecraft/world/effect/MobEffectInstance;Lnet/minecraft/world/entity/Entity;)Z",
            at = @At("RETURN"))
    private void eden_ld$effectSource(MobEffectInstance instance, @Nullable Entity source, CallbackInfoReturnable<Boolean> cir) {
        if (!cir.getReturnValueZ()) {
            return;
        }
        Player player = Hazards.playerBehind(source);
        boolean byOtherPlayer = player != null && player != (Object) this;
        MobEffect effect = instance.getEffect().value();
        if (effect == MobEffects.POISON.value()) {
            eden_ld$pvpPoison = byOtherPlayer;
        } else if (effect == MobEffects.WITHER.value()) {
            eden_ld$pvpWither = byOtherPlayer;
        }
    }

    @Override
    public boolean eden_ld$pvpFire() {
        return eden_ld$pvpFire;
    }

    @Override
    public void eden_ld$setPvpFire(boolean pvp) {
        eden_ld$pvpFire = pvp;
    }

    @Override
    public boolean eden_ld$pvpEffect(Holder<MobEffect> effect) {
        MobEffect value = effect.value();
        return value == MobEffects.POISON.value() ? eden_ld$pvpPoison : value == MobEffects.WITHER.value() && eden_ld$pvpWither;
    }
}
