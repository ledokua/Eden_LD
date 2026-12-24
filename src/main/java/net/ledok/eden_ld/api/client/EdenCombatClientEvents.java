package net.ledok.eden_ld.api.client;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;

/** Client-side combat events from Eden (1.3.186). Fired on the client thread. */
public final class EdenCombatClientEvents {

    private EdenCombatClientEvents() {
    }

    /**
     * The server says the local player made a perfect dodge ({@code EdenCombatEvents.PERFECT_DODGE} on the server):
     * {@code rollTick} 1 = the roll's first tick; {@code attackerId} the attacker's entity id (may be unknown here).
     * For effects such as the golden outline.
     */
    public static final Event<PerfectDodge> PERFECT_DODGE = EventFactory.createArrayBacked(PerfectDodge.class,
            listeners -> (rollTick, attackerId) -> {
                for (PerfectDodge listener : listeners) {
                    listener.onPerfectDodge(rollTick, attackerId);
                }
            });

    @FunctionalInterface
    public interface PerfectDodge {
        void onPerfectDodge(int rollTick, int attackerId);
    }
}
