package net.ledok.eden_ld.client;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.ledok.eden_ld.combat.Stamina;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * Remnant-style rolls (1.3.166): Combat Roll pushes the player once, so a roll covers 90% of its way in 4 ticks. Here
 * that push is spread over the dodge type's {@code push_ticks}, each tick's share {@code push_decay} times the one
 * before, strongest first. The shares add up to the original push, so the distance stays the same (friction takes the
 * same share of each part); only the speed drops. Client only: the player's client moves them.
 */
public final class RollPush {

    /** The pushes still to come, one per tick (the first was given at once). */
    private static Vec3[] pending = new Vec3[0];
    private static int next;
    /** The first spread push is logged once (to see on TEST that the hook into Combat Roll applies). */
    private static boolean logged;

    private RollPush() {
    }

    public static void register() {
        ClientTickEvents.START_CLIENT_TICK.register(client -> {
            LocalPlayer player = client.player;
            if (next >= pending.length) {
                return;
            }
            if (player == null || !player.isAlive()) {
                clear();
                return;
            }
            player.push(pending[next].x, pending[next].y, pending[next].z);
            next++;
        });
    }

    public static void clear() {
        pending = new Vec3[0];
        next = 0;
    }

    /**
     * Combat Roll's push {@code (x, y, z)}: the part for this tick (the rest queued), or the whole push when the server
     * sent no tuning or the type pushes once.
     */
    public static Vec3 spread(double x, double y, double z) {
        Stamina.Tuning.Entry entry = ClientStamina.active() ? ClientStamina.tuningNow() : null;
        int ticks = entry == null ? 1 : Math.max(1, Math.min(20, entry.pushTicks()));
        if (ticks == 1) {
            clear();
            return new Vec3(x, y, z);
        }
        double decay = Math.max(0.05, Math.min(1.0, entry.pushDecay()));
        if (!logged) {
            logged = true;
            net.ledok.eden_ld.EdenLD.LOGGER.info("[Roll] Combat Roll's push is spread over {} ticks (decay {}).", ticks,
                    decay);
        }
        double total = 0;
        double[] weights = new double[ticks];
        for (int i = 0; i < ticks; i++) {
            weights[i] = Math.pow(decay, i);
            total += weights[i];
        }
        pending = new Vec3[ticks - 1];
        for (int i = 1; i < ticks; i++) {
            double share = weights[i] / total;
            pending[i - 1] = new Vec3(x * share, y * share, z * share);
        }
        next = 0;
        double first = weights[0] / total;
        return new Vec3(x * first, y * first, z * first);
    }
}
