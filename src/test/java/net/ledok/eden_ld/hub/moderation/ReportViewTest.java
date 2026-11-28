package net.ledok.eden_ld.hub.moderation;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The Moderation window's report view (1.3.137, ReportRules): state pills, the Mine and Waiting filters, the server-side
 * search, and the edit lock that keeps two staff members from overwriting each other.
 */
class ReportViewTest {

    private static final long NOW = 1_800_000_000_000L;
    private static final UUID ALICE = new UUID(1, 1);

    private static Report report(long id, String category, String text) {
        return new Report(id, NOW, ALICE, "Alice", category, "", text, List.of());
    }

    private static Report complaint(long id) {
        Report report = report(id, "eden_ld:complaint", "Bob took my diamonds near spawn");
        report.targetName = "Bob";
        return report;
    }

    private static void say(Report report, int role, String text) {
        report.messages.add(new Report.Message(NOW, role == Report.PLAYER ? "Alice" : "Evora", role, text));
    }

    // ---------------------------------------------------------------- state pills

    @Test
    void anUntouchedReportIsNew() {
        assertEquals(ReportRules.STATE_NEW, ReportRules.state(report(1, "eden_ld:bug", "x")));
    }

    @Test
    void theLastWordDecidesWhoWaits() {
        Report report = report(1, "eden_ld:bug", "x");
        say(report, Report.STAFF, "Where exactly?");
        assertEquals(ReportRules.STATE_WAITING_PLAYER, ReportRules.state(report));
        say(report, Report.PLAYER, "At spawn");
        assertEquals(ReportRules.STATE_WAITING_STAFF, ReportRules.state(report));
        // A staff-only note is nobody's word to the player.
        say(report, Report.NOTE, "checking logs");
        assertEquals(ReportRules.STATE_WAITING_STAFF, ReportRules.state(report));
    }

    @Test
    void aFollowUpBeforeAnyAnswerIsStillNew() {
        Report report = report(1, "eden_ld:bug", "x");
        say(report, Report.PLAYER, "also this");
        assertEquals(ReportRules.STATE_NEW, ReportRules.state(report));
        report.status = Report.REVIEWING;
        assertEquals(ReportRules.STATE_WAITING_STAFF, ReportRules.state(report));
    }

    @Test
    void theOldSingleReplyCountsAsAnAnswer() {
        Report report = report(1, "eden_ld:bug", "x");
        report.status = Report.REVIEWING;
        report.reply = "Fixed next restart";
        assertEquals(ReportRules.STATE_WAITING_PLAYER, ReportRules.state(report));
    }

    @Test
    void handledIsClosedWhateverTheThread() {
        Report report = report(1, "eden_ld:bug", "x");
        say(report, Report.PLAYER, "hello?");
        report.status = Report.REJECTED;
        assertEquals(ReportRules.STATE_CLOSED, ReportRules.state(report));
        assertFalse(ReportRules.waiting(report));
    }

    // ---------------------------------------------------------------- filters

    @Test
    void theQueueStatesSplitOpenAndClosed() {
        Report report = report(1, "eden_ld:bug", "x");
        assertTrue(ReportRules.matchesFilter(ReportRules.WAITING, report, "Evora"));
        assertFalse(ReportRules.matchesFilter(ReportRules.WAITING_PLAYER, report, "Evora"));
        say(report, Report.STAFF, "Where exactly?");
        assertFalse(ReportRules.matchesFilter(ReportRules.WAITING, report, "Evora"));
        assertTrue(ReportRules.matchesFilter(ReportRules.WAITING_PLAYER, report, "Evora"));
        assertFalse(ReportRules.matchesFilter(ReportRules.CLOSED, report, "Evora"));
        report.status = Report.ACCEPTED;
        assertFalse(ReportRules.matchesFilter(ReportRules.WAITING_PLAYER, report, "Evora"));
        assertTrue(ReportRules.matchesFilter(ReportRules.CLOSED, report, "Evora"));
    }

    @Test
    void mineIsOpenReportsTakenByMe() {
        Report report = report(1, "eden_ld:bug", "x");
        assertFalse(ReportRules.matchesFilter(ReportRules.MINE, report, "Evora"));
        report.assignee = "Evora";
        assertTrue(ReportRules.matchesFilter(ReportRules.MINE, report, "evora"));
        assertFalse(ReportRules.matchesFilter(ReportRules.MINE, report, "LeDok"));
        report.status = Report.ACCEPTED;
        assertFalse(ReportRules.matchesFilter(ReportRules.MINE, report, "Evora"));
    }

    @Test
    void waitingLeavesOutReportsWaitingForThePlayer() {
        Report fresh = report(1, "eden_ld:bug", "x");
        Report answered = report(2, "eden_ld:bug", "x");
        say(answered, Report.STAFF, "Thanks!");
        assertTrue(ReportRules.matchesFilter(ReportRules.WAITING, fresh, "Evora"));
        assertFalse(ReportRules.matchesFilter(ReportRules.WAITING, answered, "Evora"));
        assertTrue(ReportRules.matchesFilter(ReportRules.TO_DO, answered, "Evora"));
    }

    // ---------------------------------------------------------------- search

    @Test
    void searchLooksInNamesReferenceTextAndThread() {
        Report report = complaint(5);
        say(report, Report.STAFF, "Checked the Ledger");
        String me = "Evora";
        assertTrue(ReportRules.matches(ReportRules.ALL, 0, ReportRules.query("alice"), me, report));
        assertTrue(ReportRules.matches(ReportRules.ALL, 0, ReportRules.query("BOB"), me, report));
        assertTrue(ReportRules.matches(ReportRules.ALL, 0, ReportRules.query("diamonds"), me, report));
        assertTrue(ReportRules.matches(ReportRules.ALL, 0, ReportRules.query("ledger"), me, report));
        assertFalse(ReportRules.matches(ReportRules.ALL, 0, ReportRules.query("netherite"), me, report));
    }

    @Test
    void aTextSearchKeepsTheFilters() {
        Report report = complaint(5);
        report.status = Report.ACCEPTED;
        assertFalse(ReportRules.matches(ReportRules.TO_DO, 0, ReportRules.query("bob"), "Evora", report));
        assertFalse(ReportRules.matches(ReportRules.ALL, ReportRules.KIND_BUG, ReportRules.query("bob"), "Evora", report));
    }

    @Test
    void hashIdFindsThatReportWhateverTheFilters() {
        Report report = complaint(128);
        report.status = Report.ACCEPTED;
        assertTrue(ReportRules.matches(ReportRules.TO_DO, ReportRules.KIND_BUG, ReportRules.query(" #128 "), "Evora", report));
        assertFalse(ReportRules.matches(ReportRules.ALL, 0, ReportRules.query("#12"), "Evora", report));
        // A bare number finds the id too, and otherwise searches text.
        assertTrue(ReportRules.matches(ReportRules.TO_DO, 0, ReportRules.query("128"), "Evora", report));
        assertFalse(ReportRules.matches(ReportRules.ALL, 0, ReportRules.query("#abc"), "Evora", report));
    }

    @Test
    void anEmptySearchIsJustTheFilters() {
        Report report = report(1, "duels_ld:wager", "x");
        assertTrue(ReportRules.matches(ReportRules.TO_DO, ReportRules.KIND_MODS, ReportRules.query("  "), "Evora", report));
        assertFalse(ReportRules.matches(ReportRules.TO_DO, ReportRules.KIND_BUG, ReportRules.query(""), "Evora", report));
    }

    @Test
    void theSearchIsCutToItsCap() {
        assertEquals(ReportRules.MAX_QUERY, ReportRules.query("x".repeat(200)).length());
    }

    // ---------------------------------------------------------------- the edit lock

    @Test
    void aSaveOnTheCurrentRevGoesThrough() {
        Report report = report(1, "eden_ld:bug", "x");
        assertFalse(ReportRules.stale(report, true, 0), "old reports start at rev 0, a valid rev");
        report.rev = 3;
        assertFalse(ReportRules.stale(report, true, 3));
    }

    @Test
    void aSaveOnAnOlderRevIsRefused() {
        Report report = report(1, "eden_ld:bug", "x");
        int loaded = report.rev;
        // Another staff member saves first.
        report.rev++;
        report.changedBy = "Evora";
        assertTrue(ReportRules.stale(report, true, loaded));
        // A rev from the future (a client confused by a restart) is refused too, not taken as newer.
        assertTrue(ReportRules.stale(report, true, report.rev + 1));
    }

    @Test
    void anAdminsOwnEarlierChangeDoesNotRefuseTheirNextOne() {
        Report report = report(1, "eden_ld:bug", "x");
        int loaded = report.rev;
        // Evora takes it, then sends a reply before the answer with the new rev arrived.
        change(report, "Evora");
        assertNull(ReportRules.staleBy(report, true, loaded, "Evora"));
        change(report, "Evora");
        assertNull(ReportRules.staleBy(report, true, loaded, "Evora"));
        // Somebody else in between is still a conflict, and is the one named.
        change(report, "Kyrin");
        change(report, "Evora");
        assertEquals("Kyrin", ReportRules.staleBy(report, true, loaded, "Evora"));
        assertEquals("Evora", ReportRules.staleBy(report, true, loaded, "Kyrin"));
        // A rev older than the remembered changes (or after a restart) is refused, as before.
        Report fresh = report(2, "eden_ld:bug", "x");
        fresh.rev = 5;
        fresh.changedBy = "Evora";
        assertEquals("Evora", ReportRules.staleBy(fresh, true, 4, "Evora"));
    }

    private static void change(Report report, String by) {
        report.rev++;
        report.changedBy = by;
        report.recentBy.addLast(by);
    }

    @Test
    void aChangeWithoutARevIsNeverStale() {
        Report report = report(1, "eden_ld:bug", "x");
        report.rev = 7;
        assertFalse(ReportRules.stale(report, false, 0));
    }
}
