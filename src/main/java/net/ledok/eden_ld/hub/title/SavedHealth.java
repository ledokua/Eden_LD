package net.ledok.eden_ld.hub.title;

/**
 * The health a player's save file held, before the load cut it to their max health (Eden 1.3.134). Title effects are
 * transient modifiers that go on only once the wardrobe file is read, after the player data is loaded: a title raising
 * {@code generic.max_health} would otherwise cost the health above the base max at every login. Implemented on
 * {@code ServerPlayer} by a mixin; {@link Titles} reads it once, at the first title apply after the login.
 */
public interface SavedHealth {

    /** The saved health and the health right after the load, then forgotten; null when there is none (taken already). */
    @org.jetbrains.annotations.Nullable
    float[] eden_ld$takeSavedHealth();
}
