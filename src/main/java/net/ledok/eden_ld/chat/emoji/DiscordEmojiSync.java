package net.ledok.eden_ld.chat.emoji;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.ledok.eden_ld.EdenLD;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * Keeps emoji.json in step with the Discord server's own emojis, read through a bot the owner
 * adds to their server (config {@code chat.discord_bot_token} / {@code chat.discord_guild_id};
 * the bot needs no permissions, only membership). New emojis are appended under their Discord
 * name, and the in-game names chosen in emoji.json are kept (matched by id). Animated emojis are marked as such.
 * <p>
 * Audit M-10: characters go by file position, so the merge never removes an entry — that shifted every later emoji
 * (stored chat lines then showed the wrong one). An emoji deleted on Discord stays as an empty placeholder under its
 * name; placeholders, {@code _} comment keys, links, and ids this Discord server never had (other servers', pasted by
 * hand) stay as they are; emojis Discord marks unavailable (lost boost slots) keep their entry. Which ids came from this
 * server is remembered in the list's {@value #SEEN_KEY} (per guild id). An empty answer from Discord changes nothing.
 */
final class DiscordEmojiSync {

    private static final String API = "https://discord.com/api/v10/guilds/%s/emojis";

    /** Where the ids seen on each Discord server are kept, inside the emojis object ({@code _} keys aren't emojis). */
    static final String SEEN_KEY = "_discord_ids";

    private record Remote(String name, boolean animated, boolean available) {
    }

    private DiscordEmojiSync() {
    }

    static boolean enabled() {
        return !EdenLD.CONFIG.chat.discord_bot_token.isBlank() && !EdenLD.CONFIG.chat.discord_guild_id.isBlank();
    }

    /**
     * The emoji list merged with the server's current emojis. Returns {@code list} itself when
     * Discord can't be reached (the file stays as it is).
     */
    static JsonObject merge(JsonObject list, HttpClient http) {
        Map<String, Remote> remote;
        try {
            remote = fetch(http);
        } catch (IOException e) {
            EdenLD.LOGGER.warn("[Emoji] Discord sync failed: {}", e.getMessage());
            return list;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return list;
        }
        if (remote.isEmpty()) {
            // Audit M-10: a wrong guild or a hiccup answering "no emojis" would have emptied the list and saved it.
            EdenLD.LOGGER.warn("[Emoji] Discord sync: the server answered with no emojis; the list stays as it is.");
            return list;
        }
        String guild = EdenLD.CONFIG.chat.discord_guild_id.trim();
        // Ids seen on this Discord server before (only those can be "deleted there"), plus every one it has now.
        Set<String> seen = new LinkedHashSet<>(seenIds(list, guild));
        seen.addAll(remote.keySet());
        JsonObject merged = new JsonObject();
        Set<String> kept = new HashSet<>();
        int removed = 0;
        // Every entry keeps its place (audit M-10: its position is its character) and its in-game name.
        for (Map.Entry<String, JsonElement> entry : list.entrySet()) {
            if (entry.getKey().equals(SEEN_KEY)) {
                continue;
            }
            String raw = entry.getValue().isJsonPrimitive() ? entry.getValue().getAsString().trim() : null;
            String id = raw == null || entry.getKey().startsWith("_") ? null : EmojiRegistry.idOf(raw);
            if (id == null) {
                // Comments, placeholders and values that aren't emojis: untouched.
                merged.add(entry.getKey(), entry.getValue());
                continue;
            }
            kept.add(id);
            Remote emoji = remote.get(id);
            if (emoji != null) {
                // Unavailable ones keep what the file says (Discord may give the slot back).
                merged.addProperty(entry.getKey(), emoji.available() ? value(id, emoji) : raw);
            } else if (seen.contains(id)) {
                // Deleted on this Discord server: an empty placeholder, so no later emoji shifts.
                merged.addProperty(entry.getKey(), "");
                removed++;
            } else {
                // Never on this server (another server's id, pasted by hand): left alone.
                merged.add(entry.getKey(), entry.getValue());
            }
        }
        int added = 0;
        for (Map.Entry<String, Remote> entry : remote.entrySet()) {
            if (kept.contains(entry.getKey()) || !entry.getValue().available()) {
                continue;
            }
            merged.addProperty(freeName(merged, entry.getValue().name()), value(entry.getKey(), entry.getValue()));
            added++;
        }
        JsonObject seenByGuild = list.has(SEEN_KEY) && list.get(SEEN_KEY).isJsonObject()
                ? list.getAsJsonObject(SEEN_KEY).deepCopy() : new JsonObject();
        JsonArray seenArray = new JsonArray();
        seen.forEach(seenArray::add);
        seenByGuild.add(guild, seenArray);
        merged.add(SEEN_KEY, seenByGuild);
        if (added > 0 || removed > 0) {
            EdenLD.LOGGER.info("[Emoji] Discord sync: {} added, {} removed.", added, removed);
        }
        return merged;
    }

    /** The ids this list's sync has seen on Discord server {@code guild} so far. */
    private static Set<String> seenIds(JsonObject list, String guild) {
        Set<String> ids = new LinkedHashSet<>();
        if (list.has(SEEN_KEY) && list.get(SEEN_KEY).isJsonObject()) {
            JsonElement known = list.getAsJsonObject(SEEN_KEY).get(guild);
            if (known != null && known.isJsonArray()) {
                for (JsonElement id : known.getAsJsonArray()) {
                    if (id.isJsonPrimitive()) {
                        ids.add(id.getAsString());
                    }
                }
            }
        }
        return ids;
    }

    /** The server's emojis by id, unavailable ones (lost boost slots) marked as such. */
    private static Map<String, Remote> fetch(HttpClient http) throws IOException, InterruptedException {
        HttpResponse<String> response = http.send(HttpRequest.newBuilder(URI.create(
                                String.format(API, EdenLD.CONFIG.chat.discord_guild_id.trim())))
                        .header("Authorization", "Bot " + EdenLD.CONFIG.chat.discord_bot_token.trim())
                        .header("User-Agent", "DiscordBot (https://minestar.com.ua, 1) Eden_LD")
                        .timeout(Duration.ofSeconds(15)).GET().build(),
                HttpResponse.BodyHandlers.ofString());
        if (response.statusCode() != 200) {
            throw new IOException("Discord answered " + response.statusCode()
                    + (response.statusCode() == 401 ? " (check chat.discord_bot_token)"
                    : response.statusCode() == 403 || response.statusCode() == 404
                    ? " (is the bot in the server? check chat.discord_guild_id)" : ""));
        }
        Map<String, Remote> emojis = new LinkedHashMap<>();
        JsonArray array = JsonParser.parseString(response.body()).getAsJsonArray();
        for (JsonElement element : array) {
            JsonObject emoji = element.getAsJsonObject();
            boolean available = !emoji.has("available") || emoji.get("available").getAsBoolean();
            emojis.put(emoji.get("id").getAsString(), new Remote(emoji.get("name").getAsString(),
                    emoji.has("animated") && emoji.get("animated").getAsBoolean(), available));
        }
        return emojis;
    }

    private static String value(String id, Remote emoji) {
        return emoji.animated() ? "a:" + id : id;
    }

    /** A typeable in-game name, unique in the list ("name", "name_2", …). */
    private static String freeName(JsonObject list, String discordName) {
        String base = discordName.replaceAll("[^A-Za-z0-9_\\-]", "_");
        if (base.length() > 28) {
            base = base.substring(0, 28);
        }
        if (base.isEmpty()) {
            base = "emoji";
        }
        String name = base;
        for (int i = 2; hasName(list, name); i++) {
            name = base + "_" + i;
        }
        return name;
    }

    private static boolean hasName(JsonObject list, String name) {
        for (String key : list.keySet()) {
            if (key.equalsIgnoreCase(name)) {
                return true;
            }
        }
        return false;
    }
}
