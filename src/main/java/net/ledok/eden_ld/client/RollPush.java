package net.ledok.eden_ld.client;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.ledok.eden_ld.combat.Stamina;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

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
    /**
     * The player and level the pushes are for, and where the player was last tick (audit L-23): a respawn or a level
     * change makes a new player or level, a teleport moves the player farther than any push, and a mount takes over
     * movement; each drops what is left.
     */
    @Nullable
    private static LocalPlayer owner;
    @Nullable
    private static Level ownerLevel;
    @Nullable
    private static Vec3 lastPos;
    /** A move this far (squared, blocks) in one tick is a teleport, not a roll. */
    private static final double TELEPORT_DISTANCE_SQR = 8.0 * 8.0;
    /** The first spread push is logged once (to see on TEST that the hook into Combat Roll applies). */
    private static boolean logged;

    private RollPush() {
    }

    public static void register() {
        ClientTickEvents.START_CLIENT_TICK.register(client -> {
            if (next >= pending.length) {
                return;
            }
            // Audit L-23: a paused singleplayer game keeps the rest for when it goes on.
            if (client.isPaused()) {
                return;
            }
            LocalPlayer player = client.player;
            if (player == null || !player.isAlive() || player != owner || client.level != ownerLevel
                    || player.isPassenger() || player.isSpectator()
                    || (lastPos != null && player.position().distanceToSqr(lastPos) > TELEPORT_DISTANCE_SQR)) {
                clear();
                return;
            }
            Vec3 push = pending[next];
            pending[next] = null;
            next++;
            player.push(push.x, push.y, push.z);
            lastPos = player.position();
        });
    }

    public static void clear() {
        pending = new Vec3[0];
        next = 0;
        owner = null;
        ownerLevel = null;
        lastPos = null;
    }

    /**
     * Combat Roll's push {@code (x, y, z)}: the part for this tick (the rest queued), or the whole push when the server
     * sent no tuning or the type pushes once.
     */
    public static Vec3 spread(double x, double y, double z) {
        Stamina.Tuning.Entry entry = ClientStamina.active() ? ClientStamina.tuningNow() : null;
        LocalPlayer player = Minecraft.getInstance().player;
        // eden_ld:roll_speed (Prisms stats): the same push over fewer ticks, so the same distance in less time.
        int ticks = entry == null ? 1 : Math.max(1, Math.min(20,
                player == null ? entry.pushTicks() : net.ledok.eden_ld.combat.PlayerStats.rollPushTicks(player, entry.pushTicks())));
        if (ticks == 1 || player == null || !Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) {
            clear();
            return new Vec3(x, y, z);
        }
        // Audit L-23: a NaN or infinite decay from the server would turn every share into NaN; push evenly instead.
        double rawDecay = entry.pushDecay();
        double decay = Double.isFinite(rawDecay) ? Math.max(0.05, Math.min(1.0, rawDecay)) : 1.0;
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
        // Audit L-23: a roll still spreading keeps its remaining parts (added to the same ticks of the new roll's), so
        // a quick second roll no longer cuts the first one short.
        boolean carry = player == owner && Minecraft.getInstance().level == ownerLevel;
        int left = carry ? pending.length - next : 0;
        Vec3[] merged = new Vec3[Math.max(ticks - 1, left)];
        for (int i = 0; i < merged.length; i++) {
            Vec3 part = i + 1 < ticks ? new Vec3(x * weights[i + 1] / total, y * weights[i + 1] / total,
                    z * weights[i + 1] / total) : Vec3.ZERO;
            merged[i] = i < left ? part.add(pending[next + i]) : part;
        }
        pending = merged;
        next = 0;
        owner = player;
        ownerLevel = Minecraft.getInstance().level;
        lastPos = player.position();
        double first = weights[0] / total;
        return new Vec3(x * first, y * first, z * first);
    }
}
