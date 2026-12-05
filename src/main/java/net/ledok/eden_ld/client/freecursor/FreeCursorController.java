package net.ledok.eden_ld.client.freecursor;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.ledok.eden_ld.api.client.ClickLayer;
import net.ledok.eden_ld.hub.HubPayloads;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import org.lwjgl.glfw.GLFW;

/**
 * The free cursor (1.3.147, docs: README "Free cursor and shortcuts"): while its key is held (or toggled on) the mouse
 * is released in the game with no screen open, like Alt in Genshin. Movement keys keep working (no screen), the camera
 * stops (vanilla turns only a grabbed mouse), and clicks go to the {@link ClickLayer} instead of the game
 * ({@code MouseHandlerFreeCursorMixin}); the scroll wheel is left alone.
 * <p>
 * The key's state is read raw from the keyboard (or mouse) every client tick, not through its KeyMapping: vanilla gives
 * a key's presses to one mapping only, and Left Alt is shared in the pack (Create's alt modifier). A rebind in Controls
 * applies at once (the bound key is read each tick).
 * <p>
 * On only while: the feature is on, a player is in a world, no screen or overlay is open, the window has focus, the
 * player is alive and not in Eden's tutorial. Turning on releases the mouse (centered) and lets go of attack and use;
 * turning off with no screen open grabs it again (vanilla's grab ignores the first move, so the camera doesn't jump). A
 * screen opening turns it off and the screen keeps its own cursor; the key then has to be let go before it frees the
 * cursor again.
 */
public final class FreeCursorController {

    public static KeyMapping key;
    private static final KeyLatch LATCH = new KeyLatch();
    /** Eden's tutorial (the server's {@link HubPayloads.TutorialState}); off until it says. */
    private static boolean inTutorial;

    private FreeCursorController() {
    }

    public static void register() {
        key = KeyBindingHelper.registerKeyBinding(new KeyMapping("key.eden_ld.free_cursor",
                InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_LEFT_ALT, "category.eden_ld.main"));
        ClientTickEvents.END_CLIENT_TICK.register(FreeCursorController::tick);
        ClientPlayNetworking.registerGlobalReceiver(HubPayloads.TutorialState.TYPE,
                (payload, context) -> inTutorial = payload.active());
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> inTutorial = false);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            inTutorial = false;
            if (LATCH.active()) {
                ClickLayer.cancelPress();
            }
            LATCH.reset(false);
        }));
        // The key presses itself too (vanilla hands it its clicks): nobody reads them, so they're dropped.
        ClientTickEvents.START_CLIENT_TICK.register(client -> {
            while (key.consumeClick()) {
                // read raw in tick()
            }
        });
    }

    public static boolean active() {
        return LATCH.active();
    }

    public static boolean enabled() {
        return FreeCursorSettings.enabled();
    }

    /** In Eden's tutorial now (the shortcut bar hides too). */
    public static boolean inTutorial() {
        return inTutorial;
    }

    public static double mouseX() {
        Minecraft minecraft = Minecraft.getInstance();
        var window = minecraft.getWindow();
        return minecraft.mouseHandler.xpos() * window.getGuiScaledWidth() / Math.max(1, window.getScreenWidth());
    }

    public static double mouseY() {
        Minecraft minecraft = Minecraft.getInstance();
        var window = minecraft.getWindow();
        return minecraft.mouseHandler.ypos() * window.getGuiScaledHeight() / Math.max(1, window.getScreenHeight());
    }

    /** Whether the free cursor may be on now (all but the key itself). */
    public static boolean allowed(Minecraft minecraft) {
        return FreeCursorSettings.enabled() && minecraft.player != null && minecraft.level != null
                && minecraft.screen == null && minecraft.getOverlay() == null && minecraft.isWindowActive()
                && minecraft.player.isAlive() && !inTutorial;
    }

    /** The bound key's raw state: keyboard keys through GLFW's key state, mouse keys through its button state. */
    public static boolean keyDown(Minecraft minecraft) {
        InputConstants.Key bound = KeyBindingHelper.getBoundKeyOf(key);
        long window = minecraft.getWindow().getWindow();
        if (bound.equals(InputConstants.UNKNOWN)) {
            return false;
        }
        return switch (bound.getType()) {
            case KEYSYM -> InputConstants.isKeyDown(window, bound.getValue());
            case MOUSE -> GLFW.glfwGetMouseButton(window, bound.getValue()) == GLFW.GLFW_PRESS;
            // A scancode-only key can't be polled by GLFW; such a binding never frees the cursor.
            case SCANCODE -> false;
        };
    }

    /** Raw key/button events: a press of the bound key since the last tick (a tap shorter than a tick toggles too). */
    public static void onRawInput(long window, InputConstants.Type type, int value, int scancode, int action) {
        if (key == null || action != GLFW.GLFW_PRESS || window != Minecraft.getInstance().getWindow().getWindow()) {
            return;
        }
        InputConstants.Key bound = KeyBindingHelper.getBoundKeyOf(key);
        if (bound.getType() == type && bound.getValue() == value
                || bound.getType() == InputConstants.Type.SCANCODE && type == InputConstants.Type.KEYSYM
                && bound.getValue() == scancode) {
            tapped = true;
        }
    }

    private static boolean tapped;

    private static void tick(Minecraft minecraft) {
        boolean was = LATCH.active();
        boolean tap = tapped;
        tapped = false;
        boolean now = LATCH.update(keyDown(minecraft), tap, allowed(minecraft),
                FreeCursorSettings.mode() == FreeCursorSettings.Mode.TOGGLE);
        if (now && !was) {
            // Let go of anything held down by the mouse: no attack or use keeps running under the free cursor.
            minecraft.options.keyAttack.setDown(false);
            minecraft.options.keyUse.setDown(false);
            minecraft.mouseHandler.releaseMouse();
        } else if (!now && was) {
            ClickLayer.cancelPress();
            // A screen keeps its own cursor; only the game grabs the mouse back.
            if (minecraft.screen == null && minecraft.getOverlay() == null) {
                minecraft.mouseHandler.grabMouse();
            }
        } else if (now && minecraft.mouseHandler.isMouseGrabbed()) {
            // Something grabbed it again with no screen open: free it again.
            minecraft.mouseHandler.releaseMouse();
        }
    }

    /** {@code MouseHandler#onPress}: true when the free cursor takes the press or release (the game never sees it). */
    public static boolean interceptPress(long window, int button, int action) {
        onRawInput(window, InputConstants.Type.MOUSE, button, 0, action);
        Minecraft minecraft = Minecraft.getInstance();
        if (!LATCH.active() || window != minecraft.getWindow().getWindow() || minecraft.screen != null
                || minecraft.getOverlay() != null) {
            return false;
        }
        double x = mouseX();
        double y = mouseY();
        if (action == GLFW.GLFW_PRESS) {
            ClickLayer.dispatchPress(x, y, button);
        } else if (action == GLFW.GLFW_RELEASE) {
            ClickLayer.dispatchRelease(x, y, button);
        }
        return true;
    }

    /** {@code MouseHandler#grabMouse}: nothing grabs the mouse while the cursor is free and no screen is open. */
    public static boolean blocksGrab() {
        Minecraft minecraft = Minecraft.getInstance();
        return LATCH.active() && minecraft.screen == null;
    }

    /** {@code KeyboardInput#tick}: movement stops while the cursor is free, when the player turned it off. */
    public static boolean blocksMovement() {
        return LATCH.active() && !FreeCursorSettings.movement();
    }
}
