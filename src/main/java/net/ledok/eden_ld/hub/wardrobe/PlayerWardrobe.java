package net.ledok.eden_ld.hub.wardrobe;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/**
 * One player's file in the wardrobe folder ({@code players/<uuid>.json}): what they own and what they picked, one
 * block per item type. Plain Java (Gson only), so the format is unit-tested without a game.
 * <pre>
 * {
 *   "name": "Le_Dok",
 *   "themes":      { "owned": ["eden_ld:dark"],   "selected": "eden_ld:dark" },
 *   "backgrounds": { "owned": ["eden_ld:aurora"], "selected": "eden_ld:aurora" },
 *   "titles":      { "owned": [...], "active": "...", "passive": [...] }
 * }
 * </pre>
 * Blocks and keys this version doesn't know (written by a newer Eden, or by staff) are kept as they are and written
 * back, so a rewrite never drops them. Not thread-safe: the store only touches it on the server thread.
 */
public final class PlayerWardrobe {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();
    private static final String NAME = "name";
    private static final String THEMES = "themes";
    private static final String BACKGROUNDS = "backgrounds";
    private static final String TITLES = "titles";

    /** The player's last known name: only for staff reading the folder (the uuid in the file name counts). */
    private String name = "";
    private final Looks themes;
    private final Looks backgrounds;
    private final Titles titles;
    /** Top-level blocks this version doesn't know, in file order. */
    private final JsonObject other;

    public PlayerWardrobe() {
        this("", new Looks(), new Looks(), new Titles(), new JsonObject());
    }

    private PlayerWardrobe(String name, Looks themes, Looks backgrounds, Titles titles, JsonObject other) {
        this.name = name;
        this.themes = themes;
        this.backgrounds = backgrounds;
        this.titles = titles;
        this.other = other;
    }

    /** Reads a player file; throws {@link JsonParseException} (or {@link IllegalStateException}) when it isn't one. */
    public static PlayerWardrobe parse(String json) {
        // A byte-order mark (some editors write one) would fail the parse: it isn't part of the content.
        JsonElement root = JsonParser.parseString(json.startsWith("\uFEFF") ? json.substring(1) : json);
        if (!root.isJsonObject()) {
            throw new JsonParseException("A wardrobe file must be a JSON object");
        }
        JsonObject object = root.getAsJsonObject().deepCopy();
        String name = object.has(NAME) ? object.remove(NAME).getAsString() : "";
        Looks themes = Looks.parse(object.remove(THEMES));
        Looks backgrounds = Looks.parse(object.remove(BACKGROUNDS));
        Titles titles = Titles.parse(object.remove(TITLES));
        return new PlayerWardrobe(name, themes, backgrounds, titles, object);
    }

    /** The file's text: known blocks first, then the unknown ones as read. */
    public String toJson() {
        JsonObject root = new JsonObject();
        root.addProperty(NAME, name);
        root.add(THEMES, themes.toJson());
        root.add(BACKGROUNDS, backgrounds.toJson());
        root.add(TITLES, titles.toJson());
        for (Map.Entry<String, JsonElement> entry : other.entrySet()) {
            root.add(entry.getKey(), entry.getValue().deepCopy());
        }
        return GSON.toJson(root);
    }

    public PlayerWardrobe copy() {
        return parse(toJson());
    }

    public String name() {
        return name;
    }

    public void setName(String name) {
        this.name = name == null ? "" : name;
    }

    public Looks themes() {
        return themes;
    }

    public Looks backgrounds() {
        return backgrounds;
    }

    public Titles titles() {
        return titles;
    }

    /** Unknown top-level blocks (read-only view of what is kept). */
    public Set<String> otherBlocks() {
        return Collections.unmodifiableSet(other.keySet());
    }

    /** A look type (themes, backgrounds): the ids the player owns (given or bought) and the one they picked. */
    public static final class Looks {

        private final LinkedHashSet<String> owned = new LinkedHashSet<>();
        /** The picked id; "" = nothing picked (the type's default). */
        private String selected = "";
        private final JsonObject other;

        Looks() {
            this(new JsonObject());
        }

        private Looks(JsonObject other) {
            this.other = other;
        }

        static Looks parse(JsonElement element) {
            if (element == null || element.isJsonNull()) {
                return new Looks();
            }
            JsonObject object = element.getAsJsonObject();
            Looks looks = new Looks(object);
            readStrings(object.remove("owned"), looks.owned);
            JsonElement selected = object.remove("selected");
            looks.selected = selected == null || selected.isJsonNull() ? "" : selected.getAsString();
            return looks;
        }

        JsonObject toJson() {
            JsonObject object = new JsonObject();
            object.add("owned", strings(owned));
            object.addProperty("selected", selected);
            other.entrySet().forEach(entry -> object.add(entry.getKey(), entry.getValue().deepCopy()));
            return object;
        }

        public Set<String> owned() {
            return Collections.unmodifiableSet(owned);
        }

        /** Gives ({@code own} true) or takes an id; true when that changed anything. */
        public boolean setOwned(String id, boolean own) {
            return own ? owned.add(id) : owned.remove(id);
        }

        public String selected() {
            return selected;
        }

        /** True when the pick changed. */
        public boolean select(String id) {
            String value = id == null ? "" : id;
            if (value.equals(selected)) {
                return false;
            }
            selected = value;
            return true;
        }
    }

    /**
     * Titles (Eden 1.3.134 phase 2): the ids owned, the one shown ({@code active}, "" = none), those in passive
     * slots, and those given while the player was offline that they haven't been told about yet ({@code unseen}: the
     * "you received a title" line waits for their next join). Only stored here; what they mean lives with the titles
     * code ({@code hub.title}).
     */
    public static final class Titles {

        private final LinkedHashSet<String> owned = new LinkedHashSet<>();
        private String active = "";
        private final LinkedHashSet<String> passive = new LinkedHashSet<>();
        private final LinkedHashSet<String> unseen = new LinkedHashSet<>();
        private final JsonObject other;

        Titles() {
            this(new JsonObject());
        }

        private Titles(JsonObject other) {
            this.other = other;
        }

        static Titles parse(JsonElement element) {
            if (element == null || element.isJsonNull()) {
                return new Titles();
            }
            JsonObject object = element.getAsJsonObject();
            Titles titles = new Titles(object);
            readStrings(object.remove("owned"), titles.owned);
            JsonElement active = object.remove("active");
            titles.active = active == null || active.isJsonNull() ? "" : active.getAsString();
            readStrings(object.remove("passive"), titles.passive);
            readStrings(object.remove("unseen"), titles.unseen);
            return titles;
        }

        JsonObject toJson() {
            JsonObject object = new JsonObject();
            object.add("owned", strings(owned));
            object.addProperty("active", active);
            object.add("passive", strings(passive));
            if (!unseen.isEmpty()) {
                object.add("unseen", strings(unseen));
            }
            other.entrySet().forEach(entry -> object.add(entry.getKey(), entry.getValue().deepCopy()));
            return object;
        }

        /** The owned ids, in the order they were given; change through {@link #setOwned}. */
        public Set<String> owned() {
            return Collections.unmodifiableSet(owned);
        }

        public boolean setOwned(String id, boolean own) {
            return own ? owned.add(id) : owned.remove(id);
        }

        public String active() {
            return active;
        }

        /** True when it changed; "" = no title shown. */
        public boolean setActive(String id) {
            String value = id == null ? "" : id;
            if (value.equals(active)) {
                return false;
            }
            active = value;
            return true;
        }

        /** The passive slots' ids in slot order; change it directly (it is the live set). */
        public LinkedHashSet<String> passive() {
            return passive;
        }

        /** Titles given while offline, not yet announced to the player (the live set; emptied at their join). */
        public LinkedHashSet<String> unseen() {
            return unseen;
        }
    }

    private static void readStrings(JsonElement element, Set<String> into) {
        if (element == null || element.isJsonNull()) {
            return;
        }
        for (JsonElement value : element.getAsJsonArray()) {
            into.add(value.getAsString());
        }
    }

    private static JsonArray strings(Set<String> values) {
        JsonArray array = new JsonArray();
        values.forEach(array::add);
        return array;
    }
}
