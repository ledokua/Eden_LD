package net.ledok.eden_ld.hub.title;

import net.ledok.eden_ld.hub.wardrobe.PlayerWardrobe;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.function.Predicate;

/**
 * The rules for a player's titles (plan 2026-11-27): one shown ("active") title or none, up to a limit of passive
 * slots, and never one title in both. Plain Java on {@link PlayerWardrobe.Titles}, so the rules are unit-tested
 * without a game; {@code defined} says whether a title's definition is loaded (a title whose definition is gone stays
 * owned, but is neither shown nor applied, and doesn't use a slot).
 */
public final class TitleSlots {

    /** Passive slots without the LuckPerms meta {@code eden_ld.title_passive_slots}. */
    public static final int DEFAULT_PASSIVE_SLOTS = 5;
    /** The most a meta value can give: far more than any title list, and a bound on what a client is sent. */
    public static final int MAX_PASSIVE_SLOTS = 64;

    /** What a pick did. */
    public enum Result {
        CHANGED, UNCHANGED, NOT_OWNED, UNKNOWN, NO_SLOT, IS_ACTIVE,
        /** Refused before any rule: the player's wardrobe can't be saved this session (set by {@code Titles}). */
        UNSAVED
    }

    private TitleSlots() {
    }

    /** The slot count from the meta value: the default without one, else clamped to 0–{@link #MAX_PASSIVE_SLOTS}. */
    public static int limit(OptionalInt meta) {
        return meta.isPresent() ? Math.max(0, Math.min(MAX_PASSIVE_SLOTS, meta.getAsInt())) : DEFAULT_PASSIVE_SLOTS;
    }

    /**
     * Shows {@code id} ("" = no title). A title in a passive slot moves out of it (it can't be both). Refused when the
     * player doesn't own it or its definition isn't loaded.
     */
    public static Result setActive(PlayerWardrobe.Titles titles, String id, Predicate<String> defined) {
        String value = id == null ? "" : id;
        if (!value.isEmpty()) {
            if (!titles.owned().contains(value)) {
                return Result.NOT_OWNED;
            }
            if (!defined.test(value)) {
                return Result.UNKNOWN;
            }
        }
        boolean changed = titles.passive().remove(value);
        changed |= titles.setActive(value);
        return changed ? Result.CHANGED : Result.UNCHANGED;
    }

    /**
     * Puts {@code id} into a passive slot ({@code on}) or takes it out. In: refused when not owned, not defined, the
     * shown title, or no slot is free ({@link #used} already at {@code limit}).
     */
    public static Result setPassive(PlayerWardrobe.Titles titles, String id, boolean on, int limit,
                                    Predicate<String> defined) {
        if (!on) {
            return titles.passive().remove(id) ? Result.CHANGED : Result.UNCHANGED;
        }
        if (!titles.owned().contains(id)) {
            return Result.NOT_OWNED;
        }
        if (!defined.test(id)) {
            return Result.UNKNOWN;
        }
        if (id.equals(titles.active())) {
            return Result.IS_ACTIVE;
        }
        if (titles.passive().contains(id)) {
            return Result.UNCHANGED;
        }
        if (used(titles, defined) >= limit) {
            return Result.NO_SLOT;
        }
        titles.passive().add(id);
        return Result.CHANGED;
    }

    /** Slots in use: passive titles that are owned, defined and not the shown one. */
    public static int used(PlayerWardrobe.Titles titles, Predicate<String> defined) {
        int used = 0;
        for (String id : titles.passive()) {
            if (counts(titles, id, defined)) {
                used++;
            }
        }
        return used;
    }

    /**
     * The passive titles whose effects apply: owned, defined, not shown, in slot order, at most {@code limit} — a
     * player whose limit dropped (Prime ended) keeps the extra titles listed but only the first ones work, and they
     * come back with the limit.
     */
    public static List<String> effectivePassive(PlayerWardrobe.Titles titles, int limit, Predicate<String> defined) {
        List<String> effective = new ArrayList<>();
        for (String id : titles.passive()) {
            if (effective.size() >= limit) {
                break;
            }
            if (counts(titles, id, defined)) {
                effective.add(id);
            }
        }
        return effective;
    }

    /** The shown title: the active one while owned and defined, else "". */
    public static String shown(PlayerWardrobe.Titles titles, Predicate<String> defined) {
        String active = titles.active();
        return !active.isEmpty() && titles.owned().contains(active) && defined.test(active) ? active : "";
    }

    /** Takes a title away: not owned, not shown, out of its slot, not waiting to be announced. True when it was owned. */
    public static boolean take(PlayerWardrobe.Titles titles, String id) {
        boolean owned = titles.setOwned(id, false);
        if (id.equals(titles.active())) {
            titles.setActive("");
        }
        titles.passive().remove(id);
        titles.unseen().remove(id);
        return owned;
    }

    private static boolean counts(PlayerWardrobe.Titles titles, String id, Predicate<String> defined) {
        return titles.owned().contains(id) && defined.test(id) && !id.equals(titles.active());
    }
}
