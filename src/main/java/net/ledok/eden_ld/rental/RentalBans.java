package net.ledok.eden_ld.rental;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The picker's preset filter and the ban step's checks (1.3.159), plain code without the game (unit tested).
 */
public final class RentalBans {

    /** The most bans one ban step can ask for (the client can't show more than the kits anyway). */
    public static final int MAX_BANS = 16;

    private RentalBans() {
    }

    /**
     * The presets a call shows: {@code presets} in their own order, only those in {@code allowed}; a null or empty
     * {@code allowed} keeps them all.
     */
    public static List<String> filterAllowed(List<String> presets, @Nullable Collection<String> allowed) {
        if (allowed == null || allowed.isEmpty()) {
            return List.copyOf(presets);
        }
        Set<String> keep = Set.copyOf(allowed.stream().filter(s -> s != null && !s.isBlank()).toList());
        if (keep.isEmpty()) {
            return List.copyOf(presets);
        }
        return presets.stream().filter(keep::contains).toList();
    }

    /** How many bans a request may ask for: 0..min(MAX_BANS, kits shown). */
    public static int clampBans(int bans, int kits) {
        return Math.max(0, Math.min(Math.min(bans, MAX_BANS), kits));
    }

    /**
     * The bans a player sent, checked against what the ban step showed: ids it didn't show are dropped, the same id
     * twice counts once, and only the first {@code max} are kept. Empty: no bans (skipped).
     */
    public static List<String> validate(List<String> shown, @Nullable List<String> sent, int max) {
        if (sent == null || sent.isEmpty() || max <= 0) {
            return List.of();
        }
        Set<String> out = new LinkedHashSet<>();
        for (String id : sent) {
            if (out.size() >= max) {
                break;
            }
            if (id != null && shown.contains(id)) {
                out.add(id);
            }
        }
        return new ArrayList<>(out);
    }
}
