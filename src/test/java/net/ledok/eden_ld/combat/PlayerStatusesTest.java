package net.ledok.eden_ld.combat;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** Player statuses (1.3.187): tick damage and stacked durations. */
class PlayerStatusesTest {

    @Test
    void tickDamageIsAShareOfBaseHealth() {
        // Burning, 10%/s, a tick every 0.5 s.
        assertEquals(5.0, PlayerStatuses.tickDamage(10, 100, 0.5, 1), 1e-9);
        assertEquals(1.0, PlayerStatuses.tickDamage(10, 20, 0.5, 1), 1e-9);
        // Another player's: half.
        assertEquals(2.5, PlayerStatuses.tickDamage(10, 100, 0.5, 0.5), 1e-9);
        // Bleeding 1.11%/s over 90 s = about 100% of base.
        assertEquals(99.9, PlayerStatuses.tickDamage(1.11, 100, 0.5, 1) * 180, 1e-6);
        // Corroded 1.67%/s over 30 s = about 50%.
        assertEquals(50.1, PlayerStatuses.tickDamage(1.67, 100, 0.5, 1) * 60, 1e-6);
    }

    @Test
    void reapplyingAddsTimeUpToTheMost() {
        // 5 s left + 10 s more = 15 s.
        assertEquals(300, PlayerStatuses.stackedTicks(100, 200, 0, 1800));
        // Level II counts twice.
        assertEquals(500, PlayerStatuses.stackedTicks(100, 200, 1, 1800));
        // Never past the most (Corroded 30 s).
        assertEquals(600, PlayerStatuses.stackedTicks(500, 400, 0, 600));
        assertEquals(0, PlayerStatuses.stackedTicks(-5, -5, 0, 600));
    }
}
