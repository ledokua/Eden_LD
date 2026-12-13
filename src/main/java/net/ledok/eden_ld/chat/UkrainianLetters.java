package net.ledok.eden_ld.chat;

/**
 * Russian-only letters in typed chat become their Ukrainian counterparts (1.3.167, LeDok): ы→і, ё→ї, э→є, capitals
 * too ({@code chat.ukrainian_letters}). Letters both alphabets share are left alone.
 */
public final class UkrainianLetters {

    private UkrainianLetters() {
    }

    /** The text with the letters swapped; the same instance when it has none. */
    public static String apply(String text) {
        StringBuilder out = null;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            char swapped = switch (c) {
                case 'ы' -> 'і';
                case 'Ы' -> 'І';
                case 'ё' -> 'ї';
                case 'Ё' -> 'Ї';
                case 'э' -> 'є';
                case 'Э' -> 'Є';
                default -> c;
            };
            if (swapped != c && out == null) {
                out = new StringBuilder(text);
            }
            if (out != null) {
                out.setCharAt(i, swapped);
            }
        }
        return out == null ? text : out.toString();
    }
}
