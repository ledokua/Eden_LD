package net.ledok.eden_ld.client.hub;

import net.ledok.eden_ld.client.EdenParchment;
import net.ledok.vectorlib.client.canvas.layout.Align;
import net.ledok.vectorlib.client.canvas.layout.Flex;
import net.ledok.vectorlib.client.canvas.layout.Insets;
import net.ledok.vectorlib.client.canvas.layout.Sizing;
import net.minecraft.network.chat.Component;

/** Shared layout for claimable quests and kits. */
final class HubRewardRows {
    static final int ACTION_HEIGHT = 16;

    private HubRewardRows() {
    }

    static Flex card(float width, boolean ready, boolean muted) {
        Flex row = Flex.row().gap(6).padding(Insets.of(4, 6, 4, 6)).alignItems(Align.CENTER);
        row.sizing(Sizing.fixed(width), Sizing.content());
        row.background(EdenParchment.framed(muted ? EdenParchment.ROW_BG_ALT : EdenParchment.ROW_BG,
                ready ? EdenParchment.GOOD : EdenParchment.HAIRLINE));
        return row;
    }

    static void readyHeading(Flex list, int count) {
        list.item(EdenParchment.text(Component.translatable("gui.eden_ld.hub.rewards.ready", count), EdenParchment.GOOD));
    }
}
