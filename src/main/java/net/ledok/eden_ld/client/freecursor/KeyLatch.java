package net.ledok.eden_ld.client.freecursor;

/**
 * The free-cursor key's on/off logic, apart from the game (unit-tested): fed the key's raw state and whether the free
 * cursor may be on now, once per client tick.
 * <ul>
 *   <li>Hold: on while the key is down.</li>
 *   <li>Toggle: each press (key going down) flips it.</li>
 *   <li>Forced off (a screen opened, focus lost, the tutorial…) while the key is still down: it stays off until the key
 *       has been let go, so a key still held when the screen closes doesn't free the cursor again by itself.</li>
 * </ul>
 */
public final class KeyLatch {

    private boolean active;
    private boolean wasDown;
    /** Forced off while the key was down: wait for it to come up. */
    private boolean waitRelease;

    /** One tick: returns whether the free cursor is on now. */
    public boolean update(boolean down, boolean allowed, boolean toggle) {
        return update(down, false, allowed, toggle);
    }

    /**
     * One tick; {@code tapped}: the key went down since the last tick (a press event), so a tap shorter than a tick
     * still toggles.
     */
    public boolean update(boolean down, boolean tapped, boolean allowed, boolean toggle) {
        boolean pressed = tapped || down && !wasDown;
        wasDown = down;
        if (!allowed) {
            if (active || down) {
                waitRelease = down;
            }
            active = false;
            return false;
        }
        if (waitRelease) {
            if (down) {
                return active = false;
            }
            waitRelease = false;
            // A tap during the wait was the one that ended it, not a new press.
            pressed = false;
        }
        if (toggle) {
            if (pressed) {
                active = !active;
            }
        } else {
            active = down;
        }
        return active;
    }

    public boolean active() {
        return active;
    }

    /** Off at once (feature turned off, disconnect); the key must come up before it can turn on again. */
    public void reset(boolean keyDown) {
        active = false;
        wasDown = keyDown;
        waitRelease = keyDown;
    }
}
