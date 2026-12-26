package net.ledok.eden_ld.combat;

import com.mojang.serialization.Codec;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.resources.ResourceLocation;
import net.ledok.eden_ld.EdenLD;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.Attributes;

/**
 * Players' base max health from {@code combat.json player_base_health} (1.3.186; 20 = vanilla, 100 = the new season).
 * Set once per player (1.3.188, LeDok: "Can't eden_LD use mixin to set hp once?"): Eden remembers the number it last
 * applied to each player ({@code eden_ld:applied_base_health}, saved with the player) and sets the base only when the
 * config differs from it, so a staff member's {@code /attribute ... max_health base set} stays, also after rejoining.
 * A config change still reaches everybody (checked once a second, cheap: one number). A respawn keeps both: vanilla's
 * {@code ServerPlayer#restoreFrom} copies base values after a death too, and the saved number is copied on death. When
 * the base changes, health and grey health keep their share (half stays half).
 */
public final class BaseHealth {

    /** The base Eden last set on this player; absent = never (everybody before 1.3.188: the config is applied once). */
    private static final AttachmentType<Double> APPLIED = AttachmentRegistry.<Double>builder()
            .persistent(Codec.DOUBLE)
            .copyOnDeath()
            .buildAndRegister(ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, "applied_base_health"));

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
            Double applied = player.getAttached(APPLIED);
            if (applied == null || Math.abs(applied - base) >= 1.0e-6) {
                apply(player, base);
                player.setAttached(APPLIED, base);
            }
        }
    }

    /** The player's own base max health (the config's, or what staff set by hand). */
    static double baseOf(ServerPlayer player) {
        AttributeInstance instance = player.getAttribute(Attributes.MAX_HEALTH);
        return instance == null ? base() : instance.getBaseValue();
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
