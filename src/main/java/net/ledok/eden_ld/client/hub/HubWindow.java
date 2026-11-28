package net.ledok.eden_ld.client.hub;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.ledok.eden_ld.EdenLD;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The hub's layout and window size are display preferences saved in the client's config folder.
 */
final class HubWindow {

    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve(EdenLD.MOD_ID).resolve("hub_window.json");

    private static boolean loaded;
    private static float width = -1;
    private static float height = -1;
    private static boolean maximized;
    private static boolean compact;
    /** The player resized or toggled the hub at least once (their choice is saved and wins over the default). */
    private static boolean chosen;

    private HubWindow() {
    }

    /** The chosen width, or -1 when the player never resized the hub. */
    static float width() {
        load();
        return width;
    }

    static float height() {
        load();
        return height;
    }

    /**
     * Maximized as the player left it; before they ever resized or toggled it (no saved size), full-screen at GUI scale 3
     * and up, where the normal frame is cramped (LeDok 2026-11-19, 1.3.124).
     */
    static boolean maximized() {
        load();
        if (!chosen) {
            return net.minecraft.client.Minecraft.getInstance().getWindow().getGuiScale() >= 3;
        }
        return maximized;
    }

    static boolean compact() {
        load();
        return compact;
    }

    static void setCompact(boolean value) {
        load();
        if (compact != value) {
            compact = value;
            write();
        }
    }

    static void save(float newWidth, float newHeight, boolean newMaximized) {
        load();
        if (chosen && newWidth == width && newHeight == height && newMaximized == maximized) {
            return;
        }
        chosen = true;
        width = newWidth;
        height = newHeight;
        maximized = newMaximized;
        write();
    }

    private static void write() {
        JsonObject json = new JsonObject();
        if (chosen) {
            json.addProperty("width", width);
            json.addProperty("height", height);
            json.addProperty("maximized", maximized);
        }
        json.addProperty("compact", compact);
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, json.toString(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            EdenLD.LOGGER.warn("[Hub] Couldn't save the hub window preferences to {}.", FILE, e);
        }
    }

    private static void load() {
        if (loaded) {
            return;
        }
        loaded = true;
        if (!Files.isRegularFile(FILE)) {
            return;
        }
        try {
            JsonObject json = JsonParser.parseString(Files.readString(FILE, StandardCharsets.UTF_8)).getAsJsonObject();
            width = json.has("width") ? json.get("width").getAsFloat() : -1;
            height = json.has("height") ? json.get("height").getAsFloat() : -1;
            maximized = json.has("maximized") && json.get("maximized").getAsBoolean();
            chosen = json.has("maximized");
            compact = json.has("compact") && json.get("compact").getAsBoolean();
        } catch (Exception e) {
            EdenLD.LOGGER.warn("[Hub] Couldn't read the hub window preferences from {}.", FILE, e);
        }
    }
}
