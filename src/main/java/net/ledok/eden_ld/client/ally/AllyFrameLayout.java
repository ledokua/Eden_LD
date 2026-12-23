package net.ledok.eden_ld.client.ally;

import java.util.Locale;

/** The numbers behind the ally frames: sizes, columns, where they sit, texts, class color. No game classes. */
public final class AllyFrameLayout {
    public static final int FRAME_W = 128;
    public static final int FRAME_H = 22;
    public static final int GAP = 2;
    /** More allies than this start another column. */
    public static final int PER_COLUMN = 8;
    /** Kept free beside the frames at their default place. */
    static final int MARGIN = 4;
    /** Kept free for the hotbar and the bars around it at the default place. */
    static final int HOTBAR = 30;
    /** Kept free above, where other mods' HUD texts start on the left. */
    static final int TOP = 24;

    /** Where the frames' top left corner is, in GUI pixels, and how much they are scaled down to fit. */
    public record Spot(float x, float y, float scale) {
    }

    private AllyFrameLayout() {
    }

    public static int columns(int count) {
        return Math.max(1, (count + PER_COLUMN - 1) / PER_COLUMN);
    }

    public static int rows(int count) {
        int columns = columns(count);
        return Math.max(1, (count + columns - 1) / columns);
    }

    public static int width(int count) {
        return columns(count) * (FRAME_W + GAP) - GAP;
    }

    public static int height(int count) {
        return rows(count) * (FRAME_H + GAP) - GAP;
    }

    /**
     * Where frames of {@code w} by {@code h} units go. {@code fx} is a share of the free width (1 = against the right
     * edge, however wide the frames are) and {@code fy} the top edge as a share of the window height, so the player's
     * place survives another GUI scale or window size; frames that would hang out at the bottom move up. Negative:
     * never moved, so the default there, the left edge and the middle (clear of the hotbar).
     *
     * @param size the player's size, 1 = 1 unit per GUI pixel; smaller when the frames wouldn't fit
     */
    public static Spot place(float fx, float fy, float size, int guiW, int guiH, float w, float h) {
        int top = fy < 0 ? TOP : 0;
        int bottom = fy < 0 ? guiH - HOTBAR : guiH;
        float scale = Math.min(size, Math.min(guiW / w, Math.max(1, bottom - top) / h));
        float x = fx < 0 ? Math.min(MARGIN, guiW - w * scale) : share(fx) * (guiW - w * scale);
        float y = fy < 0 ? Math.max(top, (guiH - h * scale) / 2) : share(fy) * guiH;
        return new Spot(Math.round(x), Math.round(Math.max(0, Math.min(y, bottom - h * scale))), scale);
    }

    /** {@link #place}'s {@code fx} for frames at {@code x}. */
    public static float shareX(float x, int guiW, float w) {
        float free = guiW - w;
        return free <= 0 ? 0 : share(x / free);
    }

    /** {@link #place}'s {@code fy} for frames at {@code y}. */
    public static float shareY(float y, int guiH) {
        return guiH <= 0 ? 0 : share(y / guiH);
    }

    private static float share(float value) {
        return Float.isNaN(value) ? 0 : Math.max(0, Math.min(1, value));
    }

    /** An ally's health: "61/240", or "25%" (never 0% while they live). */
    public static String health(float health, float max, boolean percent) {
        return percent ? percentOf(health, max) : number(health) + "/" + number(max);
    }

    /** The extra health (absorption) in the same unit: "+14" or "+7%"; empty when there is none. */
    public static String extra(float absorption, float max, boolean percent) {
        if (absorption <= 0) {
            return "";
        }
        return "+" + (percent ? percentOf(absorption, max) : number(absorption));
    }

    private static String percentOf(float value, float max) {
        if (max <= 0) {
            return "0%";
        }
        int percent = Math.round(100 * value / max);
        return (percent == 0 && value > 0 ? 1 : percent) + "%";
    }

    /** Half points only below 100, where they matter. */
    static String number(float value) {
        return value >= 100 || value == Math.floor(value) ? String.valueOf(Math.round(value))
            : String.format(Locale.ROOT, "%.1f", value);
    }

    /**
     * The bar color for a book icon: its strongest color, dark enough for white text on it. {@code fallback} when the
     * icon is gray.
     */
    public static int classColor(int[] argb, int fallback) {
        float[] weight = new float[12];
        float[] hue = new float[12];
        float[] saturation = new float[12];
        for (int pixel : argb) {
            if (pixel >>> 24 < 128) {
                continue;
            }
            float[] hsb = hsb(pixel);
            if (hsb[1] < 0.25f || hsb[2] < 0.2f) {
                continue;
            }
            int bucket = Math.min(11, (int) (hsb[0] * 12));
            float w = hsb[1] * hsb[1] * hsb[2];
            weight[bucket] += w;
            hue[bucket] += hsb[0] * w;
            saturation[bucket] += hsb[1] * w;
        }
        int best = 0;
        for (int i = 1; i < 12; i++) {
            if (weight[i] > weight[best]) {
                best = i;
            }
        }
        if (weight[best] <= 0) {
            return fallback;
        }
        float h = hue[best] / weight[best];
        float s = Math.min(0.72f, saturation[best] / weight[best]);
        float v = 0.85f;
        int color = rgb(h, s, v);
        while (v > 0.2f && brightness(color) > 0.40f) {
            v -= 0.02f;
            color = rgb(h, s, v);
        }
        return color;
    }

    // Not java.awt.Color: it would load the AWT libraries into the game.

    private static float[] hsb(int rgb) {
        float r = (rgb >> 16 & 0xFF) / 255f, g = (rgb >> 8 & 0xFF) / 255f, b = (rgb & 0xFF) / 255f;
        float max = Math.max(r, Math.max(g, b)), range = max - Math.min(r, Math.min(g, b));
        float hue = range == 0 ? 0 : max == r ? (g - b) / range : max == g ? 2 + (b - r) / range : 4 + (r - g) / range;
        hue /= 6;
        return new float[]{hue < 0 ? hue + 1 : hue, max == 0 ? 0 : range / max, max};
    }

    private static int rgb(float hue, float saturation, float brightness) {
        int color = 0xFF;
        for (int offset : new int[]{5, 3, 1}) { // red, green, blue
            float k = (offset + hue * 6) % 6;
            float part = brightness - brightness * saturation * Math.max(0, Math.min(1, Math.min(k, 4 - k)));
            color = color << 8 | Math.round(part * 255);
        }
        return color;
    }

    /** How bright a color looks, 0..1. */
    static float brightness(int rgb) {
        return (0.299f * (rgb >> 16 & 0xFF) + 0.587f * (rgb >> 8 & 0xFF) + 0.114f * (rgb & 0xFF)) / 255f;
    }
}
