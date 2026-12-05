package net.ledok.eden_ld.api.client;

import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Clickable HUD elements for the free cursor ({@link FreeCursor}, 1.3.147): while the player holds the free-cursor key
 * (Left Alt by default) the mouse is released with no screen open, and every click goes here instead of the game (no
 * attack, use, pick or spell cast). A click on a registered {@link Target} is handed to it; any other click is
 * swallowed. Eden's shortcut bar is one target; a mod's own clickable prompt (a START button over a dungeon room) can
 * be another. Client only, render thread.
 * <p>
 * Coordinates are GUI-scaled pixels (the HUD's {@code guiWidth() × guiHeight()}), as {@code GuiGraphics} draws them.
 * A target draws itself (a HUD render callback); the layer only routes clicks and shows its tooltip on hover.
 */
public final class ClickLayer {

    /** A target's clickable area in GUI-scaled pixels. */
    public record Box(float x, float y, float width, float height) {
        public boolean contains(double px, double py) {
            return px >= x && py >= y && px < x + width && py < y + height;
        }
    }

    /** Something on the HUD that takes clicks while the cursor is free. */
    public interface Target {
        /** Where it is now (GUI-scaled), or null while it isn't shown (it gets no clicks then). Called per click/frame. */
        @Nullable
        Box box();

        /**
         * A mouse button went down over {@link #box()} ({@code button}: 0 left, 1 right, 2 middle). True when the
         * target used it: it then also gets the release. The click never reaches the game either way.
         */
        boolean click(double x, double y, int button);

        /** The button that went down on this target came up (wherever the cursor is now). */
        default void release(double x, double y, int button) {
        }

        /** Higher first when targets overlap; among equals the newest registration wins. */
        default int priority() {
            return 0;
        }

        /** Lines shown next to the cursor while it hovers the target, or null for none. */
        @Nullable
        default List<Component> tooltip(double x, double y) {
            return null;
        }
    }

    /** A registration; {@link #remove()} takes the target off the layer. */
    public interface Registration {
        void remove();
    }

    private static final CopyOnWriteArrayList<Target> TARGETS = new CopyOnWriteArrayList<>();
    @Nullable
    private static Target pressed;
    private static int pressedButton = -1;

    private ClickLayer() {
    }

    /** Adds a target (it stays until removed: register once at client init, return a null box while hidden). */
    public static Registration register(Target target) {
        TARGETS.add(target);
        return () -> {
            TARGETS.remove(target);
            if (pressed == target) {
                pressed = null;
            }
        };
    }

    /** The target under the GUI-scaled point (highest priority, then newest), or null. */
    @Nullable
    public static Target at(double x, double y) {
        Target best = null;
        int bestPriority = Integer.MIN_VALUE;
        for (int i = TARGETS.size() - 1; i >= 0; i--) {
            Target target = TARGETS.get(i);
            Box box = target.box();
            if (box != null && box.contains(x, y) && (best == null || target.priority() > bestPriority)) {
                best = target;
                bestPriority = target.priority();
            }
        }
        return best;
    }

    /** The target under the cursor while it is free, else null (for hover looks). */
    @Nullable
    public static Target hovered() {
        if (!FreeCursor.isActive()) {
            return null;
        }
        return at(FreeCursor.mouseX(), FreeCursor.mouseY());
    }

    /** Eden's mouse hook: a press while the cursor is free. Internal. */
    @ApiStatus.Internal
    public static void dispatchPress(double x, double y, int button) {
        Target target = at(x, y);
        if (target != null && target.click(x, y, button)) {
            pressed = target;
            pressedButton = button;
        }
    }

    /** Eden's mouse hook: a release while the cursor is free (or right after). Internal. */
    @ApiStatus.Internal
    public static void dispatchRelease(double x, double y, int button) {
        Target target = pressed;
        if (target != null && button == pressedButton) {
            pressed = null;
            pressedButton = -1;
            target.release(x, y, button);
        }
    }

    /** The free cursor went away: a pending press gets no release. Internal. */
    @ApiStatus.Internal
    public static void cancelPress() {
        pressed = null;
        pressedButton = -1;
    }
}
