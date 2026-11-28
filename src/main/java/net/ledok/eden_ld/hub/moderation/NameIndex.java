package net.ledok.eden_ld.hub.moderation;

import com.mojang.authlib.GameProfile;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.util.OnServerThread;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.GameProfileCache;
import net.minecraft.world.level.storage.LevelResource;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.DirectoryIteratorException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Everyone who has joined, in memory: uuid, name, when last here and when first here (P0 of the 2026-11-27 Moderation
 * rework). The Moderation window's player search used to scan the whole profile cache on every keystroke and walk the
 * {@code playerdata} folder ({@code Files.getLastModifiedTime} per file) every time the Players section opened, both on
 * the server thread; at a few thousand players that was a visible hitch per key. Now the folder is walked once, off the
 * server thread, when the server has started, and the result is applied on the server thread; joins and quits keep it
 * current. Searches and "last seen" read only this map.
 * <p>
 * Sources, read once at start: each {@code playerdata/<uuid>.dat}'s date is when the player was last here (vanilla saves
 * it when they leave); each {@code stats/<uuid>.json}'s creation date is when they were first here (vanilla rewrites that
 * file in place, so its creation date survives; file systems without one report the change date, which is then not
 * trusted and firstSeen stays 0 = unknown). Names come from the server's user cache ({@link GameProfileCache#get(UUID)},
 * memory only, never Mojang). A uuid the cache doesn't know (the cache keeps only its 1000 most recently used names) is
 * kept with a blank name for its dates only: the search and the recent list skip it, as the old search did, but
 * {@link #lastSeen} still answers for it, so a guild member gone for months still shows when they were last here.
 * <p>
 * Players found only in the user cache (looked up by a command, never joined) are not listed: the search lists players
 * who have joined. Nothing is written to disk.
 */
public final class NameIndex {

    /** One player: {@code lastSeen} and {@code firstSeen} epoch millis, 0 when unknown. */
    public record Entry(UUID uuid, String name, long lastSeen, long firstSeen) {
    }

    private static final Map<UUID, Entry> ENTRIES = new ConcurrentHashMap<>();
    /** Bumped at every start and stop, so a folder walk from an earlier (singleplayer) server never lands in this one. */
    private static final AtomicInteger GENERATION = new AtomicInteger();
    private static volatile boolean ready;

    private NameIndex() {
    }

    static void initialize() {
        ServerLifecycleEvents.SERVER_STARTED.register(NameIndex::build);
        ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> {
            GENERATION.incrementAndGet();
            ENTRIES.clear();
            ready = false;
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
                OnServerThread.run(server, () -> joined(handler.getPlayer())));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                OnServerThread.run(server, () -> left(handler.getPlayer())));
    }

    /** Whether the start-up folder walk has landed (before it, only players who joined since are known). */
    public static boolean ready() {
        return ready;
    }

    /** A named player, or null (unknown, or known only by date: see the class javadoc). */
    @Nullable
    public static Entry get(UUID uuid) {
        Entry entry = ENTRIES.get(uuid);
        return entry == null || entry.name().isBlank() ? null : entry;
    }

    /** When this offline player was last here (epoch millis); 0 when unknown. No file IO. */
    public static long lastSeen(UUID uuid) {
        Entry entry = ENTRIES.get(uuid);
        return entry == null ? 0 : entry.lastSeen();
    }

    /** Every known player with a name (a snapshot; entries are immutable). Players known only by date are left out. */
    public static Collection<Entry> all() {
        List<Entry> named = new ArrayList<>(ENTRIES.size());
        for (Entry entry : ENTRIES.values()) {
            if (!entry.name().isBlank()) {
                named.add(entry);
            }
        }
        return named;
    }

    // ---------------------------------------------------------------- joins and quits

    private static void joined(ServerPlayer player) {
        long now = System.currentTimeMillis();
        UUID uuid = player.getUUID();
        String name = player.getGameProfile().getName();
        // A rename shows at once; the first-seen date stays (a brand-new player gets now).
        ENTRIES.compute(uuid, (key, old) -> new Entry(uuid, name, now,
                old != null && old.firstSeen() > 0 ? old.firstSeen() : now));
    }

    private static void left(ServerPlayer player) {
        long now = System.currentTimeMillis();
        UUID uuid = player.getUUID();
        String name = player.getGameProfile().getName();
        ENTRIES.compute(uuid, (key, old) -> new Entry(uuid, name, now, old == null ? 0 : old.firstSeen()));
    }

    // ---------------------------------------------------------------- the start-up walk

    private static void build(MinecraftServer server) {
        int generation = GENERATION.incrementAndGet();
        ready = false;
        Path players = server.getWorldPath(LevelResource.PLAYER_DATA_DIR);
        Path stats = server.getWorldPath(LevelResource.PLAYER_STATS_DIR);
        GameProfileCache cache = server.getProfileCache();
        long started = System.currentTimeMillis();
        CompletableFuture.supplyAsync(() -> walk(players, stats, cache)).whenComplete((found, error) -> {
            if (error != null) {
                EdenLD.LOGGER.warn("[Moderation] Couldn't index the players who have joined: {}", error.toString());
            }
            List<Entry> entries = found == null ? List.of() : found;
            OnServerThread.run(server, () -> {
                if (GENERATION.get() != generation) {
                    return;
                }
                for (Entry entry : entries) {
                    // A join or quit since the walk started knows better: keep its name and dates, fill the gaps.
                    ENTRIES.merge(entry.uuid(), entry, (now, read) -> new Entry(now.uuid(),
                            now.name().isBlank() ? read.name() : now.name(),
                            Math.max(now.lastSeen(), read.lastSeen()), earliest(now.firstSeen(), read.firstSeen())));
                }
                ready = true;
                EdenLD.LOGGER.info("[Moderation] Indexed {} players for the staff search in {} ms.", entries.size(),
                        System.currentTimeMillis() - started);
            });
        });
    }

    private static long earliest(long a, long b) {
        return a <= 0 ? b : b <= 0 ? a : Math.min(a, b);
    }

    /** Off the server thread: the folder walk. Names are looked up oldest first (see {@link #cachedName}). */
    private static List<Entry> walk(Path players, Path stats, @Nullable GameProfileCache cache) {
        record Seen(UUID uuid, long lastSeen, long firstSeen) {
        }
        List<Seen> seen = new ArrayList<>();
        if (!Files.isDirectory(players)) {
            return List.of();
        }
        try (DirectoryStream<Path> files = Files.newDirectoryStream(players, "*.dat")) {
            for (Path file : files) {
                String name = file.getFileName().toString();
                UUID uuid;
                try {
                    uuid = UUID.fromString(name.substring(0, name.length() - 4));
                } catch (IllegalArgumentException e) {
                    continue;
                }
                long last;
                try {
                    last = Files.getLastModifiedTime(file).toMillis();
                } catch (IOException e) {
                    // Gone since the listing (a save's move): the next join brings the player back.
                    continue;
                }
                seen.add(new Seen(uuid, last, firstSeen(stats.resolve(uuid + ".json"))));
            }
        } catch (IOException | DirectoryIteratorException e) {
            EdenLD.LOGGER.warn("[Moderation] Couldn't list {} for the staff search: {}", players, e.toString());
            return List.of();
        }
        seen.sort(Comparator.comparingLong(Seen::lastSeen));
        List<Entry> entries = new ArrayList<>(seen.size());
        for (Seen entry : seen) {
            // Nameless players stay for their dates (lastSeen); search and recent skip the blank name.
            String name = cache == null ? null : cachedName(cache, entry.uuid());
            entries.add(new Entry(entry.uuid(), name == null ? "" : name, entry.lastSeen(), entry.firstSeen()));
        }
        return entries;
    }

    /**
     * The cached name of a player. {@code GameProfileCache.get(UUID)} reads only its in-memory concurrent map (safe off
     * the server thread) but marks the entry as just used, and the cache keeps only its 1000 most recently used names
     * when it saves; looking players up oldest first leaves the most recently active ones the most recently used, so
     * the names the cache keeps are the ones most worth keeping.
     */
    @Nullable
    private static String cachedName(GameProfileCache cache, UUID uuid) {
        return cache.get(uuid).map(GameProfile::getName).filter(name -> !name.isBlank()).orElse(null);
    }

    /** A stats file's creation date, when the file system really keeps one; 0 otherwise. */
    private static long firstSeen(Path file) {
        try {
            BasicFileAttributes attributes = Files.readAttributes(file, BasicFileAttributes.class);
            long created = attributes.creationTime().toMillis();
            long modified = attributes.lastModifiedTime().toMillis();
            // Without a birth date Java reports the change date: equal (or later) means "not kept".
            return created > 0 && created < modified ? created : 0;
        } catch (IOException e) {
            return 0;
        }
    }
}
