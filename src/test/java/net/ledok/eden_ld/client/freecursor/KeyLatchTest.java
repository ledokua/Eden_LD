package net.ledok.eden_ld.client.freecursor;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class KeyLatchTest {

    @Test
    void holdFollowsTheKey() {
        KeyLatch latch = new KeyLatch();
        assertFalse(latch.update(false, true, false));
        assertTrue(latch.update(true, true, false));
        assertTrue(latch.update(true, true, false));
        assertFalse(latch.update(false, true, false));
    }

    @Test
    void toggleFlipsOnEachPress() {
        KeyLatch latch = new KeyLatch();
        assertTrue(latch.update(true, true, true));
        assertTrue(latch.update(true, true, true));
        assertTrue(latch.update(false, true, true));
        assertFalse(latch.update(true, true, true));
        assertFalse(latch.update(false, true, true));
        assertTrue(latch.update(true, true, true));
    }

    @Test
    void forcedOffWaitsForRelease() {
        KeyLatch latch = new KeyLatch();
        assertTrue(latch.update(true, true, false));
        // A screen opens while the key is held.
        assertFalse(latch.update(true, false, false));
        // It closes; the key is still held: stays off until let go.
        assertFalse(latch.update(true, true, false));
        assertFalse(latch.update(false, true, false));
        assertTrue(latch.update(true, true, false));
    }

    @Test
    void keyHeldWhileNotAllowedNeverFreesByItself() {
        KeyLatch latch = new KeyLatch();
        assertFalse(latch.update(true, false, false));
        assertFalse(latch.update(true, true, false));
        assertFalse(latch.update(false, true, false));
        assertTrue(latch.update(true, true, false));
    }

    @Test
    void toggleTurnsOffWhenAScreenOpens() {
        KeyLatch latch = new KeyLatch();
        assertTrue(latch.update(true, true, true));
        assertTrue(latch.update(false, true, true));
        assertFalse(latch.update(false, false, true));
        assertFalse(latch.update(false, true, true));
        assertTrue(latch.update(true, true, true));
    }

    @Test
    void aTapShorterThanATickStillToggles() {
        KeyLatch latch = new KeyLatch();
        assertTrue(latch.update(false, true, true, true));
        assertTrue(latch.update(false, false, true, true));
        assertFalse(latch.update(false, true, true, true));
    }

    @Test
    void aTapDoesNothingInHoldMode() {
        KeyLatch latch = new KeyLatch();
        assertFalse(latch.update(false, true, true, false));
    }
}
