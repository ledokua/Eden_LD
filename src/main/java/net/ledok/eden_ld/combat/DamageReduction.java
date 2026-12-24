package net.ledok.eden_ld.combat;

import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.config.EdenConfig;
import net.ledok.eden_ld.world.Hazards;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.RangedAttribute;
import net.minecraft.world.entity.player.Player;

/**
 * Damage reduction ({@code Balance/COMBAT-REWORK.md}): {@code eden_ld:damage_reduction}, in percent, lowers every hit a
 * player takes, spells included. The RPG Series armor sets carry it in their equipment configs instead of armor points;
 * any armor points a player still has work as before on top (physical only). Capped ({@code combat.json}
 * {@code damage_reduction_cap}), only part of it against other players ({@code damage_reduction_pvp_share}), and none
 * against hazards (they scale with health, {@link Hazards}) or the types in {@code damage_reduction_exempt}, except what
 * {@code damage_reduction_applies_to} names (burning, wither, poison and bleeding ticks by default).
 */
public final class DamageReduction {

    public static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, "damage_reduction");
    /** Registered with vanilla's attributes ({@code AttributesRegisterMixin}), before the class mods read their configs. */
    public static Holder<Attribute> ATTRIBUTE;

    private DamageReduction() {
    }

    /** From vanilla's {@code Attributes} static init, so it exists before any mod builds its armor. */
    public static void register() {
        if (ATTRIBUTE == null) {
            ATTRIBUTE = Registry.registerForHolder(BuiltInRegistries.ATTRIBUTE, ID,
                    new RangedAttribute("attribute.name.eden_ld.damage_reduction", 0.0, 0.0, 100.0).setSyncable(true));
        }
    }

    /** What reaches {@code player} of {@code amount} (after armor, effects and enchantments). */
    public static float apply(Player player, DamageSource source, float amount) {
        return apply(player, source, amount, true);
    }

    /**
     * What reaches {@code target} of {@code amount}. {@code pvpShare}: hits from another player get only
     * {@code damage_reduction_pvp_share} of it — off for the target dummy, which shows what a mob's hit would do.
     */
    public static float apply(net.minecraft.world.entity.LivingEntity target, DamageSource source, float amount,
                              boolean pvpShare) {
        if (ATTRIBUTE == null || amount <= 0 || !target.getAttributes().hasAttribute(ATTRIBUTE)) {
            return amount;
        }
        // Prisms stats (step 1): melee or ranged reduction adds to the rest before the cap.
        double percent = target.getAttributeValue(ATTRIBUTE) + armorShare(target) + PlayerStats.reduction(target, source);
        if (percent <= 0) {
            return amount;
        }
        if (exempt(target, source)) {
            HitTrace.dr(target, percent, 0, true);
            return amount;
        }
        double attribute = percent;
        EdenConfig.Combat config = EdenLD.CONFIG.combat;
        // Audit L-25: hand-edited values outside cap 0..100 or share 0..1 would turn the multiplier negative (a heal)
        // or above 1; clamped here, where they are used, so a /reload can't bring them back.
        percent = Math.min(percent, clamp(config.damage_reduction_cap, 100.0));
        if (pvpShare && source.getEntity() instanceof Player attacker && attacker != target) {
            percent *= clamp(config.damage_reduction_pvp_share, 1.0);
        }
        HitTrace.dr(target, attribute, percent, false);
        return (float) (amount * (1.0 - percent / 100.0));
    }

    /**
     * Armor's reduction in percent for a hit that skipped armor ({@code armor_counts_as_reduction}, 1.3.177): converted
     * sets carry armor instead of DR, and this keeps burning, poison, bleeding... reduced as they were. 0 when the hit
     * went through armor (no double count), when off, or without armor.
     */
    private static double armorShare(net.minecraft.world.entity.LivingEntity target) {
        EdenConfig.Combat config = EdenLD.CONFIG.combat;
        if (!config.armor_counts_as_reduction || !(config.armor_curve_constant > 0)
                || target instanceof SpellArmor.State state && state.eden_ld$armorApplied()) {
            return 0;
        }
        double armor = armorPoints(target);
        return armor <= 0 ? 0 : Math.min(90.0, 100.0 * armor / (armor + config.armor_curve_constant));
    }

    /**
     * Armor points with their fractions (Prisms stats, with Effective Armor Formula 1.1.1): the armor attribute itself,
     * not {@code getArmorValue()}, which cuts 10.5 to 10. A value a hair off a whole number snaps to it, like
     * {@code ArmorValueMixin}'s tolerance (1.3.178): Shatter's 70 × 0.7 = 48.99999 counts as 49.
     */
    public static double armorPoints(net.minecraft.world.entity.LivingEntity target) {
        if (!target.getAttributes().hasAttribute(net.minecraft.world.entity.ai.attributes.Attributes.ARMOR)) {
            return 0;
        }
        return snap(target.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.ARMOR));
    }

    /** {@code armor}, snapped to the nearest whole number when within 0.001 of it; never below 0. */
    static double snap(double armor) {
        if (!(armor > 0)) {
            return 0;
        }
        double whole = Math.rint(armor);
        return Math.abs(armor - whole) < 0.001 ? whole : armor;
    }

    /** {@code value} within 0..{@code max}; 0 for NaN. */
    private static double clamp(double value, double max) {
        return value > 0 ? Math.min(value, max) : 0;
    }

    private static boolean exempt(net.minecraft.world.entity.LivingEntity target, DamageSource source) {
        java.util.List<String> appliesTo = EdenLD.CONFIG.combat.damage_reduction_applies_to;
        // An effect's tick (poison, bleeding) goes by the effect, whatever its damage type.
        String tick = Hazards.tick();
        if (tick != null) {
            return appliesTo == null || !appliesTo.contains(tick);
        }
        ResourceKey<DamageType> type = source.typeHolder().unwrapKey().orElse(null);
        String id = type == null ? null : type.location().toString();
        if (id != null && appliesTo != null && appliesTo.contains(id)) {
            return false;
        }
        if (Hazards.vanillaHere(target, source)) {
            // Vanilla's rule for armor (1.3.151): fire and lava are reduced like any hit, falls aren't.
            return source.is(net.minecraft.tags.DamageTypeTags.BYPASSES_ARMOR);
        }
        if (Hazards.ignoresArmor(target, source)) {
            return true;
        }
        return id != null && EdenLD.CONFIG.combat.damage_reduction_exempt.contains(id);
    }
}
