package net.ledok.eden_ld.client.hub;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.hub.moderation.AdminTools;
import net.ledok.eden_ld.hub.moderation.ReportRules;
import net.ledok.vectorlib.client.canvas.Shapes;
import net.ledok.vectorlib.client.canvas.Stroke;
import net.ledok.vectorlib.client.canvas.TextNode;
import net.ledok.vectorlib.client.canvas.layout.Align;
import net.ledok.vectorlib.client.canvas.layout.Flex;
import net.ledok.vectorlib.client.canvas.layout.Insets;
import net.ledok.vectorlib.client.canvas.layout.Sizing;
import net.ledok.vectorlib.client.canvas.widget.Button;
import net.ledok.vectorlib.client.canvas.widget.Collapsible;
import net.ledok.vectorlib.client.canvas.widget.Dropdown;
import net.ledok.vectorlib.client.canvas.widget.ScrollPanel;
import net.ledok.vectorlib.client.canvas.widget.TextArea;
import net.ledok.vectorlib.client.canvas.widget.TextField;
import net.ledok.vectorlib.client.canvas.widget.Toast;
import net.ledok.vectorlib.client.canvas.widget.Toggle;
import net.ledok.vectorlib.client.canvas.widget.UiSounds;
import net.ledok.vectorlib.client.canvas.widget.Widget;
import net.minecraft.Util;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static net.ledok.eden_ld.client.hub.ModerationScreen.ACCENT;
import static net.ledok.eden_ld.client.hub.ModerationScreen.DIM;
import static net.ledok.eden_ld.client.hub.ModerationScreen.LINE;
import static net.ledok.eden_ld.client.hub.ModerationScreen.PANEL;
import static net.ledok.eden_ld.client.hub.ModerationScreen.TEXT;
import static net.ledok.eden_ld.client.hub.ModerationScreen.small;
import static net.ledok.eden_ld.client.hub.ModerationScreen.text;

/**
 * The Moderation window's <b>Reports</b> section ({@code eden_ld.admin.reports}): players' reports other mods file
 * (Duels_LD's wager disputes, …) and players' own (the hub's «Звернення»: bugs, complaints, ideas). The queue, newest
 * first, filtered by state (needs staff, waiting for the player, closed), Mine, status and kind, and searched on the
 * server (#id, names, reference, text); each row shows a state pill and an age chip. The case: one header (number,
 * type, state, who has it), the reporter's and a complaint's target's labeled player links (Profile / Punish / TP),
 * the conversation (the text, the folded evidence, replies and tinted private notes) and under it one composer: a
 * reply with the status sent in one step («Send and save»), or a private note. Drafts are kept per report.
 * <p>
 * Wide windows show the queue beside the case; a small one (1280×720 at GUI scale 3) shows either, full width, with
 * «← Reports» back to the queue ({@link ModerationScreen#compact}).
 * <p>
 * The server keeps what each admin looks at (filters, search, pick), so a full answer is the whole view; after an
 * action on one report only that report comes back ({@code partial}, merged here). Other staff's changes arrive as a
 * small push ({@code reports_dirty}): the list reloads by itself unless a field is being typed in (then a banner says
 * how many reports changed). Every change carries the report's {@code rev}: a save made on an older one is refused
 * with the fresh report, and the typed text stays (1.3.137, {@code ReportDesk}).
 */
final class ReportsSection {

    private static final float LIST = 190;
    private static final float ROW_H = 24;
    /**
     * The server's status filters ({@link ReportRules}), in menu order: to do, the queue states (needs staff, waiting
     * for the player), mine, closed, then each status and everything.
     */
    private static final List<Integer> FILTERS = List.of(ReportRules.TO_DO, ReportRules.WAITING,
            ReportRules.WAITING_PLAYER, ReportRules.MINE, ReportRules.CLOSED, ReportRules.NEW_ONLY,
            ReportRules.REVIEWING_ONLY, ReportRules.ACCEPTED_ONLY, ReportRules.REJECTED_ONLY, ReportRules.ALL);
    /** Kind filters: all, bugs, complaints, ideas, other, mods' reports and suggestions. */
    private static final List<Integer> KINDS = List.of(0, 1, 2, 3, 4, 5);
    private static final int[] STATUS_COLORS = {0xFF6FA8DC, 0xFFE0C850, 0xFF6CC070, 0xFFE06A5A};
    /** State pill colors: new, needs staff, waiting for the player (closed ones take their status color). */
    private static final int[] STATE_COLORS = {0xFF6FA8DC, 0xFFF0A040, 0xFF8FA3B8};
    private static final int WARN = 0xFFE0C850;
    /** A staff reply in the thread, and a private note (kept apart from what the player sees). */
    private static final int REPLY = 0xFF8FC8FF, NOTE = 0xFFE0C850, NOTE_BG = 0x30E0C850;
    /** Age chip: under two hours, under a day, older (fixed thresholds, no setting). */
    private static final int AGE_FRESH = 0xFF5CC46A, AGE_DAY = 0xFFE0C850, AGE_OLD = 0xFFE06050;
    private static final long TWO_HOURS = 2 * 3_600_000L, DAY = 24 * 3_600_000L;
    /** The search is sent this long after the last key (or at once on Enter). */
    private static final long SEARCH_DELAY_MILLIS = 400;
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd.MM.yyyy HH:mm").withZone(ZoneId.systemDefault());
    /** At most this many reports keep a draft (the least recently used goes first). */
    private static final int MAX_DRAFTS = 100;

    /**
     * What a staff member is writing on one report, kept per report id for the session (1.3.137): changing cases,
     * opening a player's page, a mod's editor or closing the window keeps it. Cleared only when the server accepted
     * exactly the submission that carried it ({@link #submit}), or on leaving the server.
     */
    private static final class Draft {
        String text = "";
        /** Writing a private note (staff only) instead of a reply to the player. */
        boolean note;
        /** The status picked to send with the reply, or -1 (the report's own). */
        int status = -1;
        /** The window's number for the submission on its way (0: none), and what it carried. */
        int submit;
        @Nullable
        String submittedText;
        int submittedStatus = -1;
        /** Who changed the report first when the edit lock refused this staff member's save (null: no conflict). */
        @Nullable
        String conflictBy;

        boolean empty() {
            return text.isEmpty() && !note && status < 0 && submit == 0 && conflictBy == null;
        }
    }

    private static final Map<Long, Draft> DRAFTS = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<Long, Draft> eldest) {
            return size() > MAX_DRAFTS;
        }
    };
    private static int submissions;
    /**
     * Compact mode (a small window: {@link ModerationScreen#compact}) shows the queue or the case, full width; true
     * while the case shows. Kept for the session, so coming back (a player's page, an editor, a resize) returns to it.
     */
    private static boolean caseOpen;

    private final ModerationScreen screen;
    private final float width;
    @Nullable
    private CompoundTag data;
    /** The report the detail shows, and its rev (sent with every change: the edit lock). */
    private long shownId = -1;
    private int shownRev;
    /** The search as typed, and when it last changed (sent after {@link #SEARCH_DELAY_MILLIS}). */
    private String search = "";
    private long searchChangedAt;
    private boolean searchPending;
    /** Reports other staff (or reporters) changed since the list was loaded: the "updates" banner. */
    private final Set<Long> updates = new LinkedHashSet<>();

    ReportsSection(ModerationScreen screen, float width) {
        this.screen = screen;
        this.width = width;
    }

    private static Component tr(String key, Object... args) {
        return Component.translatable("gui.eden_ld.moderation.reports." + key, args);
    }

    /** Left the server: drafts and the compact view were that server's reports. */
    static void resetSession() {
        DRAFTS.clear();
        caseOpen = false;
    }

    /** An entry point that names a case (an editor's Esc, an [Open] on one report): a small window shows the case. */
    static void focusCase() {
        caseOpen = true;
    }

    private static Draft draft(long id) {
        return DRAFTS.computeIfAbsent(id, key -> new Draft());
    }

    /** Drops a draft that holds nothing any more. */
    private static void prune(long id) {
        Draft draft = DRAFTS.get(id);
        if (draft != null && draft.empty()) {
            DRAFTS.remove(id);
        }
    }

    void request() {
        PlayerTabs.request(AdminTools.REPORTS, Util.NIL_UUID);
    }

    /** The report the detail shows, or -1 (the back stack's «← до #128»). */
    long shownId() {
        return shownId;
    }

    /**
     * Back on case {@code id} (the back stack, an editor's Esc, an explicit «Open report»): picked on the server, and in
     * compact mode the case shows rather than the queue. Filters, search and the list's scroll stay as they were.
     */
    void showCase(long id) {
        caseOpen = true;
        view(null, null, id);
    }

    /** Sends the search once typing paused (called every frame while the section shows). */
    void tick() {
        if (searchPending && System.currentTimeMillis() - searchChangedAt >= SEARCH_DELAY_MILLIS) {
            sendSearch();
        }
    }

    private void sendSearch() {
        searchPending = false;
        CompoundTag args = new CompoundTag();
        args.putString("q", search);
        PlayerTabs.action(AdminTools.REPORTS, Util.NIL_UUID, "view", args);
    }

    /** Returns whether it was this section's data. */
    boolean onData(String area, CompoundTag tag) {
        if (!area.equals(AdminTools.REPORTS)) {
            return false;
        }
        if (tag.getBoolean("partial")) {
            if (data == null) {
                // Nothing to merge into (the window just opened): the whole view.
                request();
                settle(tag);
                return true;
            }
            merge(tag);
        } else {
            data = tag;
            updates.clear();
            // Only a different search (a restart, another view) replaces the typed one: the server's is trimmed and
            // lower case, and echoing it back would rewrite the field while the admin is still typing.
            if (!searchPending && !ReportRules.query(search).equals(tag.getString("q"))) {
                search = tag.getString("q");
            }
        }
        // The section's answer rebuilds the window anyway (ModerationScreen.onAdminData): the sidebar follows with it.
        ModerationScreen.storeCounts(data.getInt("open"), data.getInt("waiting"));
        CompoundTag detail = data.getCompound("detail");
        long id = data.contains("detail", Tag.TAG_COMPOUND) ? detail.getLong("id") : -1;
        updates.remove(id);
        shownId = id;
        shownRev = detail.getInt("rev");
        settle(tag);
        return true;
    }

    /**
     * The outcome of this staff member's own submission, tied to it by its number: accepted clears exactly what it
     * carried (text typed since stays), refused keeps text and status and names who changed the case first, kept
     * (nothing done: thread full) keeps everything. Any other answer (a reload, a push, another pick) touches no draft.
     */
    private static void settle(CompoundTag tag) {
        if (!tag.contains("submit", Tag.TAG_INT)) {
            if (tag.contains("refused", Tag.TAG_STRING) && tag.getBoolean("partial")) {
                // Another change (Take it) refused by the edit lock: the case shows who changed it.
                long id = tag.getCompound("detail").getLong("id");
                draft(id).conflictBy = tag.getString("refused");
            }
            return;
        }
        long id = tag.getLong("submit_id");
        Draft draft = DRAFTS.get(id);
        if (draft == null || draft.submit != tag.getInt("submit")) {
            return;
        }
        draft.submit = 0;
        switch (tag.getString("outcome")) {
            case "accepted" -> {
                if (draft.text.equals(draft.submittedText)) {
                    draft.text = "";
                }
                if (draft.submittedStatus >= 0 && draft.status == draft.submittedStatus) {
                    draft.status = -1;
                }
                draft.conflictBy = null;
            }
            case "refused" -> draft.conflictBy = tag.getString("refused");
            default -> {
            }
        }
        draft.submittedText = null;
        draft.submittedStatus = -1;
        prune(id);
    }

    /** One report's row and detail (after an action on it) into the loaded view. */
    private void merge(CompoundTag tag) {
        for (String key : List.of("filter", "kind", "q", "open", "waiting", "mine", "total")) {
            if (tag.contains(key)) {
                data.put(key, tag.get(key).copy());
            }
        }
        data.put("detail", tag.getCompound("detail"));
        CompoundTag row = tag.getCompound("row");
        long id = row.getLong("id");
        ListTag rows = data.getList("rows", Tag.TAG_COMPOUND);
        int at = -1;
        for (int i = 0; i < rows.size(); i++) {
            if (rows.getCompound(i).getLong("id") == id) {
                at = i;
                break;
            }
        }
        if (!tag.getBoolean("in_view")) {
            if (at >= 0) {
                rows.remove(at);
            }
        } else if (at >= 0) {
            rows.set(at, row);
        } else {
            // Newest first: before the first older one.
            int insert = rows.size();
            for (int i = 0; i < rows.size(); i++) {
                if (rows.getCompound(i).getLong("id") < id) {
                    insert = i;
                    break;
                }
            }
            rows.add(insert, row);
        }
        data.put("rows", rows);
    }

    /**
     * The server's push ({@code reports_dirty}): reports others changed. The counts in the filter menu follow at once;
     * the list reloads by itself when no field is being typed in and the section shows (the pick, the drafts and the
     * scroll stay); otherwise the banner counts them until a reload. Returns whether the section should be built again
     * (the banner or a count changed).
     */
    boolean onDirty(CompoundTag tag, boolean showing, boolean typing) {
        if (data == null) {
            return false;
        }
        boolean counts = data.getInt("open") != tag.getInt("todo") || data.getInt("waiting") != tag.getInt("waiting");
        data.putInt("open", tag.getInt("todo"));
        data.putInt("waiting", tag.getInt("waiting"));
        long[] ids = tag.getLongArray("ids");
        if (ids.length == 0) {
            return showing && counts;
        }
        for (long id : ids) {
            updates.add(id);
        }
        if (showing && !typing) {
            request();
            return false;
        }
        return showing;
    }

    /** What the admin looks at (filters and / or pick); the server answers with the view. */
    private void view(@Nullable Integer filter, @Nullable Integer kind, @Nullable Long id) {
        CompoundTag args = new CompoundTag();
        if (filter != null) {
            args.putInt("filter", filter);
        }
        if (kind != null) {
            args.putInt("kind", kind);
        }
        if (id != null) {
            args.putLong("id", id);
        }
        PlayerTabs.action(AdminTools.REPORTS, Util.NIL_UUID, "view", args);
    }

    /** An action on the shown report, with its rev (the edit lock). */
    private void send(String action, long id, @Nullable CompoundTag extra) {
        CompoundTag args = extra == null ? new CompoundTag() : extra;
        args.putLong("id", id);
        args.putInt("rev", shownRev);
        PlayerTabs.action(AdminTools.REPORTS, Util.NIL_UUID, action, args);
    }

    // ---------------------------------------------------------------- layout

    void build(Flex main) {
        boolean compact = screen.compact();
        CompoundTag detail = data != null && data.contains("detail", Tag.TAG_COMPOUND) ? data.getCompound("detail") : null;
        // Compact: the queue or the case, each full width; wide: the queue beside the case.
        boolean showCase = compact && caseOpen && detail != null;
        Flex header = Flex.row().gap(4).alignItems(Align.CENTER);
        header.sizing(Sizing.fill(), Sizing.content());
        if (showCase) {
            Button backToList = small("gui.eden_ld.moderation.reports.back_to_list", 70, () -> {
                UiSounds.click();
                caseOpen = false;
                screen.rebuild();
            });
            header.item(backToList);
        } else {
            header.item(text(Component.translatable("gui.eden_ld.moderation.section.reports"), TEXT));
        }
        header.item(PlayerTabs.spacer());
        if (data != null && !showCase) {
            int open = data.getInt("open");
            int waiting = data.getInt("waiting");
            int mine = data.getInt("mine");
            int filter = FILTERS.contains(data.getInt("filter")) ? data.getInt("filter") : ReportRules.TO_DO;
            Dropdown<Integer> filters = new Dropdown<>(110, FILTERS, filter, value -> switch (value) {
                case ReportRules.TO_DO -> tr("filter.0", open);
                case ReportRules.WAITING -> tr("filter.7", waiting);
                case ReportRules.WAITING_PLAYER -> tr("filter.8", Math.max(0, open - waiting));
                case ReportRules.MINE -> tr("filter.6", mine);
                default -> tr("filter." + value);
            }, value -> view(value, null, null));
            filters.visibleRows(FILTERS.size());
            header.item(filters);
            header.item(new Dropdown<>(96, KINDS, data.getInt("kind"), value -> tr("kind." + value),
                    value -> view(null, value, null)));
        }
        if (showCase && !updates.isEmpty()) {
            header.item(updatesButton(110));
        }
        Button refresh = ModerationScreen.icon("⟳", () -> {
            UiSounds.click();
            request();
        });
        refresh.tooltip(tr("refresh"));
        header.item(refresh);
        Toggle toasts = new Toggle(72, tr("toasts"), !toastsMuted(), on -> setToastsMuted(!on));
        toasts.tooltip(tr("toasts.hint"));
        header.item(toasts);
        main.item(header);
        if (data == null) {
            main.item(text(Component.translatable("gui.eden_ld.hub.home.loading"), DIM));
            return;
        }
        if (showCase) {
            Flex whole = Flex.column().gap(4);
            whole.sizing(Sizing.fill(), Sizing.expand());
            buildDetail(whole, detail, width);
            main.item(whole);
            return;
        }

        float listWidth = compact ? width : LIST;
        Flex columns = Flex.row().gap(8);
        columns.sizing(Sizing.fill(), Sizing.expand());
        long selected = detail == null ? -1 : detail.getLong("id");
        Flex rows = Flex.column().gap(2);
        ListTag list = data.getList("rows", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag row = list.getCompound(i);
            rows.item(new Row(row, row.getLong("id") == selected, listWidth - 8));
        }
        if (rows.children().isEmpty()) {
            rows.item(text(data.getString("q").isEmpty() ? tr("none") : tr("no_matches"), DIM, (int) listWidth - 10));
        }
        if (data.getInt("total") > list.size()) {
            rows.item(text(tr("more", list.size(), data.getInt("total")), DIM, (int) listWidth - 10));
        }
        ScrollPanel scroll = HubScroll.panel("mod/reports/list", listWidth, 100, rows);
        scroll.sizing(Sizing.fixed(listWidth), Sizing.expand());
        Flex left = Flex.column().gap(3);
        left.sizing(Sizing.fixed(listWidth), Sizing.fill());
        // Searched on the server (#id, names, reference, text), a moment after the last key or on Enter.
        TextField find = new TextField(listWidth, search, value -> {
            search = value;
            searchChangedAt = System.currentTimeMillis();
            searchPending = true;
        });
        find.id("mod/reports/search");
        find.onSubmit(this::sendSearch);
        find.size(listWidth, 16);
        find.maxLength(ReportRules.MAX_QUERY);
        find.hint(tr("search_hint").getString());
        left.item(find);
        if (!updates.isEmpty()) {
            // A banner, not a reload under the admin's typing (the #40 bug class): reloads on click.
            left.item(updatesButton(listWidth));
        }
        left.item(scroll);
        columns.item(left);

        if (!compact) {
            Flex right = Flex.column().gap(4);
            right.sizing(Sizing.expand(), Sizing.fill());
            if (detail != null) {
                buildDetail(right, detail, width - LIST - 8);
            } else {
                right.item(text(tr("select_report"), DIM, (int) (width - LIST - 8)));
            }
            columns.item(right);
        }
        main.item(columns);
    }

    /** «N changed: Refresh»: reloads the list (the pick, drafts and scroll stay). */
    private Button updatesButton(float w) {
        Button banner = new Button(w, 14, tr("updates", updates.size()), () -> {
            UiSounds.click();
            request();
        });
        banner.sizing(Sizing.fixed(w), Sizing.fixed(14));
        banner.style(ModerationScreen.SELECTED);
        banner.tooltip(tr("updates.hint"));
        return banner;
    }

    private void buildDetail(Flex box, CompoundTag report, float w) {
        long id = report.getLong("id");
        Draft draft = DRAFTS.get(id);
        int current = Math.max(0, Math.min(3, report.getInt("status")));

        // One case header: number and type; state, status and who has it; when it was filed.
        box.item(TextNode.of(Component.literal("#" + id + " · ").append(label(report)))
                .color(TEXT).shadow(false).maxWidth((int) w).ellipsis(true));
        Flex state = Flex.row().gap(4).alignItems(Align.CENTER);
        state.sizing(Sizing.fixed(w), Sizing.fixed(14));
        state.item(new Pill(stateLabel(report), stateColor(report)));
        Component statusLine = tr("status." + current);
        if (!report.getString("handled_by").isEmpty()) {
            statusLine = tr("status_by", statusLine, report.getString("handled_by"),
                    PunishSection.ago(report.getLong("handled_at")));
        }
        String assignee = report.getString("assignee");
        String me = net.minecraft.client.Minecraft.getInstance().getUser().getName();
        Component assigned = assignee.isEmpty() ? tr("unassigned")
                : assignee.equals(me) ? tr("assigned_me") : tr("assigned", assignee);
        Button take = small(assignee.equals(me) ? "gui.eden_ld.moderation.reports.unassign"
                : "gui.eden_ld.moderation.reports.assign", 50, () -> send("assign", id, null));
        net.minecraft.client.gui.Font font = net.minecraft.client.Minecraft.getInstance().font;
        float room = w - take.width() - font.width(stateLabel(report)) * 0.7f - 6 - 12;
        state.item(TextNode.of(Component.empty().append(statusLine).append(" · ").append(assigned))
                .color(STATUS_COLORS[current]).shadow(false).maxWidth((int) Math.max(20, room)).ellipsis(true));
        state.item(PlayerTabs.spacer());
        state.item(take);
        box.item(state);
        long time = report.getLong("time");
        box.item(text(tr("filed", PunishSection.ago(time), DATE.format(Instant.ofEpochMilli(time))), DIM, (int) w));

        // The people: distinct, labeled links to the reporter's and a complaint's target's player pages.
        String reporterName = report.getString("reporter");
        UUID reporterId = report.hasUUID("reporter_uuid") ? report.getUUID("reporter_uuid") : null;
        box.item(personRow(w, tr("person.reporter", reporterName), reporterId, reporterName,
                report.getBoolean("has_reporter_pos") ? () -> teleport(id, false) : null, "tp.hint"));
        String targetName = report.getString("target");
        if (!targetName.isEmpty()) {
            UUID targetId = report.hasUUID("target_uuid") ? report.getUUID("target_uuid") : null;
            box.item(personRow(w, tr("person.target", targetName), targetId, targetName,
                    report.getBoolean("has_target_pos") ? () -> teleport(id, true) : null, "tp_target.hint"));
            if (targetId == null) {
                // An old name-only complaint whose player can't be told for sure: the name, no page that may be
                // someone else's.
                box.item(text(tr("target_unlinked"), DIM, (int) w));
            }
        }
        if (report.getInt("payload") > 0) {
            box.item(text(tr("payload", report.getInt("payload")), DIM, (int) w));
        }

        // The conversation scrolls: the player's words, the evidence (folded) and the thread.
        float inner = w - 20;
        Flex body = Flex.column().gap(3).padding(Insets.of(3, 4, 3, 4));
        body.item(text(Component.literal(report.getString("text")), TEXT, (int) inner));
        ListTag log = report.getList("log", Tag.TAG_STRING);
        if (log.isEmpty()) {
            body.item(text(tr("log_empty"), DIM, (int) inner));
        } else {
            Collapsible evidence = new Collapsible(tr("evidence")).count(log.size()).expanded(false)
                    .remember("mod/reports/evidence").titleColor(DIM);
            evidence.body().gap(1);
            for (int i = 0; i < log.size(); i++) {
                evidence.body().item(text(Component.literal(log.getString(i)), 0xFFC8CCD2, (int) inner - 4));
            }
            body.item(evidence);
        }
        ListTag messages = report.getList("messages", Tag.TAG_COMPOUND);
        if (!messages.isEmpty()) {
            body.item(text(tr("thread", messages.size()), DIM, (int) inner));
        }
        for (int i = 0; i < messages.size(); i++) {
            body.item(message(messages.getCompound(i), inner));
        }
        ScrollPanel scroll = HubScroll.panel("mod/reports/detail/" + id, w, 40, body);
        scroll.sizing(Sizing.fill(), Sizing.fill());
        Flex framed = Flex.column();
        framed.sizing(Sizing.fill(), Sizing.expand());
        framed.background(r -> Shapes.rect(0, 0, r.width(), r.height()).fill(0xFF17191C).stroke(Stroke.of(LINE, 1)));
        framed.item(scroll);
        box.item(framed);

        buildComposer(box, report, draft, current, w);
    }

    /** One thread message: the player's, a staff reply the player sees, a private note (tinted), a system line. */
    private Flex message(CompoundTag message, float w) {
        int role = message.getInt("role");
        String author = message.getString("author");
        Component when = message.getLong("time") > 0 ? PunishSection.ago(message.getLong("time")) : Component.empty();
        Component who = switch (role) {
            case 0 -> tr("role.player", author, when);
            case 1 -> tr("role.staff", author, when);
            case 2 -> tr("role.note", author, when);
            default -> Component.empty();
        };
        int color = switch (role) {
            case 0 -> TEXT;
            case 1 -> REPLY;
            case 2 -> NOTE;
            default -> DIM;
        };
        Flex box = Flex.column().gap(1).padding(Insets.of(2, 3, 2, 5));
        box.sizing(Sizing.fixed(w), Sizing.content());
        box.background(r -> {
            var bar = Shapes.rect(0, 0, 2, r.height()).fill(color);
            if (role != 2) {
                return bar;
            }
            var group = net.ledok.vectorlib.client.canvas.CanvasGroup.create();
            group.add(Shapes.rect(0, 0, r.width(), r.height()).fill(NOTE_BG));
            group.add(bar);
            return group;
        });
        if (role == 3) {
            box.item(text(Component.translatable("gui.eden_ld.hub.reports.system." + message.getString("text")), DIM,
                    (int) w - 8));
            return box;
        }
        box.item(TextNode.of(who).color(color).shadow(false).scale(0.8f).maxWidth((int) w - 8).ellipsis(true));
        box.item(text(Component.literal(message.getString("text")), role == 2 ? 0xFFE8DDB0 : TEXT, (int) w - 8));
        return box;
    }

    /**
     * One composer under the conversation: a reply to the player (with the status to set, «Send and save») or a
     * private note — two clearly different modes. The text is the case's draft; a refused save says who changed the
     * case and keeps the text and the picked status.
     */
    private void buildComposer(Flex box, CompoundTag report, @Nullable Draft draft, int current, float w) {
        long id = report.getLong("id");
        boolean note = draft != null && draft.note;
        Flex modes = Flex.row().gap(4).alignItems(Align.CENTER);
        modes.sizing(Sizing.fixed(w), Sizing.content());
        Button replyMode = small("gui.eden_ld.moderation.reports.mode.reply", 60, () -> setMode(id, false));
        replyMode.tooltip(tr("reply_tip"));
        Button noteMode = small("gui.eden_ld.moderation.reports.mode.note", 60, () -> setMode(id, true));
        noteMode.tooltip(tr("note_tip"));
        (note ? noteMode : replyMode).style(ModerationScreen.SELECTED);
        modes.item(replyMode);
        modes.item(noteMode);
        modes.item(PlayerTabs.spacer());
        box.item(modes);
        if (!note) {
            List<Integer> templates = List.of(0, 1, 2, 3, 4);
            Dropdown<Integer> template = new Dropdown<>(76, templates, 0,
                    value -> value == 0 ? tr("templates") : tr("template." + value), value -> {
                        if (value > 0) {
                            draft(id).text = tr("template." + value + ".text").getString();
                            screen.rebuild();
                        }
                    });
            if (replyMode.width() + noteMode.width() + 76 + 8 <= w) {
                modes.item(template);
            } else {
                // Long (Ukrainian) labels: the templates on a line of their own, at the right.
                Flex line = Flex.row().alignItems(Align.CENTER);
                line.sizing(Sizing.fixed(w), Sizing.content());
                line.item(PlayerTabs.spacer());
                line.item(template);
                box.item(line);
            }
        }

        TextArea field = new TextArea(w, 30, draft == null ? "" : draft.text, value -> {
            draft(id).text = value;
            prune(id);
        });
        field.id("mod/reports/composer");
        field.size(w, 30);
        field.hint((note ? tr("note_hint") : tr("reply_hint")).getString());
        field.maxLength(ReportRules.MAX_REPLY);
        field.onSubmit(() -> sendMessage(id, current));
        box.item(field);

        if (draft != null && draft.conflictBy != null) {
            box.item(text(tr("conflict", draft.conflictBy), WARN, (int) w));
        }

        Flex actions = Flex.row().gap(4).alignItems(Align.CENTER);
        actions.sizing(Sizing.fixed(w), Sizing.content());
        if (note) {
            actions.item(text(tr("note_only"), NOTE));
            actions.item(PlayerTabs.spacer());
            Button add = small("gui.eden_ld.moderation.reports.add_note", 60, () -> sendMessage(id, current));
            add.tooltip(tr("add_note.hint"));
            actions.item(add);
        } else {
            // One step: the reply (if any) and the status picked here, in one request and one mail to the player.
            Button sendSave = small("gui.eden_ld.moderation.reports.send_save", 70, () -> sendMessage(id, current));
            sendSave.tooltip(tr("send_save.hint"));
            Component then = tr("then");
            if (net.minecraft.client.Minecraft.getInstance().font.width(then) + 92 + sendSave.width() + 12 <= w) {
                actions.item(text(then, DIM));
            }
            actions.item(PlayerTabs.spacer());
            int picked = draft != null && draft.status >= 0 ? draft.status : current;
            actions.item(new Dropdown<>(92, List.of(0, 1, 2, 3), picked, value -> tr("status." + value), value -> {
                Draft d = draft(id);
                d.status = value == current ? -1 : value;
                prune(id);
            }));
            actions.item(sendSave);
        }
        box.item(actions);

        // The reward mail and a mod's editor: wrapped, since Ukrainian labels run long.
        List<Widget> tools = new java.util.ArrayList<>();
        String reporterName = report.getString("reporter");
        if (screen.mayMail()) {
            // A reward (items, LC) goes as staff mail: the mail editor, already addressed and written.
            tools.add(small("gui.eden_ld.moderation.reports.reward", 60, () -> {
                // The reply as typed now (the draft may have been made after this was built).
                Draft now = DRAFTS.get(id);
                screen.rewardMail(reporterName, tr("reward_title", id).getString(),
                        now == null || now.note ? "" : now.text);
            }));
        }
        if (report.getBoolean("editor")) {
            tools.add(small("gui.eden_ld.moderation.reports.editor", 90, () -> {
                // Esc in the mod's editor comes back here, on this report.
                ModerationReturn.armReport(screen.parent(), id);
                send("editor", id, null);
            }));
        }
        if (!tools.isEmpty()) {
            box.item(ModerationScreen.wrapped(tools, w, 4));
        }
    }

    private void setMode(long id, boolean note) {
        UiSounds.click();
        Draft draft = draft(id);
        if (draft.note != note) {
            draft.note = note;
            prune(id);
            screen.rebuild();
        }
    }

    /** "Reporter: Alice  [Profile] [Punish] [TP]": the buttons only where this admin has the page and there's a place. */
    private Flex personRow(float w, Component who, @Nullable UUID player, String name, @Nullable Runnable teleport,
                           String teleportHint) {
        Flex row = Flex.row().gap(4).alignItems(Align.CENTER);
        row.sizing(Sizing.fixed(w), Sizing.fixed(14));
        List<Button> buttons = new java.util.ArrayList<>();
        if (player != null && screen.mayOpenPlayers()) {
            Button profile = small("gui.eden_ld.moderation.reports.profile", 40, () -> screen.openPlayer(player, name));
            profile.tooltip(tr("profile.hint", name));
            buttons.add(profile);
            if (screen.mayPunish()) {
                Button punish = small("gui.eden_ld.moderation.reports.punish", 44,
                        () -> screen.openPlayerToPunish(player, name));
                punish.tooltip(tr("punish.hint"));
                buttons.add(punish);
            }
        }
        if (teleport != null) {
            Button tp = small("gui.eden_ld.moderation.reports.tp", 24, teleport);
            tp.tooltip(tr(teleportHint));
            buttons.add(tp);
        }
        float used = 0;
        for (Button button : buttons) {
            used += button.width() + 4;
        }
        row.item(TextNode.of(who).color(TEXT).shadow(false).maxWidth((int) Math.max(30, w - used - 4)).ellipsis(true));
        row.item(PlayerTabs.spacer());
        buttons.forEach(row::item);
        return row;
    }

    /**
     * Sends the case's draft: a reply with the picked status («Send and save», one request, one mail) or a private
     * note. It goes with the loaded rev and a submission number; the draft stays until the answer says the server took
     * exactly this submission ({@link #settle}). The status goes only when another one was picked, so a plain reply
     * still takes a new report under review.
     */
    private void sendMessage(long id, int current) {
        Draft draft = draft(id);
        boolean withStatus = !draft.note && draft.status >= 0 && draft.status != current;
        if (draft.text.isBlank() && !withStatus) {
            prune(id);
            return;
        }
        UiSounds.click();
        CompoundTag args = new CompoundTag();
        args.putString("text", draft.text);
        args.putBoolean("note", draft.note);
        if (withStatus) {
            args.putInt("status", draft.status);
        }
        draft.submit = ++submissions;
        draft.submittedText = draft.text;
        draft.submittedStatus = withStatus ? draft.status : -1;
        // A new try: the old conflict is answered by this one's outcome.
        draft.conflictBy = null;
        args.putInt("submit", draft.submit);
        send("message", id, args);
    }

    private void teleport(long id, boolean target) {
        CompoundTag args = new CompoundTag();
        args.putBoolean("target", target);
        send("tp", id, args);
    }

    /** A state pill (the case header's): the label in a tinted, framed round box. */
    private static final class Pill extends Widget {
        private final Component label;
        private final int color;

        Pill(Component label, int color) {
            super(net.minecraft.client.Minecraft.getInstance().font.width(label) * 0.7f + 6, 9);
            this.label = label;
            this.color = color;
            sizing(Sizing.fixed(width), Sizing.fixed(9));
        }

        @Override
        protected void rebuild() {
            add(Shapes.roundRect(0, 0, width, height, 2).fill((color & 0x00FFFFFF) | 0x38000000)
                    .stroke(Stroke.of(color, 1)));
            add(TextNode.of(label).at(3, 1.5f).color(color).shadow(false).scale(0.7f));
        }
    }

    /**
     * The kind by name — Eden's own («Баг», «Скарга на гравця», …) or a mod's lang key
     * {@code gui.eden_ld.hub.reports.category.<ns>.<path>} (else the raw category) — and the reference: "Баг",
     * "Дуель зі ставкою · #1042".
     */
    static Component label(CompoundTag report) {
        String category = report.getString("category");
        String reference = report.getString("reference");
        Component kind = category.startsWith("eden_ld:")
                ? Component.translatable("gui.eden_ld.hub.reports.kind." + category.substring("eden_ld:".length()))
                : Component.translatableWithFallback("gui.eden_ld.hub.reports.category." + category.replace(':', '.'),
                        category);
        return reference.isEmpty() ? kind : Component.empty().append(kind).append(" · " + reference);
    }

    /**
     * The state pill's text, one of the queue's three states: needs staff (new ones too, in their own color), waiting
     * for the player, closed (the status — accepted, rejected — is in the color, the tooltip and the case header).
     */
    private static Component stateLabel(CompoundTag row) {
        int state = row.getInt("state");
        return tr("state." + Math.max(1, Math.min(3, state)));
    }

    private static int stateColor(CompoundTag row) {
        int state = row.getInt("state");
        return state == ReportRules.STATE_CLOSED ? STATUS_COLORS[Math.max(0, Math.min(3, row.getInt("status")))]
                : STATE_COLORS[Math.max(0, Math.min(2, state))];
    }

    /** The age chip's color: green under two hours, amber under a day, red after; dim once closed. */
    private static int ageColor(CompoundTag row) {
        if (row.getBoolean("handled")) {
            return DIM;
        }
        long age = System.currentTimeMillis() - row.getLong("time");
        return age < TWO_HOURS ? AGE_FRESH : age < DAY ? AGE_DAY : AGE_OLD;
    }

    // ---------------------------------------------------------------- new-report toasts

    /** Toasts for reports just filed (the push's {@code fresh}), unless this staff member muted them. */
    static void toasts(ModerationScreen open, CompoundTag push) {
        ListTag fresh = push.getList("fresh", Tag.TAG_COMPOUND);
        if (fresh.isEmpty() || toastsMuted()) {
            return;
        }
        // A burst (a mod filing many) shows the first few and a count, not a wall of toasts.
        int shown = Math.min(3, fresh.size());
        for (int i = 0; i < shown; i++) {
            CompoundTag line = fresh.getCompound(i);
            Toast.text(open.canvas(), tr("toast", line.getLong("id"), label(line), line.getString("reporter")), ACCENT);
        }
        if (fresh.size() > shown) {
            Toast.text(open.canvas(), tr("toast_more", fresh.size() - shown), ACCENT);
        }
    }

    /** The toast switch, kept on this computer (a staff member's own preference, like the hub's folds). */
    private static final Path SETTINGS = FabricLoader.getInstance().getConfigDir().resolve(EdenLD.MOD_ID)
            .resolve("moderation_client.json");
    private static boolean settingsLoaded;
    private static boolean toastsMuted;

    static boolean toastsMuted() {
        if (!settingsLoaded) {
            settingsLoaded = true;
            try {
                if (Files.isRegularFile(SETTINGS)) {
                    JsonObject json = JsonParser.parseString(Files.readString(SETTINGS, StandardCharsets.UTF_8))
                            .getAsJsonObject();
                    toastsMuted = json.has("mute_report_toasts") && json.get("mute_report_toasts").getAsBoolean();
                }
            } catch (Exception e) {
                EdenLD.LOGGER.warn("[Moderation] Couldn't read {}.", SETTINGS, e);
            }
        }
        return toastsMuted;
    }

    private static void setToastsMuted(boolean muted) {
        toastsMuted();
        if (toastsMuted == muted) {
            return;
        }
        toastsMuted = muted;
        JsonObject json = new JsonObject();
        json.addProperty("mute_report_toasts", muted);
        try {
            Files.createDirectories(SETTINGS.getParent());
            Files.writeString(SETTINGS, json.toString(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            EdenLD.LOGGER.warn("[Moderation] Couldn't save {}.", SETTINGS, e);
        }
    }

    /** A report in the list: #id and what it's about; who, the age chip and the state pill. */
    private final class Row extends Widget {
        private final CompoundTag row;
        private final boolean on;

        Row(CompoundTag row, boolean on, float rowWidth) {
            super(rowWidth, ROW_H);
            this.row = row;
            this.on = on;
            sizing(Sizing.fixed(rowWidth), Sizing.fixed(ROW_H));
            Component state = row.getInt("state") == ReportRules.STATE_NEW ? tr("state.new") : stateLabel(row);
            tooltip(Component.literal("#" + row.getLong("id") + "  ").append(label(row)),
                    Component.empty().append(state).append(" · ")
                            .append(tr("status." + Math.max(0, Math.min(3, row.getInt("status"))))));
        }

        @Override
        protected void rebuild() {
            boolean changed = updates.contains(row.getLong("id"));
            add(Shapes.rect(0, 0, width, height).fill(on ? PANEL : 0xFF22252A)
                    .stroke(Stroke.of(on || focused ? ACCENT : changed ? WARN : hovered ? DIM : LINE, 1)));
            net.minecraft.client.gui.Font font = net.minecraft.client.Minecraft.getInstance().font;
            // Who took it, right-aligned on the first line: the second keeps clear of the pill.
            String assignee = row.getString("assignee");
            int assigneeWidth = 0;
            if (!assignee.isEmpty()) {
                Component taken = Component.literal("→ " + assignee);
                assigneeWidth = font.width(taken) + 6;
                add(TextNode.of(taken).at(width - 4, 3).align(TextNode.Align.RIGHT).color(DIM).shadow(false));
            }
            add(TextNode.of(Component.literal("#" + row.getLong("id") + "  ").append(label(row)))
                    .at(4, 3).maxWidth((int) width - 8 - assigneeWidth).ellipsis(true).color(TEXT).shadow(false));
            // The state pill, right-aligned on the second line.
            float scale = 0.7f;
            Component state = stateLabel(row);
            int color = stateColor(row);
            float pillWidth = font.width(state) * scale + 6;
            float pillX = width - 4 - pillWidth;
            add(Shapes.roundRect(pillX, 13, pillWidth, 8, 2).fill((color & 0x00FFFFFF) | 0x38000000)
                    .stroke(Stroke.of(color, 1)));
            add(TextNode.of(state).at(pillX + 3, 14.5f).color(color).shadow(false).scale(scale));
            // The age chip left of it.
            Component age = PunishSection.ago(row.getLong("time"));
            float ageWidth = font.width(age) * 0.8f;
            add(TextNode.of(age).at(pillX - 3, 13).align(TextNode.Align.RIGHT).color(ageColor(row)).shadow(false)
                    .scale(0.8f));
            Component who = Component.literal((row.getBoolean("waiting") ? "● " : "") + row.getString("reporter"));
            // As the old status label did: the name is cut before the age chip.
            add(TextNode.of(who).at(4, 13).maxWidth((int) (pillX - 10 - ageWidth)).ellipsis(true)
                    .color(DIM).shadow(false).scale(0.8f));
        }

        @Override
        public boolean onMouseDown(float x, float y, int button) {
            if (button != 0) {
                return false;
            }
            select();
            return true;
        }

        @Override
        public boolean focusable() {
            return true;
        }

        @Override
        public boolean onKeyPressed(int key, int scanCode, int modifiers) {
            if (key == 257 || key == 335 || key == 32) {
                select();
                return true;
            }
            return false;
        }

        private void select() {
            UiSounds.click();
            // Compact mode then shows the case (once its answer is in); wide mode shows it beside the queue anyway.
            caseOpen = true;
            view(null, null, row.getLong("id"));
        }

        @Override
        public Cursor cursor() {
            return Cursor.HAND;
        }
    }
}
