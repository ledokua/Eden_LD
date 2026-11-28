package net.ledok.eden_ld.hub.moderation;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Merging duplicate reports (1.3.141, ReportRules): refusals, following merged reports, candidates and the block. */
class ReportMergeTest {

    private static final long NOW = 1_800_000_000_000L;
    private static final UUID ALICE = new UUID(1, 1), CARL = new UUID(1, 3), BOB = new UUID(1, 2);

    private static Report complaint(long id, UUID reporter, UUID target) {
        Report report = new Report(id, NOW, reporter, "R" + id, "eden_ld:complaint", "Bob", "Bob griefed my house",
                List.of("Reporter: R" + id + " @ minecraft:overworld 1 64 2"));
        report.target = target;
        report.targetName = "Bob";
        return report;
    }

    private static void merge(Report from, Report into) {
        from.status = Report.ACCEPTED;
        from.mergedInto = into.id;
        into.mergedFrom.add(from.id);
    }

    @Test
    void refusesItselfClosedAndPromised() {
        Report a = complaint(1, ALICE, BOB);
        Report b = complaint(2, CARL, BOB);
        assertEquals("merge_self", ReportRules.mergeRefusal(a, a));
        assertEquals("gone", ReportRules.mergeRefusal(a, null));
        assertNull(ReportRules.mergeRefusal(a, b));
        b.status = Report.REJECTED;
        assertEquals("merge_closed", ReportRules.mergeRefusal(a, b));
        b.status = Report.NEW;
        a.promise = new Report.Promise("items back", NOW, ALICE, "Evora", NOW);
        assertEquals("merge_promise", ReportRules.mergeRefusal(a, b));
    }

    @Test
    void aMergedReportLeadsToWhereItWent() {
        Report a = complaint(1, ALICE, BOB);
        Report b = complaint(2, CARL, BOB);
        Report c = complaint(3, CARL, BOB);
        merge(b, c);
        Map<Long, Report> all = Map.of(1L, a, 2L, b, 3L, c);
        assertSame(c, ReportRules.mergeRoot(b, all::get));
        assertEquals(ReportRules.STATE_MERGED, ReportRules.state(b));
        // A link to a pruned report goes nowhere.
        b.mergedInto = 99;
        assertNull(ReportRules.mergeRoot(b, all::get));
    }

    @Test
    void candidatesShareTheTargetOrTheReporter() {
        Report a = complaint(1, ALICE, BOB);
        Report sameTarget = complaint(2, CARL, BOB);
        Report sameReporter = complaint(3, ALICE, new UUID(9, 9));
        Report other = complaint(4, CARL, new UUID(9, 9));
        Report closed = complaint(5, CARL, BOB);
        closed.status = Report.ACCEPTED;
        List<Report> found = ReportRules.mergeCandidates(List.of(a, sameTarget, sameReporter, other, closed), a);
        assertEquals(List.of(sameReporter, sameTarget), found);
    }

    @Test
    void theBlockCarriesTextAndEvidence() {
        String block = ReportRules.mergeBlock(complaint(7, ALICE, BOB));
        assertTrue(block.startsWith("merge_block|7|R7|Bob griefed my house\n--\nReporter: "));
        Report.Message message = new Report.Message(NOW, "Evora", Report.SYSTEM, block);
        assertTrue(message.staffOnly());
        assertTrue(message.mergeBlock());
        assertEquals(false, message.bookkeeping());
    }

    @Test
    void theBlockCarriesTheThreadNoteAndEarlierBlocks() {
        Report a = complaint(1, ALICE, BOB);
        Report c = complaint(3, CARL, BOB);
        c.messages.add(new Report.Message(NOW, "R3", Report.PLAYER, "more proof here"));
        a.messages.add(new Report.Message(NOW, "", Report.SYSTEM, ReportRules.mergeBlock(c)));
        a.messages.add(new Report.Message(NOW, "R1", Report.PLAYER, "he did it again"));
        a.messages.add(new Report.Message(NOW, "Evora", Report.NOTE, "checked logs"));
        a.messages.add(new Report.Message(NOW, "Evora", Report.SYSTEM, "promise_set|Evora"));
        a.note = "repeat offender";
        String block = ReportRules.mergeBlock(a);
        assertTrue(block.contains("\n[R1] he did it again"));
        assertTrue(block.contains("\n✎ [Evora] checked logs"));
        assertTrue(block.contains("\n✎ repeat offender"));
        assertTrue(block.contains("\n#3 (R3):\nBob griefed my house"));
        assertTrue(block.contains("[R3] more proof here"));
        assertEquals(false, block.contains("promise_set"));
    }

    @Test
    void unmergeClearsBothLinks() {
        Report a = complaint(1, ALICE, BOB);
        Report b = complaint(2, CARL, BOB);
        merge(a, b);
        Map<Long, Report> all = Map.of(1L, a, 2L, b);
        a.status = Report.REVIEWING;
        assertSame(b, ReportRules.unmerge(a, all::get));
        assertEquals(0, a.mergedInto);
        assertTrue(b.mergedFrom.isEmpty());
        assertNull(ReportRules.unmerge(a, all::get));
        // Closed the normal way afterwards: closed, not merged; and b can now go into a without a loop.
        a.status = Report.ACCEPTED;
        assertEquals(ReportRules.STATE_CLOSED, ReportRules.state(a));
        a.status = Report.REVIEWING;
        merge(b, a);
        assertSame(a, ReportRules.mergeRoot(b, all::get));
    }

    @Test
    void evidenceSurvivesALongThread() {
        Report a = complaint(1, ALICE, BOB);
        for (int i = 0; i < 40; i++) {
            a.messages.add(new Report.Message(NOW, "R1", Report.PLAYER, "x".repeat(500)));
        }
        String block = ReportRules.mergeBlock(a);
        assertTrue(block.contains("\nReporter: R1 @ minecraft:overworld"));
    }

    @Test
    void blocksAreCountedAndOnePerReport() {
        Report a = complaint(1, ALICE, BOB);
        Report into = complaint(2, CARL, BOB);
        for (int i = 0; i < Report.MAX_MERGED; i++) {
            into.messages.add(new Report.Message(NOW, "", Report.SYSTEM, "merge_block|" + (100 + i) + "|R|t"));
        }
        assertEquals("merge_full", ReportRules.mergeRefusal(a, into));
        // Merging a report again whose block is already there replaces it, so it is allowed.
        into.messages.add(new Report.Message(NOW, "", Report.SYSTEM, "merge_block|1|R1|old"));
        into.messages.remove(0);
        assertNull(ReportRules.mergeRefusal(a, into));
    }

    @Test
    void pruneKeepsReportsMergedIntoAnOpenCase() {
        Report a = complaint(1, ALICE, BOB);
        Report x = complaint(2, CARL, BOB);
        Report y = complaint(3, CARL, BOB);
        Report old = complaint(4, CARL, BOB);
        old.status = Report.REJECTED;
        merge(a, x);
        merge(x, y);
        java.util.List<Report> all = new java.util.ArrayList<>(List.of(a, x, y, old));
        ReportRules.prune(all, NOW, 1);
        assertEquals(List.of(a, x, y), all);
        y.status = Report.ACCEPTED;
        ReportRules.prune(all, NOW, 1);
        assertEquals(List.of(y), all);
    }
}
