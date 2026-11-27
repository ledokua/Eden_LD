package net.ledok.eden_ld.hub.title;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonParser;
import com.google.gson.JsonPrimitive;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;

/**
 * Reads title definition files ({@code eden_ld_wardrobe/titles/*.json} except {@code rules.json}; plan 2026-11-27,
 * section 2). Plain Java, so the format is unit-tested without a game. A file is one JSON object, title id → title:
 * <pre>
 * {
 *   "base_contest_autumn_2026_1": {
 *     "name": { "uk_ua": "Архітектор Едему · Осінь 2026", "en_us": "Architect of Eden · Autumn 2026" },
 *     "description": { "uk_ua": "…", "en_us": "…" },
 *     "format": { "color": "#f0c040", "bold": false },        // or { "gradient": ["#5fd068", "#ff9a3c"] }
 *                                                             // or { "legacy": "&6&l" } / { "legacy": "&#f0c040✦ {name}" }
 *     "active":  [ { "attribute": "minecraft:player.block_interaction_range", "amount": 3.0 } ],
 *     "passive": [ { "attribute": "minecraft:player.block_interaction_range", "amount": 1.0, "operation": "add_value" } ],
 *     "sort": 10
 *   }
 * }
 * </pre>
 * A broken title is skipped with a warning and the rest load: staff edit these by hand, and one typo must not take
 * every title away. Whether an attribute exists is the server's check ({@code Titles}), not this parser's.
 */
public final class TitleDefinitions {

    /**
     * Longest name a title may show, in visible characters (codes don't count); longer names are cut. The plan said
     * "about 32"; 36 lets the approved «Учасник Конкурсу баз · Осінь 2026» / "Base Contest Entrant · Autumn 2026"
     * (33 and 34) through whole.
     */
    public static final int MAX_VISIBLE = 36;
    /** Title ids: they become part of attribute modifier ids ({@code eden_ld:title/<id>/active/0}). */
    private static final Pattern ID = Pattern.compile("[a-z0-9_.\\-/]{1,64}");
    private static final Pattern HEX = Pattern.compile("#?[0-9a-fA-F]{6}");
    /** In a legacy template, where the name goes; without it the codes come before the name. */
    public static final String NAME_SLOT = "{name}";
    private static final int MAX_EFFECTS = 16;
    /**
     * Wire bounds of the {@code TitleDefs} payload (a longer string would fail to encode and drop the player): a
     * description's characters, a name's raw length with its codes, a language code, an attribute id.
     */
    static final int MAX_DESCRIPTION = 256;
    static final int MAX_RAW_NAME = 512;
    static final int MAX_LANGUAGE = 16;
    static final int MAX_ATTRIBUTE = 128;

    /**
     * What the season's first start writes into an empty {@code titles/} folder: the autumn 2026 base contest and
     * beta titles (LeDok, 2026-11-27). The reach values of places 2 and 3 were proposals; edit them in the file.
     */
    public static final String DEFAULTS = """
            {
              "base_contest_autumn_2026_1": {
                "name": { "uk_ua": "Архітектор Едему · Осінь 2026", "en_us": "Architect of Eden · Autumn 2026" },
                "description": { "uk_ua": "1 місце «Конкурсу баз», осінь 2026", "en_us": "1st place, «Base contest», autumn 2026" },
                "format": { "color": "#f0c040" },
                "active":  [ { "attribute": "minecraft:player.block_interaction_range", "amount": 3.0 } ],
                "passive": [ { "attribute": "minecraft:player.block_interaction_range", "amount": 1.0 } ],
                "sort": 10
              },
              "base_contest_autumn_2026_2": {
                "name": { "uk_ua": "Майстер будівель · Осінь 2026", "en_us": "Master Builder · Autumn 2026" },
                "description": { "uk_ua": "2 місце «Конкурсу баз», осінь 2026", "en_us": "2nd place, «Base contest», autumn 2026" },
                "format": { "color": "#c8d0dc" },
                "active":  [ { "attribute": "minecraft:player.block_interaction_range", "amount": 2.0 } ],
                "passive": [ { "attribute": "minecraft:player.block_interaction_range", "amount": 0.5 } ],
                "sort": 11
              },
              "base_contest_autumn_2026_3": {
                "name": { "uk_ua": "Будівничий Едему · Осінь 2026", "en_us": "Builder of Eden · Autumn 2026" },
                "description": { "uk_ua": "3 місце «Конкурсу баз», осінь 2026", "en_us": "3rd place, «Base contest», autumn 2026" },
                "format": { "color": "#d08a4a" },
                "active":  [ { "attribute": "minecraft:player.block_interaction_range", "amount": 1.5 } ],
                "passive": [ { "attribute": "minecraft:player.block_interaction_range", "amount": 0.5 } ],
                "sort": 12
              },
              "base_contest_autumn_2026_entrant": {
                "name": { "uk_ua": "Учасник Конкурсу баз · Осінь 2026", "en_us": "Base Contest Entrant · Autumn 2026" },
                "description": { "uk_ua": "Учасник «Конкурсу баз», осінь 2026", "en_us": "Took part in the «Base contest», autumn 2026" },
                "format": { "color": "#a0a8b0" },
                "active":  [ { "attribute": "minecraft:player.block_interaction_range", "amount": 0.5 } ],
                "sort": 13
              },
              "beta_autumn_2026": {
                "name": { "uk_ua": "Бета Едему · Осінь 2026", "en_us": "Eden Autumn beta 2026" },
                "description": { "uk_ua": "+0.33 удачі (~5% більше здобичі)", "en_us": "+0.33 Luck (~5% more loot)" },
                "format": { "gradient": ["#5fd068", "#ff9a3c"] },
                "active": [ { "attribute": "minecraft:generic.luck", "amount": 0.33, "operation": "add_value" } ],
                "sort": 20
              }
            }
            """;

    private TitleDefinitions() {
    }

    /** What a parse found: the titles in file order, and one line per problem (for the log). */
    public record Parsed(Map<String, TitleDefinition> titles, List<String> warnings) {
    }

    /**
     * Reads one definitions file. Throws {@link JsonParseException} (or {@link IllegalStateException}) only when the
     * file isn't a JSON object at all; problems inside a title are warnings.
     */
    public static Parsed parse(String json) {
        JsonElement root = JsonParser.parseString(json);
        if (!root.isJsonObject()) {
            throw new JsonParseException("A titles file must be a JSON object (title id -> title)");
        }
        Map<String, TitleDefinition> titles = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>();
        for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject().entrySet()) {
            String id = entry.getKey();
            if (!ID.matcher(id).matches()) {
                warnings.add("\"" + id + "\": not a valid title id (lowercase a-z, 0-9, _ . - / only, up to 64); skipped");
                continue;
            }
            try {
                TitleDefinition title = title(id, entry.getValue(), warnings);
                if (title != null) {
                    titles.put(id, title);
                }
            } catch (RuntimeException e) {
                warnings.add(id + ": " + e.getMessage() + "; skipped");
            }
        }
        return new Parsed(titles, warnings);
    }

    /**
     * Several files' titles together, in the given order: a title id found again replaces the earlier one (with a
     * warning naming the file). The result is sorted by {@code sort}, then id.
     */
    public static Map<String, TitleDefinition> merge(List<Map.Entry<String, Parsed>> files, List<String> warnings) {
        Map<String, TitleDefinition> all = new LinkedHashMap<>();
        for (Map.Entry<String, Parsed> file : files) {
            for (String warning : file.getValue().warnings()) {
                warnings.add(file.getKey() + ": " + warning);
            }
            for (TitleDefinition title : file.getValue().titles().values()) {
                if (all.put(title.id(), title) != null) {
                    warnings.add(file.getKey() + ": " + title.id() + " is defined again; this one is used");
                }
            }
        }
        List<TitleDefinition> sorted = new ArrayList<>(all.values());
        sorted.sort(Comparator.comparingInt(TitleDefinition::sort).thenComparing(TitleDefinition::id));
        Map<String, TitleDefinition> result = new LinkedHashMap<>();
        sorted.forEach(title -> result.put(title.id(), title));
        return result;
    }

    @org.jetbrains.annotations.Nullable
    private static TitleDefinition title(String id, JsonElement element, List<String> warnings) {
        if (!element.isJsonObject()) {
            warnings.add(id + ": not an object; skipped");
            return null;
        }
        JsonObject object = element.getAsJsonObject();
        Map<String, String> names = texts(object.get("name"));
        if (names.isEmpty()) {
            warnings.add(id + ": no \"name\"; skipped");
            return null;
        }
        Map<String, String> descriptions = new LinkedHashMap<>();
        for (Map.Entry<String, String> text : texts(object.get("description")).entrySet()) {
            String cut = cutCodepoints(text.getValue(), MAX_DESCRIPTION);
            if (!cut.equals(text.getValue())) {
                warnings.add(id + ": the " + text.getKey() + " description is longer than " + MAX_DESCRIPTION
                        + " characters; cut");
            }
            descriptions.put(text.getKey(), cut);
        }
        String legacy = null;
        TitleDefinition.Format format = TitleDefinition.Format.PLAIN;
        JsonElement formatElement = object.get("format");
        if (formatElement != null && !formatElement.isJsonNull()) {
            if (!formatElement.isJsonObject()) {
                warnings.add(id + ": \"format\" is not an object; shown plain");
            } else {
                JsonObject formatObject = formatElement.getAsJsonObject();
                legacy = formatObject.has("legacy") ? formatObject.get("legacy").getAsString() : null;
                format = format(id, formatObject, warnings);
            }
        }
        Map<String, String> shown = new LinkedHashMap<>();
        for (Map.Entry<String, String> name : names.entrySet()) {
            String text = format.kind() == TitleDefinition.Kind.LEGACY ? applyLegacy(legacy, name.getValue())
                    : name.getValue();
            String cut = format.kind() == TitleDefinition.Kind.LEGACY ? cutVisible(text, MAX_VISIBLE)
                    : cutCodepoints(text, MAX_VISIBLE);
            if (!cut.equals(text)) {
                warnings.add(id + ": the " + name.getKey() + " name is longer than " + MAX_VISIBLE
                        + " visible characters; cut to \"" + cut + "\"");
            }
            if (cut.length() > MAX_RAW_NAME) {
                warnings.add(id + ": the " + name.getKey() + " name has too many codes (over " + MAX_RAW_NAME
                        + " characters with them); shown without its codes");
                cut = stripCodes(cut);
            }
            shown.put(name.getKey(), cut);
        }
        int sort = 0;
        if (object.has("sort")) {
            JsonElement value = object.get("sort");
            if (value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
                sort = value.getAsInt();
            } else {
                warnings.add(id + ": \"sort\" is not a number; 0 used");
            }
        }
        return new TitleDefinition(id, shown, descriptions, format, effects(id, "active", object.get("active"), warnings),
                effects(id, "passive", object.get("passive"), warnings), sort);
    }

    /** {@code "text"} (every language) or {@code {"uk_ua": "…", "en_us": "…"}}; blank values are dropped. */
    private static Map<String, String> texts(JsonElement element) {
        Map<String, String> texts = new LinkedHashMap<>();
        if (element == null || element.isJsonNull()) {
            return texts;
        }
        if (element.isJsonPrimitive()) {
            String text = element.getAsString().strip();
            if (!text.isEmpty()) {
                texts.put(TitleDefinition.FALLBACK_LANGUAGE, text);
            }
            return texts;
        }
        for (Map.Entry<String, JsonElement> entry : element.getAsJsonObject().entrySet()) {
            if (entry.getValue().isJsonPrimitive() && entry.getKey().length() <= MAX_LANGUAGE) {
                String text = entry.getValue().getAsString().strip();
                if (!text.isEmpty()) {
                    texts.put(entry.getKey().toLowerCase(Locale.ROOT), text);
                }
            }
        }
        return texts;
    }

    /** One of color / gradient / legacy; more than one is a warning (gradient, then legacy, then color wins). */
    private static TitleDefinition.Format format(String id, JsonObject object, List<String> warnings) {
        boolean bold = flag(object, "bold");
        boolean italic = flag(object, "italic");
        boolean underlined = flag(object, "underlined");
        int kinds = (object.has("gradient") ? 1 : 0) + (object.has("legacy") ? 1 : 0) + (object.has("color") ? 1 : 0);
        if (kinds > 1) {
            warnings.add(id + ": \"format\" has more than one of color, gradient, legacy; "
                    + (object.has("gradient") ? "gradient" : "legacy") + " is used");
        }
        if (object.has("gradient")) {
            List<Integer> stops = new ArrayList<>();
            JsonElement element = object.get("gradient");
            JsonArray array = element.isJsonArray() ? element.getAsJsonArray() : new JsonArray();
            for (JsonElement stop : array) {
                Integer color = stop.isJsonPrimitive() ? hex(stop.getAsString()) : null;
                if (color == null) {
                    warnings.add(id + ": gradient stop " + stop + " is not a #rrggbb color; left out");
                } else {
                    stops.add(color);
                }
            }
            if (stops.size() > 4) {
                warnings.add(id + ": a gradient takes 2 to 4 colors; the first 4 are used");
                stops = new ArrayList<>(stops.subList(0, 4));
            }
            if (stops.size() == 1) {
                warnings.add(id + ": a gradient needs at least 2 colors; shown in the one color");
                return new TitleDefinition.Format(TitleDefinition.Kind.COLOR, stops.get(0), List.of(), bold, italic,
                        underlined);
            }
            if (stops.isEmpty()) {
                warnings.add(id + ": the gradient has no colors; shown plain");
                return new TitleDefinition.Format(TitleDefinition.Kind.COLOR, -1, List.of(), bold, italic, underlined);
            }
            return new TitleDefinition.Format(TitleDefinition.Kind.GRADIENT, -1, stops, bold, italic, underlined);
        }
        if (object.has("legacy")) {
            return new TitleDefinition.Format(TitleDefinition.Kind.LEGACY, -1, List.of(), false, false, false);
        }
        int color = -1;
        if (object.has("color")) {
            JsonElement value = object.get("color");
            Integer parsed = value.isJsonPrimitive() ? hex(value.getAsString()) : null;
            if (parsed == null) {
                warnings.add(id + ": color " + value + " is not a #rrggbb color; shown plain");
            } else {
                color = parsed;
            }
        }
        return new TitleDefinition.Format(TitleDefinition.Kind.COLOR, color, List.of(), bold, italic, underlined);
    }

    private static boolean flag(JsonObject object, String key) {
        JsonElement value = object.get(key);
        return value instanceof JsonPrimitive primitive && primitive.isBoolean() && primitive.getAsBoolean();
    }

    /** "#rrggbb" or "rrggbb" to RGB; null when it isn't one. */
    @org.jetbrains.annotations.Nullable
    static Integer hex(String text) {
        String value = text == null ? "" : text.strip();
        if (!HEX.matcher(value).matches()) {
            return null;
        }
        return Integer.parseInt(value.startsWith("#") ? value.substring(1) : value, 16);
    }

    private static List<TitleDefinition.Effect> effects(String id, String which, JsonElement element,
                                                       List<String> warnings) {
        List<TitleDefinition.Effect> effects = new ArrayList<>();
        if (element == null || element.isJsonNull()) {
            return effects;
        }
        if (!element.isJsonArray()) {
            warnings.add(id + ": \"" + which + "\" is not a list; no " + which + " effects");
            return effects;
        }
        for (JsonElement entry : element.getAsJsonArray()) {
            if (effects.size() >= MAX_EFFECTS) {
                warnings.add(id + ": more than " + MAX_EFFECTS + " " + which + " effects; the rest are left out");
                break;
            }
            if (!entry.isJsonObject()) {
                warnings.add(id + ": a " + which + " effect is not an object; left out");
                continue;
            }
            JsonObject effect = entry.getAsJsonObject();
            JsonElement attribute = effect.get("attribute");
            JsonElement amount = effect.get("amount");
            if (!(attribute instanceof JsonPrimitive) || attribute.getAsString().isBlank()) {
                warnings.add(id + ": a " + which + " effect has no \"attribute\"; left out");
                continue;
            }
            if (!(amount instanceof JsonPrimitive primitive) || !primitive.isNumber()
                    || !Double.isFinite(amount.getAsDouble())) {
                warnings.add(id + ": the " + which + " effect on " + attribute.getAsString()
                        + " has no numeric \"amount\"; left out");
                continue;
            }
            TitleDefinition.Operation operation = TitleDefinition.Operation.ADD_VALUE;
            if (effect.has("operation")) {
                operation = TitleDefinition.Operation.of(effect.get("operation").getAsString());
                if (operation == null) {
                    warnings.add(id + ": unknown operation " + effect.get("operation")
                            + " (add_value, add_multiplied_base, add_multiplied_total); effect left out");
                    continue;
                }
            }
            String name = attribute.getAsString().strip().toLowerCase(Locale.ROOT);
            String full = name.contains(":") ? name : "minecraft:" + name;
            // Measured with the namespace added: that is what goes on the wire (a longer one couldn't be sent).
            if (full.length() > MAX_ATTRIBUTE) {
                warnings.add(id + ": a " + which + " effect's attribute id is too long; left out");
                continue;
            }
            effects.add(new TitleDefinition.Effect(full, amount.getAsDouble(), operation));
        }
        return effects;
    }

    // ---------------------------------------------------------------- legacy codes

    /** The format's codes around the name: {@code {name}} marks the spot, else the codes go first. */
    static String applyLegacy(@org.jetbrains.annotations.Nullable String template, String name) {
        if (template == null || template.isEmpty()) {
            return name;
        }
        return template.contains(NAME_SLOT) ? template.replace(NAME_SLOT, name) : template + name;
    }

    private static String cutCodepoints(String text, int max) {
        return text.codePointCount(0, text.length()) <= max ? text
                : text.substring(0, text.offsetByCodePoints(0, max));
    }

    /**
     * Characters a reader sees in a legacy-coded text: {@code &x}/{@code §x} codes, {@code &#rrggbb} and
     * MiniMessage-style tags ({@code <#rrggbb>}, {@code <bold>}, {@code </>}) don't count. Approximate for odd input,
     * which is enough for a length cap.
     */
    public static int visibleLength(String text) {
        int visible = 0;
        for (int i = 0; i < text.length(); ) {
            int code = codeLength(text, i);
            if (code > 0) {
                i += code;
                continue;
            }
            i += Character.charCount(text.codePointAt(i));
            visible++;
        }
        return visible;
    }

    /** {@code text} cut after {@code max} visible characters (codes are kept up to the cut). */
    public static String cutVisible(String text, int max) {
        int visible = 0;
        for (int i = 0; i < text.length(); ) {
            int code = codeLength(text, i);
            if (code > 0) {
                i += code;
                continue;
            }
            if (visible == max) {
                return text.substring(0, i);
            }
            i += Character.charCount(text.codePointAt(i));
            visible++;
        }
        return text;
    }

    /** The text with its codes and tags removed: what a title says, for logs and commands. */
    public static String stripCodes(String text) {
        StringBuilder plain = new StringBuilder();
        for (int i = 0; i < text.length(); ) {
            int code = codeLength(text, i);
            if (code > 0) {
                i += code;
                continue;
            }
            int codepoint = text.codePointAt(i);
            plain.appendCodePoint(codepoint);
            i += Character.charCount(codepoint);
        }
        return plain.toString();
    }

    private static final Pattern TAG = Pattern.compile("</?[#a-zA-Z0-9:_]{0,24}>");

    /** The length of a code starting at {@code i}, 0 when visible text starts there. */
    private static int codeLength(String text, int i) {
        char c = text.charAt(i);
        if ((c == '&' || c == '§') && i + 1 < text.length()) {
            char next = text.charAt(i + 1);
            if (next == '#' && i + 8 <= text.length() && HEX.matcher(text.substring(i + 2, i + 8)).matches()) {
                return 8;
            }
            if ("0123456789abcdefklmnorxABCDEFKLMNORX".indexOf(next) >= 0) {
                return 2;
            }
        }
        if (c == '<') {
            int end = text.indexOf('>', i);
            if (end > i && TAG.matcher(text.substring(i, end + 1)).matches()) {
                return end + 1 - i;
            }
        }
        return 0;
    }
}
