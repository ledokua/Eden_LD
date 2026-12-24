package net.ledok.eden_ld.api.combat;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.event.EventFactory;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;

/** Server-side combat events from Eden (1.3.186). */
public final class EdenCombatEvents {

    private EdenCombatEvents() {
    }

    /**
     * A perfect dodge: a hit from an attacker reached {@code player} while their roll protected them, in the roll's first
     * {@code eden_ld:perfect_dodge_ticks} ticks (base 6; never past the roll's own protection). {@code rollTick} is 1 on
     * the tick the roll started. The hit is still cancelled by Combat Roll; Eden gives nothing for it by itself. Fired
     * at most once per attacker per tick, on the server thread, before the hit is cancelled.
     */
    public static final Event<PerfectDodge> PERFECT_DODGE = EventFactory.createArrayBacked(PerfectDodge.class,
            listeners -> (player, source, rollTick) -> {
                for (PerfectDodge listener : listeners) {
                    listener.onPerfectDodge(player, source, rollTick);
                }
            });

    @FunctionalInterface
    public interface PerfectDodge {
        void onPerfectDodge(ServerPlayer player, DamageSource source, int rollTick);
    }
}
