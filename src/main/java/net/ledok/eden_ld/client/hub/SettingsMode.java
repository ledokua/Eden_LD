package net.ledok.eden_ld.client.hub;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.ledok.eden_ld.EdenLD;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/**
 * Simple or Advanced hub settings (1.3.173): this computer's choice, kept in {@code config/eden_ld/client.json} under
 * {@code "settings_mode"} beside the other client settings. Simple is the default for everyone (LeDok, 2026-12-15).
 */
public final class SettingsMode {

    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve(EdenLD.MOD_ID).resolve("client.json");
    private static final String KEY = "settings_mode";

    private static boolean loaded;
    private static boolean advanced;

    private SettingsMode() {
    }

    public static boolean advanced() {
        if (!loaded) {
            loaded = true;
            JsonObject root = read();
            advanced = root.get(KEY) instanceof JsonElement value && value.isJsonPrimitive()
                    && "advanced".equals(value.getAsString());
        }
        return advanced;
    }

    public static void setAdvanced(boolean on) {
        advanced();
        if (advanced == on) {
            return;
        }
        advanced = on;
        JsonObject root = read();
        root.addProperty(KEY, on ? "advanced" : "simple");
        try {
            Files.createDirectories(FILE.getParent());
            Path temp = FILE.resolveSibling(FILE.getFileName() + ".tmp");
            Files.writeString(temp, root.toString(), StandardCharsets.UTF_8);
            Files.move(temp, FILE, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (Exception e) {
            EdenLD.LOGGER.warn("[Eden] Couldn't save the settings mode to {}.", FILE, e);
        }
    }

    /** The whole file (other settings kept), or an empty object when it's missing or unreadable. */
    private static JsonObject read() {
        if (!Files.isRegularFile(FILE)) {
            return new JsonObject();
        }
        try {
            JsonElement root = JsonParser.parseString(Files.readString(FILE, StandardCharsets.UTF_8));
            return root instanceof JsonObject object ? object : new JsonObject();
        } catch (Exception e) {
            return new JsonObject();
        }
    }
}
