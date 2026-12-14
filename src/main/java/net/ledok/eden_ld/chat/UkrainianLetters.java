package net.ledok.eden_ld.chat;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Russian-only letters in typed chat become their Ukrainian counterparts (1.3.167, LeDok): ы→і, ё→ї, э→є, capitals
 * too ({@code chat.ukrainian_letters}). Letters both alphabets share are left alone.
 * <p>
 * Audit L-21: only plain text changes — links ({@link ChatLinks#URL}) and {@code `code`} spans stay as typed, so a
 * pasted link's label and target and quoted code are what the player wrote.
 */
public final class UkrainianLetters {

    /** Text never changed: a link, or a {@code `code`} span. */
    private static final Pattern PROTECTED = Pattern.compile(ChatLinks.URL.pattern() + "|`[^`\\n]+`");

    private UkrainianLetters() {
    }

    /** The text with the letters swapped outside links and code spans; the same instance when nothing changed. */
    public static String apply(String text) {
        if (!hasLetter(text)) {
            return text;
        }
        StringBuilder out = null;
        Matcher matcher = PROTECTED.matcher(text);
        int from = 0;
        while (from <= text.length()) {
            boolean found = matcher.find();
            int end = found ? matcher.start() : text.length();
            for (int i = from; i < end; i++) {
                char c = text.charAt(i);
                char swapped = swap(c);
                if (swapped != c && out == null) {
                    out = new StringBuilder(text);
                }
                if (out != null) {
                    out.setCharAt(i, swapped);
                }
            }
            if (!found) {
                break;
            }
            from = matcher.end();
        }
        return out == null ? text : out.toString();
    }

    private static boolean hasLetter(String text) {
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (swap(c) != c) {
                return true;
            }
        }
        return false;
    }

    private static char swap(char c) {
        return switch (c) {
            case 'ы' -> 'і';
            case 'Ы' -> 'І';
            case 'ё' -> 'ї';
            case 'Ё' -> 'Ї';
            case 'э' -> 'є';
            case 'Э' -> 'Є';
            default -> c;
        };
    }
}
