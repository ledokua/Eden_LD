package net.ledok.eden_ld.api.client;

import net.ledok.eden_ld.client.freecursor.FreeCursorController;

/**
 * Eden's free cursor (1.3.147): while the player holds (or toggles) its key — Left Alt by default, «Eden LD» in
 * Controls — the mouse is released in the game with no screen open. Movement keys keep working; the camera stops; every
 * click goes to the {@link ClickLayer} instead of the game. Client only, render thread.
 */
public final class FreeCursor {

    private FreeCursor() {
    }

    /** Whether the cursor is free right now (clicks go to the {@link ClickLayer}). */
    public static boolean isActive() {
        return FreeCursorController.active();
    }

    /** Whether the player has the feature on at all (Hub → ⚙ → Shortcuts). */
    public static boolean isEnabled() {
        return FreeCursorController.enabled();
    }

    /** The cursor's x in GUI-scaled pixels. */
    public static double mouseX() {
        return FreeCursorController.mouseX();
    }

    /** The cursor's y in GUI-scaled pixels. */
    public static double mouseY() {
        return FreeCursorController.mouseY();
    }
}
