package net.ledok.eden_ld.api.combat;

import net.ledok.eden_ld.combat.GreyHealth;
import net.ledok.eden_ld.combat.InFight;
import net.minecraft.world.entity.player.Player;

/**
 * Eden's PvE fight state and Grey Health for other mods (1.3.186). Works on both sides: on the client it answers for
 * the local player only (others are always false / 0).
 */
public final class EdenCombatApi {

    private EdenCombatApi() {
    }

    /**
     * Whether {@code player} is in a fight with mobs: they hurt a mob, a mob hurt them, or a mob is fighting them
     * (Mobs_LD), within the last {@code combat.json fight_window_seconds} (8). Fights between players don't count.
     */
    public static boolean inFight(Player player) {
        return InFight.inFight(player);
    }

    /** The player's grey health in health points (0 when none). */
    public static float greyHealth(Player player) {
        return GreyHealth.grey(player);
    }
}
