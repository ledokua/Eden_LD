package net.ledok.eden_ld.hub.moderation;

import net.ledok.eden_ld.EdenData;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

/**
 * Every player report (Moderation → Reports), oldest first. Pruned to {@link ReportRules#KEEP} by dropping handled
 * ones only: open ones are never dropped (review finding 30), so while many are open the store can hold more, up to
 * {@link ReportRules#MAX_OPEN} open ones (past that, filings are refused). Kept in {@code data/eden_ld/reports.dat}.
 * Server thread.
 */
public final class Reports extends SavedData {

    private static final Factory<Reports> FACTORY = new Factory<>(Reports::new, Reports::load, null);

    private final List<Report> reports = new ArrayList<>();
    private long nextId = 1;

    public static Reports get(MinecraftServer server) {
        return EdenData.get(server, FACTORY, "reports");
    }

    /** Files a report (already checked and cut to the caps); returns it. */
    Report add(UUID reporter, String reporterName, String category, String reference, String text, List<String> log,
               long now) {
        Report report = new Report(nextId++, now, reporter, reporterName, category, reference, text, log);
        reports.add(report);
        ReportRules.prune(reports, now, ReportRules.KEEP);
        setDirty();
        return report;
    }

    boolean mayFile(UUID reporter, long now) {
        return ReportRules.mayFile(reports, reporter, now);
    }

    /** Oldest first, read-only. */
    List<Report> all() {
        return Collections.unmodifiableList(reports);
    }

    @Nullable
    Report byId(long id) {
        for (Report report : reports) {
            if (report.id == id) {
                return report;
            }
        }
        return null;
    }

    int openCount() {
        int open = 0;
        for (Report report : reports) {
            if (!report.handled()) {
                open++;
            }
        }
        return open;
    }

    /** Sets the status (by {@code by}); false when it was already that. */
    boolean setStatus(Report report, int status, String by, long now) {
        int valid = Report.validStatus(status);
        if (report.status == valid) {
            return false;
        }
        report.status = valid;
        report.handledBy = by;
        report.handledAt = now;
        if (!report.handled() && report.mergedInto > 0) {
            // Opened again after a merge (review of 1.3.141): the merge is undone both ways, so the report never shows
            // as merged once closed the normal way, and no merge can loop back through it.
            long was = report.mergedInto;
            Report into = ReportRules.unmerge(report, this::byId);
            addBookkeeping(report, new Report.Message(now, by, Report.SYSTEM, "merge_undone|" + was),
                    ReportDesk.MAX_BOOKKEEPING);
            if (into != null) {
                addBookkeeping(into, new Report.Message(now, by, Report.SYSTEM, "merge_left|" + report.id),
                        ReportDesk.MAX_BOOKKEEPING);
                ReportDesk.touchedElsewhere(this, into, by);
            }
        }
        setDirty();
        return true;
    }

    void setNote(Report report, String note) {
        if (!report.note.equals(note)) {
            report.note = note;
            setDirty();
        }
    }

    /** Staff's answer to the player; false when unchanged. */
    boolean setReply(Report report, String reply) {
        if (report.reply.equals(reply)) {
            return false;
        }
        report.reply = reply;
        setDirty();
        return true;
    }

    /** Adds the complaint target and the suggestion payload to a just-filed report. */
    void details(Report report, @Nullable UUID target, String targetName, String payload) {
        report.target = target;
        report.targetName = targetName;
        report.payload = payload;
        setDirty();
    }

    /** The reporter replaced their first text (1.3.172): the old one goes into the staff-only log. */
    void editText(Report report, String text, String oldLine, long now) {
        java.util.List<String> log = new ArrayList<>(report.log);
        log.add(oldLine);
        report.log = java.util.List.copyOf(log);
        report.text = text;
        report.editedAt = now;
        setDirty();
    }

    void addMessage(Report report, Report.Message message) {
        report.messages.add(message);
        setDirty();
    }

    /**
     * Adds report {@code from}'s merge block ({@link Report#MERGE_BLOCK}) to {@code into}'s thread, replacing the one an
     * earlier merge of it left (it was opened again and merged again), so blocks never pile up per report.
     */
    void addMergeBlock(Report into, long from, Report.Message message) {
        String head = Report.MERGE_BLOCK + from + "|";
        for (int i = 0; i < into.messages.size(); i++) {
            Report.Message m = into.messages.get(i);
            if (m.mergeBlock() && m.text().startsWith(head)) {
                into.messages.remove(i);
                break;
            }
        }
        into.messages.add(message);
        setDirty();
    }

    /**
     * Adds a staff-only bookkeeping line ({@link Report.Message#bookkeeping}); at {@code max} of them, the oldest one is
     * dropped first, so repeated promise edits, mails and punishments never grow the thread without limit.
     */
    void addBookkeeping(Report report, Report.Message message, int max) {
        int count = 0;
        for (Report.Message m : report.messages) {
            if (m.bookkeeping()) {
                count++;
            }
        }
        for (var it = report.messages.iterator(); count >= max && it.hasNext(); ) {
            if (it.next().bookkeeping()) {
                it.remove();
                count--;
            }
        }
        report.messages.add(message);
        setDirty();
    }

    /** Sets, replaces or (null) removes the promise (1.3.139). */
    void setPromise(Report report, @Nullable Report.Promise promise) {
        report.promise = promise;
        setDirty();
    }

    /** Marks the promise kept. */
    void promiseDone(Report report, long now) {
        if (report.promise != null && !report.promise.done) {
            report.promise.done = true;
            report.promise.doneAt = now;
            setDirty();
        }
    }

    /** A staff mail sent from the report; links it to an open promise that has none yet. */
    void addMail(Report report, Report.LinkedMail mail) {
        report.mails.add(mail);
        while (report.mails.size() > Report.MAX_MAILS) {
            report.mails.remove(0);
        }
        if (report.openPromise() && report.promise.mailId == 0) {
            report.promise.mailId = mail.id;
        }
        setDirty();
    }

    /** Stored changes of a linked mail's state (Economy_LD's answer). */
    void mailsChanged() {
        setDirty();
    }

    /**
     * Links a merge (1.3.141): {@code from} now points at {@code into}, and {@code into} lists it. The status, the
     * thread lines and the edit lock are the caller's ({@code ReportDesk}).
     */
    void linkMerge(Report from, Report into) {
        from.mergedInto = into.id;
        if (!into.mergedFrom.contains(from.id)) {
            into.mergedFrom.add(from.id);
        }
        setDirty();
    }

    void setAssignee(Report report, String assignee) {
        report.assignee = assignee;
        setDirty();
    }

    /**
     * A change staff should see (1.3.137): raises the report's {@link Report#rev} (the edit lock) and names who made it.
     * Every staff-visible mutation goes through here once, after its fields changed; reading ({@link #markRead}) does not.
     */
    void touch(Report report, String by) {
        report.rev++;
        report.changedBy = by == null ? "" : by;
        report.recentBy.addLast(report.changedBy);
        while (report.recentBy.size() > Report.RECENT_CHANGES) {
            report.recentBy.removeFirst();
        }
        setDirty();
    }

    /** An old complaint's player, found by name after the fact (reports from before the target was stored). */
    void backfillTarget(Report report, UUID target) {
        if (report.target == null) {
            report.target = target;
            setDirty();
        }
    }

    /** {to do, waiting for staff} right now: the Moderation sidebar, the hub tab and the landing rule. */
    int[] counts() {
        int open = 0;
        int waiting = 0;
        for (Report report : reports) {
            if (!report.handled()) {
                open++;
                if (ReportRules.waiting(report)) {
                    waiting++;
                }
            }
        }
        return new int[]{open, waiting};
    }

    void markRead(Report report, long now) {
        report.readAt = now;
        setDirty();
    }

    /** Everything {@code reporter} filed, newest first. */
    List<Report> byReporter(UUID reporter, int max) {
        List<Report> mine = new ArrayList<>();
        for (int i = reports.size() - 1; i >= 0 && mine.size() < max; i--) {
            if (reports.get(i).reporter.equals(reporter)) {
                mine.add(reports.get(i));
            }
        }
        return mine;
    }

    /** Whether {@code reporter} has an unhandled report of {@code category} about {@code reference}. */
    boolean hasOpen(UUID reporter, String category, String reference) {
        for (Report report : reports) {
            if (!report.handled() && report.reporter.equals(reporter) && report.category.equals(category)
                    && report.reference.equals(reference)) {
                return true;
            }
        }
        return false;
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putLong("next_id", nextId);
        ListTag list = new ListTag();
        for (Report report : reports) {
            CompoundTag r = new CompoundTag();
            r.putLong("id", report.id);
            r.putLong("time", report.time);
            r.putUUID("reporter", report.reporter);
            r.putString("reporter_name", report.reporterName);
            r.putString("category", report.category);
            r.putString("reference", report.reference);
            r.putString("text", report.text);
            if (report.editedAt > 0) {
                r.putLong("edited_at", report.editedAt);
            }
            ListTag log = new ListTag();
            report.log.forEach(line -> log.add(StringTag.valueOf(line)));
            r.put("log", log);
            r.putInt("status", report.status);
            if (!report.handledBy.isEmpty()) {
                r.putString("handled_by", report.handledBy);
                r.putLong("handled_at", report.handledAt);
            }
            if (!report.note.isEmpty()) {
                r.putString("note", report.note);
            }
            if (!report.reply.isEmpty()) {
                r.putString("reply", report.reply);
            }
            if (report.target != null) {
                r.putUUID("target", report.target);
                r.putString("target_name", report.targetName);
            }
            if (!report.payload.isEmpty()) {
                r.putString("payload", report.payload);
            }
            if (!report.messages.isEmpty()) {
                ListTag messages = new ListTag();
                for (Report.Message message : report.messages) {
                    CompoundTag m = new CompoundTag();
                    m.putLong("time", message.time());
                    m.putString("author", message.author());
                    m.putInt("role", message.role());
                    m.putString("text", message.text());
                    messages.add(m);
                }
                r.put("messages", messages);
            }
            if (!report.assignee.isEmpty()) {
                r.putString("assignee", report.assignee);
            }
            if (report.readAt > 0) {
                r.putLong("read_at", report.readAt);
            }
            if (report.rev != 0) {
                r.putInt("rev", report.rev);
                r.putString("changed_by", report.changedBy);
            }
            if (report.promise != null) {
                Report.Promise promise = report.promise;
                CompoundTag p = new CompoundTag();
                p.putString("text", promise.text);
                p.putLong("due", promise.due);
                p.putUUID("by", promise.by);
                p.putString("by_name", promise.byName);
                p.putLong("set_at", promise.setAt);
                if (promise.mailId != 0) {
                    p.putLong("mail_id", promise.mailId);
                }
                if (promise.done) {
                    p.putBoolean("done", true);
                    p.putLong("done_at", promise.doneAt);
                }
                r.put("promise", p);
            }
            if (report.mergedInto > 0) {
                r.putLong("merged_into", report.mergedInto);
            }
            if (!report.mergedFrom.isEmpty()) {
                r.putLongArray("merged_from", report.mergedFrom.stream().mapToLong(Long::longValue).toArray());
            }
            if (!report.mails.isEmpty()) {
                ListTag mails = new ListTag();
                for (Report.LinkedMail mail : report.mails) {
                    CompoundTag m = new CompoundTag();
                    m.putLong("id", mail.id);
                    m.putLong("sent_at", mail.sentAt);
                    m.putString("by", mail.by);
                    m.putBoolean("read", mail.read);
                    m.putBoolean("claimed", mail.claimed);
                    m.putBoolean("gone", mail.gone);
                    mails.add(m);
                }
                r.put("mails", mails);
            }
            list.add(r);
        }
        tag.put("reports", list);
        return tag;
    }

    private static Reports load(CompoundTag tag, HolderLookup.Provider registries) {
        Reports data = new Reports();
        ListTag list = tag.getList("reports", Tag.TAG_COMPOUND);
        long highest = 0;
        for (int i = 0; i < list.size(); i++) {
            CompoundTag r = list.getCompound(i);
            if (!r.hasUUID("reporter")) {
                continue;
            }
            List<String> log = new ArrayList<>();
            ListTag lines = r.getList("log", Tag.TAG_STRING);
            for (int j = 0; j < lines.size(); j++) {
                log.add(lines.getString(j));
            }
            Report report = new Report(r.getLong("id"), r.getLong("time"), r.getUUID("reporter"),
                    r.getString("reporter_name"), r.getString("category"), r.getString("reference"), r.getString("text"), log);
            // Before statuses: handled meant done (accepted).
            report.status = r.contains("status") ? Report.validStatus(r.getInt("status"))
                    : r.getBoolean("handled") ? Report.ACCEPTED : Report.NEW;
            report.editedAt = r.getLong("edited_at");
            report.handledBy = r.getString("handled_by");
            report.handledAt = r.getLong("handled_at");
            report.note = r.getString("note");
            report.reply = r.getString("reply");
            if (r.hasUUID("target")) {
                report.target = r.getUUID("target");
                report.targetName = r.getString("target_name");
            }
            report.payload = r.getString("payload");
            ListTag messages = r.getList("messages", Tag.TAG_COMPOUND);
            for (int j = 0; j < messages.size(); j++) {
                CompoundTag m = messages.getCompound(j);
                report.messages.add(new Report.Message(m.getLong("time"), m.getString("author"), m.getInt("role"),
                        m.getString("text")));
            }
            report.assignee = r.getString("assignee");
            report.readAt = r.getLong("read_at");
            report.rev = r.getInt("rev");
            report.changedBy = r.getString("changed_by");
            // 1.3.139: absent on older reports (no promise, no linked mail).
            if (r.contains("promise", Tag.TAG_COMPOUND)) {
                CompoundTag p = r.getCompound("promise");
                if (p.hasUUID("by")) {
                    Report.Promise promise = new Report.Promise(p.getString("text"), p.getLong("due"), p.getUUID("by"),
                            p.getString("by_name"), p.getLong("set_at"));
                    promise.mailId = p.getLong("mail_id");
                    promise.done = p.getBoolean("done");
                    promise.doneAt = p.getLong("done_at");
                    report.promise = promise;
                }
            }
            // 1.3.141: absent on reports never merged.
            report.mergedInto = r.getLong("merged_into");
            for (long from : r.getLongArray("merged_from")) {
                report.mergedFrom.add(from);
            }
            ListTag mails = r.getList("mails", Tag.TAG_COMPOUND);
            for (int j = 0; j < mails.size(); j++) {
                CompoundTag m = mails.getCompound(j);
                Report.LinkedMail mail = new Report.LinkedMail(m.getLong("id"), m.getLong("sent_at"), m.getString("by"));
                mail.read = m.getBoolean("read");
                mail.claimed = m.getBoolean("claimed");
                mail.gone = m.getBoolean("gone");
                report.mails.add(mail);
            }
            data.reports.add(report);
            highest = Math.max(highest, report.id);
        }
        data.nextId = Math.max(tag.getLong("next_id"), highest + 1);
        return data;
    }
}
