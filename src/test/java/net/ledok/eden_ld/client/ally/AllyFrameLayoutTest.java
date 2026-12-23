package net.ledok.eden_ld.client.ally;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The numbers behind the ally frames. */
class AllyFrameLayoutTest {
    @Test
    void columnsAndSize() {
        assertEquals(1, AllyFrameLayout.columns(1));
        assertEquals(1, AllyFrameLayout.columns(8));
        assertEquals(2, AllyFrameLayout.columns(9));
        assertEquals(5, AllyFrameLayout.rows(9));
        assertEquals(6, AllyFrameLayout.rows(11));
        assertEquals(2, AllyFrameLayout.columns(16));
        assertEquals(128, AllyFrameLayout.width(4));
        assertEquals(258, AllyFrameLayout.width(16));
        assertEquals(94, AllyFrameLayout.height(4));
        assertEquals(190, AllyFrameLayout.height(16));
    }

    @Test
    void draggedFramesStayWhereTheyWereDropped() {
        // GUI scale 3 on 1920x1080, four frames, three sizes, every reachable spot.
        for (float size : new float[]{0.5f, 1, 1.5f}) {
            float w = 128 * size, h = 94 * size;
            for (int x = 0; x <= 640 - w; x += 7) {
                for (int y = 0; y <= 360 - h; y += 7) {
                    assertEquals(new AllyFrameLayout.Spot(x, y, size), AllyFrameLayout.place(
                        AllyFrameLayout.shareX(x, 640, w), AllyFrameLayout.shareY(y, 360), size, 640, 360, 128, 94));
                }
            }
        }
    }

    @Test
    void framesStayInTheWindow() {
        // Dropped in the bottom right corner with 2 allies, or never moved; then up to a full raid, every size, other
        // GUI scales and a tiny window.
        float cornerX = AllyFrameLayout.shareX(640 - 128, 640, 128);
        float cornerY = AllyFrameLayout.shareY(360 - 46, 360);
        for (float[] place : new float[][]{{cornerX, cornerY}, {-1, -1}, {1, -1}, {Float.NaN, 9}}) {
            for (int count = 1; count <= 16; count++) {
                for (int percent = 50; percent <= 200; percent += 10) {
                    for (int[] gui : new int[][]{{640, 360}, {960, 540}, {480, 270}, {320, 240}, {200, 100}}) {
                        float w = AllyFrameLayout.width(count), h = AllyFrameLayout.height(count);
                        AllyFrameLayout.Spot spot = AllyFrameLayout.place(place[0], place[1], percent / 100f, gui[0], gui[1], w, h);
                        String what = count + " allies, " + percent + "%, " + gui[0] + "x" + gui[1] + ": " + spot;
                        assertTrue(spot.scale() > 0 && spot.scale() <= percent / 100f, what);
                        assertTrue(spot.x() >= 0 && spot.y() >= 0, what);
                        assertTrue(spot.x() + w * spot.scale() <= gui[0] + 0.51f, what);
                        assertTrue(spot.y() + h * spot.scale() <= gui[1] + 0.51f, what);
                    }
                }
            }
        }
    }

    @Test
    void defaultPlaceIsTheLeftMiddleClearOfTheHotbar() {
        assertEquals(new AllyFrameLayout.Spot(4, 133, 1), AllyFrameLayout.place(-1, -1, 1, 640, 360, 128, 94));
        for (int count = 1; count <= 16; count++) {
            float w = AllyFrameLayout.width(count), h = AllyFrameLayout.height(count);
            AllyFrameLayout.Spot spot = AllyFrameLayout.place(-1, -1, 2, 640, 360, w, h);
            assertTrue(spot.y() + h * spot.scale() <= 360 - 30 + 0.51f, count + ": " + spot);
        }
    }

    @Test
    void aBiggerSizeKeepsTheFramesAtTheRightEdge() {
        assertEquals(512, AllyFrameLayout.place(1, 0.2f, 1, 640, 360, 128, 94).x());
        assertEquals(448, AllyFrameLayout.place(1, 0.2f, 1.5f, 640, 360, 128, 94).x());
    }

    @Test
    void healthTexts() {
        assertEquals("61/240", AllyFrameLayout.health(61, 240, false));
        assertEquals("18.5/20", AllyFrameLayout.health(18.5f, 20, false));
        assertEquals("195/202", AllyFrameLayout.health(194.5f, 202, false));
        assertEquals("25%", AllyFrameLayout.health(61, 240, true));
        assertEquals("100%", AllyFrameLayout.health(20, 20, true));
        assertEquals("1%", AllyFrameLayout.health(0.5f, 240, true));
        assertEquals("0%", AllyFrameLayout.health(0, 0, true));
        assertEquals("+14", AllyFrameLayout.extra(14, 202, false));
        assertEquals("+7%", AllyFrameLayout.extra(14, 202, true));
        assertEquals("", AllyFrameLayout.extra(0, 202, true));
    }

    @Test
    void classColorIsTheIconsStrongestColorAndDarkEnoughForWhiteText() {
        int gray = 0xFF808080, clear = 0x000000FF, blue = 0xFF3FA9F5, gold = 0xFFFFD23C;
        int color = AllyFrameLayout.classColor(new int[]{gray, gray, clear, blue, blue, blue, gold}, 1);
        int r = color >> 16 & 0xFF, g = color >> 8 & 0xFF, b = color & 0xFF;
        assertTrue(b > g && g > r, Integer.toHexString(color));
        assertEquals(0xFF, color >>> 24);
        for (int source : new int[]{blue, gold, 0xFFFFFF00, 0xFF00FF00, 0xFFFF0000, 0xFF00FFFF}) {
            assertTrue(AllyFrameLayout.brightness(AllyFrameLayout.classColor(new int[]{source}, 1)) <= 0.41f);
        }
        assertEquals(1, AllyFrameLayout.classColor(new int[]{gray, clear}, 1));
    }
}
