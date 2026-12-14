package net.ledok.eden_ld.chat.emoji;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.ledok.eden_ld.EdenLD;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;

/**
 * Guest emojis: custom emojis that came in from Discord but aren't in emoji.json (other servers'
 * emojis via Nitro, or ones not listed yet). Each keeps a character of its own (U+F8000 on) across
 * restarts — players can favorite them — in {@code config/eden_ld/emoji/guests.json}. When the
 * store is full, the guest seen longest ago makes room.
 * <p>
 * Audit L-20: characters are handed out round-robin from the one after the last given ({@code _next} in the file), so
 * an evicted guest's character is reused only after the other ~3,600 free ones — stored lines (chat history, guild,
 * party and DM chat) that still hold it don't turn into the newcomer at once. Not a guarantee: after that many new
 * guests an old line can still show another emoji. Audit M-7: the file is written whole (temp file, then a move), and
 * an unreadable one is set aside rather than overwritten.
 */
final class GuestEmojis {

    static final int FIRST_CODEPOINT = 0xF8000;
    static final int LAST_CODEPOINT = 0xF8FFF;
    private static final int MAX_GUESTS = 500;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    record Guest(String id, String name, boolean animated, int codepoint, long seen) {
    }

    private final Path file;
    private final Map<String, Guest> byId = new LinkedHashMap<>();
    /** Where the next free character is looked for (offset from {@link #FIRST_CODEPOINT}). */
    private int next;

    GuestEmojis(Path file) {
        this.file = file;
    }

    synchronized void load() {
        byId.clear();
        next = 0;
        if (!Files.exists(file)) {
            return;
        }
        try {
            String text = Files.readString(file);
            if (text.isBlank()) {
                throw new IOException("the file is empty");
            }
            JsonObject root = JsonParser.parseString(text).getAsJsonObject();
            Map<String, Guest> read = new LinkedHashMap<>();
            int highest = -1;
            for (Map.Entry<String, JsonElement> entry : root.entrySet()) {
                if (entry.getKey().startsWith("_")) {
                    continue;
                }
                JsonObject guest = entry.getValue().getAsJsonObject();
                int codepoint = guest.get("codepoint").getAsInt();
                if (codepoint < FIRST_CODEPOINT || codepoint > LAST_CODEPOINT) {
                    continue;
                }
                read.put(entry.getKey(), new Guest(entry.getKey(), guest.get("name").getAsString(),
                        guest.get("animated").getAsBoolean(), codepoint, guest.get("seen").getAsLong()));
                highest = Math.max(highest, codepoint - FIRST_CODEPOINT);
            }
            byId.putAll(read);
            int size = LAST_CODEPOINT - FIRST_CODEPOINT + 1;
            next = root.has("_next") && root.get("_next").isJsonPrimitive()
                    ? Math.floorMod(root.get("_next").getAsInt(), size) : (highest + 1) % size;
        } catch (IOException | RuntimeException e) {
            // Audit M-7: set aside, so the next save (holding only new guests) doesn't replace what might be repaired.
            Path aside = file.resolveSibling(file.getFileName() + ".broken-" + System.currentTimeMillis());
            EdenLD.LOGGER.error("[Emoji] Can't read {}; moved to {} and starting without guests.", file, aside, e);
            byId.clear();
            try {
                Files.move(file, aside);
            } catch (IOException moveError) {
                EdenLD.LOGGER.error("[Emoji] Can't move {} aside.", file, moveError);
            }
        }
    }

    synchronized List<Guest> all() {
        return new ArrayList<>(byId.values());
    }

    synchronized Guest get(String id) {
        return byId.get(id);
    }

    /**
     * Registers a new guest (or refreshes a known one), making room when full — never evicting
     * one in {@code keep} (favorites). Null when there's no room. The guest that made room goes to
     * {@code evicted} (under this store's lock: keep it quick), so its image and cached file go too
     * — before, the 500-guest cap bounded only this list (review finding 40).
     */
    synchronized Guest add(String id, String name, boolean animated, Set<String> keep, Consumer<Guest> evicted) {
        long now = System.currentTimeMillis();
        Guest known = byId.get(id);
        if (known != null) {
            Guest refreshed = new Guest(id, known.name(), known.animated(), known.codepoint(), now);
            byId.put(id, refreshed);
            return refreshed;
        }
        if (byId.size() >= MAX_GUESTS) {
            byId.values().stream().filter(guest -> !keep.contains(guest.id()))
                    .min(Comparator.comparingLong(Guest::seen))
                    .ifPresent(oldest -> {
                        byId.remove(oldest.id());
                        evicted.accept(oldest);
                    });
        }
        if (byId.size() >= MAX_GUESTS) {
            return null;
        }
        BitSet used = new BitSet();
        byId.values().forEach(guest -> used.set(guest.codepoint() - FIRST_CODEPOINT));
        // Round-robin from the last one given (audit L-20): a just-freed character waits for every other free one.
        int size = LAST_CODEPOINT - FIRST_CODEPOINT + 1;
        int free = used.nextClearBit(next);
        if (free >= size) {
            free = used.nextClearBit(0);
        }
        if (free >= size) {
            return null;
        }
        next = (free + 1) % size;
        Guest guest = new Guest(id, name, animated, FIRST_CODEPOINT + free, now);
        byId.put(id, guest);
        return guest;
    }

    synchronized void save() {
        JsonObject root = new JsonObject();
        byId.values().forEach(guest -> {
            JsonObject entry = new JsonObject();
            entry.addProperty("name", guest.name());
            entry.addProperty("animated", guest.animated());
            entry.addProperty("codepoint", guest.codepoint());
            entry.addProperty("seen", guest.seen());
            root.add(guest.id(), entry);
        });
        root.addProperty("_next", next);
        try {
            // Audit M-7: written whole, so a crash or full disk mid-write leaves the old file.
            net.ledok.eden_ld.hub.wardrobe.WardrobeFiles.write(file, GSON.toJson(root));
        } catch (IOException e) {
            EdenLD.LOGGER.error("[Emoji] Can't save {}.", file, e);
        }
    }
}
