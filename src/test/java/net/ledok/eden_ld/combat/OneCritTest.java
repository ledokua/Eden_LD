package net.ledok.eden_ld.combat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** The one crit's formulas ({@link OneCrit}), with the numbers of the 2026-12-24 builds table. */
class OneCritTest {

    @Test
    void startValues() {
        assertEquals(0.05, OneCrit.chance(105, 105), 1e-9);
        assertEquals(1.5, OneCrit.multiplier(150, 150), 1e-9);
    }

    @Test
    void armoryHybridAddsBoth() {
        // 4 armory pieces: CS +3 / +6 and SP +3 / +8 each.
        assertEquals(0.29, OneCrit.chance(117, 117), 1e-9);
        assertEquals(2.06, OneCrit.multiplier(174, 182), 1e-9);
    }

    @Test
    void clamped() {
        assertEquals(1.0, OneCrit.chance(300, 300), 1e-9);
        assertEquals(0.0, OneCrit.chance(100, 100), 1e-9);
        assertEquals(1.0, OneCrit.multiplier(100, 100), 1e-9);
    }
}
