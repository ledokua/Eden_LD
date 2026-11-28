package net.ledok.eden_ld.client.hub;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import org.jetbrains.annotations.Nullable;
import org.lwjgl.glfw.GLFW;

/**
 * Back to the Moderation window after another mod's screen it opened, like {@link ActivityReturn} does for the hub:
 * an activity source's admin screen or a run's details (Moderation → Activities), or a suggestion's editor
 * (Moderation → Reports → Open in editor, 1.3.137), or InvView's chest and DeathsHelper_LD's death log from a player
 * page (Moderation → Players, 1.3.138). The button arms this; the next screen the server opens (and any
 * screen of the same mod it opens in turn) is followed, and when the admin closes it with Esc the Moderation window
 * reopens where they were: Activities with the same activity picked, Reports on the same report, or the same player's
 * page. InvView's chest is a vanilla container screen: followed all the same, since only the armed click within
 * {@link #ARM_MILLIS} lets a screen be followed at all. Closed any other
 * way, nothing happens.
 * <p>
 * It also forgets the window's per-server state (report counts, the last section) when the client leaves a server.
 */
public final class ModerationReturn {

    /** How long after the click the admin screen may arrive. */
    private static final long ARM_MILLIS = 5000;

    private static long armedAt;
    @Nullable
    private static Screen parent;
    private static String selected = "";
    /** The report to come back to (an editor opened from Reports), or -1 for {@link #selected}'s activity. */
    private static long report = -1;
    /** The player whose page to come back to (InvView / DeathsHelper from the Players section), or null. */
    @Nullable
    private static java.util.UUID player;
    private static String playerName = "";
    @Nullable
    private static Screen followed;
    private static String followedPackage = "";
    private static boolean escaped;
    private static boolean check;

    private ModerationReturn() {
    }

    /** Admin screen asked for: follow the screen the server opens next; Esc there comes back to {@code selected}. */
    static void arm(@Nullable Screen moderationParent, String activity) {
        armedAt = System.currentTimeMillis();
        parent = moderationParent;
        selected = activity;
        report = -1;
        player = null;
        playerName = "";
    }

    /** A suggestion's editor asked for (Reports → Open in editor): Esc there comes back to Reports on report {@code id}. */
    static void armReport(@Nullable Screen moderationParent, long id) {
        armedAt = System.currentTimeMillis();
        parent = moderationParent;
        selected = "";
        report = id;
        player = null;
        playerName = "";
    }

    /**
     * Another mod's view of a player asked for from their page (InvView's inventory or ender chest, DeathsHelper_LD's
     * deaths): Esc there comes back to the Players section on that player.
     */
    static void armPlayer(@Nullable Screen moderationParent, java.util.UUID uuid, String name) {
        armedAt = System.currentTimeMillis();
        parent = moderationParent;
        selected = "";
        report = -1;
        player = uuid;
        playerName = name == null ? "" : name;
    }

    /**
     * No admin screen is coming after all: the source refused (a failed notice) or the admin left the
     * Moderation window himself. A screen already followed stays followed.
     */
    static void disarm() {
        armedAt = 0;
        if (followed == null) {
            parent = null;
            selected = "";
            report = -1;
            player = null;
            playerName = "";
        }
    }

    public static void initialize() {
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents.DISCONNECT.register((handler, client) ->
                client.execute(ModerationScreen::resetSession));
        ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
            if (screen == followed) {
                // Resized (window, F11, GUI scale): Fabric gave the screen new event lists, so listen again (review
                // finding 82: Esc no longer came back, and the stale follow later took over another screen).
                listen(screen);
                return;
            }
            if (screen instanceof ModerationScreen) {
                return;
            }
            // Never one of the screens the admin opens by himself (Eden's own, chat, inventory, pause).
            if (screen.getClass().getName().startsWith("net.ledok.eden_ld.") || screen instanceof ChatScreen
                    || screen instanceof InventoryScreen || screen instanceof CreativeModeInventoryScreen
                    || screen instanceof PauseScreen) {
                return;
            }
            boolean fresh = armedAt > 0 && System.currentTimeMillis() - armedAt < ARM_MILLIS;
            // The admin screen may open another screen of its mod (a sub-page): keep following.
            boolean sameMod = followed != null && !followedPackage.isEmpty()
                    && screen.getClass().getName().startsWith(followedPackage);
            if (!fresh && !sameMod) {
                return;
            }
            armedAt = 0;
            follow(screen);
        });
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (!check) {
                // The followed screen is gone without its close being seen: stop, so a later screen of the same mod
                // isn't taken for it (review finding 82).
                if (followed != null && client.screen == null) {
                    stop();
                }
                return;
            }
            check = false;
            if (client.screen == null && escaped) {
                Screen back = parent;
                String activity = selected;
                boolean toReports = report >= 0;
                java.util.UUID toPlayer = player;
                String toPlayerName = playerName;
                stop();
                if (toPlayer != null) {
                    ModerationScreen.openPlayerFrom(back, toPlayer, toPlayerName);
                } else if (toReports) {
                    // The server's view still has that report picked (the editor action picked it).
                    ModerationScreen.openReportsFrom(back);
                } else {
                    ModerationScreen.openActivitiesFrom(back, activity);
                }
            } else if (client.screen == null || client.screen instanceof ModerationScreen) {
                stop();
            }
            // Another screen opened: AFTER_INIT decides whether it's still the admin screen's.
        });
    }

    private static void follow(Screen screen) {
        followed = screen;
        escaped = false;
        String name = screen.getClass().getName();
        int dot = name.indexOf('.', name.indexOf('.', name.indexOf('.') + 1) + 1);
        // e.g. "net.ledok.arenas_ld." — the screen's mod package.
        followedPackage = dot > 0 ? name.substring(0, dot + 1) : "";
        listen(screen);
    }

    /** Esc and close listeners on the followed screen (again after each resize: review finding 82). */
    private static void listen(Screen screen) {
        ScreenKeyboardEvents.allowKeyPress(screen).register((current, key, scancode, modifiers) -> {
            if (key == GLFW.GLFW_KEY_ESCAPE && current == followed) {
                escaped = true;
            }
            return true;
        });
        ScreenEvents.remove(screen).register(current -> {
            if (current == followed) {
                check = true;
            }
        });
    }

    private static void stop() {
        followed = null;
        followedPackage = "";
        escaped = false;
        parent = null;
        selected = "";
        report = -1;
        player = null;
        playerName = "";
    }
}
