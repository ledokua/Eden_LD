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
import net.ledok.vectorlib.client.canvas.layout.Justify;
import net.ledok.vectorlib.client.canvas.layout.Sizing;
import net.ledok.vectorlib.client.canvas.widget.Button;
import net.ledok.vectorlib.client.canvas.widget.Collapsible;
import net.ledok.vectorlib.client.canvas.widget.Dropdown;
import net.ledok.vectorlib.client.canvas.widget.Modal;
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
    /** A promise's line (1.3.139): open, kept, overdue. */
    private static final int PROMISE_OPEN = 0xFFE0C850, PROMISE_KEPT = 0xFF5CC46A, PROMISE_LATE = 0xFFE06050;
    /** The promise form's quick due dates, in days from today. */
    private static final List<Integer> PROMISE_DAYS = List.of(1, 3, 7);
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
    /**
     * The promise form (1.3.139): the report it's open on (-1: closed), its words, and the due date as picked: a quick
     * {@link #PROMISE_DAYS} count, or 0 with {@link #promiseDate} typed (dd.MM, dd.MM.yyyy or yyyy-MM-dd).
     */
    private long promiseFor = -1;
    private String promiseText = "";
    private int promiseDays = 3;
    private String promiseDate = "";
    /** The typed date changed: the form is rebuilt on the next frame (its quick-day pick and "Until …" follow it). */
    private boolean promiseDateChanged;
    /**
     * The merge picker (1.3.141, «Merge into…»): the report it's open on (-1: closed), the #id typed to look one up,
     * and the report picked to merge into (-1: none; its rev is read from the case's fresh data when sent).
     */
    private long mergeFor = -1;
    private String mergeTyped = "";
    private long mergePick = -1;
    /**
     * Selection mode (1.3.141, «Close selected»): ticked open reports with the rev they were listed at (sent with them:
     * one changed since is skipped), the status to close them with (accepted or rejected) and an optional public reply.
     * Kept while the section shows, and after «Close selected» until the server's answer: then ticks on reports that
     * closed drop (pruneSelection), the reply clears if any closed, and selection ends once none is left.
     */
    private static boolean selecting;
    /** «Close selected» was sent and its answer (the whole view) is awaited. */
    private static boolean bulkSent;
    private static final Map<Long, Integer> SELECTED = new LinkedHashMap<>();
    private static int bulkStatus = 2;
    private static String bulkReply = "";
    /** A merged report's pill (1.3.141). */
    private static final int MERGED = 0xFFB08CE0;
    /** The land line under a person (OPAC claim owner, 1.3.141). */
    private static final int LAND = 0xFF9FB8A0;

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
        selecting = false;
        SELECTED.clear();
        bulkReply = "";
        bulkSent = false;
        ModerationPresets.reset();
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
        // A case asked for by name shows, not the selection panel that would take its place in a wide window.
        selecting = false;
        SELECTED.clear();
        view(null, null, id);
    }

    /** Sends the search once typing paused (called every frame while the section shows). */
    void tick() {
        if (promiseDateChanged) {
            // Out of the key event: the rebuild keeps the date field focused (it has an id, see TypingKeeper).
            promiseDateChanged = false;
            screen.rebuild();
        }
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
        int ticked = SELECTED.size();
        pruneSelection();
        if (bulkSent && !tag.getBoolean("partial")) {
            // «Close selected»'s answer: closed ones dropped above; skipped ones (changed since listed, a promise) stay
            // ticked at the rev the list shows now (the answer's toast named them), and the reply stays for them
            // unless something closed with it.
            bulkSent = false;
            if (SELECTED.size() < ticked) {
                bulkReply = "";
            }
            ListTag rows = data.getList("rows", Tag.TAG_COMPOUND);
            for (int i = 0; i < rows.size(); i++) {
                CompoundTag row = rows.getCompound(i);
                SELECTED.computeIfPresent(row.getLong("id"), (key, rev) -> row.getInt("rev"));
            }
            if (SELECTED.isEmpty()) {
                selecting = false;
            }
        }
        CompoundTag detail = data.getCompound("detail");
        long id = data.contains("detail", Tag.TAG_COMPOUND) ? detail.getLong("id") : -1;
        updates.remove(id);
        shownId = id;
        shownRev = detail.getInt("rev");
        settle(tag);
        return true;
    }

    /**
     * Keeps only ticks on open reports the list shows now: a filter, kind or search change, or a report closed by
     * someone else, drops the rest, so «Close selected» never acts on reports staff can't see.
     */
    private void pruneSelection() {
        if (SELECTED.isEmpty()) {
            return;
        }
        java.util.Set<Long> open = new java.util.HashSet<>();
        ListTag rows = data.getList("rows", Tag.TAG_COMPOUND);
        for (int i = 0; i < rows.size(); i++) {
            CompoundTag row = rows.getCompound(i);
            if (!row.getBoolean("handled")) {
                open.add(row.getLong("id"));
            }
        }
        SELECTED.keySet().retainAll(open);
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
        for (String key : List.of("filter", "kind", "q", "open", "waiting", "mine", "total", "staff_online")) {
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
            // «Select» (1.3.141): tick open reports in the list and close them together.
            Button select = small("gui.eden_ld.moderation.reports.select", 40, () -> {
                UiSounds.click();
                selecting = !selecting;
                if (!selecting) {
                    SELECTED.clear();
                }
                screen.rebuild();
            });
            select.tooltip(tr("select.hint", ReportRules.MAX_BULK));
            if (selecting) {
                select.style(ModerationScreen.SELECTED);
            }
            header.item(select);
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
        if (!showCase && data.contains("staff_online", Tag.TAG_LIST)) {
            main.item(staffLine(data.getList("staff_online", Tag.TAG_COMPOUND)));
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
        if (selecting && compact) {
            left.item(bulkPanel(listWidth));
        }
        left.item(scroll);
        columns.item(left);

        if (!compact) {
            Flex right = Flex.column().gap(4);
            right.sizing(Sizing.expand(), Sizing.fill());
            if (selecting) {
                right.item(bulkPanel(width - LIST - 8));
            } else if (detail != null) {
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
        buildMerged(box, report, w);
        buildPromise(box, report, id, w);
        if (mergeFor == id && (report.getBoolean("handled") || report.contains("merged_into"))) {
            // The merge went through (or someone closed it): the picker is done. A refusal keeps it as it was.
            mergeFor = -1;
            mergePick = -1;
        }
        if (mergeFor == id) {
            box.item(mergeForm(report, id, w));
        }

        // The people: distinct, labeled links to the reporter's and a complaint's target's player pages.
        String reporterName = report.getString("reporter");
        UUID reporterId = report.hasUUID("reporter_uuid") ? report.getUUID("reporter_uuid") : null;
        box.item(personRow(w, tr("person.reporter", reporterName), reporterId, reporterName,
                report.getBoolean("has_reporter_pos") ? () -> teleport(id, false) : null, "tp.hint"));
        land(box, report.getCompound("claim_reporter"), w);
        String targetName = report.getString("target");
        if (!targetName.isEmpty()) {
            UUID targetId = report.hasUUID("target_uuid") ? report.getUUID("target_uuid") : null;
            box.item(personRow(w, tr("person.target", targetName), targetId, targetName,
                    report.getBoolean("has_target_pos") ? () -> teleport(id, true) : null, "tp_target.hint"));
            land(box, report.getCompound("claim_target"), w);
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
        // Who set the promise and the reward mails scroll with the thread: up to 20 mails would squeeze it out.
        buildPromiseBy(body, report, inner);
        buildMails(body, report, inner);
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
            body.item(message(messages.getCompound(i), inner, id));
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
    private Flex message(CompoundTag message, float w, long reportId) {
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
        if (role == 3 && message.getString("text").startsWith("merge_block|")) {
            // A merged report's words (1.3.141): who and which, then its text and evidence, folded.
            String[] parts = message.getString("text").split("\\|", 4);
            Component head = Component.empty().append(Component.translatable("gui.eden_ld.hub.reports.system.merge_block",
                    parts.length > 1 ? parts[1] : "?", parts.length > 2 ? parts[2] : "?"));
            if (!author.isEmpty()) {
                head = Component.empty().append(head).append(" · " + author + " ").append(when);
            }
            String[] lines = parts.length > 3 ? parts[3].split("\n") : new String[0];
            Collapsible block = new Collapsible(head).count(lines.length).expanded(false)
                    .remember("mod/reports/merge_block/" + reportId + "/" + (parts.length > 1 ? parts[1] : "?"))
                    .titleColor(DIM);
            block.body().gap(1);
            for (String line : lines) {
                block.body().item(text(Component.literal(line), 0xFFC8CCD2, (int) w - 12));
            }
            box.item(block);
            return box;
        }
        if (role == 3) {
            box.item(text(systemLine(message.getString("text"), author, when), DIM, (int) w - 8));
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
            Dropdown<Integer> template = templates(report, id, current);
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
            Button reward = small("gui.eden_ld.moderation.reports.reward", 60, () -> {
                // The reply as typed now (the draft may have been made after this was built).
                Draft now = DRAFTS.get(id);
                long mailDraft = screen.rewardMail(reporterName, tr("reward_title", id).getString(),
                        now == null || now.note ? "" : now.text);
                if (mailDraft > 0) {
                    // The server links the draft to this report: once sent, the case lists it and an open promise
                    // takes it (1.3.139).
                    CompoundTag args = new CompoundTag();
                    args.putLong("draft", mailDraft);
                    send("reward", id, args);
                }
            });
            reward.tooltip(tr("reward.hint"));
            tools.add(reward);
        }
        if (!report.getBoolean("handled") && mergeFor != id) {
            // «Merge into…» (1.3.141): close this one as a duplicate of another open report.
            Button merge = small("gui.eden_ld.moderation.reports.merge.button", 60, () -> {
                UiSounds.click();
                mergeFor = id;
                mergeTyped = "";
                mergePick = -1;
                screen.rebuild();
            });
            merge.tooltip(tr("merge.button.hint"));
            tools.add(merge);
        }
        if (!openPromise(report) && promiseFor != id) {
            Button promise = small("gui.eden_ld.moderation.reports.promise.button", 60, () -> openPromiseForm(id, null));
            promise.tooltip(tr("promise.button.hint"));
            tools.add(promise);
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

    /**
     * «Шаблон ▾ / Template ▾»: the server's reply templates ({@code moderation.json}, 1.3.139) that fit this report's
     * kind, else the built-in four. A pick puts the text in the reporter's language (placeholders filled: {player} the
     * reporter, {target}, {id}, {staff} this staff member) into the case's draft — after what is typed, never over
     * it — and preselects its status, if it has one. The draft is the per-report one, so nothing typed is lost.
     */
    private Dropdown<Integer> templates(CompoundTag report, long id, int current) {
        ModerationPresets.ensure();
        List<ModerationPresets.Reply> replies = ModerationPresets.replies(report.getString("category"));
        List<Integer> options = new java.util.ArrayList<>();
        options.add(-1);
        int count = replies.isEmpty() ? 4 : replies.size();
        for (int i = 0; i < count; i++) {
            options.add(i);
        }
        Dropdown<Integer> template = new Dropdown<>(76, options, -1, value -> value < 0 ? tr("templates")
                : replies.isEmpty() ? tr("template." + (value + 1)) : Component.literal(replies.get(value).title()),
                value -> {
                    if (value < 0) {
                        return;
                    }
                    String text;
                    int status = -1;
                    if (replies.isEmpty()) {
                        text = tr("template." + (value + 1) + ".text").getString();
                    } else {
                        ModerationPresets.Reply reply = replies.get(value);
                        String me = net.minecraft.client.Minecraft.getInstance().getUser().getName();
                        text = ModerationPresets.fill(reply.text(report.getString("reporter_lang")),
                                report.getString("reporter"), report.getString("target"), id, me);
                        status = reply.status();
                    }
                    Draft draft = draft(id);
                    draft.text = draft.text.isBlank() ? text : draft.text.stripTrailing() + "\n\n" + text;
                    if (draft.text.length() > ReportRules.MAX_REPLY) {
                        draft.text = draft.text.substring(0, ReportRules.MAX_REPLY);
                    }
                    if (status >= 0 && status <= 3) {
                        draft.status = status == current ? -1 : status;
                    }
                    screen.rebuild();
                });
        template.searchable(options.size() > 9);
        template.tooltip(tr(replies.isEmpty() ? "templates.builtin_hint" : "templates.hint",
                Component.translatable("en".equals(report.getString("reporter_lang"))
                        ? "gui.eden_ld.moderation.reports.language.en" : "gui.eden_ld.moderation.reports.language.uk")));
        return template;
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
                        // The form then carries this report: "#128" in the reason, a line in the thread (1.3.139).
                        () -> screen.openPlayerToPunish(player, name, shownId));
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
        sendMessage(id, current, false);
    }

    /** {@code confirmed}: closing a report with an open promise was confirmed (1.3.139). */
    private void sendMessage(long id, int current, boolean confirmed) {
        Draft draft = draft(id);
        boolean withStatus = !draft.note && draft.status >= 0 && draft.status != current;
        if (draft.text.isBlank() && !withStatus) {
            prune(id);
            return;
        }
        // Accepted or rejected closes the report: an open promise asks first.
        if (!confirmed && withStatus && draft.status >= 2 && current < 2 && openPromise(shownDetail(id))) {
            confirmClose(id, current);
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

    // ---------------------------------------------------------------- promises and linked mail (1.3.139)

    /** The detail shown, when it is report {@code id}. */
    @Nullable
    private CompoundTag shownDetail(long id) {
        if (data == null || !data.contains("detail", Tag.TAG_COMPOUND)) {
            return null;
        }
        CompoundTag detail = data.getCompound("detail");
        return detail.getLong("id") == id ? detail : null;
    }

    private static boolean openPromise(@Nullable CompoundTag report) {
        return report != null && report.contains("promise", Tag.TAG_COMPOUND)
                && !report.getCompound("promise").getBoolean("done");
    }

    /** «This report has an open promise — close anyway?» before a status that closes it. */
    private void confirmClose(long id, int current) {
        Flex dialog = Flex.column().gap(6).padding(Insets.of(8, 10, 8, 10));
        dialog.sizing(Sizing.fixed(240), Sizing.content());
        dialog.background(r -> Shapes.rect(0, 0, r.width(), r.height()).fill(PANEL).stroke(Stroke.of(LINE, 1)));
        dialog.item(text(tr("promise.close_confirm"), TEXT, 220));
        Modal[] modal = new Modal[1];
        Flex buttons = Flex.row().gap(6).justify(Justify.END);
        buttons.sizing(Sizing.fill(), Sizing.content());
        buttons.item(new Button(80, 16, tr("promise.close_anyway"), () -> {
            modal[0].close();
            sendMessage(id, current, true);
        }));
        buttons.item(new Button(60, 16, Component.translatable("gui.eden_ld.moderation.cancel"), () -> modal[0].close()));
        dialog.item(buttons);
        modal[0] = Modal.open(screen.canvas(), dialog);
        modal[0].closeOnClickOutside(true);
    }

    /** "15.11" / "Nov 15": the client's language picks the pattern (a lang key). */
    private static String date(long millis) {
        String code = net.minecraft.client.Minecraft.getInstance().getLanguageManager().getSelected();
        java.util.Locale locale = java.util.Locale.forLanguageTag(code.replace('_', '-'));
        DateTimeFormatter pattern;
        try {
            pattern = DateTimeFormatter.ofPattern(tr("promise.date_pattern").getString(), locale);
        } catch (IllegalArgumentException e) {
            pattern = DateTimeFormatter.ofPattern("dd.MM", locale);
        }
        return pattern.withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(millis));
    }

    /**
     * A system line: a key suffix, with {@code |}-separated arguments since 1.3.139 (the promise's due date as epoch
     * millis, a mail id), and who caused it when anyone did.
     */
    private static Component systemLine(String text, String author, Component when) {
        String[] parts = text.split("\\|");
        Object[] args = new Object[parts.length - 1];
        for (int i = 1; i < parts.length; i++) {
            args[i - 1] = parts[i];
            if (parts[0].equals("promise_set") || parts[0].equals("promise_edited")) {
                try {
                    args[i - 1] = date(Long.parseLong(parts[i]));
                } catch (NumberFormatException ignored) {
                    // As stored.
                }
            }
        }
        if ((parts[0].equals("punish_issued") || parts[0].equals("punish_changed")) && parts.length >= 3) {
            // punish_issued|tempmute|Bob|1h (1.3.139): the kind in words, the length or "permanent".
            args = new Object[]{Component.translatable("gui.eden_ld.moderation.kind." + punishKind(parts[1])),
                    parts[2], parts.length > 3 && !parts[3].isEmpty() ? parts[3]
                    : parts[1].equals("kick") ? Component.literal("—")
                    : Component.translatable("gui.eden_ld.moderation.permanent")};
        }
        Component line = Component.translatable("gui.eden_ld.hub.reports.system." + parts[0], args);
        if (author.isEmpty() || parts[0].equals("closed_by_player")) {
            return line;
        }
        return Component.empty().append(line).append(" · " + author + " ").append(when);
    }

    /** BanHammer's kind for a punishing command (tempmute → mute, tempban-ip → ipban). */
    private static String punishKind(String command) {
        return switch (command) {
            case "ban", "tempban" -> "ban";
            case "ban-ip", "tempban-ip" -> "ipban";
            case "mute", "tempmute" -> "mute";
            case "warn", "tempwarn" -> "warn";
            default -> "kick";
        };
    }

    /** The promise's line under the header (and the form, when open on this report). */
    private void buildPromise(Flex box, CompoundTag report, long id, float w) {
        if (report.contains("promise", Tag.TAG_COMPOUND)) {
            CompoundTag promise = report.getCompound("promise");
            boolean done = promise.getBoolean("done");
            boolean overdue = !done && System.currentTimeMillis() > promise.getLong("due");
            int color = done ? PROMISE_KEPT : overdue ? PROMISE_LATE : PROMISE_OPEN;
            Component line = tr(done ? "promise.kept" : overdue ? "promise.overdue" : "promise.line",
                    date(promise.getLong("due")));
            if (!promise.getString("text").isEmpty()) {
                line = Component.empty().append(line).append(": " + promise.getString("text"));
            }
            List<Button> buttons = new java.util.ArrayList<>();
            if (!done) {
                Button kept = small("gui.eden_ld.moderation.reports.promise.done", 36, () -> {
                    UiSounds.click();
                    send("promise_done", id, null);
                });
                kept.tooltip(tr("promise.done.hint"));
                buttons.add(kept);
                Button edit = small("gui.eden_ld.moderation.reports.promise.edit", 36, () -> openPromiseForm(id, promise));
                buttons.add(edit);
            }
            Button remove = small("gui.eden_ld.moderation.reports.promise.remove", 36, () -> {
                UiSounds.click();
                send("promise_remove", id, null);
            });
            remove.tooltip(tr("promise.remove.hint"));
            buttons.add(remove);
            float used = 0;
            for (Button button : buttons) {
                used += button.width() + 4;
            }
            float room = w - used - 4;
            if (net.minecraft.client.Minecraft.getInstance().font.width(line) <= room) {
                Flex row = Flex.row().gap(4).alignItems(Align.CENTER);
                row.sizing(Sizing.fixed(w), Sizing.fixed(14));
                row.item(TextNode.of(line).color(color).shadow(false).maxWidth((int) room).ellipsis(true));
                row.item(PlayerTabs.spacer());
                buttons.forEach(row::item);
                box.item(row);
            } else {
                // Too narrow for both (the two-column layout, long Ukrainian labels): the line, with its due date, gets
                // the whole width, and the buttons go under it.
                box.item(TextNode.of(line).color(color).shadow(false).maxWidth((int) w));
                box.item(ModerationScreen.wrapped(buttons, w, 4));
            }
        }
        if (promiseFor == id) {
            box.item(promiseForm(id, w));
        }
    }

    /** The promise's "set by … · mail #57" line, at the top of the scrolling thread. */
    private void buildPromiseBy(Flex body, CompoundTag report, float w) {
        if (!report.contains("promise", Tag.TAG_COMPOUND)) {
            return;
        }
        CompoundTag promise = report.getCompound("promise");
        Component by = tr("promise.by", promise.getString("by"), PunishSection.ago(promise.getLong("set_at")));
        if (promise.getLong("mail_id") > 0) {
            by = Component.empty().append(by).append(" · ").append(tr("promise.mail", promise.getLong("mail_id")));
        }
        body.item(TextNode.of(by).color(DIM).shadow(false).scale(0.8f).maxWidth((int) w).ellipsis(true));
    }

    /** Opens the form: empty for a new promise, or with {@code promise}'s words and date to edit it. */
    private void openPromiseForm(long id, @Nullable CompoundTag promise) {
        UiSounds.click();
        promiseFor = id;
        if (promise == null) {
            promiseText = "";
            promiseDays = 3;
            promiseDate = "";
        } else {
            promiseText = promise.getString("text");
            promiseDays = 0;
            promiseDate = java.time.LocalDate.ofInstant(Instant.ofEpochMilli(promise.getLong("due")), ZoneId.systemDefault())
                    .format(DateTimeFormatter.ofPattern("dd.MM.yyyy"));
        }
        screen.rebuild();
    }

    /** The small inline form: what was promised, by when (1 / 3 / 7 days or a typed date), Save and Cancel. */
    private Flex promiseForm(long id, float w) {
        Flex form = Flex.column().gap(3).padding(Insets.of(3, 4, 3, 4));
        form.sizing(Sizing.fixed(w), Sizing.content());
        form.background(r -> Shapes.rect(0, 0, r.width(), r.height()).fill(PANEL).stroke(Stroke.of(LINE, 1)));
        float inner = w - 8;
        TextField words = new TextField(inner, promiseText, value -> promiseText = value);
        words.id("mod/reports/promise/text");
        words.size(inner, 14);
        words.maxLength(120);
        words.hint(tr("promise.text_hint").getString());
        form.item(words);
        Flex when = Flex.row().gap(3).alignItems(Align.CENTER);
        when.sizing(Sizing.fixed(inner), Sizing.content());
        when.item(text(tr("promise.due"), DIM));
        for (int days : PROMISE_DAYS) {
            Component label = tr("promise.days", days);
            float quickWidth = Math.max(20, net.minecraft.client.Minecraft.getInstance().font.width(label) + 8);
            Button quick = new Button(quickWidth, 12, label, () -> {
                UiSounds.click();
                promiseDays = days;
                promiseDate = "";
                screen.rebuild();
            });
            quick.sizing(Sizing.fixed(quickWidth), Sizing.fixed(12));
            if (promiseDays == days) {
                quick.style(ModerationScreen.SELECTED);
            }
            when.item(quick);
        }
        TextField custom = new TextField(62, promiseDate, value -> {
            if (!value.equals(promiseDate) || promiseDays != 0) {
                promiseDate = value;
                promiseDays = 0;
                promiseDateChanged = true;
            }
        });
        custom.id("mod/reports/promise/date");
        custom.size(62, 12);
        custom.maxLength(10);
        custom.hint(tr("promise.date_hint").getString());
        when.item(custom);
        form.item(when);
        Flex actions = Flex.row().gap(4).alignItems(Align.CENTER);
        actions.sizing(Sizing.fixed(inner), Sizing.content());
        long due = promiseDue();
        if (due <= 0) {
            // Its own wrapped line: as wide as the form, it would push Save and Cancel out of the case column.
            form.item(text(tr("promise.bad_date"), PROMISE_LATE, (int) inner));
        }
        TextNode until = due > 0 ? text(tr("promise.until", date(due)), DIM) : null;
        if (until != null) {
            actions.item(until);
        }
        actions.item(PlayerTabs.spacer());
        Button save = small("gui.eden_ld.moderation.reports.promise.save", 40, () -> {
            long picked = promiseDue();
            if (picked <= 0) {
                screen.rebuild();
                return;
            }
            UiSounds.click();
            CompoundTag args = new CompoundTag();
            args.putString("text", promiseText.strip());
            args.putLong("due", picked);
            send("promise", id, args);
            promiseFor = -1;
            screen.rebuild();
        });
        actions.item(save);
        Button cancel = small("gui.eden_ld.moderation.cancel", 40, () -> {
            UiSounds.click();
            promiseFor = -1;
            screen.rebuild();
        });
        actions.item(cancel);
        if (until != null) {
            until.maxWidth((int) Math.max(20, inner - save.width() - cancel.width() - 12)).ellipsis(true);
        }
        form.item(actions);
        return form;
    }

    /**
     * The picked due date as epoch millis (the end of that day here), or -1 when the typed date doesn't parse or has
     * passed. A day and month without a year that already passed this year mean next year's.
     */
    private long promiseDue() {
        java.time.LocalDate today = java.time.LocalDate.now();
        java.time.LocalDate day;
        if (promiseDays > 0) {
            day = today.plusDays(promiseDays);
        } else {
            day = parseDate(promiseDate.strip(), today);
            if (day == null || day.isBefore(today) || day.isAfter(today.plusDays(365))) {
                return -1;
            }
        }
        return day.atTime(23, 59, 59).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli();
    }

    @Nullable
    private static java.time.LocalDate parseDate(String typed, java.time.LocalDate today) {
        try {
            if (typed.matches("\\d{4}-\\d{1,2}-\\d{1,2}")) {
                String[] p = typed.split("-");
                return java.time.LocalDate.of(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
            }
            String[] p = typed.split("[./]");
            if (p.length == 2 || p.length == 3) {
                int dayOfMonth = Integer.parseInt(p[0]);
                int month = Integer.parseInt(p[1]);
                if (p.length == 3) {
                    int year = Integer.parseInt(p[2]);
                    return java.time.LocalDate.of(year < 100 ? 2000 + year : year, month, dayOfMonth);
                }
                java.time.LocalDate date = java.time.LocalDate.of(today.getYear(), month, dayOfMonth);
                return date.isBefore(today) ? date.plusYears(1) : date;
            }
        } catch (RuntimeException ignored) {
            // Not a date.
        }
        return null;
    }

    /** The staff mail sent from this report: «✉ Mail #57 · sent 2 h ago (LeDok) · read ✓ · claimed ✗». */
    private void buildMails(Flex box, CompoundTag report, float w) {
        ListTag mails = report.getList("mails", Tag.TAG_COMPOUND);
        for (int i = 0; i < mails.size(); i++) {
            CompoundTag mail = mails.getCompound(i);
            Component line = tr("mail.line", mail.getLong("id"), PunishSection.ago(mail.getLong("sent_at")),
                    mail.getString("by"));
            boolean claimed = mail.getBoolean("claimed");
            if (claimed) {
                line = Component.empty().append(line).append(" · ").append(tr("mail.read", "✓")).append(" · ")
                        .append(tr("mail.claimed", "✓"));
            } else if (mail.getBoolean("gone")) {
                line = Component.empty().append(line).append(" · ").append(tr("mail.gone"));
            } else {
                line = Component.empty().append(line).append(" · ")
                        .append(tr("mail.read", mail.getBoolean("read") ? "✓" : "✗")).append(" · ")
                        .append(tr("mail.claimed", "✗"));
            }
            box.item(TextNode.of(line).color(claimed ? PROMISE_KEPT : DIM).shadow(false).scale(0.8f)
                    .maxWidth((int) w).ellipsis(true));
        }
    }

    private void teleport(long id, boolean target) {
        CompoundTag args = new CompoundTag();
        args.putBoolean("target", target);
        send("tp", id, args);
    }

    // ---------------------------------------------------------------- land, merging and bulk close (1.3.141)

    /**
     * "Land: Bob's claim (party Foxes)" / "Land: unclaimed" under a person row: who owns the OPAC claim where the
     * evidence put them, as it is now. Nothing when the server sent none (no OPAC, no position).
     */
    private void land(Flex box, CompoundTag claim, float w) {
        if (!claim.contains("state", Tag.TAG_STRING)) {
            return;
        }
        String state = claim.getString("state");
        Component line = switch (state) {
            case "owned" -> claim.getString("party").isEmpty() ? tr("claim.owned", claim.getString("name"))
                    : tr("claim.owned_party", claim.getString("name"), claim.getString("party"));
            case "server", "expired", "unclaimed" -> tr("claim." + state);
            default -> null;
        };
        if (line == null) {
            return;
        }
        TextNode node = TextNode.of(line).color(LAND).shadow(false).scale(0.8f).maxWidth((int) w).ellipsis(true);
        node.tooltip(tr("claim.hint"));
        box.item(node);
    }

    /** "Merged into #N [#N]" on a merged report, "Merged here: [#a] [#b]" on the one others went into. */
    private void buildMerged(Flex box, CompoundTag report, float w) {
        if (report.getLong("merged_into") > 0) {
            long into = report.getLong("merged_into");
            Button open = new Button(36, 12, Component.literal("#" + into), () -> {
                UiSounds.click();
                showCase(into);
            });
            open.sizing(Sizing.fixed(36), Sizing.fixed(12));
            open.tooltip(tr("merge.open", into));
            Flex row = Flex.row().gap(4).alignItems(Align.CENTER);
            row.sizing(Sizing.fixed(w), Sizing.content());
            row.item(text(tr("merged_into", into), MERGED));
            row.item(open);
            box.item(row);
        }
        long[] from = report.getLongArray("merged_from");
        if (from.length > 0) {
            box.item(text(tr("merged_from", from.length), MERGED, (int) w));
            List<Widget> items = new java.util.ArrayList<>();
            for (long id : from) {
                Component label = Component.literal("#" + id);
                float bw = Math.max(24, net.minecraft.client.Minecraft.getInstance().font.width(label) + 8);
                Button open = new Button(bw, 12, label, () -> {
                    UiSounds.click();
                    showCase(id);
                });
                open.sizing(Sizing.fixed(bw), Sizing.fixed(12));
                open.tooltip(tr("merge.open", id));
                items.add(open);
            }
            box.item(ModerationScreen.wrapped(items, w, 3));
        }
    }

    /**
     * The merge picker under the case header: open reports about the same people (the server's candidates), the one
     * looked up by #id, and «Merge into #N» (confirmed first). Each offered report carries its rev: the merge is refused
     * when either report changed since it was shown.
     */
    private Flex mergeForm(CompoundTag report, long id, float w) {
        Flex form = Flex.column().gap(3).padding(Insets.of(3, 4, 3, 4));
        form.sizing(Sizing.fixed(w), Sizing.content());
        form.background(r -> Shapes.rect(0, 0, r.width(), r.height()).fill(PANEL).stroke(Stroke.of(LINE, 1)));
        float inner = w - 8;
        form.item(text(tr("merge.title", id), TEXT, (int) inner));
        List<CompoundTag> offered = mergeOffers(report);
        if (mergePick < 0 && report.contains("merge_preview", Tag.TAG_COMPOUND)) {
            // Just looked up: picked at once.
            mergePick = report.getCompound("merge_preview").getLong("id");
        }
        if (offered.isEmpty()) {
            form.item(text(tr("merge.none"), DIM, (int) inner));
        } else {
            form.item(text(tr("merge.candidates"), DIM, (int) inner));
        }
        for (CompoundTag offer : offered) {
            long other = offer.getLong("id");
            // «#57 · Complaint» on the left, the rest as the dim secondary that takes the cut (a Button's plain label is
            // centered and never cut, so a long Ukrainian line spilled out of the panel); all of it in the tooltip.
            Component label = Component.literal("#" + other + " · ").append(label(offer));
            Component rest = Component.literal(offer.getString("reporter") + " · ")
                    .append(PunishSection.ago(offer.getLong("time")))
                    .append(" · ").append(tr("merge.same." + offer.getString("same")));
            Button pick = new Button(inner, 13, label, () -> {
                UiSounds.click();
                mergePick = other;
                screen.rebuild();
            });
            pick.secondary(rest).cutSecondaryFirst(true);
            pick.sizing(Sizing.fixed(inner), Sizing.fixed(13));
            Component full = Component.empty().append(label).append(" · ").append(rest);
            if (!offer.getString("target").isEmpty()) {
                pick.tooltip(full, tr("merge.about", offer.getString("target")));
            } else {
                pick.tooltip(full);
            }
            if (mergePick == other) {
                pick.style(ModerationScreen.SELECTED);
            }
            form.item(pick);
        }
        Flex find = Flex.row().gap(4).alignItems(Align.CENTER);
        find.sizing(Sizing.fixed(inner), Sizing.content());
        TextField typed = new TextField(60, mergeTyped, value -> mergeTyped = value);
        typed.id("mod/reports/merge/id");
        typed.size(60, 12);
        typed.maxLength(19);
        typed.hint(tr("merge.id_hint").getString());
        typed.onSubmit(() -> mergeLookup(id));
        find.item(typed);
        Button lookup = small("gui.eden_ld.moderation.reports.merge.find", 36, () -> mergeLookup(id));
        lookup.tooltip(tr("merge.find.hint"));
        find.item(lookup);
        form.item(find);
        Flex actions = Flex.row().gap(4).alignItems(Align.CENTER);
        actions.sizing(Sizing.fixed(inner), Sizing.content());
        actions.item(PlayerTabs.spacer());
        CompoundTag picked = offer(offered, mergePick);
        if (picked != null) {
            Button merge = new Button(Math.max(70, net.minecraft.client.Minecraft.getInstance().font
                    .width(tr("merge.pick", mergePick)) + 10), 14, tr("merge.pick", mergePick),
                    () -> confirmMerge(id, picked.getLong("id")));
            merge.sizing(Sizing.fixed(merge.width()), Sizing.fixed(14));
            actions.item(merge);
        }
        Button cancel = small("gui.eden_ld.moderation.cancel", 40, () -> {
            UiSounds.click();
            mergeFor = -1;
            mergePick = -1;
            screen.rebuild();
        });
        actions.item(cancel);
        form.item(actions);
        return form;
    }

    /** The reports the picker offers: the looked-up one first, then the candidates (each once). */
    private static List<CompoundTag> mergeOffers(@Nullable CompoundTag report) {
        List<CompoundTag> out = new java.util.ArrayList<>();
        if (report == null) {
            return out;
        }
        if (report.contains("merge_preview", Tag.TAG_COMPOUND)) {
            out.add(report.getCompound("merge_preview"));
        }
        ListTag candidates = report.getList("merge_candidates", Tag.TAG_COMPOUND);
        for (int i = 0; i < candidates.size(); i++) {
            if (offer(out, candidates.getCompound(i).getLong("id")) == null) {
                out.add(candidates.getCompound(i));
            }
        }
        return out;
    }

    @Nullable
    private static CompoundTag offer(List<CompoundTag> offers, long id) {
        for (CompoundTag offer : offers) {
            if (offer.getLong("id") == id) {
                return offer;
            }
        }
        return null;
    }

    /** «Find»: the server looks the typed #id up (followed to the report it was merged into, if it was). */
    private void mergeLookup(long id) {
        String digits = mergeTyped.strip();
        digits = digits.startsWith("#") ? digits.substring(1) : digits;
        long typed = digits.matches("\\d{1,18}") ? Long.parseLong(digits) : -1;
        if (typed <= 0) {
            Toast.text(screen.canvas(), tr("merge.bad_id"), WARN);
            return;
        }
        UiSounds.click();
        mergePick = -1;
        CompoundTag args = new CompoundTag();
        args.putLong("into", typed);
        send("merge_lookup", id, args);
    }

    /** «Merge #a into #N? …» and then the merge, with both revs as the case shows them now. */
    private void confirmMerge(long id, long into) {
        UiSounds.click();
        Flex dialog = Flex.column().gap(6).padding(Insets.of(8, 10, 8, 10));
        dialog.sizing(Sizing.fixed(260), Sizing.content());
        dialog.background(r -> Shapes.rect(0, 0, r.width(), r.height()).fill(PANEL).stroke(Stroke.of(LINE, 1)));
        dialog.item(text(tr("merge.confirm", id, into), TEXT, 240));
        Modal[] modal = new Modal[1];
        Flex buttons = Flex.row().gap(6).justify(Justify.END);
        buttons.sizing(Sizing.fill(), Sizing.content());
        buttons.item(new Button(80, 16, tr("merge.confirm_button"), () -> {
            modal[0].close();
            // The rev of #N as the case has it now (candidates and the looked-up one come fresh with every answer).
            CompoundTag offer = offer(mergeOffers(shownDetail(id)), into);
            if (offer == null) {
                screen.rebuild();
                return;
            }
            CompoundTag args = new CompoundTag();
            args.putLong("into", into);
            args.putInt("into_rev", offer.getInt("rev"));
            // The picker stays until the answer: a refused merge keeps the pick (closed in buildDetail once merged).
            send("merge", id, args);
        }));
        buttons.item(new Button(60, 16, Component.translatable("gui.eden_ld.moderation.cancel"), () -> modal[0].close()));
        dialog.item(buttons);
        modal[0] = Modal.open(screen.canvas(), dialog);
        modal[0].closeOnClickOutside(true);
    }

    /** Ticks or unticks a row in selection mode: open reports only, at most {@link ReportRules#MAX_BULK}. */
    private void toggle(CompoundTag row) {
        long id = row.getLong("id");
        if (SELECTED.remove(id) == null) {
            if (row.getBoolean("handled")) {
                return;
            }
            if (SELECTED.size() >= ReportRules.MAX_BULK) {
                Toast.text(screen.canvas(), tr("bulk.limit", ReportRules.MAX_BULK), WARN);
                return;
            }
            SELECTED.put(id, row.getInt("rev"));
        }
        screen.rebuild();
    }

    /**
     * The selection panel (beside the queue, or above it in a small window): how many are ticked, tick all open ones
     * on the list or none, the status to close them with, an optional public reply, and «Close selected».
     */
    private Flex bulkPanel(float w) {
        Flex panel = Flex.column().gap(3).padding(Insets.of(3, 4, 3, 4));
        panel.sizing(Sizing.fixed(w), Sizing.content());
        panel.background(r -> Shapes.rect(0, 0, r.width(), r.height()).fill(PANEL).stroke(Stroke.of(LINE, 1)));
        float inner = w - 8;
        panel.item(text(tr("bulk.title"), TEXT, (int) inner));
        panel.item(text(SELECTED.isEmpty() ? tr("bulk.none") : tr("bulk.count", SELECTED.size(), ReportRules.MAX_BULK),
                DIM, (int) inner));
        List<Widget> picks = new java.util.ArrayList<>();
        Button all = small("gui.eden_ld.moderation.reports.bulk.all", 40, () -> {
            UiSounds.click();
            ListTag rows = data == null ? new ListTag() : data.getList("rows", Tag.TAG_COMPOUND);
            for (int i = 0; i < rows.size() && SELECTED.size() < ReportRules.MAX_BULK; i++) {
                CompoundTag row = rows.getCompound(i);
                if (!row.getBoolean("handled")) {
                    SELECTED.putIfAbsent(row.getLong("id"), row.getInt("rev"));
                }
            }
            screen.rebuild();
        });
        all.tooltip(tr("bulk.all.hint", ReportRules.MAX_BULK));
        picks.add(all);
        picks.add(small("gui.eden_ld.moderation.reports.bulk.clear", 40, () -> {
            UiSounds.click();
            SELECTED.clear();
            screen.rebuild();
        }));
        panel.item(ModerationScreen.wrapped(picks, inner, 4));
        Flex status = Flex.row().gap(4).alignItems(Align.CENTER);
        status.sizing(Sizing.fixed(inner), Sizing.content());
        status.item(text(tr("bulk.status"), DIM));
        status.item(new Dropdown<>(92, List.of(2, 3), bulkStatus, value -> tr("status." + value), value -> bulkStatus = value));
        panel.item(status);
        TextArea reply = new TextArea(inner, 30, bulkReply, value -> bulkReply = value);
        reply.id("mod/reports/bulk/reply");
        reply.size(inner, 30);
        reply.maxLength(ReportRules.MAX_REPLY);
        reply.hint(tr("bulk.reply_hint").getString());
        panel.item(reply);
        Flex actions = Flex.row().gap(4).alignItems(Align.CENTER);
        actions.sizing(Sizing.fixed(inner), Sizing.content());
        actions.item(PlayerTabs.spacer());
        Button close = small("gui.eden_ld.moderation.reports.bulk.close", 70, this::confirmBulk);
        close.tooltip(tr("bulk.close.hint"));
        close.enabled(!SELECTED.isEmpty());
        actions.item(close);
        panel.item(actions);
        return panel;
    }

    /** «Close N reports as Accepted?» (with how many have an open promise), then one request for them all. */
    private void confirmBulk() {
        if (SELECTED.isEmpty()) {
            return;
        }
        UiSounds.click();
        // Ticks are kept to open reports on the list (pruneSelection), so the rows cover every ticked one.
        int promised = 0;
        ListTag rows = data == null ? new ListTag() : data.getList("rows", Tag.TAG_COMPOUND);
        for (int i = 0; i < rows.size(); i++) {
            CompoundTag row = rows.getCompound(i);
            if (SELECTED.containsKey(row.getLong("id")) && row.getBoolean("promised")) {
                promised++;
            }
        }
        Flex dialog = Flex.column().gap(6).padding(Insets.of(8, 10, 8, 10));
        dialog.sizing(Sizing.fixed(260), Sizing.content());
        dialog.background(r -> Shapes.rect(0, 0, r.width(), r.height()).fill(PANEL).stroke(Stroke.of(LINE, 1)));
        dialog.item(text(tr("bulk.confirm", SELECTED.size(), tr("status." + bulkStatus)), TEXT, 240));
        if (!bulkReply.isBlank()) {
            dialog.item(text(tr("bulk.confirm_reply"), DIM, 240));
        }
        if (promised > 0) {
            dialog.item(text(tr("bulk.confirm_promises", promised), PROMISE_OPEN, 240));
        }
        Modal[] modal = new Modal[1];
        Flex buttons = Flex.row().gap(6).justify(Justify.END);
        buttons.sizing(Sizing.fill(), Sizing.content());
        buttons.item(new Button(90, 16, tr("bulk.confirm_button", SELECTED.size()), () -> {
            modal[0].close();
            CompoundTag args = new CompoundTag();
            args.putLongArray("ids", SELECTED.keySet().stream().mapToLong(Long::longValue).toArray());
            args.putIntArray("revs", SELECTED.values().stream().mapToInt(Integer::intValue).toArray());
            args.putInt("status", bulkStatus);
            args.putString("reply", bulkReply.strip());
            PlayerTabs.action(AdminTools.REPORTS, Util.NIL_UUID, "bulk_close", args);
            // Ticks and reply stay until the answer (onData): skipped reports keep them.
            bulkSent = true;
            screen.rebuild();
        }));
        buttons.item(new Button(60, 16, Component.translatable("gui.eden_ld.moderation.cancel"), () -> modal[0].close()));
        dialog.item(buttons);
        modal[0] = Modal.open(screen.canvas(), dialog);
        modal[0].closeOnClickOutside(true);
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
    /**
     * "Online staff: Ann (on duty), Bob, Cid (vanished)" (1.3.140): the server's list, on-duty first; vanished ones
     * come only to staff who may see them.
     */
    private TextNode staffLine(ListTag staff) {
        net.minecraft.network.chat.MutableComponent names = Component.empty();
        // One tooltip line per staff member: the line itself is cut with "…" once several are online.
        List<Component> tip = new java.util.ArrayList<>();
        for (int i = 0; i < staff.size(); i++) {
            CompoundTag entry = staff.getCompound(i);
            if (i > 0) {
                names.append(", ");
            }
            net.minecraft.network.chat.MutableComponent name = Component.literal(entry.getString("name"));
            if (entry.getBoolean("duty")) {
                name.append(" ").append(tr("staff.duty"));
            }
            if (entry.getBoolean("vanished")) {
                name.append(" ").append(tr("staff.vanished"));
            }
            names.append(name);
            tip.add(name);
        }
        Component line = staff.isEmpty() ? tr("staff.none") : tr("staff.online", names);
        TextNode node = TextNode.of(line).color(DIM).shadow(false).scale(0.8f).maxWidth((int) width).ellipsis(true);
        if (!tip.isEmpty()) {
            tip.add(0, tr("staff.online", staff.size()));
            node.tooltip(tip.toArray(Component[]::new));
        }
        return node;
    }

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
        return tr("state." + Math.max(1, Math.min(ReportRules.STATE_MERGED, state)));
    }

    private static int stateColor(CompoundTag row) {
        int state = row.getInt("state");
        if (state == ReportRules.STATE_MERGED) {
            return MERGED;
        }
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
            if (selecting) {
                // The tick box (1.3.141), at the left of the first line; closed reports get none.
                if (!row.getBoolean("handled")) {
                    boolean ticked = SELECTED.containsKey(row.getLong("id"));
                    add(Shapes.rect(4, 3, 8, 8).fill(ticked ? ACCENT : 0xFF17191C).stroke(Stroke.of(ticked ? ACCENT : DIM, 1)));
                    if (ticked) {
                        add(TextNode.of(Component.literal("✓")).at(5, 3).color(0xFF17191C).shadow(false).scale(0.8f));
                    }
                }
                rebuildText(font, 14);
                return;
            }
            rebuildText(font, 0);
        }

        /** The row's text, moved right by {@code indent} (the tick box). */
        private void rebuildText(net.minecraft.client.gui.Font font, float indent) {
            // Who took it, right-aligned on the first line: the second keeps clear of the pill.
            String assignee = row.getString("assignee");
            int assigneeWidth = 0;
            if (!assignee.isEmpty()) {
                Component taken = Component.literal("→ " + assignee);
                assigneeWidth = font.width(taken) + 6;
                add(TextNode.of(taken).at(width - 4, 3).align(TextNode.Align.RIGHT).color(DIM).shadow(false));
            }
            add(TextNode.of(Component.literal("#" + row.getLong("id") + "  ").append(label(row)))
                    .at(4 + indent, 3).maxWidth((int) (width - 8 - indent) - assigneeWidth).ellipsis(true).color(TEXT)
                    .shadow(false));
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
            // An open promise (1.3.139): ⏳ before the name, red once overdue.
            float whoX = 4;
            if (row.getBoolean("promised")) {
                Component mark = Component.literal("⏳");
                add(TextNode.of(mark).at(whoX, 13).color(row.getBoolean("overdue") ? PROMISE_LATE : PROMISE_OPEN)
                        .shadow(false).scale(0.8f));
                whoX += font.width(mark) * 0.8f + 2;
            }
            // As the old status label did: the name is cut before the age chip.
            add(TextNode.of(who).at(whoX, 13).maxWidth((int) (pillX - 6 - whoX - ageWidth)).ellipsis(true)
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
            if (selecting) {
                toggle(row);
                return;
            }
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
