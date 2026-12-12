package net.ledok.eden_ld.api.client;

import net.ledok.vectorlib.client.canvas.CanvasNode;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

import java.util.ArrayList;
import java.util.List;

/**
 * Other mods' sections in Eden's Moderation window (1.3.162+), client half. Register a section here at client init,
 * and its id and permission node with {@code EdenModerationApi.registerSection} on the server: the window shows the
 * section in its sidebar (in {@code group}, after Eden's own) only when the server says this staff member has the node.
 * Your node fills the window's content area; your mod sends and receives its own payloads. Client thread.
 */
public final class EdenModerationSections {

    /** Sidebar groups: the cases on top, then communication, the world and its activities, server administration. */
    public static final String GROUP_CASES = "cases";
    public static final String GROUP_COMMUNICATION = "communication";
    public static final String GROUP_WORLD = "world";
    public static final String GROUP_SERVER = "server";

    /** The window around your section. */
    public interface Host {
        /**
         * The content area's width and height, in the window's own units. Fixed: the whole window scales to fit the
         * screen, so nothing reflows on resize (no callback needed).
         */
        float width();

        float height();

        /** Whether the window is small enough that Eden's two-column sections show one column (optional to follow). */
        boolean compact();

        /** Builds your section again (call when your data arrives); nothing when it isn't the one showing. */
        void rebuild();

        /** Whether your section is the one showing now. */
        boolean isOpen();

        /** A short toast at the window's corner, green when {@code ok}, red otherwise. */
        void toast(Component message, boolean ok);

        /** The window (a screen to return to after one of your own). */
        Screen screen();
    }

    /** A section. Only {@link #build} is required, so a lambda {@code host -> node} is one. */
    @FunctionalInterface
    public interface Section {
        /** Your content: a VectorLib node (e.g. a column Flex) sized to fill {@link Host#width()} × {@link Host#height()}. */
        CanvasNode build(Host host);

        /** Shown: the staff member picked it (or the window opened on it). Ask the server for your data here. */
        default void opened(Host host) {
        }

        /** No longer shown: another section was picked, or the window closed. Unsubscribe here. */
        default void closed() {
        }

        /** Every frame while shown. */
        default void tick(Host host) {
        }
    }

    public record Entry(String id, Component title, String group, Section section) {
    }

    private static final List<Entry> ENTRIES = new ArrayList<>();

    private EdenModerationSections() {
    }

    /**
     * Adds (or replaces, by id) a section. {@code id} matches the server's {@code registerSection}; {@code title} its
     * sidebar label (keep it short: about 80 px); {@code group} one of the {@code GROUP_*} constants (any other: the
     * world group).
     */
    public static synchronized void register(String id, Component title, String group, Section section) {
        ENTRIES.removeIf(entry -> entry.id().equals(id));
        ENTRIES.add(new Entry(id, title, group, section));
    }

    /**
     * Opens the Moderation window on section {@code id} (Esc goes to the game). A section this staff member may not
     * use falls back to their first allowed one, as on opening.
     */
    public static void open(String id) {
        net.ledok.eden_ld.client.hub.ModerationScreen.openSection(id);
    }

    /** The registered sections, in order (Eden's window reads them). */
    public static synchronized List<Entry> all() {
        return List.copyOf(ENTRIES);
    }

    /** One section by id, or null. */
    public static synchronized Entry get(String id) {
        for (Entry entry : ENTRIES) {
            if (entry.id().equals(id)) {
                return entry;
            }
        }
        return null;
    }
}
