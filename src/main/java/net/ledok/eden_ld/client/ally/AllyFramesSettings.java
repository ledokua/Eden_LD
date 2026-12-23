package net.ledok.eden_ld.client.ally;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.ledok.eden_ld.EdenLD;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * How this computer's player wants the ally frames, in {@code config/eden_ld/client.json} under {@code "ally_frames"}
 * next to the other client-only settings (the file's other keys are kept on save):
 * <pre>
 * "ally_frames": {
 *   "show": true, "percent": false,
 *   "size": 100,             // percent, 50 to 200
 *   "x": -1, "y": -1         // where they were dragged ({@link AllyFrameLayout#place}); -1 = never moved
 * }</pre>
 */
public final class AllyFramesSettings {

    public static final int MIN_SIZE = 50;
    public static final int MAX_SIZE = 200;
    public static final int SIZE_STEP = 10;

    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve(EdenLD.MOD_ID).resolve("client.json");
    private static final String KEY = "ally_frames";

    private static boolean loaded;
    private static boolean show = true;
    private static boolean percent;
    private static int size = 100;
    private static float x = -1;
    private static float y = -1;
    /** Bumped on every change: the HUD places and draws the frames again. */
    private static int revision;

    private AllyFramesSettings() {
    }

    public static boolean show() {
        load();
        return show;
    }

    /** Health as a percent instead of a number. */
    public static boolean percent() {
        load();
        return percent;
    }

    /** In percent. */
    public static int size() {
        load();
        return size;
    }

    static float x() {
        load();
        return x;
    }

    static float y() {
        load();
        return y;
    }

    static int revision() {
        return revision;
    }

    public static void setShow(boolean value) {
        load();
        show = value;
        save();
    }

    public static void setPercent(boolean value) {
        load();
        percent = value;
        save();
    }

    public static void setSize(int value) {
        load();
        size = clampSize(value);
        save();
    }

    static void setPlace(float newX, float newY) {
        load();
        x = newX;
        y = newY;
        save();
    }

    /** Back to the default place and size. */
    public static void resetPlace() {
        load();
        size = 100;
        x = -1;
        y = -1;
        save();
    }

    private static int clampSize(int value) {
        return Math.max(MIN_SIZE, Math.min(MAX_SIZE, value));
    }

    private static void load() {
        if (loaded) {
            return;
        }
        loaded = true;
        if (!(read().get(KEY) instanceof JsonObject json)) {
            return;
        }
        try {
            show = !json.has("show") || json.get("show").getAsBoolean();
            percent = json.has("percent") && json.get("percent").getAsBoolean();
            size = json.has("size") ? clampSize(json.get("size").getAsInt()) : 100;
            x = json.has("x") ? json.get("x").getAsFloat() : -1;
            y = json.has("y") ? json.get("y").getAsFloat() : -1;
        } catch (RuntimeException e) {
            EdenLD.LOGGER.warn("[Eden] Couldn't read the ally frames' settings in {}; using the defaults.", FILE, e);
        }
    }

    private static void save() {
        revision++;
        JsonObject json = new JsonObject();
        json.addProperty("show", show);
        json.addProperty("percent", percent);
        json.addProperty("size", size);
        json.addProperty("x", x);
        json.addProperty("y", y);
        JsonObject root = read();
        root.add(KEY, json);
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, root.toString(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            EdenLD.LOGGER.warn("[Eden] Couldn't save the client settings to {}.", FILE, e);
        }
    }

    /** The whole file (other settings kept), or an empty object when it's missing or unreadable. */
    private static JsonObject read() {
        if (!Files.isRegularFile(FILE)) {
            return new JsonObject();
        }
        try {
            JsonElement element = JsonParser.parseString(Files.readString(FILE, StandardCharsets.UTF_8));
            return element.isJsonObject() ? element.getAsJsonObject() : new JsonObject();
        } catch (Exception e) {
            return new JsonObject();
        }
    }
}
