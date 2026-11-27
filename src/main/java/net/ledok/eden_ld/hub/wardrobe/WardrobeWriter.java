package net.ledok.eden_ld.hub.wardrobe;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * The wardrobe folder's one writer thread (its files are JSON, so {@code world.AsyncSavedData}'s gzipped-NBT writer
 * doesn't fit). The server thread hands over a file's finished text; the writer writes it whole
 * ({@link WardrobeFiles#write}). A file still waiting gets the newer text instead of a second write, and writes stay in
 * order. Reads that must see every queued write (a rules reload) run on the same thread through {@link #submit}.
 * A write that fails (full disk, I/O error) keeps its text: {@link #retryFailed} queues it again, it counts as pending
 * (so the store keeps that player in memory), and a newer text for the file replaces it.
 */
final class WardrobeWriter {

    private static final Logger LOGGER = LoggerFactory.getLogger("eden_ld");
    private static final long FLUSH_TIMEOUT_SECONDS = 60;

    /** The newest text of each file not yet written. */
    private final Map<Path, String> pending = new ConcurrentHashMap<>();
    private final ExecutorService thread = Executors.newSingleThreadExecutor(task -> {
        Thread worker = new Thread(task, "Eden_LD wardrobe writer");
        worker.setDaemon(true);
        return worker;
    });
    /** Texts whose last write failed, kept for {@link #retryFailed}. */
    private final Map<Path, String> failed = new ConcurrentHashMap<>();
    /** The file being written right now, if any. */
    private volatile Path writing;
    /**
     * Files whose last write failed, until one of their writes works again (features review finding 5): a retry moves
     * a text from {@link #failed} back to {@link #pending}, so {@code failed} alone flickers empty while the folder is
     * still unwritable. Also decides the log level: a stack trace on a file's first failure only.
     */
    private final java.util.Set<Path> failing = ConcurrentHashMap.newKeySet();

    /** Synchronized with the failure path and the retry, so an older failed text never comes back over a newer one. */
    synchronized void queue(Path file, String text) {
        Path target = file.toAbsolutePath().normalize();
        // Put before the failed text goes, so the file is pending throughout.
        boolean first = pending.put(target, text) == null;
        failed.remove(target);
        if (first) {
            thread.execute(() -> write(target));
        }
    }

    /**
     * Whether {@code file} still has a write coming: queued, under way, or failed and waiting for a retry. Each state
     * is entered before the previous one is left, so a reader always sees one of them.
     */
    boolean isPending(Path file) {
        Path target = file.toAbsolutePath().normalize();
        return pending.containsKey(target) || target.equals(writing) || failed.containsKey(target);
    }

    /** Queues every failed write again (texts replaced meanwhile are already queued). True when there were any. */
    synchronized boolean retryFailed() {
        boolean any = false;
        for (Map.Entry<Path, String> entry : Map.copyOf(failed).entrySet()) {
            if (failed.remove(entry.getKey(), entry.getValue())) {
                queue(entry.getKey(), entry.getValue());
                any = true;
            }
        }
        return any;
    }

    /** The files whose last write failed (for the stop's log line). */
    java.util.Set<Path> failedFiles() {
        return java.util.Set.copyOf(failed.keySet());
    }

    /**
     * Whether writes of {@code file} are failing right now (features review finding 5): then whatever saves into that
     * file is refused (the store's {@code canSave} for a player's wardrobe, the rules' own check for a rules file)
     * instead of charging for a look that may not reach the disk. Per file, so one unwritable wardrobe doesn't refuse
     * everyone else's buys; clears once the file has been written again.
     */
    boolean isFailing(Path file) {
        return failing.contains(file.toAbsolutePath().normalize());
    }

    /** Nothing queued, under way or failed: no temp file of this writer exists. */
    boolean idle() {
        return pending.isEmpty() && writing == null && failed.isEmpty();
    }

    /** Runs {@code task} on the writer thread, after every write queued before it. */
    void submit(Runnable task) {
        thread.execute(task);
    }

    private void write(Path target) {
        writing = target;
        String text = pending.remove(target);
        try {
            if (text != null) {
                WardrobeFiles.write(target, text);
                if (failing.remove(target)) {
                    LOGGER.info("[Wardrobe] {} is written again.", target);
                }
            }
        } catch (Throwable e) {
            // Kept for a retry unless a newer text is already queued (that one is written next).
            synchronized (this) {
                if (!pending.containsKey(target)) {
                    failed.put(target, text);
                }
            }
            // The stack trace once per file, not every few seconds while it keeps failing (features review finding 5).
            if (failing.add(target)) {
                LOGGER.error("[Wardrobe] Could not write {} (kept in memory, retried every few seconds; changes "
                        + "saved into this file are refused until it is written)", target, e);
            } else {
                LOGGER.warn("[Wardrobe] Still can't write {}: {}", target, e.toString());
            }
        } finally {
            writing = null;
        }
    }

    /** Waits until everything queued so far is written (server stop). */
    void flush() {
        try {
            thread.submit(() -> {
            }).get(FLUSH_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (TimeoutException e) {
            LOGGER.error("[Wardrobe] Wardrobe files still not written after {} s; going on without them.",
                    FLUSH_TIMEOUT_SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            LOGGER.error("[Wardrobe] Waiting for wardrobe files failed", e);
        }
    }
}
