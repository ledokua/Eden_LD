package net.ledok.eden_ld.client.hub;

import net.ledok.vectorlib.client.canvas.CanvasNode;
import net.ledok.vectorlib.client.canvas.CanvasRenderContext;
import net.ledok.vectorlib.client.canvas.widget.ScrollPanel;

import java.util.HashMap;
import java.util.Map;

/**
 * Scroll positions that survive a rebuild: a hub tab is built anew whenever fresh data arrives
 * (often the server's echo of the player's own click), and a new {@link ScrollPanel} would start
 * at the top. A panel made here starts where the last one with the same key was (for this
 * session).
 */
final class HubScroll {

    private static final Map<String, Kept> PANELS = new HashMap<>();

    private HubScroll() {
    }

    static ScrollPanel panel(String key, float width, float height, CanvasNode content) {
        return panel(key, width, height, content, false);
    }

    /** A conversation can start at the end and stay there through a rebuild while the player is at the bottom. */
    static ScrollPanel panel(String key, float width, float height, CanvasNode content, boolean followEnd) {
        Kept previous = PANELS.get(key);
        float position = previous == null ? (followEnd ? Float.MAX_VALUE : 0) : previous.position(followEnd);
        Kept panel = new Kept(width, height, content, position);
        PANELS.put(key, panel);
        return panel;
    }

    /** The next panel with {@code key} starts at the top (another page or filter of the same list). */
    static void forget(String key) {
        PANELS.remove(key);
    }

    /** Scrolls to the kept position on its first draw, once laid out at its real size. */
    private static final class Kept extends ScrollPanel {
        private float restore;

        Kept(float width, float height, CanvasNode content, float restore) {
            super(width, height, content);
            this.restore = restore;
        }

        /** Where it is, or will be once drawn (two rebuilds in a row keep the position). */
        float position(boolean followEnd) {
            if (restore > 0) {
                return restore;
            }
            var bounds = content().bounds();
            if (followEnd && bounds != null && scrollY() >= bounds.bottom() - height - 1) {
                return Float.MAX_VALUE;
            }
            return scrollY();
        }

        /**
         * As soon as it's laid out at its real size (1.3.111): restoring only at the first draw left the pointer's
         * hover picked against the unscrolled content until the mouse moved.
         */
        @Override
        public void resize(float w, float h) {
            super.resize(w, h);
            if (restore > 0 && h > 0) {
                scrollTo(restore);
                restore = 0;
            }
        }

        @Override
        protected void draw(CanvasRenderContext ctx) {
            if (restore > 0) {
                scrollTo(restore);
                restore = 0;
            }
            super.draw(ctx);
        }
    }
}
