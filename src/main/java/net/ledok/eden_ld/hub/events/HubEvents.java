package net.ledok.eden_ld.hub.events;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.api.hub.EdenEventsApi;
import net.ledok.eden_ld.hub.HubPayloads;
import net.ledok.eden_ld.hub.HubRateLimit;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Other mods' timed events in the hub (1.3.163, {@link EdenEventsApi}): asks each provider for a viewer's events and
 * sends them in {@link HubPayloads.HubEvents}, only to clients that know it. Server thread.
 */
public final class HubEvents {

    /** Events sent per player, at most (the rest are dropped, providers asked in the order they registered). */
    private static final int MAX = 12;
    /** Buttons one card may carry, at most. */
    private static final int MAX_BUTTONS = 8;
    /** Rule lines one card may carry, at most (1.3.171). */
    public static final int MAX_RULES = 32;
    /**
     * The longest source, event, action and Home-action id kept (audit L-2); the same bound the client's
     * {@link HubPayloads.HubEventAction} is decoded with (audit M-1), so every id sent can come back.
     */
    public static final int MAX_ID = HubPayloads.HubEventAction.MAX_ID;
    /**
     * Providers in registration order (audit L-2: a {@code ConcurrentHashMap} made "the first 12 events" depend on
     * hashing). Guarded by itself: {@link #register} may be called from any thread at mod init.
     */
    private static final Map<String, EdenEventsApi.Provider> PROVIDERS = new LinkedHashMap<>();

    private HubEvents() {
    }

    public static void initialize() {
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.HubEventAction.TYPE, (payload, context) -> {
            // Audit M-2: each press can make the provider recompute and push events to everyone.
            if (!HubRateLimit.EVENT_ACTION.allow(context.player())) {
                return;
            }
            context.server().execute(() -> action(context.player(), payload));
        });
    }

    public static void register(String source, EdenEventsApi.Provider provider) {
        if (!validId(source) || provider == null) {
            EdenLD.LOGGER.error("[Events] Refused a provider with a bad source id '{}' (1–{} characters)", source, MAX_ID);
            return;
        }
        synchronized (PROVIDERS) {
            PROVIDERS.put(source, provider);
        }
    }

    public static void send(ServerPlayer player) {
        if (!ServerPlayNetworking.canSend(player, HubPayloads.HubEvents.TYPE)) {
            return;
        }
        List<Map.Entry<String, EdenEventsApi.Provider>> providers;
        synchronized (PROVIDERS) {
            if (PROVIDERS.isEmpty()) {
                return;
            }
            providers = new ArrayList<>(PROVIDERS.entrySet());
        }
        long now = System.currentTimeMillis();
        List<HubPayloads.EventLine> lines = new ArrayList<>();
        List<HubPayloads.EventRuleSet> ruleSets = new ArrayList<>();
        for (Map.Entry<String, EdenEventsApi.Provider> entry : providers) {
            if (lines.size() >= MAX) {
                break;
            }
            // Audit L-2: a provider that throws anything (an Error too) or returns broken fields loses its own cards
            // only; before, a null field aborted the whole send or disconnected the player on encode.
            List<HubPayloads.EventLine> own = new ArrayList<>();
            List<HubPayloads.EventRuleSet> ownRules = new ArrayList<>();
            try {
                List<EdenEventsApi.Event> events = entry.getValue().events(player);
                for (EdenEventsApi.Event event : events == null ? List.<EdenEventsApi.Event>of() : events) {
                    if (lines.size() + own.size() >= MAX) {
                        break;
                    }
                    HubPayloads.EventLine line = line(entry.getKey(), event, now);
                    if (line != null) {
                        own.add(line);
                        HubPayloads.EventRuleSet set = rules(entry.getKey(), event);
                        if (set != null) {
                            ownRules.add(set);
                        }
                    }
                }
            } catch (Throwable e) {
                EdenLD.LOGGER.error("[Events] {} failed to list events", entry.getKey(), e);
                continue;
            }
            lines.addAll(own);
            ruleSets.addAll(ownRules);
        }
        ServerPlayNetworking.send(player, new HubPayloads.HubEvents(lines));
        // 1.3.171: rules ride in their own payload so older clients never see them (always sent, even empty, so a
        // client drops the rules of events that lost theirs).
        if (ServerPlayNetworking.canSend(player, HubPayloads.HubEventRules.TYPE)) {
            ServerPlayNetworking.send(player, new HubPayloads.HubEventRules(ruleSets));
        }
    }

    /** One event as sent, or null (logged) when it can't be: no id, no title, an id too long (audit L-2). */
    private static HubPayloads.EventLine line(String source, EdenEventsApi.Event event, long now) {
        if (event == null || !validId(event.id()) || event.title() == null) {
            EdenLD.LOGGER.warn("[Events] {} gave an event with no valid id or title; skipped", source);
            return null;
        }
        List<HubPayloads.EventButton> buttons = new ArrayList<>();
        for (EdenEventsApi.Action action : event.actions() == null ? List.<EdenEventsApi.Action>of() : event.actions()) {
            if (buttons.size() >= MAX_BUTTONS) {
                break;
            }
            if (action == null || !validId(action.id()) || action.label() == null) {
                EdenLD.LOGGER.warn("[Events] {} gave a button with no valid id or label on {}; skipped", source, event.id());
                continue;
            }
            buttons.add(new HubPayloads.EventButton(action.id(), action.label(),
                    java.util.Optional.ofNullable(action.tooltip())));
        }
        String homeAction = event.homeAction();
        if (homeAction != null && !homeAction.isEmpty() && !validId(homeAction)) {
            EdenLD.LOGGER.warn("[Events] {} gave {} a Home action over {} characters; it opens Activities", source,
                    event.id(), MAX_ID);
            homeAction = null;
        }
        return new HubPayloads.EventLine(source, event.id(),
                event.title(), event.status() == null ? Component.empty() : event.status(),
                event.startsAt() <= 0 ? -1 : Math.max(0, event.startsAt() - now), Math.max(0, event.registered()),
                Math.max(0, event.minPlayers()), Math.max(0, event.maxPlayers()), event.joined(),
                java.util.Optional.ofNullable(event.home()), homeAction == null ? "" : homeAction, buttons);
    }

    /** An event's rules as sent (1.3.171), or null when it has none. */
    private static HubPayloads.EventRuleSet rules(String source, EdenEventsApi.Event event) {
        List<HubPayloads.EventRule> rules = new ArrayList<>();
        for (EdenEventsApi.Rule rule : event.rules() == null ? List.<EdenEventsApi.Rule>of() : event.rules()) {
            if (rules.size() >= MAX_RULES) {
                break;
            }
            if (rule == null || rule.label() == null) {
                continue;
            }
            rules.add(new HubPayloads.EventRule(rule.label(), java.util.Optional.ofNullable(rule.value())));
        }
        return rules.isEmpty() ? null : new HubPayloads.EventRuleSet(source, event.id(), rules);
    }

    private static boolean validId(String id) {
        return id != null && !id.isBlank() && id.length() <= MAX_ID;
    }

    public static void pushAll(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            send(player);
        }
    }

    private static void action(ServerPlayer player, HubPayloads.HubEventAction payload) {
        EdenEventsApi.Provider provider;
        synchronized (PROVIDERS) {
            provider = PROVIDERS.get(payload.source());
        }
        if (provider == null) {
            return;
        }
        try {
            provider.action(player, payload.event(), payload.action());
        } catch (Throwable e) {
            EdenLD.LOGGER.error("[Events] {} failed on {} {}", payload.source(), payload.event(), payload.action(), e);
        }
    }
}
