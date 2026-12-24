package net.ledok.eden_ld.combat;

import java.util.ArrayDeque;
import java.util.Iterator;

/**
 * One player's grey health ({@link GreyHealth}), as Remnant 2 keeps it ({@code Prisms/remnant-ref/REMNANT-STATUS-AND-GREY.md}):
 * a list of segments, one per remembered hit, oldest first. No Minecraft types, so the rules are unit tested.
 * <ul>
 *   <li>A hit adds {@code share} of the health it took as a new segment, or joins the newest one when it lands less than
 *       {@code mergeTicks} after the previous damage. Only {@code capacity} segments stay: tick segments go first, oldest
 *       first, so damage-over-time ticks never push a hit's grey out (LeDok 2026-12-24; Remnant drops the oldest of any).</li>
 *   <li>A merging tick (Remnant's bleeding and burning) is 100% grey and always joins the newest segment.</li>
 *   <li>A splitting tick (Remnant's corrosion) is a normal hit: {@code share} grey, a new segment.</li>
 *   <li>Every damage restarts the recovery delay.</li>
 *   <li>Any heal uses up grey first, oldest segment first.</li>
 * </ul>
 * Floats are never rounded: relic heals come as many small heals.
 */
public final class GreyPool {

    public enum Kind {
        /** A blow. */
        HIT,
        /** A damage-over-time tick that is all grey and joins the newest segment (bleeding, burning). */
        MERGING_TICK,
        /** A damage-over-time tick that is a hit of its own (corrosion). */
        SPLITTING_TICK
    }

    private final ArrayDeque<float[]> segments = new ArrayDeque<>();
    private long lastDamageTick = Long.MIN_VALUE / 2;

    /** Adds the grey part of {@code lost} health (already taken) at server tick {@code tick}. */
    public void damage(float lost, long tick, Kind kind, int capacity, double share, int mergeTicks) {
        boolean recent = tick - lastDamageTick < mergeTicks;
        lastDamageTick = tick;
        if (lost <= 0 || capacity <= 0) {
            if (capacity <= 0) {
                segments.clear();
            }
            return;
        }
        float grey = kind == Kind.MERGING_TICK ? lost : (float) (lost * Math.max(0, Math.min(1, share)));
        if (grey <= 0) {
            return;
        }
        if (!segments.isEmpty() && (kind == Kind.MERGING_TICK || recent)) {
            segments.peekLast()[0] += grey;
        } else {
            segments.addLast(new float[]{grey, kind == Kind.HIT ? 1 : 0});
        }
        trim(capacity);
    }

    /** Drops segments above {@code capacity}: the oldest tick segment first, then the oldest hit. */
    public void trim(int capacity) {
        while (segments.size() > Math.max(0, capacity)) {
            Iterator<float[]> it = segments.iterator();
            boolean removed = false;
            while (it.hasNext()) {
                if (it.next()[1] == 0) {
                    it.remove();
                    removed = true;
                    break;
                }
            }
            if (!removed) {
                segments.removeFirst();
            }
        }
    }

    /** Uses up {@code healed} health of grey, oldest segment first. */
    public void heal(float healed) {
        float left = healed;
        Iterator<float[]> it = segments.iterator();
        while (left > 0 && it.hasNext()) {
            float[] segment = it.next();
            float used = Math.min(segment[0], left);
            segment[0] -= used;
            left -= used;
            if (segment[0] <= 1.0e-4f) {
                it.remove();
            }
        }
    }

    /** Keeps the total at most {@code room} (missing health): cuts the oldest first. */
    public void cap(float room) {
        float over = total() - Math.max(0, room);
        if (over > 1.0e-4f) {
            heal(over);
        }
    }

    /** Scales every segment (base health changed: half stays half). */
    public void scale(double factor) {
        for (float[] segment : segments) {
            segment[0] *= (float) factor;
        }
    }

    /** Health to give back this tick: {@code perSecond} / 20, from {@code delayTicks} after the last damage, never more than the grey. */
    public float regen(long tick, int delayTicks, float perSecond) {
        if (segments.isEmpty() || tick - lastDamageTick < delayTicks || perSecond <= 0) {
            return 0;
        }
        return Math.min(total(), perSecond / 20f);
    }

    public float total() {
        float sum = 0;
        for (float[] segment : segments) {
            sum += segment[0];
        }
        return sum;
    }

    public int size() {
        return segments.size();
    }

    public boolean isEmpty() {
        return segments.isEmpty();
    }

    public void clear() {
        segments.clear();
        lastDamageTick = Long.MIN_VALUE / 2;
    }
}
