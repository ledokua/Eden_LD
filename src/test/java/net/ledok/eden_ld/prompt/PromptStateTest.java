package net.ledok.eden_ld.prompt;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PromptStateTest {

    private final UUID alice = UUID.randomUUID();
    private final UUID bob = UUID.randomUUID();

    @Test
    void putReportsNewUpdatedSame() {
        PromptState<String, String> state = new PromptState<>(500);
        assertEquals(PromptState.Change.NEW, state.put(alice, "start", "Starting in 3"));
        assertEquals(PromptState.Change.UPDATED, state.put(alice, "start", "Starting in 2"));
        assertEquals(PromptState.Change.SAME, state.put(alice, "start", "Starting in 2"));
        assertEquals("Starting in 2", state.get(alice, "start"));
        assertNull(state.get(bob, "start"));
    }

    @Test
    void updateKeepsStackOrder() {
        PromptState<String, String> state = new PromptState<>(500);
        state.put(alice, "a", "A1");
        state.put(alice, "b", "B1");
        state.put(alice, "a", "A2");
        assertEquals(List.of("A2", "B1"), state.all(alice));
    }

    @Test
    void removeAndClear() {
        PromptState<String, String> state = new PromptState<>(500);
        assertFalse(state.remove(alice, "a"));
        assertFalse(state.clear(alice));
        state.put(alice, "a", "A");
        state.put(alice, "b", "B");
        assertTrue(state.remove(alice, "a"));
        assertFalse(state.remove(alice, "a"));
        assertTrue(state.clear(alice));
        assertFalse(state.clear(alice));
        assertEquals(List.of(), state.all(alice));
    }

    @Test
    void rateLimitPerPlayer() {
        PromptState<String, String> state = new PromptState<>(500);
        assertTrue(state.tryPress(alice, 1_000));
        assertFalse(state.tryPress(alice, 1_200));
        assertTrue(state.tryPress(bob, 1_200));
        // A refused press doesn't push the window.
        assertTrue(state.tryPress(alice, 1_500));
        assertFalse(state.tryPress(alice, 1_999));
        // A clock that went back never locks a player out.
        assertTrue(state.tryPress(alice, 100));
    }

    @Test
    void forgetDropsEverything() {
        PromptState<String, String> state = new PromptState<>(500);
        state.put(alice, "a", "A");
        state.tryPress(alice, 1_000);
        state.forget(alice);
        assertNull(state.get(alice, "a"));
        assertTrue(state.tryPress(alice, 1_001));
    }
}
