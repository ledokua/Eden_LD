package net.ledok.eden_ld.client.freecursor;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.ledok.eden_ld.EdenLD;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;

/**
 * The free cursor's and shortcut bar's preferences (1.3.147): this computer's, kept in {@code config/eden_ld/client.json}
 * under {@code "free_cursor"} next to the other client-only settings (the file's other keys are kept on save). The key
 * itself is a normal key mapping (Controls, options.txt).
 * <pre>
 * "free_cursor": {
 *   "enabled": true, "mode": "hold" | "toggle", "movement": true,
 *   "bar": "only_free" | "always_dimmed",
 *   "position": "top_right" | "left_edge",                  // 1.3.152; missing = top right
 *   "buttons": {"hub:mail": true, "skill_tree": false},   // only the player's changes; the rest keep their default
 *   "clash_hint_shown": false
 * }</pre>
 */
public final class FreeCursorSettings {

    public enum Mode { HOLD, TOGGLE }

    public enum Bar { ONLY_FREE, ALWAYS_DIMMED }

    /** Where the bar sits (1.3.152): a row at the top right, left of the minimap, or the old column on the left. */
    public enum Position { TOP_RIGHT, LEFT_EDGE }

    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve(EdenLD.MOD_ID).resolve("client.json");
    private static final String KEY = "free_cursor";

    private static boolean loaded;
    private static boolean enabled = true;
    private static Mode mode = Mode.HOLD;
    private static boolean movement = true;
    private static Bar bar = Bar.ONLY_FREE;
    private static Position position = Position.TOP_RIGHT;
    private static final Map<String, Boolean> BUTTONS = new HashMap<>();
    private static boolean clashHintShown;
    /** Bumped on every change: the bar rebuilds its list. */
    private static int revision;

    private FreeCursorSettings() {
    }

    public static boolean enabled() {
        load();
        return enabled;
    }

    public static Mode mode() {
        load();
        return mode;
    }

    public static boolean movement() {
        load();
        return movement;
    }

    public static Bar bar() {
        load();
        return bar;
    }

    public static Position position() {
        load();
        return position;
    }

    /** Whether the shortcut shows on the bar: the player's choice, else its default. */
    public static boolean button(String id, boolean byDefault) {
        load();
        Boolean choice = BUTTONS.get(id);
        return choice != null ? choice : byDefault;
    }

    public static boolean clashHintShown() {
        load();
        return clashHintShown;
    }

    public static int revision() {
        return revision;
    }

    public static void setEnabled(boolean value) {
        load();
        enabled = value;
        save();
    }

    public static void setMode(Mode value) {
        load();
        mode = value;
        save();
    }

    public static void setMovement(boolean value) {
        load();
        movement = value;
        save();
    }

    public static void setBar(Bar value) {
        load();
        bar = value;
        save();
    }

    public static void setPosition(Position value) {
        load();
        position = value;
        save();
    }

    public static void setButton(String id, boolean value, boolean byDefault) {
        load();
        if (value == byDefault) {
            BUTTONS.remove(id);
        } else {
            BUTTONS.put(id, value);
        }
        save();
    }

    public static void setClashHintShown() {
        load();
        clashHintShown = true;
        save();
    }

    private static void load() {
        if (loaded) {
            return;
        }
        loaded = true;
        JsonObject root = read();
        if (!(root.get(KEY) instanceof JsonObject json)) {
            return;
        }
        try {
            enabled = !json.has("enabled") || json.get("enabled").getAsBoolean();
            mode = "toggle".equals(string(json, "mode")) ? Mode.TOGGLE : Mode.HOLD;
            movement = !json.has("movement") || json.get("movement").getAsBoolean();
            bar = "always_dimmed".equals(string(json, "bar")) ? Bar.ALWAYS_DIMMED : Bar.ONLY_FREE;
            position = "left_edge".equals(string(json, "position")) ? Position.LEFT_EDGE : Position.TOP_RIGHT;
            clashHintShown = json.has("clash_hint_shown") && json.get("clash_hint_shown").getAsBoolean();
            if (json.get("buttons") instanceof JsonObject buttons) {
                for (Map.Entry<String, JsonElement> entry : buttons.entrySet()) {
                    if (entry.getValue().isJsonPrimitive()) {
                        BUTTONS.put(entry.getKey(), entry.getValue().getAsBoolean());
                    }
                }
            }
        } catch (RuntimeException e) {
            EdenLD.LOGGER.warn("[Eden] Couldn't read the free cursor settings in {}; using the defaults.", FILE, e);
        }
    }

    private static String string(JsonObject json, String key) {
        return json.has(key) && json.get(key).isJsonPrimitive() ? json.get(key).getAsString() : "";
    }

    private static void save() {
        revision++;
        JsonObject json = new JsonObject();
        json.addProperty("enabled", enabled);
        json.addProperty("mode", mode == Mode.TOGGLE ? "toggle" : "hold");
        json.addProperty("movement", movement);
        json.addProperty("bar", bar == Bar.ALWAYS_DIMMED ? "always_dimmed" : "only_free");
        json.addProperty("position", position == Position.LEFT_EDGE ? "left_edge" : "top_right");
        JsonObject buttons = new JsonObject();
        BUTTONS.forEach(buttons::addProperty);
        json.add("buttons", buttons);
        json.addProperty("clash_hint_shown", clashHintShown);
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
