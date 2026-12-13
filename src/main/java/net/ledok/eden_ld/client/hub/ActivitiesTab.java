package net.ledok.eden_ld.client.hub;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.ledok.eden_ld.client.EdenParchment;
import net.ledok.eden_ld.client.profile.ProfileBackgrounds;
import net.ledok.eden_ld.hub.HubPayloads;
import net.ledok.eden_ld.hub.HubPayloads.ActivityEntry;
import net.ledok.vectorlib.client.canvas.Shapes;
import net.ledok.vectorlib.client.canvas.Stroke;
import net.ledok.vectorlib.client.canvas.TextNode;
import net.ledok.vectorlib.client.canvas.layout.Align;
import net.ledok.vectorlib.client.canvas.layout.Flex;
import net.ledok.vectorlib.client.canvas.layout.Grid;
import net.ledok.vectorlib.client.canvas.layout.Insets;
import net.ledok.vectorlib.client.canvas.layout.Justify;
import net.ledok.vectorlib.client.canvas.layout.Sizing;
import net.ledok.vectorlib.client.canvas.widget.Button;
import net.ledok.vectorlib.client.canvas.widget.Dropdown;
import net.ledok.vectorlib.client.canvas.widget.ScrollPanel;
import net.ledok.vectorlib.client.canvas.widget.TabBar;
import net.ledok.vectorlib.client.canvas.widget.UiSounds;
import net.ledok.vectorlib.client.canvas.widget.Widget;
import net.minecraft.network.chat.Component;
import org.lwjgl.glfw.GLFW;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * Browse the activity catalog, see forming lobbies, or enter Ranked PvP and wager duels.
 * Compact layout keeps the original filters and the lobby browser used by newer Arenas_LD servers.
 */
final class ActivitiesTab {

    private static final float LANE = 6;
    private static final float GAP = 5;
    /** A card's narrowest width: three a row at the smallest hub, more as it grows. */
    private static final float CARD_MIN = 130;
    private static final float COMPACT_CARD_HEIGHT = 74;
    private static final float BROWSE_CARD_HEIGHT = 86;

    /** {@code DUELS} is Ranked PvP (the name stays: it was the tab's only kind of duel), {@code WAGERS} the wager Duels. */
    enum Filter { ALL, DUNGEON, RAID, ARENA, DUELS, WAGERS, LOBBIES }

    /** The filters in the bar's order: «Лобі» (1.3.99) right after the activity kinds. */
    private static final List<Filter> FILTER_ORDER = List.of(Filter.ALL, Filter.DUNGEON, Filter.RAID, Filter.ARENA,
            Filter.LOBBIES, Filter.DUELS, Filter.WAGERS);
    private static final List<Filter> BROWSE_FILTERS = List.of(Filter.ALL, Filter.DUNGEON, Filter.RAID, Filter.ARENA);

    private enum Section {
        BROWSE("section.browse"), LOBBIES("filter.lobbies"), PVP("section.pvp");

        private final String key;

        Section(String key) {
            this.key = key;
        }

        Component label() {
            return tr(key);
        }
    }

    enum Sort { NAME, LEVEL, TYPE }

    /** Kept while the game runs (like the other tabs' choices). */
    private static Filter filter = Filter.ALL;
    private static Filter browseFilter = Filter.ALL;
    private static Filter pvpFilter = Filter.DUELS;
    private static Sort sort = Sort.LEVEL;
    private static boolean descending;
    /** Cards that glow on this visit (the server forgets "new" once the tab was seen). */
    private static final Set<String> GLOWING = new HashSet<>();

    private ActivitiesTab() {
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("gui.eden_ld.hub.activities." + key, args);
    }

    /** The tab was opened: forget the last visit's glow. */
    static void entered() {
        GLOWING.clear();
    }

    private static boolean lobbiesFilter(boolean compact) {
        if (LobbyBrowser.active()) {
            // With lobby creation, Compact layout uses the browser for all the activity filters.
            return !compact;
        }
        return HubState.lobbiesAvailable;
    }

    /** Duels_LD is on the server, so the Ranked PvP filter exists. */
    private static boolean duelsAvailable() {
        return HubState.homeData != null && HubState.homeData.duelsAvailable();
    }

    /** The Ranked PvP filter is showing (the server pushes duel changes while it is). */
    static boolean showingDuels() {
        return filter == Filter.DUELS && duelsAvailable();
    }

    /**
     * The server runs wager duels (a Duels_LD with the wager API, switched on) and takes the pages' requests, so the
     * Duels filter exists.
     */
    static boolean wagersAvailable() {
        return HubState.wagerHeader != null && HubState.wagerHeader.enabled()
                && ClientPlayNetworking.canSend(HubPayloads.WagerAction.TYPE);
    }

    /** The Duels (wager) filter is showing (the server pushes the open page while it is). */
    static boolean showingWagers() {
        return filter == Filter.WAGERS && wagersAvailable();
    }

    /** A filter click: Ranked PvP and Duels subscribe to live data while they're shown. */
    private static void choose(HubScreen screen, Filter next) {
        boolean wasDuels = showingDuels();
        boolean wasWagers = showingWagers();
        filter = next;
        if (BROWSE_FILTERS.contains(next)) {
            browseFilter = next;
        } else if (next == Filter.DUELS || next == Filter.WAGERS) {
            pvpFilter = next;
        }
        if (wasDuels && !showingDuels()) {
            DuelsTab.left();
        } else if (!wasDuels && showingDuels()) {
            DuelsTab.entered();
        }
        if (wasWagers && !showingWagers()) {
            WagersTab.left();
        } else if (!wasWagers && showingWagers()) {
            WagersTab.entered();
        }
        screen.onActivitiesData();
    }

    static void build(HubScreen screen, Flex content) {
        HubPayloads.ActivitiesData data = HubState.activitiesData;
        boolean compact = HubWindow.compact();
        if (!available(filter, compact)) {
            filter = compact ? Filter.ALL : browseFilter;
        }
        boolean duels = showingDuels() || showingWagers();
        boolean noActivities = data == null || data.activities().isEmpty();
        // A hosted lobby shows even with nothing to list (review finding 74: Arenas without Duels and no visible
        // activity hid its Ready, Leave and Start behind the empty state).
        if (compact && noActivities && !duelsAvailable() && !wagersAvailable() && !LobbyBrowser.hostedOpen()) {
            if (data == null) {
                Flex center = Flex.column().justify(Justify.CENTER).alignItems(Align.CENTER);
                center.sizing(Sizing.fill(), Sizing.expand());
                center.item(EdenParchment.text(Component.translatable("gui.eden_ld.hub.home.loading"), EdenParchment.INK_DIM));
                content.item(center);
                return;
            }
            content.item(HubScreen.emptyState(HubTab.ACTIVITIES, tr("none_title"), tr("none")));
            return;
        }
        // Fresh unlocks glow for this visit; the server is told they've been seen.
        if (data != null && !duels) {
            boolean anyFresh = false;
            for (ActivityEntry entry : data.activities()) {
                if (entry.fresh()) {
                    GLOWING.add(entry.id().toString());
                    anyFresh = true;
                }
            }
            if (anyFresh) {
                ClientPlayNetworking.send(HubPayloads.ActivitiesSeen.INSTANCE);
            }
        }

        // The lobby browser (1.3.103) puts the own lobby and «Створити лобі» in the title row; its create panel
        // (1.3.105) takes the whole page, without the kind filters. Everything else has a plain title.
        boolean browser = LobbyBrowser.active() && !duels && (compact || filter == Filter.LOBBIES);
        screen.titleActions();
        // A lobby hosted from Arenas_LD (1.3.110) takes the whole tab.
        if (LobbyBrowser.hostedOpen()) {
            LobbyBrowser.buildHosted(screen, content);
            return;
        }
        if (LobbyBrowser.active() && !duels && LobbyBrowser.panelOpen() && data != null) {
            LobbyBrowser.build(screen, content, data, lobbyKind());
            return;
        }
        if (!browser) {
            OwnLobbyButton.build(content);
        }
        content.item(compact ? compactFilters(screen) : sectionControls(screen, data));

        if (showingDuels()) {
            DuelsTab.build(screen, content);
            return;
        }
        if (showingWagers()) {
            WagersTab.build(screen, content);
            return;
        }
        if (data == null) {
            content.item(EdenParchment.text(Component.translatable("gui.eden_ld.hub.home.loading"), EdenParchment.INK_DIM));
            return;
        }
        // Other mods' timed events (1.3.163: Duels tournaments) above the catalog.
        if (filter == Filter.ALL || browser) {
            Flex events = EventCards.block(HubScreen.innerWidth());
            if (events != null) {
                content.item(events);
            }
        }
        if (browser) {
            LobbyBrowser.build(screen, content, data, lobbyKind());
            return;
        }
        if (filter == Filter.LOBBIES) {
            if (data.gated()) {
                Flex head = Flex.row().alignItems(Align.CENTER);
                head.sizing(Sizing.fill(), Sizing.content());
                head.spacer();
                head.item(levelLabel(data));
                content.item(head);
            }
            buildLobbies(data, content);
            return;
        }
        if (data.activities().isEmpty()) {
            content.item(HubScreen.emptyState(HubTab.ACTIVITIES, tr("none_title"), tr("none")));
            return;
        }

        if (compact) {
            content.item(compactSorting(screen, data));
        }
        buildCatalog(content, data, compact);
    }

    private static boolean available(Filter candidate, boolean compact) {
        return switch (candidate) {
            case DUELS -> duelsAvailable();
            case WAGERS -> wagersAvailable();
            case LOBBIES -> lobbiesFilter(compact);
            default -> true;
        };
    }

    /** The browser's lobby-kind selector uses -1 for all kinds. */
    private static int lobbyKind() {
        return BROWSE_FILTERS.contains(filter) ? filter.ordinal() - 1 : -1;
    }

    private static TabBar<Filter> filters(HubScreen screen, List<Filter> visible, String key) {
        var tabs = EdenParchment.tabs(visible, candidate -> tr("filter." + candidate.name().toLowerCase(Locale.ROOT)),
                filter, candidate -> choose(screen, candidate), 36, key);
        for (Filter candidate : visible) {
            switch (candidate) {
                case DUELS -> tabs.tabTooltip(candidate, tr("filter.duels.hint"));
                case WAGERS -> tabs.tabTooltip(candidate, tr("filter.wagers.hint"));
                case LOBBIES -> tabs.tabTooltip(candidate, tr("filter.lobbies.hint"));
                default -> {}
            }
        }
        return tabs;
    }

    private static Flex compactFilters(HubScreen screen) {
        Flex row = Flex.row().gap(3).alignItems(Align.CENTER);
        row.sizing(Sizing.fill(), Sizing.content());
        List<Filter> visible = FILTER_ORDER.stream().filter(candidate -> available(candidate, true)).toList();
        var tabs = filters(screen, visible, "activities/filter");
        tabs.id(HubSpotlights.ACTIVITIES_FILTERS);
        row.item(tabs);
        return row;
    }

    private static Flex sectionControls(HubScreen screen, HubPayloads.ActivitiesData data) {
        Flex controls = Flex.column().gap(4);
        controls.sizing(Sizing.fill(), Sizing.content());
        controls.id(HubSpotlights.ACTIVITIES_FILTERS);

        Section selected = switch (filter) {
            case DUELS, WAGERS -> Section.PVP;
            case LOBBIES -> Section.LOBBIES;
            default -> Section.BROWSE;
        };
        List<Filter> pvp = List.of(Filter.DUELS, Filter.WAGERS).stream()
                .filter(candidate -> available(candidate, false)).toList();
        List<Section> sections = new ArrayList<>();
        sections.add(Section.BROWSE);
        if (lobbiesFilter(false)) {
            sections.add(Section.LOBBIES);
        }
        if (!pvp.isEmpty()) {
            sections.add(Section.PVP);
        }
        if (sections.size() > 1 || selected == Section.BROWSE && data != null && data.gated()) {
            Flex header = Flex.row().gap(6).alignItems(Align.CENTER).padding(Insets.of(4, 6, 4, 6));
            header.sizing(Sizing.fill(), Sizing.content());
            header.background(EdenParchment.framed(EdenParchment.ROW_BG, EdenParchment.HAIRLINE));
            if (sections.size() > 1) {
                header.item(EdenParchment.tabs(sections, Section::label, selected, section -> {
                    Filter next = switch (section) {
                        case BROWSE -> browseFilter;
                        case LOBBIES -> Filter.LOBBIES;
                        case PVP -> pvp.contains(pvpFilter) ? pvpFilter : pvp.get(0);
                    };
                    choose(screen, next);
                }, 58, "activities/section").height(16));
            }
            if (selected == Section.BROWSE && data != null && data.gated()) {
                header.spacer();
                header.item(levelLabel(data));
            }
            controls.item(header);
        }
        if (selected == Section.BROWSE && data != null && !data.activities().isEmpty()) {
            controls.item(browseControls(screen));
        } else if (selected == Section.PVP && pvp.size() > 1) {
            controls.item(filters(screen, pvp, "activities/pvp_filter").height(16));
        }
        return controls;
    }

    private static Flex browseControls(HubScreen screen) {
        Flex row = Flex.row().gap(4).alignItems(Align.CENTER);
        row.sizing(Sizing.fill(), Sizing.content());
        row.item(filters(screen, BROWSE_FILTERS, "activities/browse_filter").height(16));
        row.spacer();
        Flex sorting = Flex.row().gap(4).alignItems(Align.CENTER);
        sorting.id(HubSpotlights.ACTIVITIES_SORT);
        sorting.item(EdenParchment.text(tr("sort"), EdenParchment.INK_MID));
        Dropdown<Sort> order = new Dropdown<>(64, List.of(Sort.values()), sort, ActivitiesTab::sortLabel,
                candidate -> chooseSort(screen, candidate));
        order.sizing(Sizing.fixed(64), Sizing.fixed(16));
        sorting.item(order);
        sorting.item(direction(screen, 16));
        row.item(sorting);
        return row;
    }

    private static Flex compactSorting(HubScreen screen, HubPayloads.ActivitiesData data) {
        Flex sorting = Flex.row().gap(3).alignItems(Align.CENTER);
        sorting.id(HubSpotlights.ACTIVITIES_SORT);
        sorting.sizing(Sizing.fill(), Sizing.content());
        sorting.item(EdenParchment.text(tr("sort"), EdenParchment.INK_DIM));
        sorting.item(EdenParchment.tabs(List.of(Sort.values()), ActivitiesTab::sortLabel,
                sort, candidate -> chooseSort(screen, candidate), 30, "activities/sort").height(12));
        sorting.item(direction(screen, 12));
        if (data.gated()) {
            sorting.spacer();
            sorting.item(levelLabel(data));
        }
        return sorting;
    }

    private static Component sortLabel(Sort value) {
        return tr("sort." + value.name().toLowerCase(Locale.ROOT));
    }

    private static void chooseSort(HubScreen screen, Sort value) {
        sort = value;
        screen.onActivitiesData();
    }

    private static Button direction(HubScreen screen, float height) {
        Button order = new Button(14, height, Component.literal(descending ? "↓" : "↑"), () -> {
            descending = !descending;
            screen.onActivitiesData();
        });
        order.tooltip(tr(descending ? "descending" : "ascending"));
        return order;
    }

    private static void buildCatalog(Flex content, HubPayloads.ActivitiesData data, boolean compact) {
        List<ActivityEntry> shown = new ArrayList<>();
        for (ActivityEntry entry : data.activities()) {
            if (filter == Filter.ALL || entry.type() == filter.ordinal() - 1) {
                shown.add(entry);
            }
        }
        shown.sort(comparator());
        if (shown.isEmpty()) {
            content.item(EdenParchment.text(tr("none_here"), EdenParchment.INK_DIM));
            return;
        }
        float width = HubScreen.innerWidth();
        int columns = Math.max(3, (int) ((width - LANE + GAP) / (CARD_MIN + GAP)));
        float cardWidth = (width - LANE - GAP * (columns - 1)) / columns;
        float cardHeight = compact ? COMPACT_CARD_HEIGHT : BROWSE_CARD_HEIGHT;
        Grid grid = Grid.of(columns).gap(GAP, GAP).cell(cardWidth, cardHeight);
        grid.id(HubSpotlights.ACTIVITIES_CARDS);
        for (ActivityEntry entry : shown) {
            Card card = new Card(entry, GLOWING.contains(entry.id().toString()), below(data, entry),
                    compact, cardWidth, cardHeight);
            if (entry == shown.get(0)) {
                card.id(HubSpotlights.ACTIVITIES_CARD);
            }
            grid.item(card);
        }
        ScrollPanel panel = HubScroll.panel("activities", HubScreen.innerWidth(), 100, grid);
        panel.sizing(Sizing.fill(), Sizing.expand());
        content.item(panel);
    }

    /** Online partymates below the activity's level (only for cards the player has open). */
    private static List<String> below(HubPayloads.ActivitiesData data, ActivityEntry entry) {
        List<String> names = new ArrayList<>();
        if (entry.unlocked()) {
            for (HubPayloads.PartyLevel member : data.party()) {
                if (member.level() < entry.unlockLevel()) {
                    names.add(member.name());
                }
            }
        }
        return names;
    }

    private static Comparator<ActivityEntry> comparator() {
        Comparator<ActivityEntry> byName = Comparator.comparing(e -> e.name().getString().toLowerCase(Locale.ROOT));
        Comparator<ActivityEntry> primary = switch (sort) {
            case NAME -> byName;
            case LEVEL -> Comparator.comparingInt(ActivityEntry::unlockLevel);
            case TYPE -> Comparator.comparingInt(ActivityEntry::type);
        };
        if (descending) {
            primary = primary.reversed();
        }
        return primary.thenComparing(byName);
    }

    /** The activity picture, eligibility and entry point. Newly unlocked activities have a glowing frame. */
    private static final class Card extends Widget {
        private final ActivityEntry entry;
        private final boolean compact;
        private final boolean glow;
        /** Closed for maintenance ({@link HubPayloads.ActivitiesClosed}). */
        private final boolean closed;
        /** Partymates below its level: a ⚠ in the corner, the names in the tooltip. */
        private final List<String> below;
        /** The lobbies forming now that the player may see (the badge, and the tooltip's list), best first. */
        private final List<HubPayloads.LobbyLine> lobbies;

        Card(ActivityEntry entry, boolean glow, List<String> below, boolean compact, float width, float height) {
            super(width, height);
            this.entry = entry;
            this.compact = compact;
            this.glow = glow;
            this.below = below;
            this.closed = HubState.closedActivities.contains(entry.id().toString());
            this.lobbies = sorted(HubState.activityLobbies.getOrDefault(entry.id().toString(), List.of()));
            sizing(Sizing.fixed(width), Sizing.fixed(height));
            tooltip(() -> {
                List<Component> lines = new ArrayList<>();
                lines.add(entry.name());
                if (closed) {
                    lines.add(tr("closed_hint"));
                    if (HubState.closedBypass) {
                        lines.add(tr("closed_staff").copy().withStyle(net.minecraft.ChatFormatting.GOLD));
                    }
                    return lines;
                }
                lines.add(entry.unlocked() ? tr("open_hint") : tr("min_level", entry.unlockLevel()));
                if (!below.isEmpty()) {
                    lines.add(tr("party_below", entry.unlockLevel(), String.join(", ", below))
                            .copy().withStyle(net.minecraft.ChatFormatting.GOLD));
                }
                if (entry.unlocked() && !lobbies.isEmpty()) {
                    lines.add(tr("lobbies.title").copy().withStyle(net.minecraft.ChatFormatting.GRAY));
                    for (int i = 0; i < Math.min(LOBBY_LINES, lobbies.size()); i++) {
                        lines.add(lobbyLine(lobbies.get(i)));
                    }
                    if (lobbies.size() > LOBBY_LINES) {
                        lines.add(tr("lobbies.more", lobbies.size() - LOBBY_LINES)
                                .copy().withStyle(net.minecraft.ChatFormatting.GRAY));
                    }
                }
                return lines;
            });
        }

        @Override
        protected void rebuild() {
            if (compact) {
                rebuildCompact();
            } else {
                rebuildBrowse();
            }
        }

        private void rebuildCompact() {
            boolean art = !entry.cardArt().isEmpty() && ProfileBackgrounds.get(entry.cardArt()) != null;
            if (art) {
                add(ProfileBackgrounds.card(entry.cardArt(), width, height));
            } else {
                add(Shapes.rect(0, 0, width, height).fill(EdenParchment.ROW_BG_ALT));
            }
            if (!entry.unlocked() || closed) {
                add(Shapes.rect(0, 0, width, height).fill(0xB0000000));
            } else if (hovered) {
                add(Shapes.rect(0, 0, width, height).fill(0x22FFFFFF));
            }
            frame();
            // Light text with a shadow over pictures and the dark lock; theme ink on the plain card.
            boolean light = art || !entry.unlocked() || closed;
            int titleWidth = (int) width - 10 - (below.isEmpty() ? 0 : 10);
            add(TextNode.of(entry.name()).at(5, 5).maxWidth(titleWidth).ellipsis(true)
                    .color(light ? 0xFFFFFFFF : EdenParchment.INK).shadow(light));
            if (!below.isEmpty()) {
                HubIcons.Icon warning = HubIcons.get("warning");
                if (warning != null) {
                    add(warning.node(8).at(width - 5 - 8, 4));
                } else {
                    add(TextNode.of(Component.literal("⚠")).at(width - 5, 4).align(TextNode.Align.RIGHT)
                            .color(0xFFF2C94C).shadow(true));
                }
            }
            if (entry.unlocked() && !closed && !lobbies.isEmpty()) {
                HubPayloads.LobbyLine best = lobbies.get(0);
                Component summary = lobbyCount().append(" · " + best.members() + "/" + best.maxMembers() + " · ")
                        .append(difficulty(best.difficulty()));
                badge(summary, height - 4, best.hardcore());
            }
            if (closed) {
                add(TextNode.of(tr("closed")).at(width / 2, height / 2 - 6)
                        .align(TextNode.Align.CENTER).maxWidth((int) width - 8).ellipsis(true)
                        .color(0xFFE6DCC8).shadow(true));
                add(TextNode.of(tr("closed_hint")).at(width / 2, height / 2 + 5)
                        .align(TextNode.Align.CENTER).maxWidth((int) width - 8).ellipsis(true)
                        .color(0xFFE6DCC8).shadow(true).scale(0.8f));
            } else if (!entry.unlocked()) {
                // Two lines, so the level is never cut off.
                add(TextNode.of(tr("locked")).at(width / 2, height / 2 - 6)
                        .align(TextNode.Align.CENTER).maxWidth((int) width - 8).ellipsis(true)
                        .color(0xFFE6DCC8).shadow(true));
                add(TextNode.of(tr("min_level", entry.unlockLevel())).at(width / 2, height / 2 + 5)
                        .align(TextNode.Align.CENTER).maxWidth((int) width - 8).ellipsis(true)
                        .color(0xFFE6DCC8).shadow(true));
            }
        }

        private void rebuildBrowse() {
            float artHeight = height - 42;
            boolean art = !entry.cardArt().isEmpty() && ProfileBackgrounds.get(entry.cardArt()) != null;
            if (art) {
                add(ProfileBackgrounds.card(entry.cardArt(), width, artHeight));
            } else {
                add(Shapes.rect(0, 0, width, artHeight).fill(EdenParchment.ROW_BG_ALT));
                HubIcons.Icon icon = HubIcons.tab(HubTab.ACTIVITIES);
                if (icon != null) {
                    add(icon.node(21).at((width - 21) / 2, (artHeight - 21) / 2));
                }
            }
            if (!entry.unlocked() || closed) {
                add(Shapes.rect(0, 0, width, artHeight).fill(0x66000000));
            }
            Component kind = tr("type." + entry.type());
            int textWidth = (int) width - 12;
            if (art || !entry.unlocked() || closed) {
                int labelWidth = Math.min(textWidth, net.minecraft.client.Minecraft.getInstance().font.width(kind));
                add(Shapes.rect(5, 5, labelWidth + 6, 12).fill(0xC0101010));
                add(TextNode.of(kind).at(8, 7).color(0xFFF2E6C8).maxWidth(labelWidth).ellipsis(true));
            } else {
                add(EdenParchment.text(kind, EdenParchment.INK_MID, textWidth).at(6, 6));
            }
            if (entry.unlocked() && !closed && !lobbies.isEmpty()) {
                badge(lobbyCount(), artHeight - 3, lobbies.get(0).hardcore());
            }
            add(Shapes.rect(0, artHeight, width, height - artHeight).fill(EdenParchment.ROW_BG));
            add(Shapes.rect(1, artHeight, width - 2, 1).fill(EdenParchment.HAIRLINE));
            add(TextNode.of(entry.name()).at(6, artHeight + 5).maxWidth(textWidth).ellipsis(true)
                    .color(EdenParchment.INK).shadow(EdenParchment.TEXT_SHADOW));

            Component status;
            int statusColor;
            if (closed) {
                status = tr("closed");
                statusColor = EdenParchment.WARN;
            } else if (!entry.unlocked()) {
                status = tr("min_level", entry.unlockLevel());
                statusColor = EdenParchment.INK_MID;
            } else if (!below.isEmpty()) {
                status = tr("card.party_level", entry.unlockLevel());
                statusColor = EdenParchment.WARN;
            } else {
                status = tr("card.ready");
                statusColor = EdenParchment.GOOD;
            }
            add(TextNode.of(status).at(6, artHeight + 18).maxWidth(textWidth).ellipsis(true).color(statusColor));
            if (clickable()) {
                Component action = tr(closed || lobbies.isEmpty() ? "browser.open" : "card.view_lobbies");
                float actionWidth = Math.min(width - 12, EdenParchment.fitWidth(action, 50));
                float x = width - actionWidth - 6;
                float y = height - 15;
                var style = EdenParchment.TAB_ACTIVE;
                add((hovered || focused ? style.buttonHover() : style.button()).create(x, y, actionWidth, 12));
                add(TextNode.of(action).at(x + actionWidth / 2, y + 2).align(TextNode.Align.CENTER)
                        .maxWidth((int) actionWidth - 8).ellipsis(true).color(style.text()).shadow(style.textShadow()));
            }
            frame();
        }

        private void frame() {
            int frame = focused ? EdenParchment.ACCENT : glow ? HubNotifications.color()
                    : hovered && clickable() ? EdenParchment.ACCENT : EdenParchment.HAIRLINE;
            add(Shapes.rect(0.5f, 0.5f, width - 1, height - 1).stroke(Stroke.of(frame, glow ? 2 : 1)));
        }

        private net.minecraft.network.chat.MutableComponent lobbyCount() {
            return Component.empty().append(tr(lobbies.size() == 1 ? "lobbies.count_one" : "lobbies.count", lobbies.size()));
        }

        private void badge(Component text, float bottom, boolean hardcore) {
            float scale = 0.8f;
            float max = width - 10;
            float textWidth = Math.min(max - 6, net.minecraft.client.Minecraft.getInstance().font.width(text) * scale);
            float w = textWidth + 6;
            float h = 10;
            float x = width - 4 - w;
            float y = bottom - h;
            add(Shapes.rect(x, y, w, h).fill(0xC0101010));
            add(Shapes.rect(x + 0.5f, y + 0.5f, w - 1, h - 1).stroke(Stroke.of(hardcore ? 0xFFD05050 : 0x80E6DCC8, 1)));
            add(TextNode.of(text).at(x + 3, y + 2).maxWidth((int) (textWidth / scale)).ellipsis(true)
                    .color(0xFFF2E6C8).shadow(true).scale(scale));
        }

        @Override
        public boolean onMouseDown(float x, float y, int button) {
            if (button != 0 || !clickable()) {
                return false;
            }
            openActivity();
            return true;
        }

        @Override
        public boolean focusable() {
            return clickable();
        }

        @Override
        public boolean onKeyPressed(int key, int scanCode, int modifiers) {
            if (clickable() && (key == GLFW.GLFW_KEY_ENTER || key == GLFW.GLFW_KEY_KP_ENTER || key == GLFW.GLFW_KEY_SPACE)) {
                openActivity();
                return true;
            }
            return false;
        }

        private void openActivity() {
            UiSounds.click();
            ActivityReturn.arm();
            ClientPlayNetworking.send(new HubPayloads.ActivityOpen(entry.id()));
        }

        @Override
        public Cursor cursor() {
            return clickable() ? Cursor.HAND : Cursor.DEFAULT;
        }

        /** Open, and not closed for maintenance (staff may still enter a closed one, to test it). */
        private boolean clickable() {
            return entry.unlocked() && (!closed || HubState.closedBypass);
        }
    }

    /** «Your level: 64», named for the tutorial's spotlight. */
    private static net.ledok.vectorlib.client.canvas.TextNode levelLabel(HubPayloads.ActivitiesData data) {
        var level = EdenParchment.text(tr("your_level", data.level()), EdenParchment.INK_MID);
        level.id(HubSpotlights.ACTIVITIES_LEVEL);
        return level;
    }

    // ---------------------------------------------------------------- the «Лобі» list (1.3.99)

    /**
     * Every open lobby the player may see, grouped by activity (in the cards' order: by name), each row with Join (public),
     * Request (friends-only) or Open (theirs). Rows of an activity the player can't enter yet (level, closed) or of a
     * full lobby have the button greyed, with why in its tooltip.
     */
    private static void buildLobbies(HubPayloads.ActivitiesData data, Flex content) {
        float width = HubScreen.innerWidth() - LANE;
        Flex list = Flex.column().gap(2);
        list.sizing(Sizing.fill(), Sizing.content());
        java.util.Map<String, ActivityEntry> byId = new java.util.HashMap<>();
        for (ActivityEntry entry : data.activities()) {
            byId.put(entry.id().toString(), entry);
        }
        List<String> ids = new ArrayList<>(HubState.activityLobbies.keySet());
        ids.sort(Comparator.comparing(id -> byId.containsKey(id)
                ? byId.get(id).name().getString().toLowerCase(Locale.ROOT) : id));
        boolean any = false;
        for (String id : ids) {
            List<HubPayloads.LobbyLine> lobbies = sorted(HubState.activityLobbies.get(id));
            if (lobbies.isEmpty()) {
                continue;
            }
            ActivityEntry entry = byId.get(id);
            if (any) {
                list.item(EdenParchment.spacer(4));
            }
            any = true;
            Component name = entry != null ? entry.name() : Component.literal(id);
            list.item(EdenParchment.text(Component.empty().append(name).append(" (" + lobbies.size() + ")"),
                    EdenParchment.INK_MID));
            Component blocked = entry == null ? tr("lobbies.unknown")
                    : HubState.closedActivities.contains(id) && !HubState.closedBypass ? tr("closed")
                    : !entry.unlocked() ? tr("min_level", entry.unlockLevel()) : null;
            for (int i = 0; i < lobbies.size(); i++) {
                HubPayloads.LobbyLine lobby = lobbies.get(i);
                // Below the lobby's or its difficulty's level: greyed, as the server refuses it (review finding 71).
                Component why = blocked != null ? blocked
                        : data.gated() && lobby.requiredLevel() > 0 && data.level() < lobby.requiredLevel()
                        ? tr("browser.min_level_hint", lobby.requiredLevel()) : null;
                list.item(lobbyRow(entry == null ? null : entry.id(), lobby, why, i % 2 == 1, width));
            }
        }
        if (!any) {
            content.item(HubScreen.emptyState(HubTab.ACTIVITIES, tr("lobbies.none_title"), tr("lobbies.none")));
            return;
        }
        ScrollPanel panel = HubScroll.panel("activities/lobbies", HubScreen.innerWidth(), 100, list);
        panel.sizing(Sizing.fill(), Sizing.expand());
        content.item(panel);
    }

    /** «Owner · 3/4 · Важко · Хардкор» and the row's button. */
    private static Flex lobbyRow(net.minecraft.resources.@org.jetbrains.annotations.Nullable ResourceLocation activity,
                                 HubPayloads.LobbyLine lobby, @org.jetbrains.annotations.Nullable Component blocked,
                                 boolean alt, float width) {
        Flex row = Flex.row().gap(4).padding(net.ledok.vectorlib.client.canvas.layout.Insets.of(2, 3, 2, 3))
                .alignItems(Align.CENTER);
        row.sizing(Sizing.fixed(width), Sizing.content());
        row.background(EdenParchment.framed(alt ? EdenParchment.ROW_BG_ALT : EdenParchment.ROW_BG, EdenParchment.HAIRLINE));
        Component label = tr(lobby.member() ? "lobbies.open" : lobby.request() ? "lobbies.ask" : "lobbies.join");
        float buttonWidth = EdenParchment.fitWidth(label, 60);
        net.minecraft.network.chat.MutableComponent text = Component.literal(lobby.owner() + " · " + lobby.members()
                + "/" + lobby.maxMembers() + " · ").append(difficulty(lobby.difficulty()));
        if (lobby.hardcore()) {
            text.append(" · ").append(tr("lobbies.hardcore").copy().withStyle(net.minecraft.ChatFormatting.DARK_RED));
        }
        if (lobby.member()) {
            text.append(" · ").append(tr("lobbies.yours"));
        } else if (lobby.full()) {
            text.append(" · ").append(tr("lobbies.full"));
        } else if (lobby.request()) {
            text.append(" · ").append(tr("lobbies.request"));
        }
        row.item(EdenParchment.text(text, lobby.full() && !lobby.member() ? EdenParchment.INK_DIM : EdenParchment.INK)
                .maxWidth((int) (width - 6 - buttonWidth - 8)).ellipsis(true));
        row.spacer();
        Button button = EdenParchment.button(label, buttonWidth, 14, () -> {
            if (activity != null) {
                ActivityReturn.arm();
                ClientPlayNetworking.send(new HubPayloads.LobbyJoin(activity, lobby.lobby()));
            }
        });
        Component why = lobby.member() ? null : blocked != null ? blocked : lobby.full() ? tr("lobbies.full_hint") : null;
        if (activity == null || why != null) {
            button.enabled(false);
        }
        button.tooltip(why != null ? why : tr(lobby.member() ? "lobbies.open_hint"
                : lobby.request() ? "lobbies.ask_hint" : "lobbies.join_hint"));
        row.item(button);
        return row;
    }

    /** Lobbies listed in a card's tooltip (more are counted). */
    private static final int LOBBY_LINES = 6;

    /**
     * Best first: ones the player can join now (not full, not theirs, public before on request), then the fullest
     * (closest to starting), then by owner.
     */
    private static List<HubPayloads.LobbyLine> sorted(List<HubPayloads.LobbyLine> lobbies) {
        if (lobbies.size() < 2) {
            return lobbies;
        }
        List<HubPayloads.LobbyLine> out = new ArrayList<>(lobbies);
        out.sort(Comparator.comparingInt((HubPayloads.LobbyLine l) -> l.full() || l.member() ? 2 : l.request() ? 1 : 0)
                .thenComparingInt(l -> -l.members())
                .thenComparing(l -> l.owner().toLowerCase(Locale.ROOT)));
        return out;
    }

    /** «Owner · 3/4 · Важко · Хардкор · за запитом» (gray when full, green when the player is in it). */
    private static Component lobbyLine(HubPayloads.LobbyLine lobby) {
        net.minecraft.network.chat.MutableComponent line = Component.literal(lobby.owner() + " · " + lobby.members()
                + "/" + lobby.maxMembers() + " · ").append(difficulty(lobby.difficulty()));
        if (lobby.hardcore()) {
            line.append(" · ").append(tr("lobbies.hardcore").copy().withStyle(net.minecraft.ChatFormatting.RED));
        }
        if (lobby.member()) {
            line.append(" · ").append(tr("lobbies.yours"));
            return line.withStyle(net.minecraft.ChatFormatting.GREEN);
        }
        if (lobby.full()) {
            line.append(" · ").append(tr("lobbies.full"));
            return line.withStyle(net.minecraft.ChatFormatting.DARK_GRAY);
        }
        if (lobby.request()) {
            line.append(" · ").append(tr("lobbies.request"));
        }
        return line.withStyle(net.minecraft.ChatFormatting.WHITE);
    }

    /** A difficulty id's name ("hard" → «Важко»); an unknown id as it is. */
    private static Component difficulty(String id) {
        String key = "gui.eden_ld.moderation.activities.difficulty." + id;
        return net.minecraft.client.resources.language.I18n.exists(key) ? Component.translatable(key)
                : Component.literal(id);
    }

    /** A short line for the Home card: one name, or how many. */
    static Component homeLine(List<Component> names) {
        return names.size() == 1 ? Component.translatable("gui.eden_ld.hub.home.activity_unlocked", names.get(0))
                : Component.translatable("gui.eden_ld.hub.home.activities_unlocked", names.size());
    }
}
