package net.ledok.eden_ld.combat;

import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.compat.duels.DuelsHook;
import net.ledok.eden_ld.config.EdenConfig;
import net.ledok.eden_ld.world.Hazards;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.player.Player;

/**
 * Open-world PvP damage ({@code combat.json} {@code pvp_damage_multiplier}, 1.3.158, LeDok 2026-12-11): a hit from
 * another player's side (the player, their projectiles, spells, pets and summons, and burning/poison/wither/bleed that
 * player caused, as {@link Hazards#fromOtherPlayer} judges it) deals only this share. Applied after armor and the
 * damage reduction (whose PvP share comes first; both multiply, so the order doesn't change the result). Full damage
 * in duels and in {@code pvp_damage_full_dimensions} (Arenas runs, the PvP dimension). Self-damage and mobs: unchanged.
 */
public final class PvpDamage {

    private PvpDamage() {
    }

    public static float apply(Player victim, DamageSource source, float amount) {
        EdenConfig.Combat config = EdenLD.CONFIG.combat;
        double multiplier = config.pvp_damage_multiplier;
        if (amount <= 0 || multiplier >= 1 || multiplier < 0 || !Hazards.fromOtherPlayer(victim, source)) {
            return amount;
        }
        if (config.pvp_damage_full_dimensions != null
                && config.pvp_damage_full_dimensions.contains(victim.level().dimension().location().toString())) {
            return amount;
        }
        if (DuelsHook.inMatch(victim.getUUID())) {
            return amount;
        }
        return (float) (amount * multiplier);
    }
}
