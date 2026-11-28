package net.ledok.eden_ld.hub.moderation;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.time.YearMonth;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;

/**
 * The plain-Java half of {@link StaffAudit}: one entry, its JSONL line, the monthly file names, appending and reading
 * the files, and the in-memory ring of the newest entries. No game classes, so it is unit-tested without a server.
 * <p>
 * A line is one JSON object (newlines and control characters inside values are escaped by Gson, so a detail typed
 * with line breaks never splits a line):
 * <pre>{"time":1795861800000,"at":"2026-11-28T10:30:00Z","staff":"…uuid…","staff_name":"LeDok",
 * "action":"tp.report","target":"…uuid…","detail":"#128 reporter"}</pre>
 * {@code target} is left out when there is none. {@code at} is only for people reading the file; {@code time} is what
 * is parsed back. Unknown keys are ignored, so later phases may add fields.
 */
public final class StaffAuditLog {

    /** How many entries the ring keeps (the plan's 2000 rows): the Staff log's pages read from here, not the disk. */
    public static final int RING_SIZE = 2000;
    /** An action id longer than this is cut: they are short ids like {@code punish.tempban}. */
    public static final int MAX_ACTION = 64;
    /** A detail longer than this is cut (a mail title, a reason, a command line). */
    public static final int MAX_DETAIL = 1000;
    public static final String EXTENSION = ".jsonl";

    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();

    /** One audited staff action. {@code staff} is the nil UUID for the console. */
    public record Entry(long time, UUID staff, String staffName, String action, @Nullable UUID target, String detail) {
        public Entry {
            staffName = staffName == null ? "" : staffName;
            action = clip(action == null ? "" : action, MAX_ACTION);
            detail = clip(detail == null ? "" : detail, MAX_DETAIL);
        }
    }

    private final int capacity;
    /** Oldest first. */
    private final ArrayDeque<Entry> ring;

    public StaffAuditLog() {
        this(RING_SIZE);
    }

    StaffAuditLog(int capacity) {
        this.capacity = Math.max(1, capacity);
        this.ring = new ArrayDeque<>(this.capacity);
    }

    /** A new entry, the oldest dropped when full. Any thread. */
    public synchronized void add(Entry entry) {
        ring.addLast(entry);
        while (ring.size() > capacity) {
            ring.removeFirst();
        }
    }

    /**
     * Entries read back from the files at start, oldest first: they go before everything already in the ring (entries
     * recorded while the files were being read), and only as many as still fit.
     */
    public synchronized void preload(List<Entry> older) {
        int room = capacity - ring.size();
        for (int i = older.size() - 1; i >= 0 && room > 0; i--, room--) {
            ring.addFirst(older.get(i));
        }
    }

    public synchronized void clear() {
        ring.clear();
    }

    public synchronized int size() {
        return ring.size();
    }

    /** Up to {@code limit} entries, newest first; only {@code staff}'s when it isn't null (staff see their own). */
    public synchronized List<Entry> recent(@Nullable UUID staff, int limit) {
        List<Entry> out = new ArrayList<>();
        Iterator<Entry> it = ring.descendingIterator();
        while (it.hasNext() && out.size() < limit) {
            Entry entry = it.next();
            if (staff == null || staff.equals(entry.staff())) {
                out.add(entry);
            }
        }
        return out;
    }

    // ---------------------------------------------------------------- the line format

    public static String toLine(Entry entry) {
        JsonObject json = new JsonObject();
        json.addProperty("time", entry.time());
        json.addProperty("at", Instant.ofEpochMilli(entry.time()).toString());
        json.addProperty("staff", entry.staff().toString());
        json.addProperty("staff_name", entry.staffName());
        json.addProperty("action", entry.action());
        if (entry.target() != null) {
            json.addProperty("target", entry.target().toString());
        }
        json.addProperty("detail", entry.detail());
        return GSON.toJson(json);
    }

    /** The entry of one line; null when the line is blank or broken (a half-written last line of a killed server). */
    @Nullable
    public static Entry parse(String line) {
        if (line == null || line.isBlank()) {
            return null;
        }
        try {
            JsonElement element = JsonParser.parseString(line);
            if (!element.isJsonObject()) {
                return null;
            }
            JsonObject json = element.getAsJsonObject();
            if (!json.has("time") || !json.has("staff") || !json.has("action")) {
                return null;
            }
            UUID target = json.has("target") && !json.get("target").isJsonNull()
                    ? UUID.fromString(json.get("target").getAsString()) : null;
            return new Entry(json.get("time").getAsLong(), UUID.fromString(json.get("staff").getAsString()),
                    json.has("staff_name") ? json.get("staff_name").getAsString() : "",
                    json.get("action").getAsString(), target,
                    json.has("detail") ? json.get("detail").getAsString() : "");
        } catch (RuntimeException e) {
            return null;
        }
    }

    // ---------------------------------------------------------------- files

    /** The month's file name, by UTC (the same month for every server time zone): {@code 2026-11.jsonl}. */
    public static String fileName(long time) {
        return YearMonth.from(Instant.ofEpochMilli(time).atZone(ZoneOffset.UTC)) + EXTENSION;
    }

    /**
     * Appends the entries (oldest first) to their months' files in {@code folder}, creating files as needed; nothing
     * is ever rewritten. Throws on the first failure (the writer uses {@link #appendCounting} to retry only the rest).
     */
    public static void append(Path folder, List<Entry> entries) throws IOException {
        int[] written = {0};
        IOException error = appendCounting(folder, entries, written);
        if (error != null) {
            throw error;
        }
    }

    /**
     * As {@link #append}, but returns the failure instead of throwing, with {@code written[0]} set to how many entries
     * (from the start of the list) reached a file, so the writer retries only the rest and nothing is written twice.
     * <p>
     * Each line goes out in one write and is counted only once it is fully in the file, so a failure partway (a full
     * disk) never leaves counted-but-missing or written-but-uncounted lines. A line whose write failed partway is cut
     * off again where possible; if that fails too, or a hard kill left a half line, the next append starts on a fresh
     * line ({@link #endLine}), so the broken piece stays a lone unreadable line that {@link #tail} skips and never
     * swallows a good entry.
     */
    @Nullable
    public static IOException appendCounting(Path folder, List<Entry> entries, int[] written) {
        written[0] = 0;
        int start = 0;
        while (start < entries.size()) {
            String name = fileName(entries.get(start).time());
            int end = start;
            while (end < entries.size() && fileName(entries.get(end).time()).equals(name)) {
                end++;
            }
            // READ + APPEND can't be combined, and this is the only writer, so it appends by position instead.
            try (FileChannel out = FileChannel.open(folder.resolve(name), StandardOpenOption.CREATE,
                    StandardOpenOption.READ, StandardOpenOption.WRITE)) {
                endLine(out);
                for (int i = start; i < end; i++) {
                    long before = out.size();
                    ByteBuffer line = ByteBuffer.wrap((toLine(entries.get(i)) + "\n").getBytes(StandardCharsets.UTF_8));
                    try {
                        out.position(before);
                        while (line.hasRemaining()) {
                            out.write(line);
                        }
                    } catch (IOException e) {
                        try {
                            out.truncate(before);
                        } catch (IOException ignored) {
                            // The next append's endLine keeps the half line apart.
                        }
                        throw e;
                    }
                    written[0] = i + 1;
                }
            } catch (IOException e) {
                return e;
            }
            start = end;
        }
        return null;
    }

    /** Writes a newline when the file doesn't end with one (a half line left by a kill or a failed write). */
    private static void endLine(FileChannel out) throws IOException {
        long size = out.size();
        if (size == 0) {
            return;
        }
        ByteBuffer last = ByteBuffer.allocate(1);
        if (out.read(last, size - 1) == 1 && last.get(0) != '\n') {
            ByteBuffer newline = ByteBuffer.wrap(new byte[]{'\n'});
            out.position(size);
            while (newline.hasRemaining()) {
                out.write(newline);
            }
        }
    }

    /**
     * The newest {@code max} entries of this month's and last month's files, oldest first (what the ring starts with).
     * Broken lines are skipped; a missing file is empty.
     */
    public static List<Entry> tail(Path folder, long now, int max) throws IOException {
        YearMonth month = YearMonth.from(Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC));
        // Streamed with a bounded window: a busy month's file is never held in memory whole.
        ArrayDeque<Entry> out = new ArrayDeque<>();
        for (YearMonth read : List.of(month.minusMonths(1), month)) {
            Path file = folder.resolve(read + EXTENSION);
            if (!Files.isRegularFile(file)) {
                continue;
            }
            try (java.io.BufferedReader in = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                String line;
                while ((line = in.readLine()) != null) {
                    Entry entry = parse(line);
                    if (entry != null) {
                        out.addLast(entry);
                        if (out.size() > max) {
                            out.removeFirst();
                        }
                    }
                }
            }
        }
        return new ArrayList<>(out);
    }

    private static String clip(String text, int max) {
        return text.length() > max ? text.substring(0, max) : text;
    }

    /** For tests: the ring oldest first. */
    synchronized List<Entry> snapshot() {
        return Collections.unmodifiableList(new ArrayList<>(ring));
    }
}
