package net.ledok.eden_ld.world;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.ledok.eden_ld.EdenLD;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.NbtUtils;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.LevelResource;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

/**
 * World data files ({@code .dat}: every mod's {@code SavedData}, Lootr's per-chest files…) are written off the server
 * thread ({@code saving.json} {@code async_saved_data}). The live autosave froze the server 2–4 s every 5 minutes, two
 * thirds of it in vanilla's {@code SavedData#save(File)}, mostly gzip and a synced file write. Now the server thread only
 * builds the data (and copies it, so a mod that hands out its live tags can't change it mid-write; classes in
 * {@code no_copy_saved_data} build fresh tags and skip the copy) and clears the dirty
 * flag; one writer thread compresses each snapshot into {@code <world>/eden_ld_saving/} and moves it over the real file
 * in one step, so a file is always either the old or the new one. Writes stay in order; a file still waiting gets the
 * newer snapshot instead. A flushing save ({@code /save-all flush}, server stop) waits for the writer, and reading a
 * file waits for its pending write.
 */
public final class AsyncSavedData {

    private static final String TEMP_FOLDER = "eden_ld_saving";
    private static final long FLUSH_TIMEOUT_SECONDS = 300;

    /**
     * A file's snapshot to write; {@code backup} (player files: {@code .dat_old}) gets the file it replaces;
     * {@code temps} the folder its temp file goes in.
     */
    private record Job(CompoundTag tag, @org.jetbrains.annotations.Nullable Path backup, Path temps, int attempts) {
        Job(CompoundTag tag, @org.jetbrains.annotations.Nullable Path backup, Path temps) {
            this(tag, backup, temps, 0);
        }

        Job retried() {
            return new Job(tag, backup, temps, attempts + 1);
        }
    }

    /** How often a failed write is tried again (audit L-16) before its snapshot is given up (logged). */
    private static final int MAX_RETRIES = 2;
    /** Rounds a flush waits through, so the retries a failed write queues behind it are waited for too (audit L-16). */
    private static final int FLUSH_ROUNDS = MAX_RETRIES + 2;
    /**
     * Per target folder: whether it is on the same file store as the temp folder (audit L-16). Where it isn't, a temp
     * moved over the target is a copy, not one atomic step, and vanilla's rename for player files fails outright, so the
     * temp is written beside the target instead.
     */
    private static final Map<Path, Boolean> SAME_STORE = new ConcurrentHashMap<>();

    /** The newest snapshot of each file not yet written. */
    private static final Map<Path, Job> PENDING = new ConcurrentHashMap<>();
    private static final AtomicLong TEMP_NAMES = new AtomicLong();
    private static final ExecutorService WRITER = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "Eden_LD SavedData writer");
        thread.setDaemon(true);
        return thread;
    });

    private static volatile MinecraftServer server;
    private static volatile Path tempFolder;
    /** The file the writer is on right now, if any. */
    private static volatile Path writing;
    /**
     * Held for each single file write, by the writer and by {@link #awaitFile} writing a file itself (review finding
     * 46). Fair, so a waiting server thread is next once the writer's current file is done, not after the whole queue.
     */
    private static final java.util.concurrent.locks.ReentrantLock WRITE_LOCK =
            new java.util.concurrent.locks.ReentrantLock(true);
    private static boolean logged;

    private AsyncSavedData() {
    }

    public static void initialize() {
        ServerLifecycleEvents.SERVER_STARTING.register(started -> {
            tempFolder = started.getWorldPath(LevelResource.ROOT).resolve(TEMP_FOLDER).normalize();
            clearTempFolder();
            server = started;
        });
        // The stop's own save already flushed (saveAllChunks with flush); this catches anything saved after it.
        ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> {
            server = null;
            flush();
        });
    }

    /**
     * {@code SavedData#save(File, Provider)} on the server thread: builds and queues the file exactly as vanilla
     * would write it. False when vanilla should write it itself (off the server thread, no server, switched off).
     */
    public static boolean save(SavedData data, File file, HolderLookup.Provider registries) {
        MinecraftServer current = server;
        if (current == null || !current.isSameThread() || !EdenLD.CONFIG.saving.async_saved_data) {
            // Vanilla writes it itself now (audit L-16): an older snapshot of it still queued is written first, so it
            // can't land after this newer one.
            awaitFile(file);
            return false;
        }
        if (!data.isDirty()) {
            return true;
        }
        if (!logged) {
            logged = true;
            EdenLD.LOGGER.info("[Saving] World data (.dat) files are written off the server thread.");
        }
        CompoundTag tag = new CompoundTag();
        tag.put("data", data.save(new CompoundTag(), registries));
        NbtUtils.addCurrentDataVersion(tag);
        data.setDirty(false);
        java.util.List<String> noCopy = EdenLD.CONFIG.saving.no_copy_saved_data;
        boolean fresh = noCopy != null && noCopy.contains(data.getClass().getName());
        queue(file.toPath().toAbsolutePath().normalize(), fresh ? tag : tag.copy(), tempFolder);
        return true;
    }

    static void queue(Path target, CompoundTag tag, Path temps) {
        queue(target, new Job(tag, null, temps));
    }

    private static void queue(Path target, Job job) {
        // Only the first snapshot of a file queues a write; a newer one waiting replaces it and goes in that write.
        if (PENDING.put(target, job) == null) {
            WRITER.execute(() -> write(target));
        }
    }

    /**
     * Any other file Eden writes as gzipped NBT ({@code tag} is written as it is: hand over a copy if it can change):
     * queued for the writer, false when a save can't be queued now ({@link #canQueue}), and the caller writes it
     * itself. For files written in a tick where every millisecond counts (review finding 48: the rental stash copy).
     */
    public static boolean queueFile(Path target, CompoundTag tag) {
        Path temps = tempFolder;
        if (!canQueue() || temps == null) {
            return false;
        }
        queue(target.toAbsolutePath().normalize(), new Job(tag, null, temps));
        return true;
    }

    /** Whether a save now may be handed to the writer: on the server thread of a running server. */
    public static boolean canQueue() {
        MinecraftServer current = server;
        return current != null && current.isSameThread() && tempFolder != null;
    }

    /**
     * A player file ({@code PlayerDataStorage}): the tag built on the server thread, written by the writer the way
     * vanilla does (the old file becomes {@code backup}).
     */
    public static void queuePlayer(Path target, Path backup, CompoundTag tag) {
        queue(target.toAbsolutePath().normalize(), new Job(tag, backup.toAbsolutePath().normalize(), tempFolder));
    }

    /** The writer's task for one file: its newest snapshot, if {@link #awaitFile} hasn't written it already. */
    private static void write(Path target) {
        WRITE_LOCK.lock();
        try {
            writing = target;
            Job job = PENDING.remove(target);
            if (job != null && !writeJob(target, job)) {
                retry(target, job);
            }
        } finally {
            writing = null;
            WRITE_LOCK.unlock();
        }
    }

    /**
     * A write that failed is queued again (audit L-16: it used to be dropped, so the file kept its old state until the
     * next save of that data), unless a newer snapshot is waiting already (that one is written instead) or it failed
     * {@link #MAX_RETRIES} more times.
     */
    private static void retry(Path target, Job job) {
        if (job.attempts() >= MAX_RETRIES) {
            EdenLD.LOGGER.error("[Saving] Giving up on {} after {} tries; it keeps its last written state.", target,
                    job.attempts() + 1);
            return;
        }
        if (PENDING.putIfAbsent(target, job.retried()) == null) {
            WRITER.execute(() -> write(target));
        }
    }

    /**
     * Writes one snapshot: to a temp file, then moved over the real one. Under {@link #WRITE_LOCK}. False when it
     * failed (logged).
     */
    private static boolean writeJob(Path target, Job job) {
        Path temp = tempFor(target, job.temps());
        try {
            Files.createDirectories(temp.getParent());
            NbtIo.writeCompressed(job.tag(), temp);
            Files.createDirectories(target.getParent());
            if (job.backup() != null) {
                if (!net.minecraft.Util.safeReplaceOrMoveFile(target, temp, job.backup(), false)) {
                    throw new IOException("Could not replace " + target + " (see the lines above)");
                }
                return true;
            }
            try {
                Files.move(temp, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, target, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (Throwable e) {
            EdenLD.LOGGER.error("[Saving] Could not save data {} (try {})", target, job.attempts() + 1, e);
            try {
                Files.deleteIfExists(temp);
            } catch (IOException ignored) {
            }
            return false;
        }
    }

    /**
     * The temp file for one write of {@code target}: in the temp folder when that is on the target's file store, else
     * beside the target ({@code <name>.eden_ld-tmp<n>}, never ending in {@code .dat}, so nothing that lists data files
     * reads it), so the final move is one atomic rename either way (audit L-16).
     */
    private static Path tempFor(Path target, Path temps) {
        long number = TEMP_NAMES.incrementAndGet();
        Path folder = target.getParent();
        boolean same = folder == null || SAME_STORE.computeIfAbsent(folder, key -> {
            try {
                Files.createDirectories(key);
                Files.createDirectories(temps);
                return Files.getFileStore(key).equals(Files.getFileStore(temps));
            } catch (IOException | RuntimeException e) {
                return true;
            }
        });
        return same ? temps.resolve(number + "-" + target.getFileName())
                : target.resolveSibling(target.getFileName() + ".eden_ld-tmp" + number);
    }

    /** Waits until every queued file is written (a flushing save, server stop, Lootr's file walk). */
    public static void flush() {
        if (PENDING.isEmpty() && writing == null) {
            return;
        }
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(FLUSH_TIMEOUT_SECONDS);
        try {
            // One writer thread: once this empty task has run, everything queued before it is on disk. Again while
            // failed writes queued a retry behind it (audit L-16), a bounded number of rounds.
            for (int round = 0; round < FLUSH_ROUNDS; round++) {
                long left = deadline - System.nanoTime();
                if (left <= 0) {
                    throw new TimeoutException();
                }
                WRITER.submit(() -> {
                }).get(left, TimeUnit.NANOSECONDS);
                if (PENDING.isEmpty()) {
                    break;
                }
            }
        } catch (TimeoutException e) {
            // The files named, so an owner knows which ones may be older than the stop (audit L-16).
            EdenLD.LOGGER.error("[Saving] World data files still not written after {} s; going on without them. "
                    + "Writing: {}; waiting: {}", FLUSH_TIMEOUT_SECONDS, writing, PENDING.keySet());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Exception e) {
            EdenLD.LOGGER.error("[Saving] Waiting for world data files failed", e);
        }
    }

    /**
     * Before a data file is read: when that file still has a write coming, it is written now. Only that file (review
     * finding 46): this used to wait for the whole writer queue, so a logout or a saved-data read at the wrong moment
     * held the server thread until every player and data file of that autosave was on disk. Now it waits at most for
     * the file the writer is on (the fair lock), then writes its own snapshot here; the writer's task for it then
     * finds nothing left to do.
     */
    public static void awaitFile(File file) {
        if (PENDING.isEmpty() && writing == null) {
            return;
        }
        Path target = file.toPath().toAbsolutePath().normalize();
        if (!PENDING.containsKey(target) && !target.equals(writing)) {
            return;
        }
        try {
            // The same bound as a flush: a writer stuck on a file doesn't hold the server forever.
            if (!WRITE_LOCK.tryLock(FLUSH_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                EdenLD.LOGGER.error("[Saving] {} still not written after {} s; reading it as it is. Writing: {}; "
                        + "waiting: {}", target, FLUSH_TIMEOUT_SECONDS, writing, PENDING.keySet());
                return;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return;
        }
        try {
            // The writer finished whatever it was on (this file's older snapshot, maybe); this one's newest is ours.
            // Marked as being written meanwhile, as the writer does, so another reader of this file (another thread's
            // awaitFile) waits for it instead of reading a half-replaced state (review of 1.3.133).
            writing = target;
            Job job = PENDING.remove(target);
            if (job != null && !writeJob(target, job)) {
                retry(target, job);
            }
        } finally {
            writing = null;
            WRITE_LOCK.unlock();
        }
    }

    /**
     * A data file that exists but failed to load (audit M-6): vanilla then builds an empty store, which the next save
     * writes over the only copy. A copy is kept first as {@code <name>.dat.broken-<millis>} beside it, so an owner can
     * repair it by hand. Called from {@code DimensionDataStorageAsyncMixin} when {@code readSavedData} returned
     * nothing for a file that is there.
     */
    public static void quarantine(File file) {
        Path source = file.toPath();
        if (!Files.isRegularFile(source)) {
            return;
        }
        Path copy = source.resolveSibling(source.getFileName() + ".broken-" + System.currentTimeMillis());
        try {
            Files.copy(source, copy, StandardCopyOption.COPY_ATTRIBUTES);
            EdenLD.LOGGER.error("[Saving] {} could not be loaded and starts empty; the unreadable file was kept as {}.",
                    source, copy.getFileName());
        } catch (IOException | RuntimeException e) {
            EdenLD.LOGGER.error("[Saving] {} could not be loaded, and keeping a copy of it failed too.", source, e);
        }
    }

    /** Temp files a killed server left behind: the real files are whole (they're only ever replaced by a move). */
    private static void clearTempFolder() {
        Path temps = tempFolder;
        if (!Files.isDirectory(temps)) {
            return;
        }
        try (Stream<Path> files = Files.list(temps)) {
            files.forEach(path -> {
                try {
                    Files.deleteIfExists(path);
                } catch (IOException e) {
                    EdenLD.LOGGER.warn("[Saving] Could not delete leftover {}", path);
                }
            });
        } catch (IOException e) {
            EdenLD.LOGGER.warn("[Saving] Could not clear {}", temps);
        }
    }
}
