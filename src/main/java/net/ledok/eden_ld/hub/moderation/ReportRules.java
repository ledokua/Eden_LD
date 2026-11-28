package net.ledok.eden_ld.hub.moderation;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * The rules of filing and keeping reports, apart from the game (tested): a few reports per player per ten minutes,
 * text and log cut to their caps rather than refused, and the newest {@link #KEEP} kept — old handled ones go first,
 * then other handled ones; open ones are never dropped (review finding 30), so new filings are refused instead once
 * too many are open ({@link #mayOpen}).
 */
public final class ReportRules {

    public static final int MAX_TEXT = 500;
    public static final int MAX_LOG_LINES = 200;
    public static final int MAX_LOG_LINE = 300;
    public static final int MAX_NOTE = 200;
    /** Staff's answer to the player. */
    public static final int MAX_REPLY = 500;
    /**
     * A suggestion's payload, in characters: NBT strings take at most 65,535 bytes of UTF-8, and Cyrillic is two
     * bytes a character.
     */
    public static final int MAX_PAYLOAD = 30_000;
    /** Category and reference: ids, not prose. */
    public static final int MAX_LABEL = 64;
    /** Reports one player may file within {@link #RATE_WINDOW_MILLIS}. */
    public static final int RATE_LIMIT = 5;
    public static final long RATE_WINDOW_MILLIS = 10 * 60_000L;
    /**
     * Reports kept at most; past that, handled ones older than {@link #HANDLED_AGE_MILLIS} drop first, then the oldest
     * handled ones. Open ones (new, being looked at) stay, so the store can go past this while that many are open.
     */
    public static final int KEEP = 2000;
    public static final long HANDLED_AGE_MILLIS = 90L * 24 * 60 * 60_000L;
    /**
     * Open reports at most: past this nothing more is filed (review finding 30). Players stop {@link #PLAYER_HEADROOM}
     * earlier, so other mods' filings (wager disputes, suggestions) still get through a player flood.
     */
    public static final int MAX_OPEN = KEEP;
    public static final int PLAYER_HEADROOM = 200;
    /** Open reports one player may have from the hub and {@code /report} (other mods' filings aren't counted against it). */
    public static final int MAX_OPEN_PER_REPORTER = 10;

    /** The longest search the Moderation window sends (an id, a name, a few words). */
    public static final int MAX_QUERY = 64;

    /**
     * Status filters of the Moderation window, as sent: to do (new and being looked at), each status, everything, and
     * (1.3.137) Mine (open ones the staff member took), Waiting (needs staff: open ones where the next word is staff's),
     * Waiting for player (open ones where staff spoke last) and Closed (accepted or rejected).
     */
    public static final int TO_DO = 0, ACCEPTED_ONLY = 1, REJECTED_ONLY = 2, ALL = 3, NEW_ONLY = 4, REVIEWING_ONLY = 5,
            MINE = 6, WAITING = 7, WAITING_PLAYER = 8, CLOSED = 9;
    /** Kind filters: everything, Eden's four kinds, other mods' reports and suggestions. */
    public static final int ANY_KIND = 0, KIND_BUG = 1, KIND_COMPLAINT = 2, KIND_IDEA = 3, KIND_OTHER = 4, KIND_MODS = 5;
    /**
     * Where a report stands, for the state pill (1.3.137), worked out from its status and thread: nobody has answered
     * yet, the reporter waits for staff, staff wait for the reporter, closed (accepted or rejected).
     */
    public static final int STATE_NEW = 0, STATE_WAITING_STAFF = 1, STATE_WAITING_PLAYER = 2, STATE_CLOSED = 3;
    /** Closed as a duplicate, merged into another report (1.3.141): a closed state of its own. */
    public static final int STATE_MERGED = 4;
    /** Reports one «Close selected» may close (1.3.141). */
    public static final int MAX_BULK = 50;
    /** Merge candidates the case offers (open reports about the same people). */
    public static final int MAX_MERGE_CANDIDATES = 8;
    /** A merged report's copied evidence: at most this many lines, and this many characters for the whole block. */
    public static final int MERGE_LOG_LINES = 40, MAX_MERGE_BLOCK = 8000;
    /** Merge links followed at most (a merged report into one merged later, …). */
    private static final int MAX_MERGE_HOPS = 16;

    /** Eden's own kinds, as {@code ReportDesk} names them (written out: ReportDesk needs the game to load). */
    private static final String BUG = "eden_ld:bug", COMPLAINT = "eden_ld:complaint", IDEA = "eden_ld:idea",
            OTHER = "eden_ld:other";
    private static final List<String> PLAYER_KINDS = List.of(BUG, COMPLAINT, IDEA, OTHER);

    private ReportRules() {
    }

    // ---------------------------------------------------------------- the Moderation window's view (1.3.137)

    /** The state pill: see {@link #STATE_NEW}. Notes and system lines don't count as anyone's word. */
    public static int state(Report report) {
        if (report.handled()) {
            return report.merged() ? STATE_MERGED : STATE_CLOSED;
        }
        boolean staffAnswered = !report.reply.isEmpty();
        int last = -1;
        for (Report.Message message : report.messages) {
            if (message.role() == Report.STAFF) {
                staffAnswered = true;
                last = Report.STAFF;
            } else if (message.role() == Report.PLAYER) {
                last = Report.PLAYER;
            }
        }
        if (last == Report.STAFF || (last == -1 && staffAnswered)) {
            return STATE_WAITING_PLAYER;
        }
        // Nobody on staff has said anything yet: new until someone takes it under review.
        return !staffAnswered && report.status == Report.NEW ? STATE_NEW : STATE_WAITING_STAFF;
    }

    /** Open, and the next move is staff's (new, or the reporter spoke last): the Waiting filter and the «2!» count. */
    public static boolean waiting(Report report) {
        int state = state(report);
        return state == STATE_NEW || state == STATE_WAITING_STAFF;
    }

    /** Whether the report passes a status filter; {@code me} is the staff member's name (Mine). */
    public static boolean matchesFilter(int filter, Report report, String me) {
        return switch (filter) {
            case TO_DO -> !report.handled();
            case ACCEPTED_ONLY -> report.status == Report.ACCEPTED;
            case REJECTED_ONLY -> report.status == Report.REJECTED;
            case NEW_ONLY -> report.status == Report.NEW;
            case REVIEWING_ONLY -> report.status == Report.REVIEWING;
            case MINE -> !report.handled() && !report.assignee.isEmpty() && report.assignee.equalsIgnoreCase(me);
            case WAITING -> !report.handled() && waiting(report);
            case WAITING_PLAYER -> state(report) == STATE_WAITING_PLAYER;
            case CLOSED -> report.handled();
            default -> true;
        };
    }

    public static boolean matchesKind(int kind, Report report) {
        return switch (kind) {
            case KIND_BUG -> report.category.equals(BUG);
            case KIND_COMPLAINT -> report.category.equals(COMPLAINT);
            case KIND_IDEA -> report.category.equals(IDEA);
            case KIND_OTHER -> report.category.equals(OTHER);
            case KIND_MODS -> !PLAYER_KINDS.contains(report.category);
            default -> true;
        };
    }

    /** The search as the server keeps it: trimmed, lower case, cut to {@link #MAX_QUERY}. */
    public static String query(String typed) {
        return clip(typed, MAX_QUERY).toLowerCase(Locale.ROOT);
    }

    /** The id a search names ("128" or "#128"), or -1. */
    static long idOf(String query) {
        String digits = query.startsWith("#") ? query.substring(1) : query;
        if (digits.isEmpty() || digits.length() > 18) {
            return -1;
        }
        for (int i = 0; i < digits.length(); i++) {
            if (digits.charAt(i) < '0' || digits.charAt(i) > '9') {
                return -1;
            }
        }
        return Long.parseLong(digits);
    }

    /**
     * Whether the report shows in the list (server-side search, 1.3.137). "#128" finds that report whatever the
     * filters say (staff jump to a case they were told about). Any other search keeps the filters and looks in the
     * reporter's and the target's names, the reference, the text and the thread; a bare number also finds that id.
     * {@code query} is already {@link #query normalized}.
     */
    public static boolean matches(int filter, int kind, String query, String me, Report report) {
        if (query.startsWith("#") && query.length() > 1) {
            return report.id == idOf(query);
        }
        if (!query.isEmpty() && report.id == idOf(query)) {
            return true;
        }
        return matchesFilter(filter, report, me) && matchesKind(kind, report) && (query.isEmpty() || contains(report, query));
    }

    private static boolean contains(Report report, String query) {
        if (has(report.reporterName, query) || has(report.targetName, query) || has(report.reference, query)
                || has(report.text, query)) {
            return true;
        }
        for (Report.Message message : report.messages) {
            if (has(message.text(), query)) {
                return true;
            }
        }
        return false;
    }

    private static boolean has(String value, String query) {
        return value != null && value.toLowerCase(Locale.ROOT).contains(query);
    }

    /**
     * The edit lock (1.3.137): a staff save made on rev {@code sent} of a report now at {@code report.rev} is stale and
     * refused, so nobody overwrites a change they haven't seen. A save without a rev ({@code hasRev} false: the
     * reporter's own actions, other mods' verdicts) is never stale.
     */
    public static boolean stale(Report report, boolean hasRev, int sent) {
        return staleBy(report, hasRev, sent, null) != null;
    }

    /**
     * The edit lock for a save by staff member {@code by}: who else changed the report since rev {@code sent}, or null
     * when the save is fresh. Changes {@code by} made themselves don't count: their second quick action (Take, then
     * Send before the first answer landed) still carries the rev from before the first one, and refusing it would
     * name themselves as the conflict. When the recent changes don't reach back to {@code sent} (an old rev, a rev from
     * the future, or a restart: the list is memory only), any difference is stale, as before.
     */
    @org.jetbrains.annotations.Nullable
    public static String staleBy(Report report, boolean hasRev, int sent, @org.jetbrains.annotations.Nullable String by) {
        if (!hasRev || sent == report.rev) {
            return null;
        }
        String last = report.changedBy.isEmpty() ? "?" : report.changedBy;
        int since = report.rev - sent;
        if (by == null || since < 0 || since > report.recentBy.size()) {
            return last;
        }
        Iterator<String> newest = report.recentBy.descendingIterator();
        for (int i = 0; i < since; i++) {
            String changer = newest.next();
            if (!changer.equals(by)) {
                return changer.isEmpty() ? "?" : changer;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- merging duplicates (1.3.141)

    /**
     * Where a merge into {@code into} really goes: a report that was merged itself is followed to the report it went
     * into, and so on, to the end of the chain (the "root"), so merges never form chains of closed reports. Null when a
     * link is gone (pruned) or the chain loops or runs too long.
     */
    @org.jetbrains.annotations.Nullable
    public static Report mergeRoot(Report into, java.util.function.LongFunction<Report> byId) {
        Report at = into;
        for (int hops = 0; at != null && at.merged(); hops++) {
            if (hops >= MAX_MERGE_HOPS) {
                return null;
            }
            at = byId.apply(at.mergedInto);
        }
        return at;
    }

    /**
     * Why {@code from} can't be merged into {@code into} (already followed to its {@link #mergeRoot root}): a lang key
     * suffix ({@code message.eden_ld.reports.<key>}), or null when it can. Not into itself, not into a closed report,
     * not a closed report or one with an open promise, and at most {@link Report#MAX_MERGED} into one.
     */
    @org.jetbrains.annotations.Nullable
    public static String mergeRefusal(Report from, @org.jetbrains.annotations.Nullable Report into) {
        if (into == null) {
            return "gone";
        }
        if (into.id == from.id) {
            return "merge_self";
        }
        if (from.handled()) {
            return "merge_source_closed";
        }
        if (from.openPromise()) {
            // A promise to this reporter would be left open on a closed report: keep or remove it first.
            return "merge_promise";
        }
        if (into.handled()) {
            return "merge_closed";
        }
        // Blocks are counted too: one left by a report that was opened again stays, and is replaced (not added) when
        // that report is merged here again (Reports.addMergeBlock), so a report never holds more than MAX_MERGED.
        if (into.mergedFrom.size() >= Report.MAX_MERGED
                || into.mergeBlocks() >= Report.MAX_MERGED && !into.hasMergeBlock(from.id)) {
            return "merge_full";
        }
        return null;
    }

    /**
     * Open reports {@code report} may be a duplicate of: about the same complaint target (by uuid, else by name) or from
     * the same reporter, newest first, at most {@link #MAX_MERGE_CANDIDATES}; none for a closed report.
     */
    public static List<Report> mergeCandidates(List<Report> reports, Report report) {
        List<Report> out = new ArrayList<>();
        if (report.handled()) {
            return out;
        }
        for (int i = reports.size() - 1; i >= 0 && out.size() < MAX_MERGE_CANDIDATES; i--) {
            Report other = reports.get(i);
            if (other.id != report.id && !other.handled() && sameTarget(report, other) != null) {
                out.add(other);
            }
        }
        return out;
    }

    /** How {@code other} relates to {@code report}: "target" (the same complaint target), "reporter", or null. */
    @org.jetbrains.annotations.Nullable
    public static String sameTarget(Report report, Report other) {
        if (report.target != null ? report.target.equals(other.target)
                : !report.targetName.isEmpty() && report.targetName.equalsIgnoreCase(other.targetName)) {
            return "target";
        }
        return report.reporter.equals(other.reporter) ? "reporter" : null;
    }

    /**
     * The staff-only block a merged report leaves in the one it went into: {@code merge_block|id|reporter|} and then its
     * text, a "--" line and the first {@link #MERGE_LOG_LINES} evidence lines (its own words and evidence come first, so
     * a long thread never pushes them out), then its conversation ({@code [name] text}; staff notes marked ✎), its staff
     * note, and the blocks of reports merged into it earlier ({@code #id (reporter):} and their lines), cut to
     * {@link #MAX_MERGE_BLOCK}. The block is a readable copy, not the only one: a merged report is kept from
     * {@link #prune} while the case it went into is still open, so its full thread and log stay reachable.
     */
    public static String mergeBlock(Report from) {
        StringBuilder body = new StringBuilder(from.text);
        if (!from.log.isEmpty()) {
            body.append("\n--");
            for (int i = 0; i < from.log.size() && i < MERGE_LOG_LINES; i++) {
                body.append('\n').append(from.log.get(i));
            }
            if (from.log.size() > MERGE_LOG_LINES) {
                body.append("\n… (+").append(from.log.size() - MERGE_LOG_LINES).append(")");
            }
            body.append("\n--");
        }
        for (Report.Message message : from.messages) {
            int role = message.role();
            if (role == Report.PLAYER || role == Report.STAFF || role == Report.NOTE) {
                body.append('\n').append(role == Report.NOTE ? "✎ " : "").append('[')
                        .append(message.author().isEmpty() ? "?" : message.author()).append("] ").append(message.text());
            }
        }
        if (!from.note.isEmpty()) {
            body.append("\n✎ ").append(from.note);
        }
        for (Report.Message message : from.messages) {
            if (message.mergeBlock()) {
                String[] parts = message.text().split("\\|", 4);
                body.append("\n#").append(parts.length > 1 ? parts[1] : "?").append(" (")
                        .append(parts.length > 2 ? parts[2] : "?").append("):");
                if (parts.length > 3) {
                    body.append('\n').append(parts[3]);
                }
            }
        }
        String head = Report.MERGE_BLOCK + from.id + "|" + from.reporterName.replace("|", "") + "|";
        return head + clip(body.toString(), MAX_MERGE_BLOCK);
    }

    /**
     * Undoes a merge when the merged report is opened again (review of 1.3.141): {@code from} no longer points anywhere
     * and the report it went into no longer lists it (its copied block stays there, as words kept with that case).
     * Returns the report it was merged into (null when none or pruned); {@code from.mergedInto} is 0 afterwards.
     */
    @org.jetbrains.annotations.Nullable
    public static Report unmerge(Report from, java.util.function.LongFunction<Report> byId) {
        if (from.mergedInto <= 0) {
            return null;
        }
        Report into = byId.apply(from.mergedInto);
        from.mergedInto = 0;
        if (into != null) {
            into.mergedFrom.remove(Long.valueOf(from.id));
        }
        return into;
    }

    /** Trimmed and cut to {@code max} characters (never splitting a surrogate pair); "" for null. */
    public static String clip(String value, int max) {
        if (value == null) {
            return "";
        }
        String text = value.strip();
        if (text.length() <= max) {
            return text;
        }
        int end = Character.isHighSurrogate(text.charAt(max - 1)) ? max - 1 : max;
        return text.substring(0, end);
    }

    /** The first {@link #MAX_LOG_LINES} lines, each cut to {@link #MAX_LOG_LINE} (only their line ends trimmed). */
    public static List<String> log(List<String> lines) {
        List<String> out = new ArrayList<>();
        if (lines == null) {
            return out;
        }
        for (String line : lines) {
            if (out.size() >= MAX_LOG_LINES) {
                break;
            }
            String value = line == null ? "" : line.stripTrailing();
            if (value.length() > MAX_LOG_LINE) {
                int end = Character.isHighSurrogate(value.charAt(MAX_LOG_LINE - 1)) ? MAX_LOG_LINE - 1 : MAX_LOG_LINE;
                value = value.substring(0, end);
            }
            out.add(value);
        }
        return out;
    }

    /** Whether {@code reporter} may file another report now ({@code reports} oldest first). */
    public static boolean mayFile(List<Report> reports, UUID reporter, long now) {
        int recent = 0;
        for (int i = reports.size() - 1; i >= 0; i--) {
            Report report = reports.get(i);
            if (report.time <= now - RATE_WINDOW_MILLIS) {
                // Oldest first: everything further back is older still.
                break;
            }
            if (report.reporter.equals(reporter) && ++recent >= RATE_LIMIT) {
                return false;
            }
        }
        return true;
    }

    /**
     * Whether one more report may be filed: {@code open} reports are open now, {@code openByReporter} of them the
     * reporter's own; {@code player} for the hub and {@code /report} (a lower total cap and the per-player cap).
     */
    public static boolean mayOpen(int open, int openByReporter, boolean player) {
        if (!player) {
            return open < MAX_OPEN;
        }
        return open < MAX_OPEN - PLAYER_HEADROOM && openByReporter < MAX_OPEN_PER_REPORTER;
    }

    /**
     * How many of {@code reports} are open (new or being looked at), filed by {@code reporter} and of one of
     * {@code kinds} (the kinds players file themselves). Other mods' filings in their name (recipe suggestions, wager
     * disputes) don't count, so they never use up a player's {@link #MAX_OPEN_PER_REPORTER} (review of 1.3.133).
     */
    public static int openBy(List<Report> reports, UUID reporter, java.util.Collection<String> kinds) {
        int open = 0;
        for (Report report : reports) {
            if (!report.handled() && report.reporter.equals(reporter) && kinds.contains(report.category)) {
                open++;
            }
        }
        return open;
    }

    /**
     * Drops reports past {@code keep} ({@code reports} oldest first): handled ones older than the age first, then the
     * oldest handled ones. Open ones are never dropped (review finding 30: a flood of filings used to push pending
     * complaints out, with their text, evidence and thread, and nobody was told); {@link #mayOpen} bounds them instead.
     * Nor is a merged report whose case (its {@link #mergeRoot root}) is still open: its thread and evidence belong to
     * that case until it closes.
     */
    public static void prune(List<Report> reports, long now, int keep) {
        int excess = reports.size() - keep;
        if (excess <= 0) {
            return;
        }
        java.util.Map<Long, Report> byId = new java.util.HashMap<>();
        for (Report report : reports) {
            byId.put(report.id, report);
        }
        for (Iterator<Report> it = reports.iterator(); it.hasNext() && excess > 0; ) {
            Report report = it.next();
            if (report.handled() && now - report.time > HANDLED_AGE_MILLIS && !caseOpen(report, byId::get)) {
                it.remove();
                excess--;
            }
        }
        for (Iterator<Report> it = reports.iterator(); it.hasNext() && excess > 0; ) {
            Report report = it.next();
            if (report.handled() && !caseOpen(report, byId::get)) {
                it.remove();
                excess--;
            }
        }
    }

    /** A merged report whose case (the end of its merge chain) is still open. */
    private static boolean caseOpen(Report report, java.util.function.LongFunction<Report> byId) {
        if (!report.merged()) {
            return false;
        }
        Report root = mergeRoot(report, byId);
        return root != null && !root.handled();
    }
}
