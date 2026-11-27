package net.ledok.eden_ld.hub.wardrobe;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.ledok.eden_ld.EdenLD;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * Every player's wardrobe (themes, backgrounds, titles they own and picked), kept in its own folder outside the world
 * (1.3.134, config {@code wardrobe.json} → {@code folder}, default {@code eden_ld_wardrobe} in the server root), so a
 * new world or a season wipe doesn't take it along; moving the folder moves every wardrobe.
 * <p>
 * One small JSON file per player ({@link PlayerWardrobe}), read off the server thread when it is first needed (the
 * player joins, a gift or staff change for someone offline, someone else's profile or card) and kept in memory while
 * they are online and a while after. Changes run on the server thread on the in-memory copy, so an offline edit and the
 * player logging in meanwhile can't overwrite each other; the file is written by one background writer (temp file +
 * move): an online player's picks at most every {@link #WRITE_INTERVAL_MS} (what they own at once), an offline player's
 * at once, everyone's at leave and at the server stop; a failed write is retried every {@link #RETRY_MS}. A file
 * that isn't a wardrobe is renamed aside ({@code .broken-<millis>}), one the disk won't give is left alone; either
 * way it is logged, never written in that session, and the player has the defaults meanwhile. While a wardrobe can't
 * be saved ({@link #canSave}), buying, gifting and staff unlocks are refused, so nobody pays for a look that is gone
 * after the restart. Server thread only, except where said. Work from other threads hops over with
 * {@code OnServerThread} (never {@code server.execute}, which runs inline on the calling thread once the server is
 * stopping).
 */
public final class WardrobeStore {

    /** An online player's changes are written at most this often. */
    private static final long WRITE_INTERVAL_MS = 5_000;
    /** How long an offline player's wardrobe stays in memory after its last use (friend cards, profiles, gifts). */
    private static final long KEEP_OFFLINE_MS = 10 * 60_000;
    private static final int SWEEP_TICKS = 20;
    /** How often failed writes are tried again. */
    private static final long RETRY_MS = 5_000;

    private static final class Entry {
        final UUID player;
        PlayerWardrobe data = new PlayerWardrobe();
        boolean loaded;
        /** The file couldn't be read or used: nothing is written for this player until the next start. */
        boolean broken;
        boolean warnedBroken;
        boolean dirty;
        long lastWrite;
        long lastUsed;
        /** Reads and changes that came while the file was still loading, in order. */
        final List<Runnable> waiting = new ArrayList<>();

        Entry(UUID player) {
            this.player = player;
        }
    }

    private static final Map<UUID, Entry> ENTRIES = new HashMap<>();
    private static final WardrobeWriter WRITER = new WardrobeWriter();
    /**
     * Reads player files: two daemon threads and a queue (features review finding 4). Vanilla's {@code Util.ioPool()}
     * has no thread limit, so a bulk title grant or a long friends list (one read per wardrobe, all submitted in one
     * tick) started a thread per file on slow storage. Idle threads end after a while.
     */
    private static final ExecutorService READER = reader();
    private static final List<BiConsumer<ServerPlayer, PlayerWardrobe>> READY = new ArrayList<>();
    /** The folder for the running server; null between servers or when it couldn't be created. */
    @Nullable
    private static volatile Path root;
    private static long lastRetry;

    private WardrobeStore() {
    }

    public static void initialize() {
        ServerLifecycleEvents.SERVER_STARTING.register(WardrobeStore::start);
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % SWEEP_TICKS == 0) {
                sweep(server);
            }
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> join(server, handler.getPlayer()));
        // DISCONNECT may fire on the network thread: the leave write goes through the server thread (and the stop's
        // flush writes it when the stop never runs the hop).
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            UUID player = handler.getPlayer().getUUID();
            net.ledok.eden_ld.util.OnServerThread.run(server, () -> {
                Entry entry = ENTRIES.get(player);
                if (entry != null) {
                    write(entry);
                }
            });
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> flushAtStop());
        // Players are removed after STOPPING: anything they changed on the way out is written here.
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            flushAtStop();
            ENTRIES.clear();
            root = null;
        });
    }

    // ---------------------------------------------------------------- API

    /** The wardrobe folder of the running server (null when there is none); phase 2's titles live under it. */
    @Nullable
    public static Path folder() {
        return root;
    }

    /**
     * The player's wardrobe as it is now, live and read only (change it through {@link #update}). Until their file is
     * read — the first call starts that — it is the defaults (owns nothing, picked nothing).
     */
    public static PlayerWardrobe peek(MinecraftServer server, UUID player) {
        return entry(server, player).data;
    }

    /** A copy of {@link #peek}, safe to keep. */
    public static PlayerWardrobe get(MinecraftServer server, UUID player) {
        return peek(server, player).copy();
    }

    /** Whether the player's file has been read (or found missing or broken) this session. */
    public static boolean isLoaded(UUID player) {
        Entry entry = ENTRIES.get(player);
        return entry != null && entry.loaded;
    }

    /**
     * Whether the player's wardrobe changes are saved: false when there is no wardrobe folder this session (it couldn't
     * be created, or wardrobe.json couldn't be read), their file couldn't be read, or writes of THEIR file are failing
     * right now (features review finding 5: an unwritable folder let buys and grants through while every write failed;
     * per file, so one file that keeps failing doesn't refuse everyone's buys and grants). A change of what they own is
     * handed to the writer at once ({@link #update}), so after the first failed write the next charge is refused.
     * Known once it is loaded ({@link #whenLoaded}); before that it says true unless there is no folder or the file's
     * writes fail. Anything that charges for or grants an item checks it first.
     */
    public static boolean canSave(UUID player) {
        Path folder = root;
        Entry entry = ENTRIES.get(player);
        return folder != null && (entry == null || !entry.broken)
                && !WRITER.isFailing(WardrobeFiles.playerFile(folder, player));
    }

    /**
     * Whether writes of another wardrobe-folder file ({@link #writeLater}: rules, title data) are failing right now
     * (features review finding 5), so only saves into that file are refused.
     */
    public static boolean isWriteFailing(Path file) {
        return WRITER.isFailing(file);
    }

    /** Runs {@code then} on the server thread once the player's wardrobe is in memory: at once when it already is. */
    public static void whenLoaded(MinecraftServer server, UUID player, Runnable then) {
        whenLoaded(entry(server, player), then);
    }

    /**
     * Changes a player's wardrobe, online or offline: {@code change} runs on the server thread on the in-memory copy
     * (at once when it is loaded, else as soon as the file is read), then {@code done} (may be null) gets its result.
     * The file is written when anything changed: at once for an offline player, within {@link #WRITE_INTERVAL_MS} for
     * an online one — except a change of what they own (a purchase, gift, staff unlock or title grant), which is handed
     * to the writer at once for online players too (features review finding 6: the LC are already gone on disk, so a
     * hard kill inside the coalescing window lost a paid look). Picks and selections keep the coalescing.
     */
    public static <T> void update(MinecraftServer server, UUID player, Function<PlayerWardrobe, T> change,
                                  @Nullable Consumer<T> done) {
        Entry entry = entry(server, player);
        whenLoaded(entry, () -> {
            String before = entry.data.toJson();
            String ownedBefore = owned(entry.data);
            T result = change.apply(entry.data);
            if (!before.equals(entry.data.toJson())) {
                entry.dirty = true;
                if (server.getPlayerList().getPlayer(player) == null || !ownedBefore.equals(owned(entry.data))) {
                    write(entry);
                }
            }
            if (done != null) {
                done.accept(result);
            }
        });
    }

    /**
     * Runs {@code listener} (server thread) each time a joining player's wardrobe is ready — right after the join when
     * it already was in memory, else once their file is read. For what has to follow the wardrobe at login (phase 2:
     * title buffs).
     */
    public static void onReady(BiConsumer<ServerPlayer, PlayerWardrobe> listener) {
        READY.add(listener);
    }

    /** Writes every changed wardrobe now and waits for the writer. */
    public static void flush() {
        for (Entry entry : ENTRIES.values()) {
            write(entry);
        }
        WRITER.flush();
    }

    /**
     * {@link #flush} at the server stop (on its thread). A change still waiting for its file (an offline gift just
     * before /stop) gets the file read here, on the spot, instead of being lost with the stop's dropped tasks; failed
     * writes get one more try, and what still fails is logged.
     */
    private static void flushAtStop() {
        Path folder = root;
        for (Entry entry : List.copyOf(ENTRIES.values())) {
            if (!entry.loaded && folder != null) {
                Path file = WardrobeFiles.playerFile(folder, entry.player);
                loaded(null, entry, file, WardrobeFiles.readPlayer(file), null);
            }
            write(entry);
        }
        WRITER.retryFailed();
        WRITER.flush();
        if (!WRITER.failedFiles().isEmpty()) {
            EdenLD.LOGGER.error("[Wardrobe] These wardrobe files could NOT be written; their last changes are lost: {}",
                    WRITER.failedFiles());
        }
    }

    /** Queues any other file of the wardrobe folder (rules, title data) for the writer: written whole, in order. */
    public static void writeLater(Path file, String text) {
        WRITER.queue(file, text);
    }

    /** Runs {@code task} on the writer thread after every write queued so far: a re-read that must see them. */
    public static void afterWrites(Runnable task) {
        WRITER.submit(task);
    }

    // ---------------------------------------------------------------- inside

    private static ExecutorService reader() {
        ThreadPoolExecutor pool = new ThreadPoolExecutor(2, 2, 30, TimeUnit.SECONDS, new LinkedBlockingQueue<>(),
                task -> {
                    Thread worker = new Thread(task, "Eden_LD wardrobe reader");
                    worker.setDaemon(true);
                    return worker;
                });
        pool.allowCoreThreadTimeOut(true);
        return pool;
    }

    /** What the wardrobe owns, as one comparable string: a change of it is written at once ({@link #update}). */
    private static String owned(PlayerWardrobe data) {
        return data.themes().owned() + "|" + data.backgrounds().owned() + "|" + data.titles().owned();
    }

    private static void start(MinecraftServer server) {
        ENTRIES.clear();
        if (EdenLD.CONFIG.isUnreadable("wardrobe")) {
            // The default folder would be the wrong one: everyone empty, and looks sold again over the real files.
            root = null;
            EdenLD.LOGGER.error("[Wardrobe] config/eden_ld/wardrobe.json can't be read: wardrobes are NOT loaded or "
                    + "saved this session, and buying, gifting and unlocking looks are refused. Fix it and restart.");
            net.ledok.eden_ld.hub.profile.LookRules.load(server);
            return;
        }
        Path folder = WardrobeFiles.resolveFolder(server.getServerDirectory(), EdenLD.CONFIG.wardrobe.folder);
        // An integrated server started again right after a stop: the last session's writes end first, so the temp
        // cleanup can't delete a file the writer is still on.
        WRITER.flush();
        try {
            if (WardrobeFiles.prepare(folder, WRITER.idle())) {
                EdenLD.LOGGER.info("[Wardrobe] Created the wardrobe folder {}: everyone starts with the free looks only.",
                        folder);
            } else {
                EdenLD.LOGGER.info("[Wardrobe] Wardrobes are kept in {}", folder);
            }
            root = folder;
        } catch (IOException e) {
            root = null;
            EdenLD.LOGGER.error("[Wardrobe] Can't use the wardrobe folder {}: wardrobes are NOT loaded or saved this "
                    + "session (everyone has the free looks only; buying, gifting and unlocking looks are refused). Fix "
                    + "the folder or config/eden_ld/wardrobe.json and restart.", folder, e);
        }
        net.ledok.eden_ld.hub.profile.LookRules.load(server);
    }

    private static Entry entry(MinecraftServer server, UUID player) {
        Entry entry = ENTRIES.get(player);
        if (entry == null) {
            entry = new Entry(player);
            ENTRIES.put(player, entry);
            load(server, entry);
        }
        entry.lastUsed = System.currentTimeMillis();
        return entry;
    }

    private static void load(MinecraftServer server, Entry entry) {
        Path folder = root;
        if (folder == null) {
            // No folder this session: defaults, and nothing is written (write() checks the folder too).
            entry.loaded = true;
            return;
        }
        Path file = WardrobeFiles.playerFile(folder, entry.player);
        CompletableFuture.supplyAsync(() -> WardrobeFiles.readPlayer(file), READER)
                .whenComplete((result, error) -> net.ledok.eden_ld.util.OnServerThread.run(server,
                        () -> loaded(server, entry, file, result, error)));
    }

    /** A read file into its entry, then the work that waited for it; {@code server} null in the stop's flush. */
    private static void loaded(@Nullable MinecraftServer server, Entry entry, Path file,
                               @Nullable WardrobeFiles.Result result, @Nullable Throwable error) {
        // Gone (a stop cleared the store), or already read by the stop's flush.
        if (ENTRIES.get(entry.player) != entry || entry.loaded) {
            return;
        }
        if (result == null || error != null) {
            entry.broken = true;
            EdenLD.LOGGER.error("[Wardrobe] Reading {} failed; that player has the defaults and their file is not "
                    + "written until the next start.", file, error);
        } else if (result.status() == WardrobeFiles.Status.UNREADABLE) {
            entry.broken = true;
            EdenLD.LOGGER.error("[Wardrobe] {} can't be read from the disk ({}); it is left as it is. That player has the "
                    + "defaults, and their wardrobe is not saved (nor sold or given to) until the next start.", file,
                    result.error() == null ? "?" : result.error().toString());
        } else if (result.status() == WardrobeFiles.Status.BROKEN) {
            entry.broken = true;
            EdenLD.LOGGER.error("[Wardrobe] {} can't be read ({}); kept as {}. That player has the defaults and nothing "
                    + "is written for them until the next start: fix the file, rename it back with the server stopped.",
                    file, result.error() == null ? "?" : result.error().getMessage(),
                    result.brokenCopy() == null ? "it is (renaming failed)" : result.brokenCopy().getFileName());
        } else {
            entry.data = result.data();
        }
        entry.loaded = true;
        ServerPlayer online = server == null ? null : server.getPlayerList().getPlayer(entry.player);
        if (online != null) {
            entry.data.setName(online.getGameProfile().getName());
        }
        List<Runnable> waiting = new ArrayList<>(entry.waiting);
        entry.waiting.clear();
        waiting.forEach(WardrobeStore::runSafely);
    }

    private static void whenLoaded(Entry entry, Runnable then) {
        if (entry.loaded) {
            runSafely(then);
        } else {
            entry.waiting.add(then);
        }
    }

    private static void runSafely(Runnable task) {
        try {
            task.run();
        } catch (RuntimeException e) {
            EdenLD.LOGGER.error("[Wardrobe] A wardrobe task failed", e);
        }
    }

    /**
     * Starts reading the file at the join. Fabric's JOIN runs inside {@code placeNewPlayer}, before the player is in
     * the player list, and {@code server.execute} on the server thread runs inline — so the ready work is queued as a
     * tick task (it then runs after the join finished, with the player listed). The ready work goes to the player
     * object listed when it runs, not the joining one (features review finding 8: a respawn before the file was read
     * replaced that object, and the title effects landed on the discarded one); a relog's own join does its work.
     * Settings carry the hub theme: they were sent with the defaults at the join, so they go again once the file is in.
     */
    private static void join(MinecraftServer server, ServerPlayer player) {
        UUID uuid = player.getUUID();
        boolean readyAtJoin = entry(server, uuid).loaded;
        server.tell(new net.minecraft.server.TickTask(server.getTickCount(), () -> whenLoaded(server, uuid, () -> {
            ServerPlayer current = server.getPlayerList().getPlayer(uuid);
            if (player.hasDisconnected() || current == null || current.hasDisconnected()
                    || current.connection != player.connection) {
                return;
            }
            Entry entry = ENTRIES.get(uuid);
            if (entry != null) {
                entry.data.setName(current.getGameProfile().getName());
            }
            if (!readyAtJoin) {
                net.ledok.eden_ld.hub.HubServer.pushSettings(server, uuid);
            }
            PlayerWardrobe data = peek(server, uuid);
            for (BiConsumer<ServerPlayer, PlayerWardrobe> listener : READY) {
                try {
                    listener.accept(current, data);
                } catch (RuntimeException e) {
                    EdenLD.LOGGER.error("[Wardrobe] A wardrobe-ready listener failed for {}", uuid, e);
                }
            }
        })));
    }

    /** Hands a changed wardrobe to the writer (never a broken one's: its file must stay as staff will find it). */
    private static void write(Entry entry) {
        Path folder = root;
        if (!entry.dirty || folder == null) {
            return;
        }
        entry.dirty = false;
        entry.lastWrite = System.currentTimeMillis();
        if (entry.broken) {
            if (!entry.warnedBroken) {
                entry.warnedBroken = true;
                EdenLD.LOGGER.warn("[Wardrobe] {}'s wardrobe changed, but their file couldn't be read at load: the "
                        + "change lasts until the restart only.", entry.player);
            }
            return;
        }
        WRITER.queue(WardrobeFiles.playerFile(folder, entry.player), entry.data.toJson());
    }

    /**
     * Every second: online players' changes once {@link #WRITE_INTERVAL_MS} has passed since their last write, offline
     * ones' at once; failed writes again every {@link #RETRY_MS}; then offline wardrobes unused for
     * {@link #KEEP_OFFLINE_MS} and fully written (a failed write counts as not written) leave memory. Broken ones stay,
     * so the "never written" mark lasts the session.
     */
    private static void sweep(MinecraftServer server) {
        long now = System.currentTimeMillis();
        Path folder = root;
        if (now - lastRetry >= RETRY_MS) {
            lastRetry = now;
            WRITER.retryFailed();
        }
        Iterator<Entry> entries = ENTRIES.values().iterator();
        while (entries.hasNext()) {
            Entry entry = entries.next();
            boolean online = server.getPlayerList().getPlayer(entry.player) != null;
            if (entry.dirty && (!online || now - entry.lastWrite >= WRITE_INTERVAL_MS)) {
                write(entry);
            }
            if (!online && entry.loaded && !entry.broken && !entry.dirty && entry.waiting.isEmpty()
                    && now - entry.lastUsed > KEEP_OFFLINE_MS
                    && (folder == null || !WRITER.isPending(WardrobeFiles.playerFile(folder, entry.player)))) {
                entries.remove();
            }
        }
    }
}
