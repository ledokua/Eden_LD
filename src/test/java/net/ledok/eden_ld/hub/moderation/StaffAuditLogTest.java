package net.ledok.eden_ld.hub.moderation;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The staff audit's line format, monthly files and the in-memory ring. */
class StaffAuditLogTest {

    private static final UUID STAFF = UUID.fromString("0f3c1a2b-0000-4000-8000-000000000001");
    private static final UUID OTHER = UUID.fromString("0f3c1a2b-0000-4000-8000-000000000002");
    private static final UUID TARGET = UUID.fromString("0f3c1a2b-0000-4000-8000-000000000003");
    /** 2026-11-28T10:30:00Z. */
    private static final long NOV = 1_795_861_800_000L;
    /** 2026-10-15T00:00:00Z. */
    private static final long OCT = 1_792_022_400_000L;

    @TempDir
    Path folder;

    private static StaffAuditLog.Entry entry(long time, UUID staff, String action) {
        return new StaffAuditLog.Entry(time, staff, "Name", action, TARGET, "detail " + action);
    }

    @Test
    void lineRoundTripsAndStaysOneLine() {
        StaffAuditLog.Entry entry = new StaffAuditLog.Entry(NOV, STAFF, "LeDok", "tp.report", TARGET,
                "#128 reporter\nsecond line \"quoted\" <b>&</b> Привіт");
        String line = StaffAuditLog.toLine(entry);
        assertFalse(line.contains("\n"), line);
        assertTrue(line.contains("\"at\":\"2026-11-28T10:30:00Z\""), line);
        assertTrue(line.contains("<b>&</b>"), "no HTML escaping: " + line);
        assertEquals(entry, StaffAuditLog.parse(line));
    }

    @Test
    void noTargetIsLeftOut() {
        StaffAuditLog.Entry entry = new StaffAuditLog.Entry(NOV, STAFF, "LeDok", "poll.start", null, "");
        String line = StaffAuditLog.toLine(entry);
        assertFalse(line.contains("\"target\""), line);
        StaffAuditLog.Entry read = StaffAuditLog.parse(line);
        assertNotNull(read);
        assertNull(read.target());
    }

    @Test
    void brokenLinesAreSkipped() {
        assertNull(StaffAuditLog.parse(""));
        assertNull(StaffAuditLog.parse("{\"time\":1,\"staff\":\"x"));
        assertNull(StaffAuditLog.parse("{\"time\":1,\"staff\":\"not-a-uuid\",\"action\":\"a\"}"));
        assertNull(StaffAuditLog.parse("[1,2]"));
        assertNull(StaffAuditLog.parse("{\"time\":1}"));
    }

    @Test
    void longFieldsAreCut() {
        StaffAuditLog.Entry entry = new StaffAuditLog.Entry(NOV, STAFF, null, "a".repeat(200), null, "d".repeat(5000));
        assertEquals(StaffAuditLog.MAX_ACTION, entry.action().length());
        assertEquals(StaffAuditLog.MAX_DETAIL, entry.detail().length());
        assertEquals("", entry.staffName());
    }

    @Test
    void monthFilesAreUtc() {
        assertEquals("2026-11.jsonl", StaffAuditLog.fileName(NOV));
        assertEquals("2026-10.jsonl", StaffAuditLog.fileName(OCT));
        // 2026-11-30T23:59:59Z is still November whatever the server's zone.
        assertEquals("2026-11.jsonl", StaffAuditLog.fileName(1_796_083_199_000L));
    }

    @Test
    void ringDropsTheOldestAndFiltersByStaff() {
        StaffAuditLog ring = new StaffAuditLog(3);
        ring.add(entry(1, STAFF, "a"));
        ring.add(entry(2, OTHER, "b"));
        ring.add(entry(3, STAFF, "c"));
        ring.add(entry(4, STAFF, "d"));
        assertEquals(3, ring.size());
        assertEquals(List.of("d", "c", "b"), ring.recent(null, 10).stream().map(StaffAuditLog.Entry::action).toList());
        assertEquals(List.of("d", "c"), ring.recent(STAFF, 10).stream().map(StaffAuditLog.Entry::action).toList());
        assertEquals(List.of("d"), ring.recent(STAFF, 1).stream().map(StaffAuditLog.Entry::action).toList());
    }

    @Test
    void preloadGoesBeforeNewEntriesAndOnlyWhatFits() {
        StaffAuditLog ring = new StaffAuditLog(3);
        ring.add(entry(10, STAFF, "new"));
        ring.preload(List.of(entry(1, STAFF, "old1"), entry(2, STAFF, "old2"), entry(3, STAFF, "old3")));
        assertEquals(List.of("old2", "old3", "new"), ring.snapshot().stream().map(StaffAuditLog.Entry::action).toList());
    }

    @Test
    void appendSplitsByMonthAndNeverRewrites(@TempDir Path dir) throws IOException {
        StaffAuditLog.append(dir, List.of(entry(OCT, STAFF, "a"), entry(NOV, STAFF, "b")));
        StaffAuditLog.append(dir, List.of(entry(NOV + 1, STAFF, "c")));
        assertEquals(1, Files.readAllLines(dir.resolve("2026-10.jsonl")).size());
        List<String> nov = Files.readAllLines(dir.resolve("2026-11.jsonl"));
        assertEquals(2, nov.size());
        assertEquals("b", StaffAuditLog.parse(nov.get(0)).action());
        assertEquals("c", StaffAuditLog.parse(nov.get(1)).action());
    }

    @Test
    void appendCountingStopsAtTheFailedMonth(@TempDir Path dir) throws IOException {
        // A directory where November's file should be: that append fails, October's went through.
        Files.createDirectories(dir.resolve("2026-11.jsonl"));
        int[] written = {-1};
        IOException error = StaffAuditLog.appendCounting(dir,
                List.of(entry(OCT, STAFF, "a"), entry(OCT + 1, STAFF, "b"), entry(NOV, STAFF, "c")), written);
        assertNotNull(error);
        assertEquals(2, written[0]);
        assertEquals(2, Files.readAllLines(dir.resolve("2026-10.jsonl")).size());
    }

    @Test
    void appendAfterAHalfLineStartsAFreshLine(@TempDir Path dir) throws IOException {
        StaffAuditLog.append(dir, List.of(entry(NOV, STAFF, "a")));
        // A kill (or a failed write) left half a line: the next entry must not be glued to it.
        Files.writeString(dir.resolve("2026-11.jsonl"), "{\"time\":17958", StandardCharsets.UTF_8,
                java.nio.file.StandardOpenOption.APPEND);
        StaffAuditLog.append(dir, List.of(entry(NOV + 1, STAFF, "b")));
        assertEquals(List.of("a", "b"), StaffAuditLog.tail(dir, NOV, 10).stream()
                .map(StaffAuditLog.Entry::action).toList());
    }

    @Test
    void tailReadsThisAndLastMonthNewestLast() throws IOException {
        List<StaffAuditLog.Entry> entries = new ArrayList<>();
        for (int i = 0; i < 5; i++) {
            entries.add(entry(OCT + i, STAFF, "oct" + i));
        }
        for (int i = 0; i < 5; i++) {
            entries.add(entry(NOV + i, STAFF, "nov" + i));
        }
        StaffAuditLog.append(folder, entries);
        // A killed server's half line in the current file is skipped.
        Files.writeString(folder.resolve("2026-11.jsonl"), "{\"time\":", StandardCharsets.UTF_8,
                java.nio.file.StandardOpenOption.APPEND);
        // A month two back isn't read.
        StaffAuditLog.append(folder, List.of(entry(OCT - 40L * 24 * 3600 * 1000, STAFF, "sep")));

        List<StaffAuditLog.Entry> tail = StaffAuditLog.tail(folder, NOV, 7);
        assertEquals(List.of("oct3", "oct4", "nov0", "nov1", "nov2", "nov3", "nov4"),
                tail.stream().map(StaffAuditLog.Entry::action).toList());
        assertEquals(10, StaffAuditLog.tail(folder, NOV, 100).size());
        assertTrue(StaffAuditLog.tail(folder.resolve("missing"), NOV, 10).isEmpty());
    }

    @Test
    void targetNameRoundTripsAndOldLinesReadEmpty() {
        StaffAuditLog.Entry entry = new StaffAuditLog.Entry(NOV, STAFF, "LeDok", "punish.mute", TARGET, "Bob", "spam");
        String line = StaffAuditLog.toLine(entry);
        assertTrue(line.contains("\"target_name\":\"Bob\""), line);
        assertEquals(entry, StaffAuditLog.parse(line));
        // A 1.3.138 line (no target_name) reads back with an empty one.
        StaffAuditLog.Entry old = StaffAuditLog.parse("{\"time\":1,\"staff\":\"" + STAFF + "\",\"action\":\"tp.player\","
                + "\"target\":\"" + TARGET + "\",\"detail\":\"x\"}");
        assertNotNull(old);
        assertEquals("", old.targetName());
        // No target: no name either.
        assertEquals("", new StaffAuditLog.Entry(NOV, STAFF, "LeDok", "poll.start", null, "Bob", "").targetName());
    }

    @Test
    void sectionsAndViews() {
        assertEquals("punish", StaffAuditLog.section("punish.tempban"));
        assertEquals("unlocks", StaffAuditLog.section("unlock.theme"));
        assertEquals("unlocks", StaffAuditLog.section("lock.background"));
        assertEquals("view", StaffAuditLog.section("inv.view"));
        assertEquals("view", StaffAuditLog.section("playtime.view"));
        assertEquals("tp", StaffAuditLog.section("tp.report"));
        assertEquals("server", StaffAuditLog.section("server"));
        assertTrue(StaffAuditLog.isView("deaths.view"));
        assertFalse(StaffAuditLog.isView("report.save"));
    }

    @Test
    void reportIds() {
        assertEquals(128, StaffAuditLog.reportId(new StaffAuditLog.Entry(NOV, STAFF, "", "report.save", TARGET,
                "#128 status 2")));
        assertEquals(7, StaffAuditLog.reportId(new StaffAuditLog.Entry(NOV, STAFF, "", "tp.report", TARGET,
                "#7 reporter")));
        assertEquals(-1, StaffAuditLog.reportId(new StaffAuditLog.Entry(NOV, STAFF, "", "mail.send", TARGET, "#12 to Bob")));
        assertEquals(-1, StaffAuditLog.reportId(new StaffAuditLog.Entry(NOV, STAFF, "", "report.note", TARGET, "no id")));
    }

    @Test
    void filterByStaffSectionPlayerAndViews() {
        StaffAuditLog.Entry mute = new StaffAuditLog.Entry(NOV, STAFF, "A", "punish.mute", TARGET, "Bob", "");
        StaffAuditLog.Entry view = new StaffAuditLog.Entry(NOV, OTHER, "B", "inv.view", TARGET, "", "");
        StaffAuditLog.Entry poll = new StaffAuditLog.Entry(NOV, STAFF, "A", "poll.start", null, "");
        java.util.function.Function<UUID, String> names = uuid -> TARGET.equals(uuid) ? "Bobby" : null;

        assertTrue(new StaffAuditLog.Filter(null, "", "", false).matches(poll, names));
        assertTrue(new StaffAuditLog.Filter(STAFF, "", "", false).matches(mute, names));
        assertFalse(new StaffAuditLog.Filter(STAFF, "", "", false).matches(view, names));
        assertTrue(new StaffAuditLog.Filter(null, "punish", "", false).matches(mute, names));
        assertFalse(new StaffAuditLog.Filter(null, "punish", "", false).matches(view, names));
        assertTrue(new StaffAuditLog.Filter(null, "", "", true).matches(view, names));
        assertFalse(new StaffAuditLog.Filter(null, "", "", true).matches(mute, names));
        // By the stored name, by the current name when none was stored, by uuid; never for entries without a target.
        assertTrue(new StaffAuditLog.Filter(null, "", " bO ", false).matches(mute, names));
        assertTrue(new StaffAuditLog.Filter(null, "", "bobby", false).matches(view, names));
        assertFalse(new StaffAuditLog.Filter(null, "", "bobby", false).matches(mute, names));
        assertTrue(new StaffAuditLog.Filter(null, "", TARGET.toString().toUpperCase(), false).matches(mute, names));
        assertFalse(new StaffAuditLog.Filter(null, "", "bob", false).matches(poll, names));
    }

    @Test
    void ringMatchingStaffNamesAndReach() {
        StaffAuditLog ring = new StaffAuditLog(3);
        assertEquals(0, ring.oldestTime());
        ring.add(new StaffAuditLog.Entry(1, STAFF, "Old", "a", null, ""));
        ring.add(new StaffAuditLog.Entry(2, OTHER, "B", "b", null, ""));
        ring.add(new StaffAuditLog.Entry(3, STAFF, "New", "c", null, ""));
        assertTrue(ring.full());
        assertEquals(1, ring.oldestTime());
        assertEquals(List.of("c", "a"), ring.matching(e -> e.staff().equals(STAFF)).stream()
                .map(StaffAuditLog.Entry::action).toList());
        assertEquals(List.of(STAFF, OTHER), List.copyOf(ring.staffNames().keySet()));
        assertEquals("New", ring.staffNames().get(STAFF));
    }

    @Test
    void scanKeepsTheNewestMatches() throws IOException {
        List<StaffAuditLog.Entry> entries = new ArrayList<>();
        for (int i = 0; i < 6; i++) {
            entries.add(entry(NOV + i, i % 2 == 0 ? STAFF : OTHER, "x" + i));
        }
        StaffAuditLog.append(folder, entries);
        assertEquals(List.of("x2", "x4"), StaffAuditLog.scan(folder, NOV, e -> e.staff().equals(STAFF), 2).stream()
                .map(StaffAuditLog.Entry::action).toList());
    }
}
