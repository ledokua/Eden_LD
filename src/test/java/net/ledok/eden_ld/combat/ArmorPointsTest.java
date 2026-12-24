package net.ledok.eden_ld.combat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Armor fractions count, float noise snaps to whole points ({@link DamageReduction#armorPoints}). */
class ArmorPointsTest {

    @Test
    void fractionsCount() {
        assertEquals(10.5, DamageReduction.snap(10.5), 1e-12);
        assertEquals(10.2, DamageReduction.snap(10.2), 1e-12);
    }

    @Test
    void floatNoiseSnaps() {
        assertEquals(49.0, DamageReduction.snap(70 * 0.7), 1e-12);
        assertEquals(49.0, DamageReduction.snap(48.99999), 1e-12);
        assertEquals(49.0, DamageReduction.snap(49.0004), 1e-12);
    }

    @Test
    void negativeAndNaNAreZero() {
        assertEquals(0.0, DamageReduction.snap(-3), 1e-12);
        assertEquals(0.0, DamageReduction.snap(Double.NaN), 1e-12);
    }
}
