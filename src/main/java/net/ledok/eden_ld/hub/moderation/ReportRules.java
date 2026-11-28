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
            return STATE_CLOSED;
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
     */
    public static void prune(List<Report> reports, long now, int keep) {
        int excess = reports.size() - keep;
        if (excess <= 0) {
            return;
        }
        for (Iterator<Report> it = reports.iterator(); it.hasNext() && excess > 0; ) {
            Report report = it.next();
            if (report.handled() && now - report.time > HANDLED_AGE_MILLIS) {
                it.remove();
                excess--;
            }
        }
        for (Iterator<Report> it = reports.iterator(); it.hasNext() && excess > 0; ) {
            if (it.next().handled()) {
                it.remove();
                excess--;
            }
        }
    }
}
