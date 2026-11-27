package net.ledok.eden_ld.hub.wardrobe;

import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * One wardrobe unlock a mail can carry (1.3.135): a hub theme, a profile background or a title, written as the mail
 * extra's data {@code theme:<id>}, {@code background:<id>} or {@code title:<id>} (Economy_LD stores it, type
 * {@link #MAIL_TYPE}). Plain Java, so parsing is unit-tested and the client reads the same data.
 */
public record WardrobeUnlock(Kind kind, String id) {

    /** The Economy_LD mail extra type Eden registers a handler for. */
    public static final String MAIL_TYPE = "eden_ld:wardrobe";
    /** Ids are look ids ({@code eden_ld:dark}) or title ids; anything longer isn't one. */
    public static final int MAX_ID = 128;

    public enum Kind {
        THEME, BACKGROUND, TITLE;

        public String key() {
            return name().toLowerCase(Locale.ROOT);
        }

        @Nullable
        public static Kind of(String key) {
            for (Kind kind : values()) {
                if (kind.key().equals(key)) {
                    return kind;
                }
            }
            return null;
        }
    }

    public WardrobeUnlock {
        if (kind == null || !valid(kind, id)) {
            throw new IllegalArgumentException("Not a wardrobe unlock: " + kind + " " + id);
        }
    }

    /** The mail extra's data: {@code kind:id}. */
    public String data() {
        return kind.key() + ":" + id;
    }

    /** The unlock in a mail extra's data, or null when it isn't one (unknown kind, empty or odd id). */
    @Nullable
    public static WardrobeUnlock parse(@Nullable String data) {
        if (data == null) {
            return null;
        }
        int colon = data.indexOf(':');
        if (colon <= 0) {
            return null;
        }
        Kind kind = Kind.of(data.substring(0, colon));
        String id = data.substring(colon + 1);
        return kind == null || !valid(kind, id) ? null : new WardrobeUnlock(kind, id);
    }

    /**
     * A title id: no spaces. A look id: a full resource id ({@code namespace:path}, Minecraft's characters), because
     * looks are matched by exact string — {@code dark} would never be {@code eden_ld:dark}.
     */
    private static boolean valid(Kind kind, @Nullable String id) {
        if (id == null || id.isEmpty() || id.length() > MAX_ID || id.chars().anyMatch(Character::isWhitespace)) {
            return false;
        }
        if (kind == Kind.TITLE) {
            return true;
        }
        int colon = id.indexOf(':');
        return colon > 0 && colon < id.length() - 1
                && id.substring(0, colon).chars().allMatch(c -> c >= 'a' && c <= 'z' || c >= '0' && c <= '9'
                        || c == '_' || c == '-' || c == '.')
                && id.substring(colon + 1).chars().allMatch(c -> c >= 'a' && c <= 'z' || c >= '0' && c <= '9'
                        || c == '_' || c == '-' || c == '.' || c == '/');
    }
}
