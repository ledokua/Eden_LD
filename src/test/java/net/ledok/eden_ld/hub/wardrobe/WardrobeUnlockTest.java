package net.ledok.eden_ld.hub.wardrobe;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

class WardrobeUnlockTest {

    @Test
    void parsesEachKind() {
        assertEquals(new WardrobeUnlock(WardrobeUnlock.Kind.THEME, "eden_ld:dark"), WardrobeUnlock.parse("theme:eden_ld:dark"));
        assertEquals(new WardrobeUnlock(WardrobeUnlock.Kind.BACKGROUND, "eden_ld:aurora"),
                WardrobeUnlock.parse("background:eden_ld:aurora"));
        assertEquals(new WardrobeUnlock(WardrobeUnlock.Kind.TITLE, "beta_autumn_2026"),
                WardrobeUnlock.parse("title:beta_autumn_2026"));
    }

    @Test
    void roundTripsThroughData() {
        WardrobeUnlock unlock = new WardrobeUnlock(WardrobeUnlock.Kind.TITLE, "events/winter.2026");
        assertEquals("title:events/winter.2026", unlock.data());
        assertEquals(unlock, WardrobeUnlock.parse(unlock.data()));
    }

    @Test
    void rejectsWhatIsNotAnUnlock() {
        assertNull(WardrobeUnlock.parse(null));
        assertNull(WardrobeUnlock.parse(""));
        assertNull(WardrobeUnlock.parse("theme"));
        assertNull(WardrobeUnlock.parse("theme:"));
        assertNull(WardrobeUnlock.parse(":eden_ld:dark"));
        assertNull(WardrobeUnlock.parse("hat:eden_ld:top"));
        assertNull(WardrobeUnlock.parse("THEME:eden_ld:dark"));
        assertNull(WardrobeUnlock.parse("title:two words"));
        // Looks need their full resource id, in Minecraft's characters.
        assertNull(WardrobeUnlock.parse("theme:dark"));
        assertNull(WardrobeUnlock.parse("background:eden_ld:"));
        assertNull(WardrobeUnlock.parse("theme:Eden_LD:dark"));
        assertNull(WardrobeUnlock.parse("theme:eden_ld:da:rk"));
        assertThrows(IllegalArgumentException.class, () -> new WardrobeUnlock(WardrobeUnlock.Kind.BACKGROUND, "aurora"));
        assertNull(WardrobeUnlock.parse("title:" + "x".repeat(WardrobeUnlock.MAX_ID + 1)));
        assertThrows(IllegalArgumentException.class, () -> new WardrobeUnlock(WardrobeUnlock.Kind.THEME, ""));
    }
}
