package net.ledok.eden_ld.chat.announce;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.function.DoubleSupplier;

/**
 * The pure rules of the tip timer: which tip comes next (by weight, never the one just posted while another can be
 * picked) and how long until then. {@code random} gives numbers in [0, 1), so tests can pass fixed ones.
 */
public final class AnnouncementPicker {

    private AnnouncementPicker() {
    }

    /**
     * A random pickable tip ({@link AnnouncementsConfig.Message#pickable}), weighted; {@code lastId} is left out when
     * any other tip can be picked. Null when none can.
     */
    @Nullable
    public static AnnouncementsConfig.Message pick(List<AnnouncementsConfig.Message> messages, @Nullable String lastId,
                                                   DoubleSupplier random) {
        List<AnnouncementsConfig.Message> candidates = new ArrayList<>();
        for (AnnouncementsConfig.Message message : messages) {
            if (message.pickable() && candidates.stream().noneMatch(known -> known.id.equals(message.id))) {
                candidates.add(message);
            }
        }
        if (candidates.size() > 1 && lastId != null) {
            candidates.removeIf(message -> message.id.equals(lastId));
        }
        if (candidates.isEmpty()) {
            return null;
        }
        double total = 0;
        for (AnnouncementsConfig.Message message : candidates) {
            total += message.weight;
        }
        double roll = random.getAsDouble() * total;
        for (AnnouncementsConfig.Message message : candidates) {
            roll -= message.weight;
            if (roll < 0) {
                return message;
            }
        }
        return candidates.get(candidates.size() - 1);
    }

    /** Seconds until the next tip: whole seconds from {@code minMinutes} to {@code maxMinutes}, both included. */
    public static int nextDelaySeconds(int minMinutes, int maxMinutes, DoubleSupplier random) {
        int min = Math.max(1, minMinutes) * 60;
        int max = Math.max(min, Math.max(1, maxMinutes) * 60);
        return min + (int) Math.min(max - min, Math.floor(random.getAsDouble() * (max - min + 1)));
    }

    /** "12:05" for 725 seconds ("1:02:03" past an hour). */
    public static String clock(int seconds) {
        int s = Math.max(0, seconds);
        int hours = s / 3600;
        int minutes = s / 60 % 60;
        return hours > 0 ? String.format("%d:%02d:%02d", hours, minutes, s % 60)
                : String.format("%d:%02d", minutes, s % 60);
    }
}
