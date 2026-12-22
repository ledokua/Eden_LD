package net.ledok.eden_ld.combat;

import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.world.Hazards;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;

/**
 * Armor rules of work order A2 (1.3.177, LeDok 2026-12-22), each behind its own {@code combat.json} switch, all off by
 * default: spells meet player armor ({@code spells_meet_armor}), armor's PvP share ({@code armor_pvp_share}) and the
 * shared defense limit ({@code defense_cap}). The armor curve itself stays Effective Armor Formula's.
 */
public final class SpellArmor {

    /** The spell damage types that meet armor when {@code spells_meet_armor} is on (the Spell Power schools). */
    public static final TagKey<DamageType> SPELLS = TagKey.create(Registries.DAMAGE_TYPE,
            ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, "armor_affected_spells"));

    /** What the armor/cap rules remember about the hit being taken (on the entity, reset as each hit arrives). */
    public interface State {
        /** The amount entering the armor step. */
        float eden_ld$armorIn();

        /** Armor reduced this hit (it didn't bypass armor). */
        boolean eden_ld$armorApplied();

        /** This hit is a spell that meets armor only because of {@code spells_meet_armor}. */
        boolean eden_ld$spellArmor();

        /** Forgets the hit (after the shared limit used it), so a later lone magic-absorb call can't reuse it. */
        void eden_ld$clearArmor();
    }

    private SpellArmor() {
    }

    /**
     * Whether a hit whose type bypasses armor goes through it anyway: a direct spell hit (not an effect tick) on a
     * player or a target dummy, with {@code spells_meet_armor} on. Hazards are checked before this and stay as they are.
     */
    public static boolean meetsArmor(LivingEntity target, DamageSource source) {
        return EdenLD.CONFIG.combat.spells_meet_armor && !target.level().isClientSide()
                && (target instanceof Player || TargetDummies.isDummy(target))
                && Hazards.tick() == null && source.is(SPELLS);
    }

    /** Whether a spell hit that meets armor also wears it down ({@code spell_armor_wears}). */
    public static boolean wears() {
        return EdenLD.CONFIG.combat.spell_armor_wears;
    }

    /**
     * The armor step's result with only {@code armor_pvp_share} of armor's reduction against another player's hit
     * (players only; the target dummy shows a mob's hit). {@code in}: the amount before armor, {@code out}: after.
     */
    public static float pvpShare(LivingEntity target, DamageSource source, float in, float out) {
        double share = EdenLD.CONFIG.combat.armor_pvp_share;
        if (!(target instanceof Player) || !(share >= 0 && share < 1) || out >= in
                || !(source.getEntity() instanceof Player attacker) || attacker == target) {
            return out;
        }
        return (float) (in - (in - out) * share);
    }

    /**
     * The shared limit ({@code defense_cap}, percent): after armor, Resistance, enchantments and damage reduction, at
     * least {@code 100 − cap}% of what entered armor gets through. Only for hits that went through armor; a Resistance
     * (or other effect) that blocked the hit completely ({@code vanilla} 0) is left alone.
     */
    public static float cap(LivingEntity target, float vanilla, float reduced) {
        double cap = EdenLD.CONFIG.combat.defense_cap;
        if (!(target instanceof State state)) {
            return reduced;
        }
        if (!(cap > 0 && cap < 100) || vanilla <= 0 || !state.eden_ld$armorApplied()) {
            state.eden_ld$clearArmor();
            return reduced;
        }
        float floor = (float) (state.eden_ld$armorIn() * (1 - cap / 100.0));
        state.eden_ld$clearArmor();
        return Math.max(reduced, floor);
    }
}
