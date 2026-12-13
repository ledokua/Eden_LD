package net.ledok.eden_ld.hub.events;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.api.hub.EdenEventsApi;
import net.ledok.eden_ld.hub.HubPayloads;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Other mods' timed events in the hub (1.3.163, {@link EdenEventsApi}): asks each provider for a viewer's events and
 * sends them in {@link HubPayloads.HubEvents}, only to clients that know it. Server thread.
 */
public final class HubEvents {

    /** Events sent per player, at most (the rest are dropped, newest providers last). */
    private static final int MAX = 12;
    private static final Map<String, EdenEventsApi.Provider> PROVIDERS = new ConcurrentHashMap<>();

    private HubEvents() {
    }

    public static void initialize() {
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.HubEventAction.TYPE,
                (payload, context) -> context.server().execute(() -> action(context.player(), payload)));
    }

    public static void register(String source, EdenEventsApi.Provider provider) {
        PROVIDERS.put(source, provider);
    }

    public static void send(ServerPlayer player) {
        if (PROVIDERS.isEmpty() || !ServerPlayNetworking.canSend(player, HubPayloads.HubEvents.TYPE)) {
            return;
        }
        long now = System.currentTimeMillis();
        List<HubPayloads.EventLine> lines = new ArrayList<>();
        for (Map.Entry<String, EdenEventsApi.Provider> entry : PROVIDERS.entrySet()) {
            List<EdenEventsApi.Event> events;
            try {
                events = entry.getValue().events(player);
            } catch (RuntimeException e) {
                EdenLD.LOGGER.error("[Events] {} failed to list events", entry.getKey(), e);
                continue;
            }
            for (EdenEventsApi.Event event : events == null ? List.<EdenEventsApi.Event>of() : events) {
                if (lines.size() >= MAX) {
                    break;
                }
                List<HubPayloads.EventButton> buttons = new ArrayList<>();
                for (EdenEventsApi.Action action : event.actions()) {
                    buttons.add(new HubPayloads.EventButton(action.id(), action.label(),
                            java.util.Optional.ofNullable(action.tooltip())));
                }
                lines.add(new HubPayloads.EventLine(entry.getKey(), event.id(), event.title(), event.status(),
                        event.startsAt() <= 0 ? -1 : Math.max(0, event.startsAt() - now), event.registered(),
                        event.minPlayers(), event.maxPlayers(), event.joined(),
                        java.util.Optional.ofNullable(event.home()),
                        event.homeAction() == null ? "" : event.homeAction(), buttons));
            }
        }
        ServerPlayNetworking.send(player, new HubPayloads.HubEvents(lines));
    }

    public static void pushAll(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            send(player);
        }
    }

    private static void action(ServerPlayer player, HubPayloads.HubEventAction payload) {
        EdenEventsApi.Provider provider = PROVIDERS.get(payload.source());
        if (provider == null) {
            return;
        }
        try {
            provider.action(player, payload.event(), payload.action());
        } catch (RuntimeException e) {
            EdenLD.LOGGER.error("[Events] {} failed on {} {}", payload.source(), payload.event(), payload.action(), e);
        }
    }
}
