package net.ledok.eden_ld.client;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.ledok.eden_ld.api.client.EdenCombatClientEvents;
import net.ledok.eden_ld.combat.InFight;
import net.ledok.eden_ld.combat.PerfectDodge;

/** The local player's fight state, grey health and perfect dodges from the server (1.3.186). */
public final class ClientFight {

    private ClientFight() {
    }

    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(InFight.Sync.TYPE,
                (payload, context) -> InFight.clientUpdate(payload.fight(), payload.grey()));
        ClientPlayNetworking.registerGlobalReceiver(PerfectDodge.Hit.TYPE,
                (payload, context) -> EdenCombatClientEvents.PERFECT_DODGE.invoker().onPerfectDodge(payload.tick(), payload.attackerId()));
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> InFight.clientUpdate(false, 0));
    }
}
