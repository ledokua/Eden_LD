package net.ledok.eden_ld.client.hub;

import net.ledok.eden_ld.client.EdenParchment;
import net.ledok.eden_ld.hub.HubPayloads.GuildQuestsData;
import net.ledok.eden_ld.hub.guild.GuildPerks;
import net.ledok.eden_ld.hub.profile.LevelPerks;
import net.ledok.vectorlib.client.canvas.layout.Align;
import net.ledok.vectorlib.client.canvas.layout.Flex;
import net.ledok.vectorlib.client.canvas.layout.Insets;
import net.ledok.vectorlib.client.canvas.layout.Justify;
import net.ledok.vectorlib.client.canvas.layout.Sizing;
import net.ledok.vectorlib.client.canvas.widget.Label;
import net.ledok.vectorlib.client.canvas.widget.ScrollPanel;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * The Guild tab's Level sub-tab: the level ring and XP toward the next level, where guild XP
 * comes from, and what levels give (now, next, and a track of every level that gives something).
 */
final class GuildLevelView {

    private static final float LANE = 6;
    private static final float MILESTONE_MIN = 188;

    private GuildLevelView() {
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("gui.eden_ld.hub.guild.level." + key, args);
    }

    static void build(Flex content) {
        GuildQuestsData data = HubState.guildQuests;
        if (data == null) {
            Flex center = Flex.column().justify(Justify.CENTER).alignItems(Align.CENTER);
            center.sizing(Sizing.fill(), Sizing.expand());
            center.item(EdenParchment.text(Component.translatable("gui.eden_ld.hub.home.loading"), EdenParchment.INK_DIM));
            content.item(center);
            return;
        }
        float width = HubScreen.innerWidth();
        boolean compact = HubWindow.compact();
        Flex body = Flex.column().gap(compact ? 5 : 8);
        body.sizing(Sizing.fixed(width - LANE), Sizing.content());
        body.item(levelCard(data, width - LANE, compact));
        body.item(perks(data, width - LANE, compact));
        ScrollPanel panel = HubScroll.panel("guild/level", width, 100, body);
        panel.sizing(Sizing.fill(), Sizing.expand());
        content.item(panel);
    }

    private static Flex card(float width, int inset, boolean compact, int border) {
        Flex card = Flex.column().gap(compact ? 3 : 5).padding(Insets.of(inset));
        card.sizing(Sizing.fixed(width), Sizing.content());
        card.background(EdenParchment.framed(EdenParchment.ROW_BG, border));
        return card;
    }

    private static Flex levelCard(GuildQuestsData data, float width, boolean compact) {
        int inset = compact ? 5 : 8;
        int ringSize = compact ? 34 : 44;
        Flex card = card(width, inset, compact, EdenParchment.HAIRLINE);
        card.id(HubSpotlights.GUILD_LEVEL);
        Flex line = Flex.row().gap(8).alignItems(Align.CENTER);
        boolean max = data.xpNeeded() <= 0;
        float progress = max ? 1f : (float) data.xpInto() / data.xpNeeded();
        line.item(new LevelRing(ringSize, 4, data.level(), progress, EdenParchment.INK, EdenParchment.BAR_TRACK, true));
        Flex numbers = Flex.column().gap(3);
        float barWidth = width - 2 * inset - ringSize - 8;
        numbers.item(EdenParchment.text(tr("title", data.level(), data.maxLevel()), EdenParchment.INK, (int) barWidth)
                .scale(compact ? 1 : 1.15f));
        numbers.item(EdenParchment.progressBar(barWidth, compact ? 11 : 14, progress,
                max ? tr("max") : tr("xp", grouped(data.xpInto()), grouped(data.xpNeeded())), max)
                .remember("eden_ld/guild/level"));
        if (!max) {
            Component remaining = tr("xp_remaining", grouped(Math.max(0, data.xpNeeded() - data.xpInto())),
                    data.level() + 1);
            numbers.item(EdenParchment.text(remaining, EdenParchment.INK_MID, (int) barWidth));
        }
        line.item(numbers);
        card.item(line);
        card.item(EdenParchment.text(tr("sources"), EdenParchment.INK_MID, (int) width - 2 * inset));
        return card;
    }

    private static Flex perks(GuildQuestsData data, float width, boolean compact) {
        List<LevelPerks.Rule> rules = data.perks().stream()
                .map(rule -> new LevelPerks.Rule(rule.perk(), rule.from(), rule.every(), rule.amount(), rule.until()))
                .toList();
        int inset = compact ? 5 : 8;
        if (rules.isEmpty()) {
            Flex card = card(width, inset, compact, EdenParchment.HAIRLINE);
            card.id(HubSpotlights.GUILD_PERKS);
            card.item(EdenParchment.text(tr("perks"), EdenParchment.INK));
            card.item(EdenParchment.text(tr("perks.none_configured"), EdenParchment.INK_MID, (int) width - 2 * inset));
            return card;
        }

        int level = data.level();
        int gap = compact ? 4 : 6;
        Flex section = Flex.column().gap(gap);
        section.sizing(Sizing.fixed(width), Sizing.content());
        section.id(HubSpotlights.GUILD_PERKS);
        List<Milestone> milestones = new java.util.ArrayList<>();
        for (int at = 2; at <= data.maxLevel(); at++) {
            Map<GuildPerks.Kind, Integer> gains = GuildPerks.at(rules, at);
            if (!gains.isEmpty()) {
                milestones.add(new Milestone(at, gains));
            }
        }

        Milestone next = milestones.stream().filter(milestone -> milestone.level() > level).findFirst().orElse(null);
        Flex summary = Flex.row().gap(gap).alignItems(Align.STRETCH);
        summary.sizing(Sizing.fill(), Sizing.content());
        float half = (width - gap) / 2;
        int textWidth = (int) half - 2 * inset;
        Flex current = card(half, inset, compact, EdenParchment.HAIRLINE);
        current.item(EdenParchment.text(tr("perks.current_title"), EdenParchment.INK, textWidth));
        Map<GuildPerks.Kind, Integer> totals = GuildPerks.totals(rules, level);
        if (totals.isEmpty()) {
            current.item(EdenParchment.text(tr("perks.none"), EdenParchment.INK_MID, textWidth));
        } else {
            addBonuses(current, totals, textWidth, compact);
        }
        summary.item(current);

        Flex upcoming = card(half, inset, compact, next == null ? EdenParchment.HAIRLINE : EdenParchment.ACCENT);
        upcoming.item(EdenParchment.text(tr("perks.next_title"), EdenParchment.INK, textWidth));
        if (next == null) {
            upcoming.item(EdenParchment.text(tr("perks.max"), EdenParchment.INK_MID, textWidth));
        } else {
            upcoming.item(EdenParchment.text(tr("perks.level", next.level()), EdenParchment.INK_MID, textWidth));
            addBonuses(upcoming, next.gains(), textWidth, compact);
        }
        summary.item(upcoming);
        section.item(summary);

        if (!milestones.isEmpty()) {
            section.item(EdenParchment.text(tr("perks.milestones"), EdenParchment.INK));
            int columns = Math.max(1, (int) ((width + gap) / (MILESTONE_MIN + gap)));
            float cardWidth = (width - gap * (columns - 1)) / columns;
            for (int start = 0; start < milestones.size(); start += columns) {
                Flex row = Flex.row().gap(gap).alignItems(Align.STRETCH);
                row.sizing(Sizing.fill(), Sizing.content());
                for (int index = start; index < Math.min(start + columns, milestones.size()); index++) {
                    Milestone milestone = milestones.get(index);
                    row.item(milestoneCard(milestone, milestone.level() <= level, milestone.equals(next),
                            cardWidth, inset, compact));
                }
                section.item(row);
            }
        }
        return section;
    }

    private record Milestone(int level, Map<GuildPerks.Kind, Integer> gains) {
    }

    private static Flex milestoneCard(Milestone milestone, boolean reached, boolean next, float width,
                                      int inset, boolean compact) {
        int border = reached ? EdenParchment.GOOD : next ? EdenParchment.ACCENT : EdenParchment.HAIRLINE;
        Flex card = card(width, inset, compact, border);
        int textWidth = (int) width - 2 * inset;
        Label title = Label.of(textWidth, tr("perks.level", milestone.level())).color(EdenParchment.INK);
        title.secondary(tr(reached ? "perks.unlocked" : next ? "perks.up_next" : "perks.locked"));
        title.secondaryColor(reached ? EdenParchment.GOOD : EdenParchment.INK_MID);
        title.tooltipWhenCut(true);
        card.item(title);
        addBonuses(card, milestone.gains(), textWidth, compact);
        return card;
    }

    private static void addBonuses(Flex card, Map<GuildPerks.Kind, Integer> bonuses, int width, boolean compact) {
        if (compact) {
            card.item(EdenParchment.text(GuildPerks.describe(bonuses), EdenParchment.INK_MID, width));
        } else {
            bonuses.forEach((kind, amount) -> card.item(EdenParchment.text(GuildPerks.describe(kind, amount),
                    EdenParchment.INK_MID, width)));
        }
    }

    private static String grouped(long value) {
        return String.format(Locale.ROOT, "%,d", value).replace(',', ' ');
    }
}
