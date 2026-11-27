package net.ledok.eden_ld.hub.title;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * One title from {@code eden_ld_wardrobe/titles/*.json} (plan 2026-11-27, section 2), as {@link TitleDefinitions}
 * parsed it. Plain Java (no game classes), so parsing is unit-tested and the same record travels to clients in the
 * {@code TitleDefs} payload, where {@link TitleText} turns it into text in each viewer's own language.
 *
 * @param id          the title's id ({@code [a-z0-9_.-/]}, part of its attribute modifiers' ids)
 * @param name        the shown text by language code ({@code uk_ua}, {@code en_us}); for a {@link Kind#LEGACY} format
 *                    it already holds the format's codes (the template applied), cut to {@link TitleDefinitions#MAX_VISIBLE}
 * @param description an optional line by language (empty map = none)
 * @param format      how the text looks
 * @param active      effects while it is the shown title
 * @param passive     effects while it sits in a passive slot
 * @param sort        lower first in lists (then by id)
 */
public record TitleDefinition(String id, Map<String, String> name, Map<String, String> description, Format format,
                              List<Effect> active, List<Effect> passive, int sort) {

    /** Unknown languages fall back to this one, then to any the title has. */
    public static final String FALLBACK_LANGUAGE = "en_us";

    public TitleDefinition {
        name = Map.copyOf(name);
        description = Map.copyOf(description);
        active = List.copyOf(active);
        passive = List.copyOf(passive);
    }

    /** The name in {@code language} (else English, else any); "" when it has none. */
    public String name(String language) {
        return pick(name, language);
    }

    /** The description in {@code language} (else English, else any); "" when it has none. */
    public String description(String language) {
        return pick(description, language);
    }

    private static String pick(Map<String, String> texts, String language) {
        String value = language == null ? null : texts.get(language.toLowerCase(Locale.ROOT));
        if (value == null) {
            value = texts.get(FALLBACK_LANGUAGE);
        }
        if (value == null && !texts.isEmpty()) {
            value = texts.values().iterator().next();
        }
        return value == null ? "" : value;
    }

    /** Which of the three formats a title uses. */
    public enum Kind { COLOR, GRADIENT, LEGACY }

    /**
     * The look. {@link Kind#COLOR}: {@code color} (RGB, -1 = the surrounding text's color); {@link Kind#GRADIENT}:
     * 2–4 RGB {@code stops} spread over the letters; {@link Kind#LEGACY}: the codes are in the name itself. Bold,
     * italic and underlined apply to color and gradient titles.
     */
    public record Format(Kind kind, int color, List<Integer> stops, boolean bold, boolean italic, boolean underlined) {

        /** No format given: plain text in the surrounding color. */
        public static final Format PLAIN = new Format(Kind.COLOR, -1, List.of(), false, false, false);

        public Format {
            stops = List.copyOf(stops);
        }
    }

    /** How an effect's amount combines, as vanilla's attribute modifier operations (named as in data packs). */
    public enum Operation {
        ADD_VALUE("add_value"),
        ADD_MULTIPLIED_BASE("add_multiplied_base"),
        ADD_MULTIPLIED_TOTAL("add_multiplied_total");

        public final String key;

        Operation(String key) {
            this.key = key;
        }

        /** The operation with this data-pack name (any case), or null. */
        @org.jetbrains.annotations.Nullable
        public static Operation of(String key) {
            for (Operation operation : values()) {
                if (operation.key.equalsIgnoreCase(key)) {
                    return operation;
                }
            }
            return null;
        }
    }

    /** One attribute modifier: {@code attribute} is a full id ({@code minecraft:generic.luck}). */
    public record Effect(String attribute, double amount, Operation operation) {
    }
}
