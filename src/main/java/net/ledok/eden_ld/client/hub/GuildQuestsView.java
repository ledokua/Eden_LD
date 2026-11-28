package net.ledok.eden_ld.client.hub;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.ledok.eden_ld.client.EdenParchment;
import net.ledok.eden_ld.hub.HubPayloads;
import net.ledok.eden_ld.hub.HubPayloads.GuildQuestEntry;
import net.ledok.eden_ld.hub.HubPayloads.GuildQuestsData;
import net.ledok.vectorlib.client.canvas.ItemStackNode;
import net.ledok.vectorlib.client.canvas.TextNode;
import net.ledok.vectorlib.client.canvas.layout.Align;
import net.ledok.vectorlib.client.canvas.layout.Flex;
import net.ledok.vectorlib.client.canvas.layout.Insets;
import net.ledok.vectorlib.client.canvas.layout.Justify;
import net.ledok.vectorlib.client.canvas.layout.Sizing;
import net.ledok.vectorlib.client.canvas.widget.Label;
import net.ledok.vectorlib.client.canvas.widget.ScrollPanel;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

import java.util.List;

/**
 * The daily and weekly guild quest boards with separate reset times, progress and rewards.
 */
final class GuildQuestsView {

    private static final float LANE = 6;
    private static final float CARD_MIN = 195;
    private static final float REWARD_ICON = 12;
    private static final float REWARD_GAP = 3;

    private static Label dailyReset;
    private static Label weeklyReset;
    private static boolean refreshRequested;

    private GuildQuestsView() {
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("gui.eden_ld.hub.guild.quests." + key, args);
    }

    static void build(Flex content) {
        GuildQuestsData data = HubState.guildQuests;
        dailyReset = null;
        weeklyReset = null;
        refreshRequested = false;
        if (data == null || data.quests().isEmpty()) {
            Flex center = Flex.column().justify(Justify.CENTER).alignItems(Align.CENTER);
            center.sizing(Sizing.fill(), Sizing.expand());
            center.item(EdenParchment.text(data == null
                    ? Component.translatable("gui.eden_ld.hub.home.loading") : tr("none"), EdenParchment.INK_DIM));
            content.item(center);
            return;
        }
        float width = HubScreen.innerWidth();
        boolean compact = HubWindow.compact();
        Flex list = Flex.column().gap(compact ? 8 : 12);
        dailyReset = section(list, data, 0, tr("daily"), width - LANE, compact);
        weeklyReset = section(list, data, 1, tr("weekly"), width - LANE, compact);
        ScrollPanel panel = HubScroll.panel("guild/quests", width, 100, list);
        panel.id(HubSpotlights.GUILD_QUESTS);
        panel.sizing(Sizing.fill(), Sizing.expand());
        content.item(panel);
        updateResets();
    }

    /** A period's heading ("Daily guild quests · 2 / 5 done … resets in 5 h") and its cards. */
    private static Label section(Flex list, GuildQuestsData data, int period, Component title,
                                 float width, boolean compact) {
        List<GuildQuestEntry> quests = data.quests().stream().filter(q -> q.period() == period).toList();
        if (quests.isEmpty()) {
            return null;
        }
        long done = quests.stream().filter(GuildQuestEntry::done).count();
        float gap = compact ? 4 : 6;
        Flex board = Flex.column().gap(gap);
        board.sizing(Sizing.fixed(width), Sizing.content());
        list.item(board);

        float inset = compact ? 5 : 8;
        float lineWidth = width - inset * 2;
        Flex summary = Flex.column().gap(compact ? 2 : 4)
                .padding(Insets.of(compact ? 3 : 5, inset, compact ? 3 : 5, inset));
        summary.sizing(Sizing.fill(), Sizing.content());
        summary.background(EdenParchment.framed(EdenParchment.ROW_BG_ALT, EdenParchment.HAIRLINE));
        Flex heading = Flex.row().gap(6).alignItems(Align.CENTER);
        heading.sizing(Sizing.fill(), Sizing.content());
        var font = Minecraft.getInstance().font;
        float timerWidth = Math.max(font.width(tr("resets_days", 6, 23)), font.width(tr("resets_hours", 23, 59))) + 2;
        Label headingTitle = Label.of(Math.max(1, lineWidth - timerWidth - 6), title).color(EdenParchment.INK);
        headingTitle.tooltipWhenCut(true);
        heading.item(headingTitle);
        Label reset = Label.of(timerWidth, Component.empty());
        reset.color(EdenParchment.INK_MID);
        reset.align(TextNode.Align.RIGHT);
        heading.item(reset);
        summary.item(heading);
        summary.item(EdenParchment.progressBar(lineWidth, compact ? 11 : 13, (float) done / quests.size(),
                tr("done_count", done, quests.size()), done == quests.size()));
        board.item(summary);

        int columns = Math.max(1, (int) ((width + gap) / (CARD_MIN + gap)));
        float cardWidth = (width - gap * (columns - 1)) / columns;
        for (int start = 0; start < quests.size(); start += columns) {
            Flex row = Flex.row().gap(gap).alignItems(Align.STRETCH);
            row.sizing(Sizing.fill(), Sizing.content());
            for (int index = start; index < Math.min(start + columns, quests.size()); index++) {
                row.item(card(quests.get(index), cardWidth, compact));
            }
            board.item(row);
        }
        return reset;
    }

    private static Flex card(GuildQuestEntry quest, float width, boolean compact) {
        int inset = compact ? 5 : 8;
        int iconSize = compact ? 15 : 20;
        int gap = compact ? 3 : 5;
        Flex card = Flex.column().gap(gap).padding(Insets.of(inset));
        card.sizing(Sizing.fixed(width), Sizing.content());
        card.background(EdenParchment.framed(EdenParchment.ROW_BG,
                quest.done() ? EdenParchment.GOOD : EdenParchment.HAIRLINE));
        float innerWidth = width - inset * 2;

        Flex heading = Flex.row().gap(gap).alignItems(Align.CENTER);
        heading.sizing(Sizing.fill(), Sizing.content());
        ItemStack icon = new ItemStack(BuiltInRegistries.ITEM.getOptional(quest.icon()).orElse(Items.PAPER));
        heading.item(ItemStackNode.of(icon, 0, 0, iconSize).decorations(false).stackTooltip(false));
        TextNode name = EdenParchment.text(quest.title(), EdenParchment.INK, (int) (innerWidth - iconSize - gap));
        heading.item(name);
        card.item(heading);
        if (!quest.objective().getString().isEmpty()) {
            card.item(EdenParchment.text(quest.objective(), EdenParchment.INK_MID, (int) innerWidth));
        }

        var bar = EdenParchment.progressBar(innerWidth, compact ? 11 : 13,
                quest.goal() <= 0 ? 1 : (float) quest.progress() / quest.goal(),
                quest.done() ? tr("done") : tr("progress", quest.progress(), quest.goal()), quest.done())
                .remember("eden_ld/guild-quest/" + quest.period() + "/" + quest.title().getString());
        bar.pickable(true);
        bar.tooltip(contribution(quest));
        card.item(bar);
        Label share = Label.of(innerWidth, contribution(quest)).color(EdenParchment.INK_MID);
        share.tooltipWhenCut(true);
        card.item(share);
        if (quest.guildXp() > 0 || quest.lc() > 0 || !quest.items().isEmpty()) {
            card.item(EdenParchment.hairline());
            card.item(rewards(quest, innerWidth));
        }
        return card;
    }

    /** "You: 12 · Most: Name (40)". */
    private static Component contribution(GuildQuestEntry quest) {
        MutableComponent line = tr("yours", quest.mine()).copy();
        if (quest.topAmount() > 0) {
            line.append(" · ").append(tr("top", quest.topName(), quest.topAmount()));
        }
        return line;
    }

    /** Quantities and mailed item icons, wrapping stacks onto further rows as needed. */
    private static Flex rewards(GuildQuestEntry quest, float width) {
        Flex box = Flex.column().gap(REWARD_GAP);
        box.sizing(Sizing.fill(), Sizing.content());
        MutableComponent line = tr("rewards").copy();
        if (quest.guildXp() > 0) {
            line.append(" · ").append(tr("reward_xp", quest.guildXp()));
        }
        if (quest.lc() > 0) {
            line.append(" · ").append(tr("reward_lc", quest.lc()));
        }
        TextNode label = EdenParchment.text(line, EdenParchment.INK, (int) width);
        label.pickable(true);
        label.tooltip(rewardTooltip(quest));
        box.item(label);

        int perRow = Math.max(1, (int) ((width + REWARD_GAP) / (REWARD_ICON + REWARD_GAP)));
        for (int start = 0; start < quest.items().size(); start += perRow) {
            Flex row = Flex.row().gap(REWARD_GAP).alignItems(Align.CENTER);
            for (int index = start; index < Math.min(start + perRow, quest.items().size()); index++) {
                row.item(ItemStackNode.of(quest.items().get(index), 0, 0, REWARD_ICON));
            }
            box.item(row);
        }
        return box;
    }

    private static Component[] rewardTooltip(GuildQuestEntry quest) {
        java.util.List<Component> lines = new java.util.ArrayList<>();
        if (quest.guildXp() > 0) {
            lines.add(tr("reward_xp_hint", quest.guildXp()));
        }
        if (quest.lc() > 0) {
            lines.add(tr("reward_lc_hint", quest.lc()));
        }
        if (!quest.items().isEmpty()) {
            lines.add(tr("items_mailed"));
        }
        return lines.toArray(Component[]::new);
    }

    /** Every client tick on the sub-tab: the countdowns; at zero, ask for the new board. */
    static void tick() {
        GuildQuestsData data = HubState.guildQuests;
        if (data == null || dailyReset == null && weeklyReset == null) {
            return;
        }
        long elapsed = System.currentTimeMillis() - HubState.guildQuestsReceivedAt;
        if (!refreshRequested && (data.dailyResetMillis() - elapsed <= 0 || data.weeklyResetMillis() - elapsed <= 0)) {
            refreshRequested = true;
            ClientPlayNetworking.send(HubPayloads.GuildQuestsRequest.INSTANCE);
        }
        updateResets();
    }

    private static void updateResets() {
        GuildQuestsData data = HubState.guildQuests;
        if (data == null) {
            return;
        }
        long elapsed = System.currentTimeMillis() - HubState.guildQuestsReceivedAt;
        if (dailyReset != null) {
            dailyReset.text(countdown(data.dailyResetMillis() - elapsed));
        }
        if (weeklyReset != null) {
            weeklyReset.text(countdown(data.weeklyResetMillis() - elapsed));
        }
    }

    static Component countdown(long millis) {
        long seconds = Math.max(0, millis / 1000);
        long days = seconds / 86_400;
        long hours = seconds / 3600 % 24;
        long minutes = seconds / 60 % 60;
        if (days > 0) {
            return tr("resets_days", days, hours);
        }
        return hours > 0 ? tr("resets_hours", hours, minutes) : tr("resets_minutes", Math.max(1, (seconds + 59) / 60));
    }
}
