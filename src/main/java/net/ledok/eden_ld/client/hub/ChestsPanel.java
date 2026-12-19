package net.ledok.eden_ld.client.hub;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.ledok.eden_ld.client.EdenParchment;
import net.ledok.eden_ld.hub.HubPayloads;
import net.ledok.eden_ld.hub.HubPayloads.ChestMilestone;
import net.ledok.eden_ld.hub.HubPayloads.ChestOwned;
import net.ledok.eden_ld.hub.HubPayloads.ChestsData;
import net.ledok.vectorlib.client.canvas.layout.Align;
import net.ledok.vectorlib.client.canvas.layout.Flex;
import net.ledok.vectorlib.client.canvas.layout.Insets;
import net.ledok.vectorlib.client.canvas.layout.Justify;
import net.ledok.vectorlib.client.canvas.layout.Sizing;
import net.ledok.vectorlib.client.canvas.widget.Button;
import net.ledok.vectorlib.client.canvas.widget.Modal;
import net.ledok.vectorlib.client.canvas.widget.ScrollPanel;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

/**
 * «Скрині» (1.3.175): Minestar's playtime chests in a dialog over the Dailies tab: today's milestones (progress bar,
 * Claim when reached), the chests the player holds (Open), and what the last action did. Every action is a payload;
 * the server answers with fresh {@link ChestsData}, which rebuilds the dialog in place.
 */
public final class ChestsPanel {

    private static final float WIDTH = 320;
    private static final float INNER = WIDTH - 20;
    private static final float LIST_HEIGHT = 190;
    private static final float BAR_HEIGHT = 12;
    /** Minestar's chests page, for servers without the in-hub chests and as a fallback. */
    static final String URL = "https://minestar.com.ua/chests";

    @Nullable
    private static Modal modal;
    @Nullable
    private static Flex body;
    @Nullable
    private static HubScreen owner;
    /** An action was sent: buttons stay off until the answer comes. */
    private static boolean waiting;

    private ChestsPanel() {
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("gui.eden_ld.hub.chests." + key, args);
    }

    /** The server answers chest requests (Eden 1.3.175+); older servers keep the website link. */
    static boolean supported() {
        return ClientPlayNetworking.canSend(HubPayloads.ChestsRequest.TYPE);
    }

    static void open(HubScreen screen) {
        if (modal != null) {
            modal.close();
        }
        owner = screen;
        waiting = false;
        HubState.chestsData = null;
        Flex dialog = Flex.column().gap(6).padding(Insets.of(8, 10, 8, 10));
        dialog.sizing(Sizing.fixed(WIDTH), Sizing.content());
        dialog.background(EdenParchment.panel());
        dialog.item(EdenParchment.text(tr("title"), EdenParchment.INK));
        dialog.item(EdenParchment.text(tr("reset_note"), EdenParchment.INK_DIM, (int) INNER));
        body = Flex.column().gap(4);
        body.sizing(Sizing.fixed(INNER), Sizing.content());
        dialog.item(body);
        Flex buttons = Flex.row().gap(6).justify(Justify.END);
        buttons.sizing(Sizing.fill(), Sizing.content());
        buttons.item(EdenParchment.fitButton(tr("website"), 60, 14,
                () -> net.minecraft.client.gui.screens.ConfirmLinkScreen.confirmLinkNow(screen, URL)));
        buttons.item(EdenParchment.fitButton(Component.translatable("gui.eden_ld.hub.profile.close"), 60, 14,
                () -> {
                    if (modal != null) {
                        modal.close();
                    }
                }));
        dialog.item(buttons);
        fill();
        modal = Modal.open(screen.canvas(), dialog);
        modal.closeOnClickOutside(true);
        modal.onClose(() -> {
            modal = null;
            body = null;
            owner = null;
        });
        ClientPlayNetworking.send(HubPayloads.ChestsRequest.INSTANCE);
    }

    /** New chests from the server: the open dialog shows them. */
    public static void onData() {
        waiting = false;
        if (body != null) {
            fill();
        }
    }

    private static void fill() {
        Flex into = body;
        if (into == null) {
            return;
        }
        into.clear();
        ChestsData data = HubState.chestsData;
        if (data == null) {
            into.item(EdenParchment.text(tr("loading"), EdenParchment.INK_DIM));
            return;
        }
        if (data.status() != ChestsData.OK) {
            into.item(EdenParchment.text(tr(data.status() == ChestsData.UNAVAILABLE ? "unavailable" : "error"),
                    EdenParchment.INK_MID, (int) INNER));
            return;
        }
        Component notice = notice(data);
        if (notice != null) {
            boolean bad = data.notice() == ChestsData.NOTICE_CLAIM_FAILED || data.notice() == ChestsData.NOTICE_OPEN_FAILED;
            Flex box = Flex.column().padding(Insets.of(4, 6, 4, 6));
            box.sizing(Sizing.fill(), Sizing.content());
            box.background(EdenParchment.framed(EdenParchment.ROW_BG, bad ? EdenParchment.DANGER : EdenParchment.GOOD));
            box.item(EdenParchment.text(notice, bad ? EdenParchment.DANGER : EdenParchment.INK, (int) INNER - 12));
            into.item(box);
        }

        Flex list = Flex.column().gap(3);
        list.item(EdenParchment.text(tr("progress"), EdenParchment.INK_MID));
        if (data.milestones().isEmpty()) {
            list.item(EdenParchment.text(tr("none_progress"), EdenParchment.INK_DIM, (int) INNER - 8));
        }
        for (ChestMilestone milestone : data.milestones()) {
            list.item(milestoneRow(milestone));
        }
        list.item(EdenParchment.spacer(4));
        list.item(EdenParchment.text(tr("owned"), EdenParchment.INK_MID));
        if (data.owned().isEmpty()) {
            list.item(EdenParchment.text(tr("none_owned"), EdenParchment.INK_DIM, (int) INNER - 8));
        }
        for (ChestOwned chest : data.owned()) {
            list.item(ownedRow(chest));
        }
        ScrollPanel panel = HubScroll.panel("chests", INNER, LIST_HEIGHT, list);
        panel.sizing(Sizing.fixed(INNER), Sizing.fixed(LIST_HEIGHT));
        into.item(panel);
    }

    private static Flex row() {
        Flex row = Flex.row().gap(6).alignItems(Align.CENTER).padding(Insets.of(3, 5, 3, 5));
        row.sizing(Sizing.fixed(INNER - 8), Sizing.content());
        row.background(EdenParchment.framed(EdenParchment.ROW_BG, EdenParchment.HAIRLINE));
        return row;
    }

    private static Flex milestoneRow(ChestMilestone milestone) {
        Flex row = row();
        float textWidth = INNER - 8 - 10 - 76;
        Flex text = Flex.column().gap(2);
        text.sizing(Sizing.fixed(textWidth), Sizing.content());
        Component scope = milestone.global() ? tr("scope_global")
                : milestone.serverName().isEmpty() ? tr("scope_server") : Component.literal(milestone.serverName());
        Component name = milestone.chest().isEmpty() ? tr("chest") : Component.literal(milestone.chest());
        text.item(EdenParchment.text(Component.empty().append(name).append(" · ").append(scope), EdenParchment.INK,
                (int) textWidth));
        float ratio = milestone.thresholdSeconds() <= 0 ? 1
                : Math.min(1f, milestone.currentSeconds() / (float) milestone.thresholdSeconds());
        int shown = Math.min(milestone.currentSeconds(), Math.max(0, milestone.thresholdSeconds()));
        text.item(EdenParchment.progressBar(textWidth, BAR_HEIGHT, ratio,
                tr("bar", time(shown), time(milestone.thresholdSeconds())), milestone.claimed()));
        row.item(text);
        row.spacer();
        if (milestone.claimed()) {
            row.item(EdenParchment.text(tr("claimed"), EdenParchment.GOOD));
        } else {
            Button claim = EdenParchment.fitButton(tr("claim"), 60, 14,
                    () -> act(HubPayloads.ChestAction.CLAIM, milestone.id()));
            claim.enabled(milestone.ready() && !waiting);
            if (!milestone.ready()) {
                claim.tooltip(tr("claim.not_yet", time(milestone.thresholdSeconds() - milestone.currentSeconds())));
            }
            row.item(claim);
        }
        return row;
    }

    private static Flex ownedRow(ChestOwned chest) {
        Flex row = row();
        float textWidth = INNER - 8 - 10 - 76;
        Flex text = Flex.column().gap(1);
        text.sizing(Sizing.fixed(textWidth), Sizing.content());
        Component name = chest.name().isEmpty() ? tr("chest") : Component.literal(chest.name());
        text.item(EdenParchment.text(Component.empty().append(name).append(" ×" + chest.quantity()), EdenParchment.INK,
                (int) textWidth));
        if (!chest.description().isEmpty()) {
            text.item(EdenParchment.text(Component.literal(chest.description()), EdenParchment.INK_DIM, (int) textWidth));
        }
        row.item(text);
        row.spacer();
        Button open = EdenParchment.fitButton(tr("open"), 60, 14, () -> act(HubPayloads.ChestAction.OPEN, chest.caseId()));
        open.enabled(chest.active() && !waiting);
        open.tooltip(chest.active() ? tr("open.hint") : tr("inactive"));
        row.item(open);
        return row;
    }

    private static void act(int action, long id) {
        if (waiting) {
            return;
        }
        waiting = true;
        ClientPlayNetworking.send(new HubPayloads.ChestAction(action, id));
        fill();
    }

    @Nullable
    private static Component notice(ChestsData data) {
        return switch (data.notice()) {
            case ChestsData.NOTICE_CLAIMED -> tr("notice.claimed");
            case ChestsData.NOTICE_OPENED -> {
                Component chest = data.chest().isEmpty() ? tr("chest") : Component.literal(data.chest());
                Component reward = tr("notice.opened", chest, data.reward());
                yield data.rewardType() == 1 ? Component.empty().append(reward).append(" ").append(tr("notice.opened_item"))
                        : reward;
            }
            case ChestsData.NOTICE_CLAIM_FAILED -> tr("notice.claim_failed");
            case ChestsData.NOTICE_OPEN_FAILED -> tr("notice.open_failed");
            case ChestsData.NOTICE_BUSY -> tr("notice.busy");
            default -> null;
        };
    }

    private static Component time(int seconds) {
        int total = Math.max(0, seconds);
        int hours = total / 3600;
        int minutes = total / 60 % 60;
        return hours > 0 ? (minutes > 0 ? tr("time_hm", hours, minutes) : tr("time_h", hours))
                : tr("time_m", minutes);
    }
}
