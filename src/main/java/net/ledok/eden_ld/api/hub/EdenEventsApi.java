package net.ledok.eden_ld.api.hub;

import net.ledok.eden_ld.hub.events.HubEvents;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * Timed events in the hub (1.3.163+), e.g. Duels_LD tournaments: a card per event at the top of the Activities tab,
 * and a Home card while the event wants the viewer's attention (registration open, their match soon). Your mod
 * {@link #register registers} a provider; Eden asks it for the viewer's events whenever it sends that player's Home or
 * Activities data, and when you call {@link #changed}. A button press comes back to {@link Provider#action}. Server
 * thread. Components are sent as they are: use your own lang keys (your mod is on the client too).
 */
public final class EdenEventsApi {

    /** A button on the card. {@code id} is yours (e.g. "register", "leave", "bracket"); tooltip may be null. */
    public record Action(String id, Component label, @Nullable Component tooltip) {
    }

    /**
     * One event as {@code viewer} sees it.
     *
     * @param id         your id, unique within your source (e.g. "t7")
     * @param title      the card's title («Турнір дуелей #7»)
     * @param status     one line under it («Реєстрація відкрита · рівень 25 · урон ×0.5»)
     * @param startsAt   when it starts (epoch ms, server clock), or 0 when not timed; the card counts down
     * @param registered players registered now
     * @param minPlayers the fewest it starts with (0: none shown)
     * @param maxPlayers the most it takes (0: no limit)
     * @param joined     whether {@code viewer} is registered (the card is marked)
     * @param home       the Home card's text while the event wants the viewer's attention; null: no Home card
     * @param homeAction the action the Home card's button runs; null: it opens the Activities tab
     * @param actions    the card's buttons, in order (may be empty; at most 8 are shown)
     * @param rules      the event's rules (1.3.171+): a «Rules» button on the card folds them out; empty: no button
     *                   <p>
     *                   Ids ({@code id}, {@code homeAction}, each action's id, and the source) are 1–64 characters; an
     *                   event with a bad id or a null title, or a button with a bad id or a null label, is skipped and
     *                   logged. A provider that throws loses only its own cards for that send.
     */
    public record Event(String id, Component title, Component status, long startsAt, int registered, int minPlayers,
                        int maxPlayers, boolean joined, @Nullable Component home, @Nullable String homeAction,
                        List<Action> actions, List<Rule> rules) {

        /** An event without rules (the 1.3.163 shape; jars built against it keep working). */
        public Event(String id, Component title, Component status, long startsAt, int registered, int minPlayers,
                     int maxPlayers, boolean joined, @Nullable Component home, @Nullable String homeAction,
                     List<Action> actions) {
            this(id, title, status, startsAt, registered, minPlayers, maxPlayers, joined, home, homeAction, actions,
                    List.of());
        }
    }

    /**
     * One line of an event's rules (1.3.171+), shown when the player opens the card's «Rules» fold-out: {@code label}
     * on the left, {@code value} on the right («Skill tree» · «off»). A rule with a null or empty {@code value} is a
     * heading for the lines after it. At most {@value net.ledok.eden_ld.hub.events.HubEvents#MAX_RULES} are sent per
     * event; use your own lang keys.
     */
    public record Rule(Component label, @Nullable Component value) {
    }

    public interface Provider {
        /** The events {@code viewer} may see now (cheap: asked on every Home/Activities send and on {@link #changed}). */
        List<Event> events(ServerPlayer viewer);

        /** {@code player} pressed {@code action} on {@code event} (ids as you gave them; check everything again). */
        void action(ServerPlayer player, String event, String action);
    }

    private EdenEventsApi() {
    }

    /**
     * Adds (or replaces) the provider for {@code source} (your mod id, e.g. "duels_ld"). Providers are asked in the order
     * they first registered; at most 12 events are sent per player.
     */
    public static void register(String source, Provider provider) {
        HubEvents.register(source, provider);
    }

    /**
     * Your events changed (opened, someone registered, started, ended): every online player whose client knows events
     * gets their list again. Cheap enough per change; don't call it every tick.
     */
    public static void changed(MinecraftServer server) {
        HubEvents.pushAll(server);
    }

    /** As {@link #changed} for one player (e.g. after their own registration). */
    public static void changed(ServerPlayer player) {
        HubEvents.send(player);
    }
}
