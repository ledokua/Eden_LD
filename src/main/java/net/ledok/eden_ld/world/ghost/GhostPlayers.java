package net.ledok.eden_ld.world.ghost;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.mixin.ghost.ChunkMapGhostAccessor;
import net.ledok.eden_ld.mixin.ghost.DistanceManagerGhostAccessor;
import net.ledok.eden_ld.mixin.ghost.EntityLookupGhostAccessor;
import net.ledok.eden_ld.mixin.ghost.EntityManagerGhostAccessor;
import net.ledok.eden_ld.mixin.ghost.EntitySectionStorageGhostAccessor;
import net.ledok.eden_ld.mixin.ghost.EntityTickListGhostAccessor;
import net.ledok.eden_ld.mixin.ghost.ServerLevelGhostAccessor;
import net.ledok.eden_ld.mixin.ghost.TrackedEntityGhostAccessor;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.PlayerMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.entity.EntitySection;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Ghost players (1.3.155): a {@link ServerPlayer} object still registered in a level it no longer lives in.
 * <p>
 * Cause seen on live (1.3.133–1.3.153): a cross-dimension teleport inside Fabric's JOIN event registered a player in
 * two levels; leaving cleaned only the level its entity callback pointed at, so the other kept a ghost (entity
 * lookup, section, tick list, chunk tracker, player ticket, players list). Coming back into that level, vanilla's
 * {@code ServerLevel.addPlayer} found the "duplicate" (the same object), removed it with DISCARDED (which removed
 * the arriving player itself) and then refused to add it: the player was stuck.
 * <p>
 * The root cause was fixed in 1.3.154; this is the safety net:
 * <ul>
 *   <li>{@link #beforeAdd}: a stale entry in the level a player enters (the player itself, a removed copy, or a copy
 *       living in another level) is purged, so vanilla adds the player normally;</li>
 *   <li>{@link #afterDimensionChange} / {@link #afterLeave}: after a dimension change, logout or respawn, no level but
 *       the player's own may still hold that object;</li>
 *   <li>{@link #purge} clears only indexes: it never calls {@code remove} on the entity, so the entity's level
 *       callback (which may belong to its real level) and its removal reason stay as they are.</li>
 * </ul>
 * Each cleanup logs a WARN "[Ghost] …" with the stack of the call that found it. Switch: world_safety.json
 * {@code ghost_player_guard}.
 */
public final class GhostPlayers {

    private GhostPlayers() {
    }

    /** Set by {@code /eden debug ghost} while it leaves a ghost on purpose: the checks would clean it at once. */
    private static int suppressed;

    private static Method fixesSeen;
    private static boolean fixesSeenLooked;

    static boolean enabled() {
        return suppressed == 0 && (EdenLD.CONFIG == null || EdenLD.CONFIG.world_safety.ghost_player_guard);
    }

    static void suppress(boolean on) {
        suppressed += on ? 1 : -1;
    }

    /** {@code ServerLevel.addPlayer} HEAD. */
    public static void beforeAdd(ServerLevel level, ServerPlayer player) {
        if (!enabled()) {
            return;
        }
        Entity existing = level.getEntity(player.getUUID());
        if (existing == null) {
            if (player.level() != level) {
                // Vanilla never adds a player to a level other than its own: this creates a ghost (the 1.3.133 bug).
                EdenLD.LOGGER.warn("[Ghost] {} is being added to {} but lives in {}: it will be registered in both "
                                + "(the leak checks clean the extra entry later).", player.getScoreboardName(), dim(level),
                        dim(player.level()), new Throwable("caller"));
            }
            return;
        }
        String reason;
        if (existing == player) {
            reason = "the arriving player itself is still registered there (left without being cleaned)";
        } else if (existing.isRemoved()) {
            reason = "an old copy removed as " + existing.getRemovalReason() + " is still registered there";
        } else if (existing.level() != level) {
            reason = "a copy that lives in " + dim(existing.level()) + " is still registered there";
        } else {
            return; // a different, live player with this UUID in this level: vanilla's duplicate handling
        }
        if (!(existing instanceof ServerPlayer ghost)) {
            return;
        }
        EdenLD.LOGGER.warn("[Ghost] {} entering {}: {}; purging the stale entry instead of removing the player.",
                player.getScoreboardName(), dim(level), reason, new Throwable("caller"));
        purge(level, ghost);
    }

    /** {@code ServerPlayer.changeDimension} RETURN (a real change). */
    public static void afterDimensionChange(ServerPlayer player) {
        if (!enabled() || player.getServer() == null) {
            return;
        }
        for (ServerLevel level : player.getServer().getAllLevels()) {
            if (level != player.level() && level.getEntity(player.getUUID()) == player) {
                EdenLD.LOGGER.warn("[Ghost] {} moved to {} but is still registered in {}; purging it there.",
                        player.getScoreboardName(), dim(player.level()), dim(level), new Throwable("caller"));
                purge(level, player);
            }
        }
    }

    /** {@code PlayerList.remove} TAIL (logout) and {@code PlayerList.respawn} RETURN (the old object). */
    public static void afterLeave(ServerPlayer player, String event) {
        if (!enabled() || player.getServer() == null) {
            return;
        }
        for (ServerLevel level : player.getServer().getAllLevels()) {
            if (level.getEntity(player.getUUID()) == player) {
                EdenLD.LOGGER.warn("[Ghost] {} is still registered in {} after {}; purging it there.",
                        player.getScoreboardName(), dim(level), event, new Throwable("caller"));
                purge(level, player);
            }
        }
    }

    /**
     * Removes {@code ghost} from every index of {@code level}, only where an index holds this exact object. Never
     * throws: a failure is logged and the login/teleport goes on.
     */
    public static void purge(ServerLevel level, ServerPlayer ghost) {
        List<String> done = new ArrayList<>();
        try {
            purgeEntityManager(level, ghost, done);
            purgeTickList(level, ghost, done);
            purgeChunkMap(level, ghost, done);
            List<ServerPlayer> players = ((ServerLevelGhostAccessor) level).eden_ld$players();
            if (players.removeIf(p -> p == ghost)) {
                level.updateSleepingPlayerList();
                done.add("players list");
            }
            EdenLD.LOGGER.warn("[Ghost] Purged {} from {}: {}.", ghost.getScoreboardName(), dim(level),
                    done.isEmpty() ? "nothing held it" : String.join(", ", done));
        } catch (Throwable t) {
            EdenLD.LOGGER.error("[Ghost] Purging {} from {} failed after {}.", ghost.getScoreboardName(), dim(level),
                    done, t);
        }
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void purgeEntityManager(ServerLevel level, ServerPlayer ghost, List<String> done) {
        EntityManagerGhostAccessor manager =
                (EntityManagerGhostAccessor) ((ServerLevelGhostAccessor) level).eden_ld$entityManager();
        EntityLookupGhostAccessor lookup = (EntityLookupGhostAccessor) manager.eden_ld$visibleEntityStorage();
        boolean byUuid = lookup.eden_ld$byUuid().remove(ghost.getUUID(), ghost);
        boolean byId = lookup.eden_ld$byId().remove(ghost.getId(), ghost);
        if (byUuid || byId) {
            done.add("entity lookup" + (byUuid && byId ? "" : byUuid ? " (by UUID)" : " (by id)"));
            // Only when the lookup was ours: another entity of this UUID would still own the known-UUID entry.
            if (byUuid && manager.eden_ld$knownUuids().remove(ghost.getUUID())) {
                done.add("known UUIDs");
            }
        }
        Long2ObjectMap<? extends EntitySection<?>> sections =
                ((EntitySectionStorageGhostAccessor) manager.eden_ld$sectionStorage()).eden_ld$sections();
        LongArrayList emptied = new LongArrayList();
        List<EntitySection<?>> emptiedSections = new ArrayList<>();
        for (Long2ObjectMap.Entry<? extends EntitySection<?>> entry : sections.long2ObjectEntrySet()) {
            EntitySection section = entry.getValue();
            if (section.remove(ghost)) {
                emptied.add(entry.getLongKey());
                emptiedSections.add(section);
            }
        }
        for (int i = 0; i < emptied.size(); i++) {
            manager.eden_ld$removeSectionIfEmpty(emptied.getLong(i), emptiedSections.get(i));
            done.add("section " + SectionPos.of(emptied.getLong(i)));
        }
    }

    private static void purgeTickList(ServerLevel level, ServerPlayer ghost, List<String> done) {
        var tickList = ((ServerLevelGhostAccessor) level).eden_ld$entityTickList();
        if (((EntityTickListGhostAccessor) tickList).eden_ld$active().get(ghost.getId()) == ghost) {
            tickList.remove(ghost); // vanilla's remove: safe while the list is being iterated
            done.add("tick list");
        }
    }

    private static void purgeChunkMap(ServerLevel level, ServerPlayer ghost, List<String> done) {
        ChunkMap chunkMap = level.getChunkSource().chunkMap;
        ChunkMapGhostAccessor access = (ChunkMapGhostAccessor) chunkMap;
        Long2ObjectMap<ObjectSet<ServerPlayer>> perChunk =
                ((DistanceManagerGhostAccessor) chunkMap.getDistanceManager()).eden_ld$playersPerChunk();
        LongArrayList ticketChunks = new LongArrayList();
        for (Long2ObjectMap.Entry<ObjectSet<ServerPlayer>> entry : perChunk.long2ObjectEntrySet()) {
            if (entry.getValue().contains(ghost)) {
                ticketChunks.add(entry.getLongKey());
            }
        }
        PlayerMap playerMap = access.eden_ld$playerMap();
        boolean inPlayerMap = playerMap.getAllPlayers().contains(ghost);
        Object tracked = access.eden_ld$entityMap().get(ghost.getId());
        boolean ours = tracked != null && ((TrackedEntityGhostAccessor) tracked).eden_ld$entity() == ghost;
        if (ours) {
            // Vanilla's removeEntity: stops tracking (tells this level's watchers the ghost is gone), drops the ghost
            // from every other tracker's watchers and from the player map. Marking the ghost "ignored" first makes it
            // skip the player-ticket removal, which would use the ghost's lastSectionPos (set by the level it really
            // is in) and miss; the tickets are removed below from where they really are. Its chunk view is only
            // touched when the ghost's level is this one, and then it was reset to EMPTY by the level it left
            // (EMPTY → EMPTY); if not, the forget packets are for chunks the client no longer has.
            Collection<Object> seen = fixesSeenSnapshot(ghost, level);
            playerMap.ignorePlayer(ghost);
            access.eden_ld$removeEntity(ghost);
            restoreFixesSeen(ghost, seen);
            done.add("entity tracker");
        } else if (inPlayerMap) {
            playerMap.removePlayer(ghost);
        }
        if (inPlayerMap) {
            done.add("player map");
        }
        for (int i = 0; i < ticketChunks.size(); i++) {
            long key = ticketChunks.getLong(i);
            ObjectSet<ServerPlayer> set = perChunk.get(key);
            if (set != null && set.contains(ghost)) {
                // Vanilla's removePlayer: drops the player ticket when the chunk has no player left.
                chunkMap.getDistanceManager().removePlayer(SectionPos.of(new ChunkPos(key), 0), ghost);
                done.add("player ticket " + new ChunkPos(key));
            }
        }
    }

    /**
     * Fixes_LD keeps a per-player index of the trackers a player is seen by, and clears it all when any level's
     * {@code ChunkMap.removeEntity} runs for that player. When the ghost's real level is another one, keep the
     * entries of that level (this level's own entries are dropped by Fixes_LD's tracker hooks / its stale check).
     */
    private static Collection<Object> fixesSeenSnapshot(ServerPlayer ghost, ServerLevel level) {
        if (ghost.level() == level) {
            return null;
        }
        Set<Object> seen = fixesSeen(ghost);
        if (seen == null || seen.isEmpty()) {
            return null;
        }
        Map<Object, Boolean> here = new IdentityHashMap<>();
        for (Object tracked : ((ChunkMapGhostAccessor) level.getChunkSource().chunkMap).eden_ld$entityMap().values()) {
            here.put(tracked, Boolean.TRUE);
        }
        List<Object> keep = new ArrayList<>();
        for (Object tracked : seen) {
            if (!here.containsKey(tracked)) {
                keep.add(tracked);
            }
        }
        return keep;
    }

    private static void restoreFixesSeen(ServerPlayer ghost, Collection<Object> keep) {
        if (keep != null && !keep.isEmpty()) {
            Set<Object> seen = fixesSeen(ghost);
            if (seen != null) {
                seen.addAll(keep);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static Set<Object> fixesSeen(ServerPlayer player) {
        if (!fixesSeenLooked) {
            fixesSeenLooked = true;
            try {
                fixesSeen = ServerPlayer.class.getMethod("fixes_ld$seen");
            } catch (NoSuchMethodException | RuntimeException ignored) {
                fixesSeen = null; // Fixes_LD absent (or older): nothing to keep
            }
        }
        if (fixesSeen == null) {
            return null;
        }
        try {
            return (Set<Object>) fixesSeen.invoke(player);
        } catch (ReflectiveOperationException | RuntimeException e) {
            return null;
        }
    }

    static String dim(net.minecraft.world.level.Level level) {
        return level.dimension().location().toString();
    }
}
