package net.ledok.eden_ld.client.hub;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.ledok.eden_ld.client.EdenParchment;
import net.ledok.eden_ld.hub.HubPayloads;
import net.ledok.vectorlib.client.canvas.layout.Align;
import net.ledok.vectorlib.client.canvas.layout.Flex;
import net.ledok.vectorlib.client.canvas.layout.Insets;
import net.ledok.vectorlib.client.canvas.layout.Sizing;
import net.ledok.vectorlib.client.canvas.widget.Button;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;

import java.util.List;

/**
 * Other mods' timed events in the hub (1.3.163, {@code api.hub.EdenEventsApi}): cards at the top of the Activities tab
 * and the Home attention cards. The server sends them before Home and Activities data and on every change.
 */
final class EventCards {

    private EventCards() {
    }

    static List<HubPayloads.EventLine> events() {
        return HubState.events;
    }

    /** Sends a card's button press. */
    static void press(HubPayloads.EventLine event, String action) {
        if (ClientPlayNetworking.canSend(HubPayloads.HubEventAction.TYPE)) {
            ClientPlayNetworking.send(new HubPayloads.HubEventAction(event.source(), event.id(), action));
        }
    }

    /** The Home card's verb: its action's label, else the Activities tab's name. */
    static Component homeVerb(HubPayloads.EventLine event) {
        for (HubPayloads.EventButton button : event.buttons()) {
            if (button.id().equals(event.homeAction())) {
                return button.label();
            }
        }
        return HubTab.ACTIVITIES.displayName();
    }

    /** The events block for the Activities tab; null when there are none. */
    static Flex block(float width) {
        List<HubPayloads.EventLine> events = events();
        if (events.isEmpty()) {
            return null;
        }
        Flex box = Flex.column().gap(3);
        box.sizing(Sizing.fill(), Sizing.content());
        box.item(EdenParchment.text(Component.translatable("gui.eden_ld.hub.events.title"), EdenParchment.INK));
        for (HubPayloads.EventLine event : events) {
            box.item(row(event, width));
        }
        return box;
    }

    private static Flex row(HubPayloads.EventLine event, float width) {
        Flex row = Flex.row().gap(6).padding(Insets.of(4, 6, 4, 6)).alignItems(Align.CENTER);
        row.sizing(Sizing.fill(), Sizing.content());
        row.background(EdenParchment.framed(EdenParchment.ROW_BG_ALT,
                event.joined() ? EdenParchment.GOOD : EdenParchment.HAIRLINE));
        float buttonsWidth = 0;
        for (HubPayloads.EventButton button : event.buttons()) {
            buttonsWidth += buttonWidth(button) + 6;
        }
        int textWidth = (int) Math.max(80, width - 12 - buttonsWidth - 6);
        Flex text = Flex.column().gap(2);
        text.sizing(Sizing.fixed(textWidth), Sizing.content());
        MutableComponent title = Component.empty();
        if (event.joined()) {
            title.append(Component.literal("✔ "));
        }
        title.append(event.title());
        text.item(EdenParchment.text(title, event.joined() ? EdenParchment.GOOD : EdenParchment.INK, textWidth));
        text.item(EdenParchment.text(event.status(), EdenParchment.INK_MID, textWidth));
        Component facts = facts(event);
        if (!facts.getString().isEmpty()) {
            text.item(EdenParchment.text(facts, EdenParchment.INK_DIM, textWidth));
        }
        row.item(text);
        row.spacer();
        for (HubPayloads.EventButton button : event.buttons()) {
            Button b = EdenParchment.button(button.label(), buttonWidth(button), 16, () -> press(event, button.id()));
            button.tooltip().ifPresent(b::tooltip);
            row.item(b);
        }
        return row;
    }

    private static float buttonWidth(HubPayloads.EventButton button) {
        return Minecraft.getInstance().font.width(button.label()) + 16;
    }

    /** «5/16 гравців · мін. 8 · почнеться за 2 год 10 хв». */
    static Component facts(HubPayloads.EventLine event) {
        MutableComponent line = Component.empty();
        boolean any = false;
        if (event.maxPlayers() > 0) {
            line.append(Component.translatable("gui.eden_ld.hub.events.players_of", event.registered(),
                    event.maxPlayers()));
            any = true;
        } else if (event.registered() > 0 || event.minPlayers() > 0) {
            line.append(Component.translatable("gui.eden_ld.hub.events.players", event.registered()));
            any = true;
        }
        if (event.minPlayers() > 0) {
            if (any) {
                line.append(" · ");
            }
            line.append(Component.translatable("gui.eden_ld.hub.events.min", event.minPlayers()));
            any = true;
        }
        if (event.startsInMs() >= 0) {
            long left = event.startsInMs() - (System.currentTimeMillis() - HubState.eventsAt);
            if (any) {
                line.append(" · ");
            }
            line.append(left <= 0 ? Component.translatable("gui.eden_ld.hub.events.starting")
                    : Component.translatable("gui.eden_ld.hub.events.starts_in", duration(left)));
        }
        return line;
    }

    /** «2 год 10 хв», «14 хв», «<1 хв». */
    static Component duration(long millis) {
        long minutes = millis / 60_000;
        if (minutes < 1) {
            return Component.translatable("gui.eden_ld.hub.events.under_minute");
        }
        long hours = minutes / 60;
        long days = hours / 24;
        if (days > 0) {
            return Component.translatable("gui.eden_ld.hub.events.days_hours", days, hours % 24);
        }
        if (hours > 0) {
            return Component.translatable("gui.eden_ld.hub.events.hours_minutes", hours, minutes % 60);
        }
        return Component.translatable("gui.eden_ld.hub.events.minutes", minutes);
    }
}
