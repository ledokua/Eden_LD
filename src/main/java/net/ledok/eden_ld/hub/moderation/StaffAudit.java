package net.ledok.eden_ld.hub.moderation;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.ledok.eden_ld.EdenLD;
import net.minecraft.Util;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;

/**
 * The staff audit ("who did what", moderation plan 2a decision 8): every staff action from the Moderation window and
 * the staff commands that change something or look at a player's private data is {@link #record recorded} here, as
 * well as in the server log where it was logged before (those lines stay as they are).
 * <p>
 * <b>Where:</b> {@code <server root>/eden_ld_staff_audit/YYYY-MM.jsonl} (UTC months), beside {@code eden_ld_wardrobe/}
 * and outside {@code world/}, so a season wipe or a new world keeps the history (LeDok keeps it 365 days; nothing
 * here deletes a file, and there is no in-game delete). The folder gets a README.txt. Line format:
 * {@link StaffAuditLog}.
 * <p>
 * <b>Threads:</b> {@link #record} runs on the server thread (any thread is safe) and never touches the disk: the entry
 * goes into the 2000-row ring (what the Staff log section, {@link StaffLogDesk}, pages through) and a queue. One daemon thread
 * ({@code Eden_LD staff audit}) appends the queue every {@value #FLUSH_SECONDS} s and once more when the server stops;
 * a failed append keeps the entries and retries them next time, in order. At start the same thread reads this and last
 * month's newest entries back into the ring. The Staff log's month search ({@link #searchFiles}) runs there as well, so
 * it sees every entry exactly once (written, failed or still queued).
 * <p>
 * Each entry stores the target's name as it was when recorded ({@code target_name}, 1.3.139), from memory only (the
 * online player, {@link NameIndex}, the user cache), so the log reads well once that player is offline or renamed.
 */
public final class StaffAudit {

    public static final String FOLDER = "eden_ld_staff_audit";
    private static final long FLUSH_SECONDS = 5;
    /** Entries kept while the folder can't be written; beyond this the oldest are dropped (and said so in the log). */
    private static final int MAX_UNWRITTEN = 50_000;
    private static final long STOP_WAIT_SECONDS = 10;

    private static final String README = """
            Eden_LD staff audit
            ===================

            Who of the staff did what: punishments and lifts, report changes and report-position teleports, guild staff
            actions, staff mail sent and recalled, polls, unlocks, rerolls, emoji bonus grants and clears, activity
            admin actions, and (later) views of a player's inventory, ender chest, deaths and hidden playtime.

              YYYY-MM.jsonl   one file per month (UTC); one JSON object per line, appended, never rewritten:
                              time (epoch ms), at (the same, readable), staff (uuid; 00000000-... = console),
                              staff_name, action (e.g. tp.report, punish.tempban, guild.kick, mail.send),
                              target (the player's uuid, when there is one), target_name (their name
                              then, when known; since 1.3.139), detail (free text)

            Kept OUTSIDE the world, so a season wipe keeps it; copy the folder along when moving the server. Eden
            never deletes these files; remove months older than a year by hand if wanted. Edit nothing while the
            server runs (it appends to the current month every few seconds).
            """;

    private static final StaffAuditLog RING = new StaffAuditLog();
    private static final ConcurrentLinkedQueue<StaffAuditLog.Entry> QUEUE = new ConcurrentLinkedQueue<>();
    /** Writer thread only: entries whose append failed, oldest first, written before the queue. */
    private static final List<StaffAuditLog.Entry> UNWRITTEN = new ArrayList<>();
    private static final ScheduledExecutorService WRITER = Executors.newSingleThreadScheduledExecutor(task -> {
        Thread thread = new Thread(task, "Eden_LD staff audit");
        thread.setDaemon(true);
        return thread;
    });

    /** The running server's folder; null between servers (entries then wait in the queue). */
    @Nullable
    private static volatile Path folder;
    /** Writer thread only: whether the last append failed, so the stack trace is logged once, not every 5 s. */
    private static boolean failing;

    private StaffAudit() {
    }

    public static void initialize() {
        ServerLifecycleEvents.SERVER_STARTING.register(StaffAudit::start);
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> flushAndWait());
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            // Once more (audit L-9): entries recorded after SERVER_STOPPING (other mods' stop handlers, the last
            // disconnects) would otherwise wait in the queue with no folder and be lost when the JVM exits.
            flushAndWait();
            folder = null;
            // An integrated server started again reads its files back into a fresh ring.
            RING.clear();
        });
        WRITER.scheduleWithFixedDelay(StaffAudit::flush, FLUSH_SECONDS, FLUSH_SECONDS, TimeUnit.SECONDS);
    }

    /**
     * Records a staff action: {@code action} a short id ({@code tp.report}, {@code punish.ban}, …), {@code target}
     * the player it was about (null when none), {@code detail} free text (a reason, a report id, a mail title). Server
     * thread; no disk access here.
     */
    public static void record(ServerPlayer staff, String action, @Nullable UUID target, String detail) {
        add(new StaffAuditLog.Entry(System.currentTimeMillis(), staff.getUUID(), staff.getGameProfile().getName(),
                action, target, nameOf(staff.server, target), detail));
    }

    /** As {@link #record(ServerPlayer, String, UUID, String)} for a command: its player, else the console's nil UUID. */
    public static void record(CommandSourceStack source, String action, @Nullable UUID target, String detail) {
        ServerPlayer player = source.getPlayer();
        if (player != null) {
            record(player, action, target, detail);
        } else {
            add(new StaffAuditLog.Entry(System.currentTimeMillis(), Util.NIL_UUID, source.getTextName(), action, target,
                    nameOf(source.getServer(), target), detail));
        }
    }

    /** The newest entries, newest first ({@code staff} null: everyone's). */
    public static List<StaffAuditLog.Entry> recent(@Nullable UUID staff, int limit) {
        return RING.recent(staff, limit);
    }

    /** Every ring entry that passes {@code keep}, newest first (the Staff log's default view). Any thread. */
    public static List<StaffAuditLog.Entry> matching(Predicate<StaffAuditLog.Entry> keep) {
        return RING.matching(keep);
    }

    /** How far back the ring reaches (its oldest entry's time; 0 when empty). */
    public static long ringOldest() {
        return RING.oldestTime();
    }

    /** Whether the ring is full (older entries are only in the files). */
    public static boolean ringFull() {
        return RING.full();
    }

    /** The staff members in the ring with their newest names, newest first. */
    public static Map<UUID, String> ringStaff() {
        return RING.staffNames();
    }

    /**
     * The Staff log's month search: the newest {@code max} entries passing {@code keep} from this and last month's files
     * plus those not in a file yet, newest first. Runs on the audit thread after a flush, so nothing is counted twice or
     * missed; {@code keep} must be safe off the server thread. Completes exceptionally when the files can't be read or
     * no server runs.
     */
    public static CompletableFuture<List<StaffAuditLog.Entry>> searchFiles(Predicate<StaffAuditLog.Entry> keep, int max) {
        CompletableFuture<List<StaffAuditLog.Entry>> result = new CompletableFuture<>();
        try {
            WRITER.execute(() -> {
                try {
                    Path root = folder;
                    if (root == null) {
                        throw new IOException("no server running");
                    }
                    flush();
                    ArrayDeque<StaffAuditLog.Entry> found = new ArrayDeque<>(
                            StaffAuditLog.scan(root, System.currentTimeMillis(), keep, max));
                    // Not in a file yet: a failed append's entries, then what was recorded since the flush (in order).
                    List<StaffAuditLog.Entry> pending = new ArrayList<>(UNWRITTEN);
                    pending.addAll(QUEUE);
                    for (StaffAuditLog.Entry entry : pending) {
                        if (keep.test(entry)) {
                            found.addLast(entry);
                            if (found.size() > max) {
                                found.removeFirst();
                            }
                        }
                    }
                    List<StaffAuditLog.Entry> newestFirst = new ArrayList<>(found);
                    java.util.Collections.reverse(newestFirst);
                    result.complete(newestFirst);
                } catch (IOException | RuntimeException e) {
                    result.completeExceptionally(e);
                }
            });
        } catch (RuntimeException e) {
            result.completeExceptionally(e);
        }
        return result;
    }

    /** The target's name from memory (online, {@link NameIndex}, the user cache); "" when none or unknown. */
    private static String nameOf(@Nullable MinecraftServer server, @Nullable UUID target) {
        if (server == null || target == null) {
            return "";
        }
        try {
            ServerPlayer online = server.getPlayerList().getPlayer(target);
            if (online != null) {
                return online.getGameProfile().getName();
            }
            NameIndex.Entry known = NameIndex.get(target);
            if (known != null) {
                return known.name();
            }
            var cache = server.getProfileCache();
            return cache == null ? "" : cache.get(target).map(com.mojang.authlib.GameProfile::getName).orElse("");
        } catch (RuntimeException e) {
            // A name is a convenience: the entry is recorded without it.
            return "";
        }
    }

    private static void add(StaffAuditLog.Entry entry) {
        RING.add(entry);
        QUEUE.add(entry);
    }

    // ---------------------------------------------------------------- writer thread

    private static void start(MinecraftServer server) {
        Path root = server.getServerDirectory().resolve(FOLDER).toAbsolutePath().normalize();
        folder = root;
        long now = System.currentTimeMillis();
        // First on the writer thread, so the files are read before this session's first append (no entry twice).
        WRITER.execute(() -> {
            try {
                Files.createDirectories(root);
                Path readme = root.resolve("README.txt");
                if (!Files.exists(readme)) {
                    Files.writeString(readme, README, StandardCharsets.UTF_8);
                }
                RING.preload(StaffAuditLog.tail(root, now, StaffAuditLog.RING_SIZE));
            } catch (IOException | RuntimeException e) {
                EdenLD.LOGGER.error("[StaffAudit] Can't prepare or read {}", root, e);
            }
        });
    }

    private static void flushAndWait() {
        try {
            WRITER.submit(StaffAudit::flush).get(STOP_WAIT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            EdenLD.LOGGER.error("[StaffAudit] The last entries may not be written", e);
        }
    }

    private static void flush() {
        try {
            Path root = folder;
            StaffAuditLog.Entry next;
            while ((next = QUEUE.poll()) != null) {
                UNWRITTEN.add(next);
            }
            if (root == null || UNWRITTEN.isEmpty()) {
                return;
            }
            Files.createDirectories(root);
            int[] written = {0};
            IOException error = StaffAuditLog.appendCounting(root, UNWRITTEN, written);
            UNWRITTEN.subList(0, written[0]).clear();
            if (error == null) {
                if (failing) {
                    failing = false;
                    EdenLD.LOGGER.info("[StaffAudit] {} is written again.", root);
                }
                return;
            }
            if (!failing) {
                failing = true;
                EdenLD.LOGGER.error("[StaffAudit] Can't append to {} ({} entries kept, retried every {} s)", root,
                        UNWRITTEN.size(), FLUSH_SECONDS, error);
            }
            if (UNWRITTEN.size() > MAX_UNWRITTEN) {
                int drop = UNWRITTEN.size() - MAX_UNWRITTEN;
                UNWRITTEN.subList(0, drop).clear();
                EdenLD.LOGGER.error("[StaffAudit] Dropped the {} oldest unwritten entries", drop);
            }
        } catch (IOException | RuntimeException e) {
            // Never let the scheduled task die: it would stop every later flush.
            EdenLD.LOGGER.error("[StaffAudit] Flush failed", e);
        }
    }
}
