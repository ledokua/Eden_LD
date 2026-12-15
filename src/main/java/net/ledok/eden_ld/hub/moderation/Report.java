package net.ledok.eden_ld.hub.moderation;

import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;

/**
 * Something a player sent staff (Moderation → Reports; the player's hub tab «Звернення»): a bug, a complaint about a
 * player, an idea, anything else, or another mod's report or suggestion. Plain Java, kept by {@link Reports};
 * {@code time} and {@code statusAt} are epoch millis.
 */
public final class Report {

    /** Statuses, as stored and sent: new, being looked at, accepted, rejected. The last two count as handled. */
    public static final int NEW = 0, REVIEWING = 1, ACCEPTED = 2, REJECTED = 3;

    final long id;
    final long time;
    final UUID reporter;
    final String reporterName;
    /**
     * What it's about: Eden's own kinds ({@link ReportDesk#BUG}, {@code COMPLAINT}, {@code IDEA}, {@code OTHER}) or a
     * mod's, e.g. {@code duels_ld:wager}, {@code codex_ld:entry}; {@code reference} the filer's own id in it.
     */
    final String category;
    final String reference;
    /** The reporter's first text; they may replace it while nobody on staff has touched the case (1.3.172). */
    String text;
    /** When the reporter last replaced {@link #text} (0: never). */
    long editedAt;
    /** Evidence and the filing mod's details, for staff only; an edit adds the text it replaced. */
    List<String> log;
    int status = NEW;
    /** Who last set the status, and when. */
    String handledBy = "";
    long handledAt;
    /** Staff's own note (never shown to the player). */
    String note = "";
    /** Staff's answer to the player (shown in their tab and mailed). */
    String reply = "";
    /** A complaint's player. */
    @Nullable
    UUID target;
    String targetName = "";
    /** A suggestion's proposed content, opaque to Eden (the owning mod's editor reads it). */
    String payload = "";
    /**
     * The conversation after the first text (1.3.93): the reporter's follow-ups, staff replies, staff-only notes and
     * system lines, oldest first.
     */
    final List<Message> messages = new java.util.ArrayList<>();
    /** The staff member who took it ("Взяти собі"); "" for nobody. */
    String assignee = "";
    /** When the reporter last opened the thread (staff replies after this are unread for them). */
    long readAt;
    /**
     * The edit lock (1.3.137): raised by every change staff or the reporter make (status, reply, thread, taken). A staff
     * save carries the rev it was made on, and a different one is refused ({@link ReportRules#stale}), so two staff
     * members can't overwrite each other unseen. Reports from before 1.3.137 start at 0, a valid rev like any other.
     */
    int rev;
    /** Who made the change that raised {@link #rev} last (named in the refusal; a push skips their own changes). */
    String changedBy = "";
    /**
     * Who made each of the last few changes, oldest first: the last entry raised the rev to {@link #rev}, the one
     * before it to rev - 1, and so on (memory only, at most {@link #RECENT_CHANGES}). The edit lock uses it so a staff
     * member's own quick second action isn't refused because of their first one ({@link ReportRules#staleBy}).
     */
    final java.util.ArrayDeque<String> recentBy = new java.util.ArrayDeque<>();
    static final int RECENT_CHANGES = 16;

    /**
     * What staff promised the reporter (1.3.139, «Обіцяно»): a few words, by when, who promised it, the staff mail that
     * keeps it ({@link #mailId}, 0 for none yet), and whether it was kept. Null for none (reports from before 1.3.139).
     */
    @Nullable
    Promise promise;
    /** Staff mail sent from this report («Нагородити», 1.3.139), oldest first; empty for none. */
    final List<LinkedMail> mails = new java.util.ArrayList<>();
    static final int MAX_MAILS = 20;

    /** A promise; {@code due} epoch millis (the end of the promised day), {@code doneAt} 0 while open. */
    static final class Promise {
        String text;
        long due;
        UUID by;
        String byName;
        long setAt;
        long mailId;
        boolean done;
        long doneAt;

        Promise(String text, long due, UUID by, String byName, long setAt) {
            this.text = text;
            this.due = due;
            this.by = by;
            this.byName = byName;
            this.setAt = setAt;
        }

        boolean open() {
            return !done;
        }
    }

    /**
     * A staff mail sent from the report: its Economy_LD id, when and by whom, and what Economy_LD last said of it for
     * the reporter ({@code read}, {@code claimed}; {@code gone} when it's no longer in their mailbox: recalled, expired
     * or deleted). The states are refreshed when staff open the case and when the reporter opens or claims mail.
     */
    static final class LinkedMail {
        final long id;
        final long sentAt;
        final String by;
        boolean read;
        boolean claimed;
        boolean gone;

        LinkedMail(long id, long sentAt, String by) {
            this.id = id;
            this.sentAt = sentAt;
            this.by = by;
        }
    }

    /**
     * Duplicates (1.3.141, «Об'єднати з…»): the report this one was merged into (0 for none; a merged report is closed),
     * and the reports merged into this one, oldest first (at most {@link #MAX_MERGED}).
     */
    long mergedInto;
    final List<Long> mergedFrom = new java.util.ArrayList<>();
    static final int MAX_MERGED = 20;

    /** Closed as a duplicate of another report. */
    boolean merged() {
        return mergedInto > 0 && handled();
    }

    /** An open (not kept yet) promise. */
    boolean openPromise() {
        return promise != null && promise.open();
    }

    /** Message roles: the reporter, staff (shown to the player), a staff-only note, a system line. */
    public static final int PLAYER = 0, STAFF = 1, NOTE = 2, SYSTEM = 3;

    /**
     * System lines about promises and linked mail (1.3.139) are staff's own bookkeeping: the reporter's tab never shows
     * them. Their text is a lang key suffix with {@code |}-separated arguments ({@code mail_sent|57}).
     */
    static final String PROMISE_LINE = "promise_", MAIL_LINE = "mail_";
    /** Punishments issued or changed from the report (1.3.139): staff only as well. */
    static final String PUNISH_LINE = "punish_";
    /**
     * Merges (1.3.141), staff only: {@code merge_into|N} in the merged report, and in the one it went into
     * {@code merge_block|a|reporter|text and evidence} — the merged report's words kept with the case. A block is neither
     * conversation nor bookkeeping: it is never dropped, one per merged report (merging it again replaces it), and
     * {@link #MAX_MERGED} bounds how many a report holds.
     */
    static final String MERGE_LINE = "merge_", MERGE_BLOCK = "merge_block|";

    /** One message of the thread. */
    record Message(long time, String author, int role, String text) {
        /** Seen by staff only: notes, and the promise, mail and punishment system lines. */
        boolean staffOnly() {
            return role == NOTE || role == SYSTEM && (text.startsWith(PROMISE_LINE) || text.startsWith(MAIL_LINE)
                    || text.startsWith(PUNISH_LINE) || text.startsWith(MERGE_LINE));
        }

        /** A staff-only system line (promise, mail, punishment): kept apart from the conversation's message cap. */
        boolean bookkeeping() {
            return role == SYSTEM && staffOnly() && !mergeBlock();
        }

        /** A merged report's copied words ({@link #MERGE_BLOCK}). */
        boolean mergeBlock() {
            return role == SYSTEM && text.startsWith(MERGE_BLOCK);
        }
    }

    /** How many merge blocks ({@link #MERGE_BLOCK}) the thread holds. */
    int mergeBlocks() {
        int count = 0;
        for (Message message : messages) {
            if (message.mergeBlock()) {
                count++;
            }
        }
        return count;
    }

    /** Whether the thread holds the merge block of report {@code from}. */
    boolean hasMergeBlock(long from) {
        String head = MERGE_BLOCK + from + "|";
        for (Message message : messages) {
            if (message.mergeBlock() && message.text().startsWith(head)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Messages that count toward the thread's cap: everything but the {@link Message#bookkeeping} lines, which the
     * reporter never sees and which have their own cap ({@code Reports.addBookkeeping}).
     */
    int conversationSize() {
        int size = 0;
        for (Message message : messages) {
            if (!message.bookkeeping() && !message.mergeBlock()) {
                size++;
            }
        }
        return size;
    }

    /** The newest staff reply (what the player last heard), or "". */
    String lastReply() {
        for (int i = messages.size() - 1; i >= 0; i--) {
            if (messages.get(i).role() == STAFF) {
                return messages.get(i).text();
            }
        }
        return reply;
    }

    /** Staff replies the reporter hasn't seen yet. */
    boolean unreadForPlayer() {
        for (Message message : messages) {
            if (message.role() == STAFF && message.time() > readAt) {
                return true;
            }
        }
        return false;
    }

    /** The last word is the reporter's (they wait for staff). */
    boolean waitingForStaff() {
        for (int i = messages.size() - 1; i >= 0; i--) {
            int role = messages.get(i).role();
            if (role == PLAYER) {
                return true;
            }
            if (role == STAFF) {
                return false;
            }
        }
        return false;
    }

    Report(long id, long time, UUID reporter, String reporterName, String category, String reference, String text,
           List<String> log) {
        this.id = id;
        this.time = time;
        this.reporter = reporter;
        this.reporterName = reporterName;
        this.category = category;
        this.reference = reference;
        this.text = text;
        this.log = List.copyOf(log);
    }

    public long id() {
        return id;
    }

    public long time() {
        return time;
    }

    public UUID reporter() {
        return reporter;
    }

    public int status() {
        return status;
    }

    public int rev() {
        return rev;
    }

    /** Accepted or rejected: nothing left for staff to do. */
    /**
     * Whether the reporter may still replace their first text (1.3.172, player idea #47): the case is new, nobody took
     * it, staff haven't answered (no reply, no staff message) and it isn't handled.
     */
    boolean editableByReporter() {
        if (status != NEW || !assignee.isEmpty() || !reply.isEmpty()) {
            return false;
        }
        for (Message message : messages) {
            if (message.role() == STAFF) {
                return false;
            }
        }
        return true;
    }

    public boolean handled() {
        return status >= ACCEPTED;
    }

    static int validStatus(int status) {
        return Math.max(NEW, Math.min(REJECTED, status));
    }
}
