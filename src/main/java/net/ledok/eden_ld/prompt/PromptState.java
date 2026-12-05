package net.ledok.eden_ld.prompt;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;

/**
 * The server's record of which click prompts each player sees, and the press rate limit (1.3.148). Plain code (no game
 * classes) so it is unit-tested; one thread (the server's).
 *
 * @param <K> a prompt's id
 * @param <P> the prompt as last sent
 */
public final class PromptState<K, P> {

    /** What {@link #put} did: a new prompt, a changed one (sent again, updated in place), or the same (nothing to send). */
    public enum Change { NEW, UPDATED, SAME }

    private final Map<UUID, LinkedHashMap<K, P>> shown = new HashMap<>();
    private final Map<UUID, Long> lastPress = new HashMap<>();
    private final long minPressGapMs;

    public PromptState(long minPressGapMs) {
        this.minPressGapMs = minPressGapMs;
    }

    /** Records the prompt as shown to the player; an id already shown keeps its place in the stack. */
    public Change put(UUID player, K id, P prompt) {
        LinkedHashMap<K, P> prompts = shown.computeIfAbsent(player, uuid -> new LinkedHashMap<>());
        P before = prompts.put(id, prompt);
        if (before == null) {
            return Change.NEW;
        }
        return Objects.equals(before, prompt) ? Change.SAME : Change.UPDATED;
    }

    /** The prompt shown to the player under that id, or null. */
    public P get(UUID player, K id) {
        Map<K, P> prompts = shown.get(player);
        return prompts == null ? null : prompts.get(id);
    }

    /** The player's shown prompts, oldest first. */
    public List<P> all(UUID player) {
        Map<K, P> prompts = shown.get(player);
        return prompts == null ? List.of() : List.copyOf(prompts.values());
    }

    /** Takes one prompt off; true when it was shown. */
    public boolean remove(UUID player, K id) {
        Map<K, P> prompts = shown.get(player);
        if (prompts == null || prompts.remove(id) == null) {
            return false;
        }
        if (prompts.isEmpty()) {
            shown.remove(player);
        }
        return true;
    }

    /** Takes every prompt off; true when any was shown. */
    public boolean clear(UUID player) {
        Map<K, P> prompts = shown.remove(player);
        return prompts != null && !prompts.isEmpty();
    }

    /** The player left: their prompts and press time go. */
    public void forget(UUID player) {
        shown.remove(player);
        lastPress.remove(player);
    }

    /** Everyone's state goes (the server stopped). */
    public void reset() {
        shown.clear();
        lastPress.clear();
    }

    /**
     * Whether a press at {@code nowMs} gets through the rate limit (at most one per {@code minPressGapMs} per player); a
     * press that gets through counts, a refused one doesn't.
     */
    public boolean tryPress(UUID player, long nowMs) {
        Long last = lastPress.get(player);
        if (last != null && nowMs - last < minPressGapMs && nowMs >= last) {
            return false;
        }
        lastPress.put(player, nowMs);
        return true;
    }
}
