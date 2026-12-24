package net.ledok.eden_ld.combat;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.ledok.eden_ld.EdenLD;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;

/**
 * Players' base max health from {@code combat.json player_base_health} (1.3.186; 20 = vanilla, 100 = the new season).
 * Checked for every player once a second, so a join, a respawn and {@code /eden reload} all pick it up. When the base
 * changes, health and grey health keep their share (half stays half).
 */
public final class BaseHealth {

    private BaseHealth() {
    }

    public static void initialize() {
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % 20 == 7) {
                applyAll(server);
            }
        });
        EdenLD.LOGGER.info("[Base health] Players' base max health {} (combat.json player_base_health).", base());
    }

    static double base() {
        double base = EdenLD.CONFIG.combat.player_base_health;
        return base >= 1 && base <= 1024 ? base : 20;
    }

    private static void applyAll(MinecraftServer server) {
        double base = base();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            apply(player, base);
        }
    }

    /** Sets the player's max health base to {@code base} when it differs; health and grey keep their share. */
    public static void apply(ServerPlayer player, double base) {
        AttributeInstance instance = player.getAttribute(Attributes.MAX_HEALTH);
        if (instance == null || Math.abs(instance.getBaseValue() - base) < 1.0e-6) {
            return;
        }
        float oldMax = player.getMaxHealth();
        float health = player.getHealth();
        instance.setBaseValue(base);
        float newMax = player.getMaxHealth();
        if (oldMax > 0 && player.isAlive()) {
            player.setHealth(keepShare(health, oldMax, newMax));
            GreyHealth.scale(player, newMax / (double) oldMax);
        }
    }

    /** The health a player keeps when max health goes from {@code oldMax} to {@code newMax} (same share). */
    static float keepShare(float health, float oldMax, float newMax) {
        return oldMax <= 0 ? health : Math.min(newMax, health * newMax / oldMax);
    }
}
