package net.ledok.eden_ld.mixin.compat.crit;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import net.ledok.eden_ld.combat.OneCrit;
import net.minecraft.world.entity.LivingEntity;
import net.spell_power.api.SpellPower;
import net.spell_power.api.SpellSchool;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Every spell school's crit is the one crit ({@link OneCrit}). The only reader of the schools' crit sources is
 * {@code getSpellPower}, so replacing its result also ends mrpg_lib's double count (its fire_ranged, frost_ranged and
 * rage_melee schools register Critical Strike's sources twice). Schools without any crit today (the health school's
 * heals, LeDok 2026-12-24: heals don't crit) stay without one. A spell's own crit bonuses and Frozen Solid's are added
 * later by Spell Engine, on top, as before.
 */
@Pseudo
@Mixin(value = SpellPower.class, remap = false)
abstract class SpellPowerCritMixin {

    @ModifyReturnValue(method = "getSpellPower", at = @At("RETURN"))
    private static SpellPower.Result eden_ld$oneCrit(SpellPower.Result result, SpellSchool school, LivingEntity entity) {
        if (result == null || !(result.criticalChance() > 0)) {
            return result;
        }
        return new SpellPower.Result(result.school(), result.baseValue(), OneCrit.chance(entity),
                OneCrit.multiplier(entity));
    }
}
