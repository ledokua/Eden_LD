package net.ledok.eden_ld.client.hub;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.ledok.eden_ld.hub.HubPayloads;
import net.ledok.eden_ld.hub.HubPayloads.PunishPage;
import net.ledok.eden_ld.hub.HubPayloads.PunishPlayer;
import net.ledok.eden_ld.hub.HubPayloads.PunishView;
import net.ledok.eden_ld.hub.moderation.PlayerSummary;
import net.ledok.vectorlib.client.canvas.Shapes;
import net.ledok.vectorlib.client.canvas.Stroke;
import net.ledok.vectorlib.client.canvas.TextNode;
import net.ledok.vectorlib.client.canvas.layout.Align;
import net.ledok.vectorlib.client.canvas.layout.Flex;
import net.ledok.vectorlib.client.canvas.layout.Insets;
import net.ledok.vectorlib.client.canvas.layout.Justify;
import net.ledok.vectorlib.client.canvas.layout.Sizing;
import net.ledok.vectorlib.client.canvas.widget.Button;
import net.ledok.vectorlib.client.canvas.widget.Modal;
import net.ledok.vectorlib.client.canvas.widget.ScrollPanel;
import net.ledok.vectorlib.client.canvas.widget.TextField;
import net.ledok.vectorlib.client.canvas.widget.Toggle;
import net.ledok.vectorlib.client.canvas.widget.UiSounds;
import net.ledok.vectorlib.client.canvas.widget.Widget;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.UUID;

import static net.ledok.eden_ld.client.hub.ModerationScreen.BAD;
import static net.ledok.eden_ld.client.hub.ModerationScreen.DIM;
import static net.ledok.eden_ld.client.hub.ModerationScreen.GOOD;
import static net.ledok.eden_ld.client.hub.ModerationScreen.LINE;
import static net.ledok.eden_ld.client.hub.ModerationScreen.ACCENT;
import static net.ledok.eden_ld.client.hub.ModerationScreen.PANEL;
import static net.ledok.eden_ld.client.hub.ModerationScreen.TEXT;
import static net.ledok.eden_ld.client.hub.ModerationScreen.small;
import static net.ledok.eden_ld.client.hub.ModerationScreen.text;

/**
 * The Moderation window's BanHammer sections. <b>Players</b>: search everyone who has joined, and a
 * player's page — punish (ban, IP ban, mute, warn, kick; permanent or for a while, with a reason,
 * optionally silent), lift active punishments, and their history. Only what the admin's BanHammer
 * nodes allow is enabled. <b>Punishments</b>: everyone's latest punishments.
 */
final class PunishSection {

    private static final float LIST = 140;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm").withZone(ZoneId.systemDefault());
    /** The kinds of punishment the form offers, as BanHammer names them. */
    private static final List<String> KINDS = List.of("ban", "ipban", "mute", "warn", "kick");
    private static final String[][] PRESETS = {{"1h", "1h"}, {"1d", "1d"}, {"7d", "7d"}, {"30d", "30d"}};
    static final String PUNISH = "punish";

    private final ModerationScreen screen;
    private final float width;

    private String query = "";
    @Nullable
    private HubPayloads.PunishPlayers results;
    /** The newest search sent; answers with another number are for a query typed past and are dropped. */
    private int searchSeq;
    /** When the debounced search goes out (epoch millis); 0 when none is waiting. */
    private long searchDue;
    @Nullable
    private UUID selected;
    private String selectedName = "";
    private boolean selectedOnline;
    private long selectedLastSeen;
    /** The open tab of the player page: {@link #PUNISH} or an {@code AdminTools} area. */
    @Nullable
    private String tab;
    /** The player's data per admin tab, as the server last sent it. */
    private final java.util.Map<String, net.minecraft.nbt.CompoundTag> tabData = new java.util.HashMap<>();
    @Nullable
    private PunishPage page;
    /** The player page's summary header ({@code PlayerSummary}, 1.3.138), as the server last sent it. */
    @Nullable
    private net.minecraft.nbt.CompoundTag summary;
    /** Whether the summary's report index is unfolded (per player: folded again when another one is picked). */
    private boolean reportsOpen;
    /** Whether the summary shows at all (folded by its header button for more room; kept for the session). */
    private static boolean summaryShown = true;
    @Nullable
    private HubPayloads.PunishLog log;

    private String kind = "ban";
    /** Blank: permanent. */
    private String duration = "";
    private String reason = "";
    private boolean silent;

    @Nullable
    private Flex resultsBox;
    @Nullable
    private Flex pageBox;

    PunishSection(ModerationScreen screen, float width) {
        this.screen = screen;
        this.width = width;
    }

    // ---------------------------------------------------------------- server answers

    void onPlayers(HubPayloads.PunishPlayers players) {
        if (players.seq() != searchSeq) {
            return;
        }
        results = players;
        fillResults();
        screen.relayout();
    }

    void onPage(PunishPage page) {
        if (!page.target().equals(selected)) {
            return;
        }
        this.page = page;
        selectedOnline = page.online();
        refillPageKeepingTyping();
    }

    /** An admin tab's data for the selected player. */
    void onAdminData(HubPayloads.AdminData data) {
        if (!data.target().equals(selected)) {
            return;
        }
        if (data.area().equals(PlayerSummary.INFO)) {
            if (data.data().getBoolean("limited")) {
                // The server's rate limit refused it: asked again shortly (the tick), the page keeps what it shows.
                summaryRetryAt = System.currentTimeMillis() + SUMMARY_LIMITED_RETRY_MS;
                waiting = this;
                return;
            }
            summary = data.data();
            summaryStale = false;
            refillPageKeepingTyping();
            return;
        }
        tabData.put(data.area(), data.data());
        if (data.area().equals(tab)) {
            refillPageKeepingTyping();
        }
    }

    /**
     * Refills the player page for a push from the server (another moderator or a BanHammer command punished the
     * player shown, a page resend after the admin's own action, an admin tab's data) without dropping the reason or
     * duration field being typed in: the page's widgets are rebuilt, so the focus is carried over with
     * {@link TypingKeeper} the way {@code HubScreen}'s and this window's full rebuilds do (features review finding 20,
     * the remaining report #40 case).
     */
    private void refillPageKeepingTyping() {
        if (pageBox == null) {
            return;
        }
        Flex box = pageBox;
        TypingKeeper.Snapshot typing = TypingKeeper.take(
                screen.input() != null ? screen.input().focusedNode() : null, box);
        fillPage();
        screen.relayout();
        TypingKeeper.restore(typing, screen.canvas(), box);
    }

    /** The tabs this staff member has, in order. */
    private List<String> tabs() {
        int staff = screen.staff();
        List<String> tabs = new java.util.ArrayList<>();
        if ((staff & HubPayloads.HomeData.STAFF_PUNISH) != 0) {
            tabs.add(PUNISH);
        }
        if ((staff & (HubPayloads.HomeData.STAFF_THEMES | HubPayloads.HomeData.STAFF_BACKGROUNDS)) != 0) {
            tabs.add(net.ledok.eden_ld.hub.moderation.AdminTools.UNLOCKS);
        }
        if ((staff & HubPayloads.HomeData.STAFF_DAILIES) != 0) {
            tabs.add(net.ledok.eden_ld.hub.moderation.AdminTools.DAILIES);
        }
        if ((staff & HubPayloads.HomeData.STAFF_DUNGEONS) != 0) {
            tabs.add(net.ledok.eden_ld.hub.moderation.AdminTools.DUNGEONS);
        }
        if ((staff & HubPayloads.HomeData.STAFF_EMOJIS) != 0) {
            tabs.add(net.ledok.eden_ld.hub.moderation.AdminTools.EMOJIS);
        }
        return tabs;
    }

    private void openTab(String next) {
        tab = next;
        if (selected != null && !PUNISH.equals(next)) {
            PlayerTabs.request(next, selected);
        }
        fillPage();
        screen.relayout();
    }

    void onLog(HubPayloads.PunishLog log) {
        this.log = log;
    }

    /** Opens a player's page (from the log, or a click in the list). */
    void select(UUID player) {
        selected = player;
        page = null;
        summary = null;
        summaryStale = false;
        reportsOpen = false;
        tabData.clear();
        // Every player page has the summary; the server leaves out what this staff member may not see.
        summaryTries = 0;
        askSummary();
        List<String> tabs = tabs();
        if (tab == null || !tabs.contains(tab)) {
            tab = tabs.isEmpty() ? null : tabs.get(0);
        }
        if (tabs.contains(PUNISH)) {
            ClientPlayNetworking.send(new HubPayloads.PunishPageRequest(player));
        }
        if (tab != null && !PUNISH.equals(tab)) {
            PlayerTabs.request(tab, player);
        }
    }

    /**
     * The section is shown again (from a report, the back button): the summary is asked for again even when one is
     * shown, since a case handled meanwhile changes the report index and the punishment line. The server's in-flight
     * dedup and rate limit cover repeats. Then the search, as {@link #requestResults}.
     */
    void onShown() {
        if (selected != null) {
            summaryStale = true;
            summaryTries = 0;
            askSummary();
        }
        requestResults();
    }

    /** Asks for the selected player's summary and when to ask again if no answer comes ({@link #retryTick}). */
    private void askSummary() {
        if (selected == null) {
            return;
        }
        summaryTries++;
        summaryRetryAt = System.currentTimeMillis() + SUMMARY_RETRY_MS;
        waiting = this;
        PlayerTabs.request(PlayerSummary.INFO, selected);
    }

    /**
     * A summary still missing a while after it was asked for (the server's rate limit refused it, or its answer was
     * dropped) is asked for again, a few times at most, while this window shows the Players section.
     */
    private static void retryTick(Minecraft client) {
        PunishSection section = waiting;
        if (section == null) {
            return;
        }
        if (client.screen != section.screen || client.getConnection() == null) {
            waiting = null;
            return;
        }
        boolean answered = section.summary != null && !section.summaryStale;
        if (answered || section.selected == null || section.summaryTries >= SUMMARY_MAX_TRIES) {
            waiting = null;
            return;
        }
        if (section.screen.showingPlayers() && System.currentTimeMillis() >= section.summaryRetryAt) {
            section.askSummary();
        }
    }

    /** Searches for {@link #query} now (the section opened, or a player was shown from elsewhere). */
    void requestResults() {
        searchDue = 0;
        if (pending == this) {
            pending = null;
        }
        if (tooShort()) {
            return;
        }
        ClientPlayNetworking.send(new HubPayloads.PunishSearch(query, ++searchSeq));
    }

    /** One character: too broad to search offline players for (the server agrees); blank lists who's online. */
    private boolean tooShort() {
        return query.trim().length() == 1;
    }

    /**
     * Typing waits {@value #SEARCH_DELAY_MS} ms after the last key before searching (P0 of the 2026-11-27 rework): a
     * request per keystroke made the server scan every known name each time. The wait is checked on the client tick
     * (the section has no per-frame hook of its own); only the section that typed last is waiting.
     */
    private void searchSoon() {
        if (tooShort()) {
            searchDue = 0;
            // Answers still on their way are for longer or shorter queries: not this one.
            searchSeq++;
            results = null;
            fillResults();
            screen.relayout();
            return;
        }
        searchDue = System.currentTimeMillis() + SEARCH_DELAY_MS;
        pending = this;
    }

    private static final long SEARCH_DELAY_MS = 250;
    @Nullable
    private static PunishSection pending;

    /** Asked again this long after a request with no answer (the server's parts time out after 5 s). */
    private static final long SUMMARY_RETRY_MS = 3000;
    /** Asked again this long after the server said the request was rate-limited. */
    private static final long SUMMARY_LIMITED_RETRY_MS = 1000;
    private static final int SUMMARY_MAX_TRIES = 6;
    /** The section whose summary is still awaited (one window at a time). */
    @Nullable
    private static PunishSection waiting;
    private long summaryRetryAt;
    /** The summary shown is from before the section was shown again ({@link #onShown}): a fresh one is awaited. */
    private boolean summaryStale;
    private int summaryTries;

    static {
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(PunishSection::retryTick);
        net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents.END_CLIENT_TICK.register(client -> {
            PunishSection section = pending;
            if (section == null || section.searchDue == 0 || System.currentTimeMillis() < section.searchDue) {
                return;
            }
            pending = null;
            // Closed meanwhile: nothing to search for.
            if (client.screen == section.screen && client.getConnection() != null) {
                section.requestResults();
            } else {
                section.searchDue = 0;
            }
        });
    }

    // ---------------------------------------------------------------- players

    void buildPlayers(Flex main) {
        Flex columns = Flex.row().gap(8);
        columns.sizing(Sizing.fill(), Sizing.fill());

        Flex left = Flex.column().gap(4);
        left.sizing(Sizing.fixed(LIST), Sizing.fill());
        TextField search = new TextField(LIST, query, value -> {
            query = value;
            searchSoon();
        });
        search.size(LIST, 16);
        search.hint(Component.translatable("gui.eden_ld.moderation.search_players").getString());
        search.maxLength(16);
        left.item(search);
        resultsBox = Flex.column().gap(2);
        ScrollPanel list = new ScrollPanel(LIST, 100, resultsBox);
        list.sizing(Sizing.fixed(LIST), Sizing.expand());
        left.item(list);
        columns.item(left);

        pageBox = Flex.column().gap(4);
        pageBox.sizing(Sizing.expand(), Sizing.fill());
        columns.item(pageBox);
        main.item(columns);
        fillResults();
        fillPage();
    }

    private void fillResults() {
        if (resultsBox == null) {
            return;
        }
        resultsBox.clear();
        if (tooShort()) {
            resultsBox.item(text(Component.translatable("gui.eden_ld.moderation.search_more"), DIM, (int) LIST - 8));
            return;
        }
        if (results == null) {
            resultsBox.item(text(Component.translatable("gui.eden_ld.hub.home.loading"), DIM));
            return;
        }
        if (results.players().isEmpty()) {
            resultsBox.item(text(Component.translatable(query.isBlank()
                    ? "gui.eden_ld.moderation.nobody_online" : "gui.eden_ld.moderation.nobody_found"), DIM, (int) LIST - 8));
        }
        for (PunishPlayer player : results.players()) {
            resultsBox.item(new PlayerRow(player));
        }
    }

    private float pageWidth() {
        return width - LIST - 8;
    }

    private void fillPage() {
        if (pageBox == null) {
            return;
        }
        pageBox.clear();
        float w = pageWidth();
        if (selected == null || tab == null) {
            pageBox.item(text(Component.translatable("gui.eden_ld.moderation.pick_player"), DIM, (int) w));
            return;
        }
        PunishPage p = PUNISH.equals(tab) ? page : null;

        // Name (cut, full in the tooltip) and the fold button first, so a long name or Ukrainian labels never push
        // the fold button past the page's edge; the warnings count lives in the summary's punishment line.
        Flex header = Flex.row().gap(6).alignItems(Align.CENTER);
        header.sizing(Sizing.fill(), Sizing.fixed(16));
        Component name = Component.literal(page != null ? page.name() : selectedName);
        Flex nameBox = Flex.row();
        nameBox.sizing(Sizing.content(), Sizing.content());
        nameBox.item(TextNode.of(name).color(TEXT).shadow(false).maxWidth(HEADER_NAME).ellipsis(true));
        nameBox.tooltip(name);
        header.item(nameBox);
        Button fold = ModerationScreen.icon(summaryShown ? "▴" : "▾", () -> {
            summaryShown = !summaryShown;
            refillPageKeepingTyping();
        });
        fold.tooltip(Component.translatable("gui.eden_ld.moderation.player.summary_toggle"));
        header.item(fold);
        Button pardon = p != null && p.may("pardon") && !p.active().isEmpty()
                ? small("gui.eden_ld.moderation.pardon", 50, () -> confirm(
                        Component.translatable("gui.eden_ld.moderation.confirm_pardon", p.name()), "pardon", "", ""))
                : null;
        // The status takes what's left (cut with "…"): name ≤ HEADER_NAME, fold 14, pardon, and the gaps.
        int statusRoom = (int) (w - HEADER_NAME - 14 - (pardon == null ? 0 : pardon.width() + 6) - 3 * 6);
        Component status = selectedOnline ? Component.translatable("gui.eden_ld.moderation.online")
                : selectedLastSeen > 0 ? ago(selectedLastSeen) : Component.translatable("gui.eden_ld.moderation.offline");
        header.item(TextNode.of(status).color(selectedOnline ? GOOD : DIM).shadow(false)
                .maxWidth(Math.max(20, statusRoom)).ellipsis(true));
        Flex spacer = Flex.row();
        spacer.sizing(Sizing.expand(), Sizing.fixed(1));
        header.item(spacer);
        if (pardon != null) {
            header.item(pardon);
        }
        pageBox.item(header);
        if (summaryShown) {
            pageBox.item(summary(w));
        }

        List<String> tabs = tabs();
        if (tabs.size() > 1) {
            // Wraps onto a second line when the labels (Ukrainian) don't fit.
            List<Widget> buttons = new java.util.ArrayList<>();
            for (String t : tabs) {
                Button button = small("gui.eden_ld.moderation.tab." + t, 40, () -> openTab(t));
                if (t.equals(tab)) {
                    button.style(ModerationScreen.SELECTED);
                }
                buttons.add(button);
            }
            pageBox.item(ModerationScreen.wrapped(buttons, w, 3));
        }

        if (!PUNISH.equals(tab)) {
            net.minecraft.nbt.CompoundTag data = tabData.get(tab);
            if (data == null) {
                pageBox.item(text(Component.translatable("gui.eden_ld.hub.home.loading"), DIM));
                return;
            }
            Flex content = Flex.column().gap(3);
            float inner = w - 10;
            switch (tab) {
                case net.ledok.eden_ld.hub.moderation.AdminTools.UNLOCKS -> PlayerTabs.unlocks(content, data, selected, inner);
                case net.ledok.eden_ld.hub.moderation.AdminTools.DAILIES ->
                        PlayerTabs.dailies(screen, content, data, selected, inner, selectedName);
                case net.ledok.eden_ld.hub.moderation.AdminTools.DUNGEONS ->
                        PlayerTabs.dungeons(screen, content, data, selected, inner, selectedName);
                case net.ledok.eden_ld.hub.moderation.AdminTools.EMOJIS -> PlayerTabs.emojis(screen, content, data, selected, inner);
                default -> {
                }
            }
            // Kept across the rebuild each Unlock/Lock (and every other action) brings, per tab.
            ScrollPanel scroll = HubScroll.panel("moderation/player/" + tab, w, 100, content);
            scroll.sizing(Sizing.fill(), Sizing.expand());
            pageBox.item(scroll);
            return;
        }
        if (p == null) {
            pageBox.item(text(Component.translatable("gui.eden_ld.hub.home.loading"), DIM));
            return;
        }
        // The form scrolls with the records: with the summary (and its report index) unfolded and the tabs wrapped
        // in Ukrainian, a fixed form left the records no height and pushed Silent / Apply below the window.
        Flex records = Flex.column().gap(2);
        // As wide as the history rows (w - 12), clear of the scroll bar.
        Flex form = form(p, w - 12);
        form.sizing(Sizing.fixed(w - 12), Sizing.content());
        records.item(form);
        records.item(ModerationScreen.gap(2));
        records.item(text(Component.translatable("gui.eden_ld.moderation.active", p.active().size()), DIM));
        if (p.active().isEmpty()) {
            records.item(text(Component.translatable("gui.eden_ld.moderation.none"), DIM));
        }
        for (PunishView view : p.active()) {
            Flex row = Flex.row().gap(4).alignItems(Align.CENTER);
            row.item(new PunishRow(view, w - 70, false));
            String lift = liftCommand(view.type());
            Button button = small("gui.eden_ld.moderation.lift." + view.type(), 56, () -> confirm(
                    Component.translatable("gui.eden_ld.moderation.confirm_lift." + view.type(), p.name()), lift, "", ""));
            button.enabled(lift != null && p.may(lift));
            if (view.type().equals("warn")) {
                button.tooltip(Component.translatable("gui.eden_ld.moderation.lift_warn_hint"));
            }
            row.item(button);
            records.item(row);
        }
        records.item(ModerationScreen.gap(4));
        records.item(text(Component.translatable("gui.eden_ld.moderation.history"), DIM));
        if (!p.historyKept()) {
            records.item(text(Component.translatable("gui.eden_ld.moderation.no_history"), DIM, (int) w - 12));
        } else if (p.history().isEmpty()) {
            records.item(text(Component.translatable("gui.eden_ld.moderation.none"), DIM));
        }
        for (PunishView view : p.history()) {
            records.item(new PunishRow(view, w - 12, false));
        }
        // Kept across the rebuilds a server push brings, so typing in the form doesn't jump the view.
        ScrollPanel scroll = HubScroll.panel("moderation/player/" + PUNISH, w, 100, records);
        scroll.sizing(Sizing.fill(), Sizing.expand());
        pageBox.item(scroll);
    }

    // ---------------------------------------------------------------- summary header (1.3.138)

    private static final DateTimeFormatter DAY = DateTimeFormatter.ofPattern("yyyy-MM-dd").withZone(ZoneId.systemDefault());
    private static final int WARN_COLOR = 0xFFE0C850;
    /** The widest the player page header's name may be before it is cut with "…". */
    private static final int HEADER_NAME = 110;

    /**
     * The player page's summary (plan 5.3): uuid (click to copy), first seen; playtime, guild; LuckPerms groups, LC;
     * active punishments and warnings; the reports filed by and about them (unfolded: each opens its case, with «←» back
     * here); then the buttons — TP, InvView's inventory and ender chest, DeathsHelper's deaths. A line the server left
     * out (no right, mod missing) isn't shown; every button is checked and recorded on the server again.
     */
    private Flex summary(float w) {
        Flex box = Flex.column().gap(1).padding(Insets.of(3, 5, 3, 5));
        box.sizing(Sizing.fill(), Sizing.content());
        box.background(r -> Shapes.rect(0, 0, r.width(), r.height()).fill(0xFF22252A).stroke(Stroke.of(LINE, 1)));
        int inner = (int) w - 12;
        net.minecraft.nbt.CompoundTag info = summary;
        UUID target = selected;
        if (info == null || target == null) {
            box.item(text(Component.translatable("gui.eden_ld.hub.home.loading"), DIM));
            return box;
        }

        // UUID (copy) · first seen
        Flex idLine = Flex.row().gap(4).alignItems(Align.CENTER);
        String uuid = target.toString();
        idLine.item(text(Component.translatable("gui.eden_ld.moderation.player.uuid",
                uuid.substring(0, 8) + "…" + uuid.substring(uuid.length() - 4)), DIM));
        Button copy = ModerationScreen.icon("⧉", () -> Minecraft.getInstance().keyboardHandler.setClipboard(uuid));
        copy.tooltip(Component.translatable("gui.eden_ld.moderation.player.copy_uuid"), Component.literal(uuid));
        idLine.item(copy);
        long firstSeen = info.getLong("first_seen");
        if (firstSeen > 0) {
            idLine.item(text(Component.translatable("gui.eden_ld.moderation.player.first_seen",
                    DAY.format(Instant.ofEpochMilli(firstSeen))), DIM));
        }
        box.item(idLine);

        // Playtime · guild
        net.minecraft.network.chat.MutableComponent play = Component.empty();
        long ticks = info.getLong("playtime");
        play.append(ticks < 0 ? Component.translatable("gui.eden_ld.moderation.player.playtime_unknown")
                : Component.translatable("gui.eden_ld.moderation.player.playtime", ticks / 72_000L));
        if (info.getBoolean("playtime_hidden") && ticks >= 0) {
            // Plain text, not an emoji: the window's font has no lock glyph.
            play.append(Component.translatable("gui.eden_ld.moderation.player.private_mark"));
        }
        play.append(" · ");
        if (info.contains("guild_tag")) {
            int color = info.getInt("guild_color") & 0xFFFFFF;
            play.append(Component.literal("[" + info.getString("guild_tag") + "] ")
                    .withStyle(st -> st.withColor(color == 0 ? TEXT & 0xFFFFFF : color)));
            play.append(Component.translatable("gui.eden_ld.moderation.player.guild", info.getString("guild_name"),
                    Component.translatable("gui.eden_ld.hub.guild.rank." + info.getString("guild_rank"))));
        } else {
            play.append(Component.translatable("gui.eden_ld.moderation.player.no_guild"));
        }
        Flex playRow = line(play, TEXT, inner);
        if (info.getBoolean("playtime_hidden") && ticks >= 0) {
            playRow.tooltip(Component.translatable("gui.eden_ld.moderation.player.playtime_hidden"));
        }
        box.item(playRow);

        // Groups · LC
        if (info.contains("groups") || info.contains("lc")) {
            net.minecraft.network.chat.MutableComponent money = Component.empty();
            if (info.contains("groups")) {
                List<String> groups = PlayerTabs.strings(info, "groups");
                money.append(Component.translatable("gui.eden_ld.moderation.player.groups",
                        groups.isEmpty() ? "—" : String.join(", ", groups)));
            }
            if (info.contains("lc")) {
                if (info.contains("groups")) {
                    money.append(" · ");
                }
                money.append(Component.translatable("gui.eden_ld.moderation.player.lc",
                        String.format(java.util.Locale.ROOT, "%,d", info.getLong("lc")).replace(',', ' ')));
            }
            box.item(line(money, TEXT, inner));
        }

        // Active punishments and warnings
        if (info.contains("punish")) {
            box.item(punishLine(info.getCompound("punish"), inner));
        }

        // Reports by and about them
        if (info.contains("reports") && screen.mayOpenReports()) {
            reportsInto(box, info.getCompound("reports"), inner);
        }

        // Buttons
        net.minecraft.nbt.CompoundTag actions = info.getCompound("actions");
        List<Widget> buttons = new java.util.ArrayList<>();
        if (actions.getBoolean("tp")) {
            boolean online = info.getBoolean("online");
            Button tp = small("gui.eden_ld.moderation.player.tp", 30, () ->
                    PlayerTabs.action(PlayerSummary.ACTIONS, target, "tp", new net.minecraft.nbt.CompoundTag()));
            tp.enabled(online);
            tp.tooltip(Component.translatable(online ? "gui.eden_ld.moderation.player.tp_hint"
                    : "gui.eden_ld.moderation.player.tp_offline"));
            buttons.add(tp);
        }
        for (String kind : new String[]{"inv", "echest", "deaths"}) {
            if (!actions.getBoolean(kind)) {
                continue;
            }
            Button button = small("gui.eden_ld.moderation.player." + kind, 40, () -> {
                // InvView's chest / DeathsHelper's log replaces this window: Esc there comes back to this page.
                ModerationReturn.armPlayer(screen.parent(), target, selectedName);
                PlayerTabs.action(PlayerSummary.ACTIONS, target, kind, new net.minecraft.nbt.CompoundTag());
            });
            button.tooltip(Component.translatable("gui.eden_ld.moderation.player." + kind + "_hint"));
            buttons.add(button);
        }
        if (!buttons.isEmpty()) {
            box.item(ModerationScreen.wrapped(buttons, inner, 3));
        }
        return box;
    }

    /** One line of the summary, cut with "…" (the whole text in the tooltip). */
    private static Flex line(Component value, int color, int width) {
        Flex row = Flex.row();
        row.sizing(Sizing.fixed(width), Sizing.content());
        row.item(TextNode.of(value).color(color).shadow(false).maxWidth(width).ellipsis(true));
        row.tooltip(value);
        return row;
    }

    /** «Mute until 2026-11-29 15:02 · Ban (permanent) · Warnings 2 (5 in all)», or «No active punishments». */
    private static Flex punishLine(net.minecraft.nbt.CompoundTag punish, int width) {
        if (punish.getBoolean("failed")) {
            return line(Component.translatable("gui.eden_ld.moderation.player.punish_failed"), DIM, width);
        }
        net.minecraft.nbt.ListTag active = punish.getList("active", net.minecraft.nbt.Tag.TAG_COMPOUND);
        int warns = punish.getInt("warns");
        int ever = punish.getInt("warns_ever");
        if (active.isEmpty() && warns == 0) {
            Component none = ever > 0
                    ? Component.translatable("gui.eden_ld.moderation.player.punish_none_ever", ever)
                    : Component.translatable("gui.eden_ld.moderation.player.punish_none");
            return line(none, DIM, width);
        }
        net.minecraft.network.chat.MutableComponent out = Component.empty();
        List<Component> tip = new java.util.ArrayList<>();
        for (int i = 0; i < active.size(); i++) {
            net.minecraft.nbt.CompoundTag entry = active.getCompound(i);
            String type = entry.getString("type");
            Component kind = Component.translatable("gui.eden_ld.moderation.kind." + type);
            long end = entry.getLong("end");
            Component part = end < 0 ? Component.translatable("gui.eden_ld.moderation.player.punish_forever", kind)
                    : Component.translatable("gui.eden_ld.moderation.player.punish_until", kind,
                    DATE.format(Instant.ofEpochSecond(end)));
            if (!out.getSiblings().isEmpty()) {
                out.append(" · ");
            }
            out.append(part.copy().withStyle(st -> st.withColor(color(type) & 0xFFFFFF)));
            tip.add(part);
            if (!entry.getString("reason").isBlank()) {
                tip.add(Component.literal("  " + entry.getString("reason") + " — " + entry.getString("admin")));
            }
        }
        if (warns > 0 || ever > 0) {
            if (!out.getSiblings().isEmpty()) {
                out.append(" · ");
            }
            Component warnText = ever > warns
                    ? Component.translatable("gui.eden_ld.moderation.player.warns_ever", warns, ever)
                    : Component.translatable("gui.eden_ld.moderation.player.warns", warns);
            out.append(warnText.copy().withStyle(st -> st.withColor(WARN_COLOR & 0xFFFFFF)));
            tip.add(warnText);
        }
        Flex row = line(out, TEXT, width);
        row.tooltip(tip.toArray(Component[]::new));
        return row;
    }

    /** The report counts with a Show / Hide button; unfolded, the newest of each side, each opening its case. */
    private void reportsInto(Flex box, net.minecraft.nbt.CompoundTag reports, int width) {
        int by = reports.getInt("by_count");
        int about = reports.getInt("about_count");
        Flex head = Flex.row().gap(4).alignItems(Align.CENTER);
        head.sizing(Sizing.fixed(width), Sizing.content());
        Component counts = Component.translatable("gui.eden_ld.moderation.player.reports", by,
                reports.getInt("by_open"), about, reports.getInt("about_open"));
        // The button is built first and the counts get what's left: Ukrainian «Показати» is wider than 40 px.
        Button toggle = by + about == 0 ? null : small(reportsOpen ? "gui.eden_ld.moderation.player.reports_hide"
                : "gui.eden_ld.moderation.player.reports_show", 40, () -> {
            reportsOpen = !reportsOpen;
            refillPageKeepingTyping();
        });
        int textRoom = toggle == null ? width : (int) (width - toggle.width() - 8);
        head.item(TextNode.of(counts).color(by + about == 0 ? DIM : TEXT).shadow(false).maxWidth(textRoom).ellipsis(true));
        if (toggle != null) {
            Flex spacer = Flex.row();
            spacer.sizing(Sizing.expand(), Sizing.fixed(1));
            head.item(spacer);
            head.item(toggle);
        }
        box.item(head);
        if (!reportsOpen || by + about == 0) {
            return;
        }
        Flex list = Flex.column().gap(1);
        for (String side : new String[]{"by", "about"}) {
            net.minecraft.nbt.ListTag rows = reports.getList(side, net.minecraft.nbt.Tag.TAG_COMPOUND);
            if (rows.isEmpty()) {
                continue;
            }
            list.item(text(Component.translatable("gui.eden_ld.moderation.player.reports_" + side), DIM));
            for (int i = 0; i < rows.size(); i++) {
                list.item(new ReportRow(rows.getCompound(i), width - 10));
            }
        }
        // Its own small scroll, so a long index doesn't push the tab below off the page.
        // Smaller under the Punish tab, whose form needs the room; the other tabs scroll their own content.
        int height = PUNISH.equals(tab) ? 38 : 60;
        ScrollPanel scroll = HubScroll.panel("moderation/player/reports", width, height, list);
        scroll.sizing(Sizing.fixed(width), Sizing.fixed(height));
        box.item(scroll);
    }

    /** One report of the index: «#128 · Complaint · NEEDS STAFF · 2026-11-27»; a click opens the case. */
    private final class ReportRow extends Widget {
        private final net.minecraft.nbt.CompoundTag row;

        ReportRow(net.minecraft.nbt.CompoundTag row, float w) {
            super(w, 12);
            this.row = row;
            sizing(Sizing.fixed(w), Sizing.fixed(12));
            tooltip(Component.translatable("gui.eden_ld.moderation.player.report_open"));
        }

        @Override
        protected void rebuild() {
            add(Shapes.rect(0, 0, width, height).fill(hovered ? PANEL : 0xFF1C1F23)
                    .stroke(Stroke.of(hovered ? ACCENT : LINE, 1)));
            int state = Math.max(0, Math.min(3, row.getInt("state")));
            net.minecraft.network.chat.MutableComponent label = Component.literal("#" + row.getLong("id") + " · ")
                    .append(ReportsSection.label(row)).append(" · ")
                    .append(Component.translatable("gui.eden_ld.moderation.reports.state." + state))
                    .append(" · " + DAY.format(Instant.ofEpochMilli(row.getLong("time"))));
            add(TextNode.of(label).at(4, 2).maxWidth((int) width - 8).ellipsis(true)
                    .color(state == 3 ? DIM : TEXT).shadow(false));
        }

        @Override
        public boolean onMouseDown(float x, float y, int button) {
            if (button != 0) {
                return false;
            }
            UiSounds.click();
            screen.openReportFromPlayer(row.getLong("id"));
            return true;
        }

        @Override
        public Cursor cursor() {
            return Cursor.HAND;
        }
    }

    /** The punish form: kind, duration, reason, silent, apply. */
    private Flex form(PunishPage p, float w) {
        Flex box = Flex.column().gap(4).padding(Insets.of(5, 6, 5, 6));
        box.sizing(Sizing.fill(), Sizing.content());
        box.background(r -> Shapes.rect(0, 0, r.width(), r.height()).fill(PANEL).stroke(Stroke.of(LINE, 1)));

        List<Widget> kinds = new java.util.ArrayList<>();
        for (String k : KINDS) {
            Button button = small("gui.eden_ld.moderation.kind." + k, 44, () -> {
                kind = k;
                if (!allowsPermanent(p) && duration.isBlank()) {
                    duration = "1d";
                }
                fillPage();
                screen.relayout();
            });
            boolean possible = p.may(permanent(k)) || (temporary(k) != null && p.may(temporary(k)));
            if (k.equals("kick")) {
                possible &= p.online();
            }
            button.enabled(possible);
            if (k.equals(kind)) {
                button.style(ModerationScreen.SELECTED);
            }
            kinds.add(button);
        }
        box.item(ModerationScreen.wrapped(kinds, w - 12, 3));

        if (!kind.equals("kick")) {
            List<Widget> times = new java.util.ArrayList<>();
            Button forever = small("gui.eden_ld.moderation.permanent", 50, () -> {
                duration = "";
                fillPage();
                screen.relayout();
            });
            forever.enabled(allowsPermanent(p));
            if (duration.isBlank()) {
                forever.style(ModerationScreen.SELECTED);
            }
            times.add(forever);
            boolean temp = temporary(kind) != null && p.may(temporary(kind));
            for (String[] preset : PRESETS) {
                Button button = new Button(26, 14, Component.literal(preset[0]), () -> {
                    duration = preset[1];
                    fillPage();
                    screen.relayout();
                });
                button.sizing(Sizing.fixed(26), Sizing.fixed(14));
                button.enabled(temp);
                if (duration.equals(preset[1])) {
                    button.style(ModerationScreen.SELECTED);
                }
                times.add(button);
            }
            TextField custom = new TextField(46, isPreset(duration) ? "" : duration, value -> duration = value.trim());
            custom.size(46, 14);
            custom.hint("2d12h");
            custom.maxLength(12);
            custom.tooltip(Component.translatable("gui.eden_ld.moderation.duration_hint"));
            times.add(custom);
            box.item(ModerationScreen.wrapped(times, w - 12, 3));
        }

        TextField why = new TextField(w - 12, reason, value -> reason = value);
        why.size(w - 12, 16);
        why.hint(Component.translatable("gui.eden_ld.moderation.reason_hint").getString());
        why.maxLength(200);
        box.item(why);

        Flex actions = Flex.row().gap(4).alignItems(Align.CENTER);
        actions.sizing(Sizing.fill(), Sizing.content());
        Toggle quiet = new Toggle(120, Component.translatable("gui.eden_ld.moderation.silent"), silent, value -> silent = value);
        quiet.tooltip(Component.translatable("gui.eden_ld.moderation.silent_hint"));
        actions.item(quiet);
        Flex spacer = Flex.row();
        spacer.sizing(Sizing.expand(), Sizing.fixed(1));
        actions.item(spacer);
        Button apply = small("gui.eden_ld.moderation.apply", 70, () -> {
            String command = command(p);
            if (command == null) {
                return;
            }
            Component what = command.startsWith("temp")
                    ? Component.translatable("gui.eden_ld.moderation.confirm_temp." + kind, p.name(), duration)
                    : Component.translatable("gui.eden_ld.moderation.confirm_kind." + kind, p.name());
            confirm(what, command, duration, reason);
        });
        apply.enabled(command(p) != null);
        actions.item(apply);
        box.item(actions);
        return box;
    }

    /** The command the form would run now, or null when the admin may not (or the duration is missing). */
    @Nullable
    private String command(PunishPage p) {
        if (kind.equals("kick")) {
            return p.may("kick") && p.online() ? "kick" : null;
        }
        if (duration.isBlank()) {
            return p.may(permanent(kind)) ? permanent(kind) : null;
        }
        String temp = temporary(kind);
        return temp != null && p.may(temp) ? temp : null;
    }

    private boolean allowsPermanent(PunishPage p) {
        return p.may(permanent(kind));
    }

    private static boolean isPreset(String value) {
        for (String[] preset : PRESETS) {
            if (preset[1].equals(value)) {
                return true;
            }
        }
        return false;
    }

    private static String permanent(String kind) {
        return switch (kind) {
            case "ipban" -> "ban-ip";
            default -> kind;
        };
    }

    @Nullable
    private static String temporary(String kind) {
        return switch (kind) {
            case "ban" -> "tempban";
            case "ipban" -> "tempban-ip";
            case "mute" -> "tempmute";
            case "warn" -> "tempwarn";
            default -> null;
        };
    }

    @Nullable
    private static String liftCommand(String type) {
        return switch (type) {
            case "ban" -> "unban";
            case "ipban" -> "unban-ip";
            case "mute" -> "unmute";
            case "warn" -> "unwarn";
            default -> null;
        };
    }

    private void confirm(Component question, String command, String duration, String reason) {
        UUID target = selected;
        if (target == null) {
            return;
        }
        Flex dialog = Flex.column().gap(6).padding(Insets.of(8, 10, 8, 10));
        dialog.sizing(Sizing.fixed(240), Sizing.content());
        dialog.background(r -> Shapes.rect(0, 0, r.width(), r.height()).fill(PANEL).stroke(Stroke.of(LINE, 1)));
        dialog.item(text(question, TEXT, 220));
        if (!reason.isBlank()) {
            dialog.item(text(Component.translatable("gui.eden_ld.moderation.reason", reason.trim()), DIM, 220));
        }
        if (silent) {
            dialog.item(text(Component.translatable("gui.eden_ld.moderation.silent"), DIM, 220));
        }
        Modal[] modal = new Modal[1];
        Flex buttons = Flex.row().gap(6).justify(Justify.END);
        buttons.sizing(Sizing.fill(), Sizing.content());
        buttons.item(new Button(70, 16, Component.translatable("gui.eden_ld.moderation.apply"), () -> {
            ClientPlayNetworking.send(new HubPayloads.PunishAction(target, command, duration, reason, silent));
            if (!command.startsWith("un") && !command.equals("pardon")) {
                this.reason = "";
            }
            modal[0].close();
        }));
        buttons.item(new Button(60, 16, Component.translatable("gui.eden_ld.moderation.cancel"), () -> modal[0].close()));
        dialog.item(buttons);
        modal[0] = Modal.open(screen.canvas(), dialog);
        modal[0].closeOnClickOutside(true);
    }

    // ---------------------------------------------------------------- log

    void buildLog(Flex main) {
        main.item(text(Component.translatable("gui.eden_ld.moderation.section.punish_log"), TEXT));
        if (log == null) {
            main.item(text(Component.translatable("gui.eden_ld.hub.home.loading"), DIM));
            return;
        }
        Flex list = Flex.column().gap(2);
        if (!log.historyKept()) {
            list.item(text(Component.translatable("gui.eden_ld.moderation.no_history"), DIM, (int) width - 12));
        } else if (log.entries().isEmpty()) {
            list.item(text(Component.translatable("gui.eden_ld.moderation.none"), DIM));
        }
        for (PunishView view : log.entries()) {
            list.item(new PunishRow(view, width - 12, true));
        }
        ScrollPanel scroll = new ScrollPanel(width, 100, list);
        scroll.sizing(Sizing.fill(), Sizing.expand());
        main.item(scroll);
    }

    // ---------------------------------------------------------------- rows

    static int color(String type) {
        return switch (type) {
            case "ban", "ipban" -> BAD;
            case "mute" -> 0xFFE09040;
            case "warn" -> 0xFFE0C850;
            default -> DIM;
        };
    }

    static String length(long seconds) {
        if (seconds < 0) {
            return "∞";
        }
        long days = seconds / 86_400, hours = seconds / 3_600 % 24, minutes = seconds / 60 % 60;
        StringBuilder out = new StringBuilder();
        if (days > 0) {
            out.append(days).append('d');
        }
        if (hours > 0) {
            out.append(hours).append('h');
        }
        if (minutes > 0 && days == 0) {
            out.append(minutes).append('m');
        }
        return out.isEmpty() ? seconds + "s" : out.toString();
    }

    /** "5 min ago", "3 h ago", "12 d ago". */
    static Component ago(long epochMillis) {
        long minutes = Math.max(0, (System.currentTimeMillis() - epochMillis) / 60_000);
        if (minutes < 60) {
            return Component.translatable("gui.eden_ld.moderation.ago_minutes", Math.max(1, minutes));
        }
        if (minutes < 60 * 48) {
            return Component.translatable("gui.eden_ld.moderation.ago_hours", minutes / 60);
        }
        return Component.translatable("gui.eden_ld.moderation.ago_days", minutes / (60 * 24));
    }

    /** One player in the search list; a green dot when online, else when they were last here. */
    private final class PlayerRow extends Widget {
        private final PunishPlayer player;

        PlayerRow(PunishPlayer player) {
            super(LIST - 8, 16);
            this.player = player;
            sizing(Sizing.fixed(LIST - 8), Sizing.fixed(16));
        }

        @Override
        protected void rebuild() {
            boolean on = player.uuid().equals(selected);
            add(Shapes.rect(0, 0, width, height).fill(on ? PANEL : 0xFF22252A)
                    .stroke(Stroke.of(on ? ACCENT : hovered ? DIM : LINE, 1)));
            add(Shapes.circle(8, 8, 2.5f).fill(player.online() ? GOOD : 0xFF555A62));
            Component ago = player.online() || player.lastSeen() <= 0 ? null : ago(player.lastSeen());
            int agoWidth = ago == null ? 0 : Minecraft.getInstance().font.width(ago);
            add(TextNode.of(Component.literal(player.name())).at(15, 4).maxWidth((int) width - 22 - agoWidth)
                    .ellipsis(true).color(TEXT).shadow(false));
            if (ago != null) {
                add(TextNode.of(ago).at(width - 4, 4).align(TextNode.Align.RIGHT).color(DIM).shadow(false));
            }
        }

        @Override
        public boolean onMouseDown(float x, float y, int button) {
            if (button != 0) {
                return false;
            }
            UiSounds.click();
            selectedName = player.name();
            selectedOnline = player.online();
            selectedLastSeen = player.lastSeen();
            select(player.uuid());
            fillResults();
            fillPage();
            screen.relayout();
            return true;
        }

        @Override
        public Cursor cursor() {
            return Cursor.HAND;
        }
    }

    /**
     * A punishment: kind, when, for how long, by whom, and the reason. In the log it names the
     * player too, and a click opens their page.
     */
    private final class PunishRow extends Widget {
        private final PunishView view;
        private final boolean log;

        PunishRow(PunishView view, float w, boolean log) {
            super(w, 24);
            this.view = view;
            this.log = log;
            sizing(Sizing.fixed(w), Sizing.fixed(24));
            tooltip(() -> view.reason().isBlank() ? List.of() : List.of(Component.literal(view.reason())));
        }

        @Override
        protected void rebuild() {
            add(Shapes.rect(0, 0, width, height).fill(0xFF22252A).stroke(Stroke.of(log && hovered ? DIM : LINE, 1)));
            add(Shapes.rect(0, 0, 2, height).fill(color(view.type())));
            Component kind = Component.translatable("gui.eden_ld.moderation.kind." + view.type())
                    .withStyle(s -> s.withColor(color(view.type()) & 0xFFFFFF));
            String when = DATE.format(Instant.ofEpochSecond(view.time()));
            Component info = view.type().equals("kick")
                    ? Component.translatable("gui.eden_ld.moderation.row_kick", when, view.admin())
                    : view.permanent()
                    ? Component.translatable("gui.eden_ld.moderation.row_permanent", when, view.admin())
                    : Component.translatable("gui.eden_ld.moderation.row_temp", when, length(view.duration()), view.admin());
            // One line: kind (and in the log, the player), then when / how long / by whom, dimmed.
            net.minecraft.network.chat.MutableComponent head = Component.empty().append(kind);
            if (log) {
                head.append(Component.literal("  " + view.playerName()).withStyle(s -> s.withColor(TEXT & 0xFFFFFF)));
            }
            head.append(Component.literal("   ").append(info).withStyle(s -> s.withColor(DIM & 0xFFFFFF)));
            add(TextNode.of(head).at(6, 3).maxWidth((int) width - 10).ellipsis(true).color(TEXT).shadow(false));
            add(TextNode.of(Component.literal(view.reason())).at(6, 13).maxWidth((int) width - 10).ellipsis(true)
                    .color(0xFFC8CCD2).shadow(false));
        }

        @Override
        public boolean onMouseDown(float x, float y, int button) {
            if (!log || button != 0) {
                return false;
            }
            UiSounds.click();
            screen.openPlayer(view.player(), view.playerName());
            return true;
        }

        @Override
        public Cursor cursor() {
            return log ? Cursor.HAND : Cursor.DEFAULT;
        }
    }

    /**
     * The tab the next {@link #showPlayer} opens on, when this staff member has it (a report's «Покарати» opens on
     * {@link #PUNISH}, 1.3.137); otherwise the page keeps the tab it had.
     */
    void preferTab(String next) {
        tab = next;
    }

    /** The player the page shows, or null. */
    @Nullable
    UUID selectedId() {
        return selected;
    }

    String selectedName() {
        return selectedName;
    }

    /** From the log: show this player in the Players section. */
    void showPlayer(UUID player, String name) {
        selectedName = name;
        selectedOnline = false;
        selectedLastSeen = 0;
        query = name;
        results = new HubPayloads.PunishPlayers(name, searchSeq, List.of(new PunishPlayer(player, name, false, 0)));
        requestResults();
        select(player);
    }
}
