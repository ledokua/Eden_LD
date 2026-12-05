package net.ledok.eden_ld.chat.announce;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * {@code config/eden_ld/announcements.json} (1.3.153): the server tips posted to the Global chat every
 * {@link #interval_min_minutes}–{@link #interval_max_minutes} minutes ({@link Announcements}). Plain data and the pure
 * rules on it (no game state), so the unit tests can read it.
 * <p>
 * Its own file with its own Gson rather than an {@code EdenConfig} section: {@code EdenConfig}'s Gson escapes
 * {@code '}, {@code <}, {@code >} and {@code =} ({@code '}…), which would mangle Ukrainian apostrophes and color
 * tags in a file the owner edits by hand.
 */
public final class AnnouncementsConfig {

    static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    public boolean enabled = true;
    /** The wait between two tips is picked at random between these (minutes, both inclusive). */
    public int interval_min_minutes = 15;
    public int interval_max_minutes = 30;
    /** The wait only counts down while at least this many players are online (0 or 1: anyone). */
    public int min_players = 1;
    /** The language a player gets when a tip has no text in theirs (then any text the tip has). */
    public String default_language = "uk_ua";
    public List<Message> messages = defaultMessages();

    public static final class Message {
        public String id = "";
        public boolean enabled = true;
        /** How likely the random pick is to choose it, relative to the others; 0 or less = only {@code /eden announce send}. */
        public double weight = 1.0;
        /** Language code ({@code uk_ua}, {@code en_us}, …) → the text, with Eden's chat formatting. */
        public Map<String, String> texts = new LinkedHashMap<>();

        public Message() {
        }

        Message(String id, Map<String, String> texts) {
            this.id = id;
            this.texts = new LinkedHashMap<>(texts);
        }

        /** Whether the random pick may choose it. */
        public boolean pickable() {
            return enabled && weight > 0 && hasText();
        }

        public boolean hasText() {
            return texts.values().stream().anyMatch(text -> text != null && !text.isBlank());
        }

        /** The text for {@code locale}, else for {@code fallback}, else any; null when it has none. */
        @Nullable
        public String text(@Nullable String locale, @Nullable String fallback) {
            String text = locale == null ? null : texts.get(locale.toLowerCase(Locale.ROOT));
            if (text == null || text.isBlank()) {
                text = fallback == null ? null : texts.get(fallback.toLowerCase(Locale.ROOT));
            }
            if (text == null || text.isBlank()) {
                text = texts.values().stream().filter(value -> value != null && !value.isBlank()).findFirst()
                        .orElse(null);
            }
            return text;
        }
    }

    /** LeDok's first tip (2026-12-06): suggestions go to the hub's Reports tab. */
    static List<Message> defaultMessages() {
        Map<String, String> texts = new LinkedHashMap<>();
        texts.put("uk_ua", "Маєте ідеї, як покращити сервер, або щось не подобається? Пишіть у «Пропозиції»! Це можна "
                + "зробити прямо в грі за 5 хв: натисніть {key:key.eden_ld.hub} → відкрийте розділ "
                + "[«Звернення»](hub:reports) → натисніть «Нове звернення».");
        texts.put("en_us", "Have ideas to make the server better, or don't like something? Post them in Suggestions! "
                + "It takes 5 minutes right in the game: press {key:key.eden_ld.hub} → open [Reports](hub:reports) "
                + "→ press New report.");
        List<Message> list = new ArrayList<>();
        list.add(new Message("suggestions", texts));
        return list;
    }

    /** Nulls from a hand-edited file filled in, bad numbers made usable. Returns this. */
    public AnnouncementsConfig fillMissing() {
        if (messages == null) {
            messages = new ArrayList<>();
        }
        messages.removeIf(java.util.Objects::isNull);
        for (Message message : messages) {
            if (message.id == null) {
                message.id = "";
            }
            if (message.texts == null) {
                message.texts = new LinkedHashMap<>();
            }
        }
        if (default_language == null || default_language.isBlank()) {
            default_language = "uk_ua";
        }
        default_language = default_language.toLowerCase(Locale.ROOT);
        if (interval_min_minutes < 1) {
            interval_min_minutes = 1;
        }
        if (interval_max_minutes < interval_min_minutes) {
            interval_max_minutes = interval_min_minutes;
        }
        if (min_players < 0) {
            min_players = 0;
        }
        return this;
    }

    @Nullable
    public Message byId(String id) {
        for (Message message : messages) {
            if (message.id.equals(id)) {
                return message;
            }
        }
        return null;
    }

    /** Ids used more than once (only the first of each is reachable by {@code send}). */
    public List<String> duplicateIds() {
        java.util.Set<String> seen = new java.util.HashSet<>();
        List<String> duplicates = new ArrayList<>();
        for (Message message : messages) {
            if (!seen.add(message.id) && !duplicates.contains(message.id)) {
                duplicates.add(message.id);
            }
        }
        return duplicates;
    }

    public static AnnouncementsConfig parse(String json) {
        AnnouncementsConfig config = GSON.fromJson(json, AnnouncementsConfig.class);
        if (config == null) {
            throw new com.google.gson.JsonParseException("empty file");
        }
        return config.fillMissing();
    }

    public String toJson() {
        return GSON.toJson(this);
    }
}
