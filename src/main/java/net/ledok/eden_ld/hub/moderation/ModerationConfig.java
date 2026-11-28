package net.ledok.eden_ld.hub.moderation;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.hub.HubPayloads;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.regex.Pattern;

/**
 * {@code config/eden_ld/moderation.json} (1.3.139, moderation plan 5.4 / 5.6 without the warn ladder): the server's
 * <b>rules</b> (tags for punishment reasons, "[R2.1] text"), <b>punish presets</b> (rule, kind, duration, reason) for
 * the player page's Punish form, and <b>reply templates</b> for a report's composer (title and text in uk / en,
 * optional report kinds and a status to preselect). Format: {@code docs/moderation.example.json}; the same example is
 * written on first start.
 * <p>
 * <b>Delivery:</b> staff windows ask with {@code AdminRequest} area {@value #AREA} (when the punish form or a report's
 * composer shows; the client throttles) and get {@code AdminData} with the whole config as NBT. No payload codec
 * changed.
 * <p>
 * <b>Reload:</b> a request checks the file's modification time, at most every {@value #CHECK_MILLIS} ms, off the
 * server thread (one check at a time; requests meanwhile wait for it); a changed file is read again there. A broken
 * entry is skipped and logged, a broken file keeps the last good config, nothing here throws to the caller.
 */
public final class ModerationConfig {

    public static final String AREA = "moderation_config";
    private static final long CHECK_MILLIS = 5000;
    private static final String DEFAULT_RESOURCE = "/eden_ld/moderation.default.json";
    private static final Pattern TAG = Pattern.compile("[A-Za-z0-9._-]{1,12}");
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9._-]{1,32}");
    private static final Pattern DURATION = Pattern.compile("[0-9][0-9a-z.]{0,11}");
    public static final List<String> PRESET_KINDS = List.of("mute", "tempmute", "warn", "tempwarn", "ban", "tempban",
            "kick");
    public static final List<String> STATUSES = List.of("new", "reviewing", "accepted", "rejected");
    private static final int MAX_RULES = 100, MAX_PRESETS = 200, MAX_REPLIES = 200;
    private static final int MAX_NAME = 60, MAX_REASON = 180, MAX_TITLE = 60;

    /** The config as sent to staff (immutable once published). */
    private static volatile CompoundTag current = empty();
    /** The file's modification time when {@link #current} was read (-1: not read yet). */
    private static volatile long readMtime = -1;
    private static volatile long lastCheck;
    /** Server thread only: a check is running, and who waits for its answer. */
    private static boolean checking;
    private static final Set<UUID> WAITING = new LinkedHashSet<>();

    private ModerationConfig() {
    }

    public static void initialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(server -> CompletableFuture.runAsync(ModerationConfig::check));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            WAITING.clear();
            checking = false;
        });
    }

    /** Staff who may use presets or templates: a BanHammer command, or the reports node. */
    public static boolean mayView(ServerPlayer player) {
        return PunishStaff.allowed(player) != 0 || ReportDesk.mayHandle(player);
    }

    static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve(EdenLD.MOD_ID).resolve("moderation.json");
    }

    /** {@code AdminRequest} {@value #AREA}: the config, checked for changes first when due. Server thread. */
    static void request(ServerPlayer admin) {
        long now = System.currentTimeMillis();
        if (!checking && now - lastCheck < CHECK_MILLIS) {
            send(admin);
            return;
        }
        WAITING.add(admin.getUUID());
        if (checking) {
            return;
        }
        checking = true;
        lastCheck = now;
        MinecraftServer server = admin.server;
        CompletableFuture.runAsync(ModerationConfig::check)
                .whenComplete((ignored, error) -> net.ledok.eden_ld.util.OnServerThread.run(server, () -> {
                    if (error != null) {
                        EdenLD.LOGGER.error("[Moderation] Checking moderation.json failed", error);
                    }
                    checking = false;
                    List<UUID> waiting = List.copyOf(WAITING);
                    WAITING.clear();
                    for (UUID uuid : waiting) {
                        ServerPlayer staff = server.getPlayerList().getPlayer(uuid);
                        if (staff != null) {
                            send(staff);
                        }
                    }
                }));
    }

    private static void send(ServerPlayer admin) {
        if (ServerPlayNetworking.canSend(admin, HubPayloads.AdminData.TYPE)) {
            ServerPlayNetworking.send(admin, new HubPayloads.AdminData(AREA, net.minecraft.Util.NIL_UUID, current.copy()));
        }
    }

    /** Whether {@code tag} can be a reason's rule prefix ("[R2.1]"): the form a configured rule's tag has. */
    static boolean validTag(String tag) {
        return TAG.matcher(tag).matches();
    }

    // ---------------------------------------------------------------- reading (off the server thread)

    /** Writes the example when the file is missing, and reads the file when it changed since it was last read. */
    private static synchronized void check() {
        Path file = file();
        try {
            if (!Files.exists(file)) {
                writeDefault(file);
            }
            long mtime = Files.getLastModifiedTime(file).toMillis();
            if (mtime == readMtime) {
                return;
            }
            readMtime = mtime;
            String text = Files.readString(file, StandardCharsets.UTF_8);
            JsonElement root = JsonParser.parseString(text);
            if (!root.isJsonObject()) {
                EdenLD.LOGGER.error("[Moderation] {} isn't a JSON object: kept the last good config", file);
                return;
            }
            current = parse(root.getAsJsonObject());
            EdenLD.LOGGER.info("[Moderation] Read {}: {} rules, {} presets, {} replies", file.getFileName(),
                    current.getList("rules", 10).size(), current.getList("presets", 10).size(),
                    current.getList("replies", 10).size());
        } catch (Exception e) {
            EdenLD.LOGGER.error("[Moderation] Couldn't read {}: kept the last good config ({})", file, e.toString());
        }
    }

    private static void writeDefault(Path file) {
        try (InputStream in = ModerationConfig.class.getResourceAsStream(DEFAULT_RESOURCE)) {
            if (in == null) {
                return;
            }
            Files.createDirectories(file.getParent());
            Files.write(file, in.readAllBytes());
            EdenLD.LOGGER.info("[Moderation] Wrote the example {}", file);
        } catch (Exception e) {
            EdenLD.LOGGER.warn("[Moderation] Couldn't write the example {}: {}", file, e.toString());
        }
    }

    static CompoundTag parse(JsonObject root) {
        CompoundTag tag = new CompoundTag();
        Set<String> tags = new HashSet<>();
        ListTag rules = new ListTag();
        for (JsonObject entry : objects(root, "rules", MAX_RULES)) {
            String ruleTag = string(entry, "tag");
            String[] name = texts(entry, "name", MAX_NAME);
            if (!TAG.matcher(ruleTag).matches() || !tags.add(ruleTag)) {
                bad("rule", entry, "tag missing, invalid (letters, digits, . _ -, at most 12) or repeated");
                continue;
            }
            CompoundTag rule = new CompoundTag();
            rule.putString("tag", ruleTag);
            rule.putString("uk", name[0]);
            rule.putString("en", name[1]);
            rules.add(rule);
        }
        ListTag presets = new ListTag();
        for (JsonObject entry : objects(root, "presets", MAX_PRESETS)) {
            String rule = string(entry, "rule");
            String kind = string(entry, "kind").toLowerCase(Locale.ROOT);
            String duration = string(entry, "duration").toLowerCase(Locale.ROOT);
            String[] reason = texts(entry, "reason", MAX_REASON);
            if (!rule.isEmpty() && !tags.contains(rule)) {
                bad("preset", entry, "rule \"" + rule + "\" isn't in rules");
                continue;
            }
            if (!PRESET_KINDS.contains(kind)) {
                bad("preset", entry, "kind must be one of " + PRESET_KINDS);
                continue;
            }
            boolean temp = kind.startsWith("temp");
            if (temp && !DURATION.matcher(duration).matches()) {
                bad("preset", entry, "a " + kind + " needs a duration such as 1h or 7d");
                continue;
            }
            CompoundTag preset = new CompoundTag();
            preset.putString("rule", rule);
            preset.putString("kind", kind);
            preset.putString("duration", temp ? duration : "");
            preset.putString("uk", reason[0]);
            preset.putString("en", reason[1]);
            presets.add(preset);
        }
        Set<String> ids = new HashSet<>();
        ListTag replies = new ListTag();
        for (JsonObject entry : objects(root, "replies", MAX_REPLIES)) {
            String id = string(entry, "id");
            String[] title = texts(entry, "title", MAX_TITLE);
            String[] text = texts(entry, "text", ReportRules.MAX_REPLY);
            if (!ID.matcher(id).matches() || !ids.add(id)) {
                bad("reply", entry, "id missing, invalid or repeated");
                continue;
            }
            if (text[0].isEmpty()) {
                bad("reply", entry, "no text");
                continue;
            }
            int status = -1;
            if (entry.has("status")) {
                status = STATUSES.indexOf(string(entry, "status").toLowerCase(Locale.ROOT));
                if (status < 0) {
                    bad("reply", entry, "status must be one of " + STATUSES + " (left out)");
                }
            }
            ListTag kinds = new ListTag();
            if (entry.has("kinds") && entry.get("kinds").isJsonArray()) {
                for (JsonElement kind : entry.getAsJsonArray("kinds")) {
                    if (kind.isJsonPrimitive() && !kind.getAsString().isBlank() && kinds.size() < 20) {
                        kinds.add(StringTag.valueOf(kind.getAsString().trim().toLowerCase(Locale.ROOT)));
                    }
                }
            }
            CompoundTag reply = new CompoundTag();
            reply.putString("id", id);
            reply.putString("title_uk", title[0].isEmpty() ? id : title[0]);
            reply.putString("title_en", title[1].isEmpty() ? id : title[1]);
            reply.putString("text_uk", text[0]);
            reply.putString("text_en", text[1]);
            reply.put("kinds", kinds);
            reply.putInt("status", status);
            replies.add(reply);
        }
        tag.put("rules", rules);
        tag.put("presets", presets);
        tag.put("replies", replies);
        return tag;
    }

    private static CompoundTag empty() {
        CompoundTag tag = new CompoundTag();
        tag.put("rules", new ListTag());
        tag.put("presets", new ListTag());
        tag.put("replies", new ListTag());
        return tag;
    }

    private static List<JsonObject> objects(JsonObject root, String key, int max) {
        List<JsonObject> list = new ArrayList<>();
        if (!root.has(key)) {
            return list;
        }
        if (!root.get(key).isJsonArray()) {
            EdenLD.LOGGER.warn("[Moderation] moderation.json: \"{}\" must be a list; ignored", key);
            return list;
        }
        JsonArray array = root.getAsJsonArray(key);
        for (JsonElement element : array) {
            if (!element.isJsonObject()) {
                EdenLD.LOGGER.warn("[Moderation] moderation.json: an entry of \"{}\" isn't an object; skipped", key);
                continue;
            }
            if (list.size() >= max) {
                EdenLD.LOGGER.warn("[Moderation] moderation.json: more than {} \"{}\"; the rest are skipped", max, key);
                break;
            }
            list.add(element.getAsJsonObject());
        }
        return list;
    }

    private static String string(JsonObject entry, String key) {
        JsonElement value = entry.get(key);
        return value != null && value.isJsonPrimitive() ? value.getAsString().trim() : "";
    }

    /**
     * {@code {"uk": …, "en": …}} (or one plain string for both) as {uk, en}, one line each, cut at {@code max}; a
     * missing language takes the other's text.
     */
    private static String[] texts(JsonObject entry, String key, int max) {
        JsonElement value = entry.get(key);
        String uk = "", en = "";
        if (value != null && value.isJsonPrimitive()) {
            uk = en = value.getAsString();
        } else if (value != null && value.isJsonObject()) {
            uk = string(value.getAsJsonObject(), "uk");
            en = string(value.getAsJsonObject(), "en");
        }
        uk = clean(uk, max);
        en = clean(en, max);
        return new String[]{uk.isEmpty() ? en : uk, en.isEmpty() ? uk : en};
    }

    private static String clean(String text, int max) {
        String cleaned = text.replaceAll("[\\p{Cntrl}&&[^\\n]]", " ").trim();
        return cleaned.length() > max ? cleaned.substring(0, max) : cleaned;
    }

    private static void bad(String what, JsonObject entry, String why) {
        String shown = entry.toString();
        EdenLD.LOGGER.warn("[Moderation] moderation.json: skipped a {} ({}): {}", what, why,
                shown.length() > 200 ? shown.substring(0, 200) + "…" : shown);
    }
}
