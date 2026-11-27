package net.ledok.eden_ld.hub.title;

import net.ledok.eden_ld.chat.LegacyText;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;

import java.util.List;

/**
 * A title as text in one language, in its own format (color, gradient or legacy codes). Shared: the server renders
 * chat lines and the tab list's fallback with it, clients render every place they show a title (in the viewer's
 * language, from the {@code TitleDefs} payload).
 */
public final class TitleText {

    /**
     * The tab list name is one component for every viewer, so the server marks the title part with this insertion
     * ({@code eden_ld:title:<id>}); Eden clients swap that part for the title in their own language
     * ({@code client.hub.ClientTitles#localizeTab}).
     */
    public static final String TAB_MARKER = "eden_ld:title:";

    private TitleText() {
    }

    public static MutableComponent render(TitleDefinition title, String language) {
        String text = title.name(language);
        TitleDefinition.Format format = title.format();
        return switch (format.kind()) {
            case LEGACY -> LegacyText.parse(text);
            case GRADIENT -> gradient(text, format);
            case COLOR -> Component.literal(text).withStyle(base(format, format.color()));
        };
    }

    /** The name without any formatting (logs, command feedback). */
    public static String plain(TitleDefinition title, String language) {
        String text = title.name(language);
        return title.format().kind() == TitleDefinition.Kind.LEGACY ? TitleDefinitions.stripCodes(text) : text;
    }

    private static Style base(TitleDefinition.Format format, int color) {
        Style style = Style.EMPTY;
        if (color >= 0) {
            style = style.withColor(TextColor.fromRgb(color));
        }
        if (format.bold()) {
            style = style.withBold(true);
        }
        if (format.italic()) {
            style = style.withItalic(true);
        }
        if (format.underlined()) {
            style = style.withUnderlined(true);
        }
        return style;
    }

    /** One color per letter, spread evenly over the stops (spaces count, so the spread doesn't jump at a word gap). */
    private static MutableComponent gradient(String text, TitleDefinition.Format format) {
        MutableComponent out = Component.empty();
        int[] codepoints = text.codePoints().toArray();
        List<Integer> stops = format.stops();
        for (int i = 0; i < codepoints.length; i++) {
            float t = codepoints.length == 1 ? 0 : i / (float) (codepoints.length - 1);
            out.append(Component.literal(Character.toString(codepoints[i])).withStyle(base(format, at(stops, t))));
        }
        return out;
    }

    /** The color at {@code t} (0..1) along the stops. */
    static int at(List<Integer> stops, float t) {
        if (stops.size() == 1) {
            return stops.get(0);
        }
        float position = Math.max(0, Math.min(1, t)) * (stops.size() - 1);
        int index = Math.min(stops.size() - 2, (int) position);
        float f = position - index;
        int from = stops.get(index);
        int to = stops.get(index + 1);
        int r = Math.round(((from >> 16) & 0xFF) + (((to >> 16) & 0xFF) - ((from >> 16) & 0xFF)) * f);
        int g = Math.round(((from >> 8) & 0xFF) + (((to >> 8) & 0xFF) - ((from >> 8) & 0xFF)) * f);
        int b = Math.round((from & 0xFF) + ((to & 0xFF) - (from & 0xFF)) * f);
        return (r << 16) | (g << 8) | b;
    }
}
