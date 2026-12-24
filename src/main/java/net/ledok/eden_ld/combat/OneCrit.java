package net.ledok.eden_ld.combat;

import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import org.jetbrains.annotations.Nullable;

/**
 * One crit for every attack (Prisms stats, step 2, LeDok 2026-12-24): Critical Strike's chance and damage and Spell
 * Power's critical chance and damage are added up and used for melee, arrows and spells alike.
 * <ul>
 *   <li>Chance in % = {@code critical_strike:chance} + {@code spell_power:critical_chance} − 205 (5% at the start:
 *       105 + 105).</li>
 *   <li>Damage multiplier = ({@code critical_strike:damage} + {@code spell_power:critical_damage} − 150) / 100 (×1.5 at
 *       the start: 150 + 150).</li>
 * </ul>
 * An entity without one of the attributes (mobs have no Critical Strike ones) counts its start value, so a mob's crit is
 * its Spell Power crit alone. The attributes are looked up by id, so nothing here needs the two mods loaded.
 * <p>
 * Hooks: {@code CritLogicMixin} (Critical Strike's melee and arrow roll), {@code SpellPowerCritMixin} (every spell's
 * {@code SpellPower.Result}; also ends mrpg_lib's double count for its fire_ranged, frost_ranged and rage_melee schools)
 * and {@code CritArrowMixin} (vanilla's random bonus of fully drawn arrows is off for players).
 */
public final class OneCrit {

    private static final double CS_CHANCE_START = 105, CS_DAMAGE_START = 150;
    private static final double SP_CHANCE_START = 105, SP_DAMAGE_START = 150;

    private static final ResourceLocation CS_CHANCE = ResourceLocation.parse("critical_strike:chance");
    private static final ResourceLocation CS_DAMAGE = ResourceLocation.parse("critical_strike:damage");
    private static final ResourceLocation SP_CHANCE = ResourceLocation.parse("spell_power:critical_chance");
    private static final ResourceLocation SP_DAMAGE = ResourceLocation.parse("spell_power:critical_damage");

    private OneCrit() {
    }

    /** Crit chance from 0 to 1. */
    public static double chance(LivingEntity entity) {
        return chance(value(entity, CS_CHANCE, CS_CHANCE_START), value(entity, SP_CHANCE, SP_CHANCE_START));
    }

    /** Damage multiplier of a crit, at least 1. */
    public static double multiplier(LivingEntity entity) {
        return multiplier(value(entity, CS_DAMAGE, CS_DAMAGE_START), value(entity, SP_DAMAGE, SP_DAMAGE_START));
    }

    static double chance(double csChance, double spChance) {
        return Math.max(0, Math.min(1, (csChance + spChance - 205) / 100));
    }

    static double multiplier(double csDamage, double spDamage) {
        return Math.max(1, (csDamage + spDamage - 150) / 100);
    }

    /** Rolls a crit for {@code entity}. */
    public static boolean roll(LivingEntity entity) {
        double chance = chance(entity);
        return chance > 0 && entity.getRandom().nextDouble() < chance;
    }

    private static double value(LivingEntity entity, ResourceLocation id, double fallback) {
        Holder<Attribute> attribute = holder(id);
        if (attribute == null || !entity.getAttributes().hasAttribute(attribute)) {
            return fallback;
        }
        return entity.getAttributeValue(attribute);
    }

    private static @Nullable Holder<Attribute> holder(ResourceLocation id) {
        return BuiltInRegistries.ATTRIBUTE.getHolder(id).orElse(null);
    }
}
