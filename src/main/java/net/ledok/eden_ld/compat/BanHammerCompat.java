package net.ledok.eden_ld.compat;

import net.fabricmc.loader.api.FabricLoader;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.hub.HubPayloads.PunishView;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Optional BanHammer reads (its API, plus a few of 0.11.1's public internals — the IP cache and
 * the history table, which the API doesn't expose). Punishing itself goes through BanHammer's
 * commands. The reads hit its database: call them off the server thread.
 */
public final class BanHammerCompat {

    public static final boolean LOADED = FabricLoader.getInstance().isModLoaded("banhammer");

    private BanHammerCompat() {
    }

    /** A player's active punishments (bans, mutes, warnings, and IP bans of {@code ip}). */
    public static List<PunishView> active(UUID player, @Nullable String ip) {
        return LOADED ? Hook.active(player, ip) : List.of();
    }

    /** The last IP BanHammer saw the player join from; null when unknown. */
    @Nullable
    public static String lastIp(UUID player) {
        return LOADED ? Hook.lastIp(player) : null;
    }

    /** Whether BanHammer keeps a history of every punishment ({@code storeAllPunishmentsInHistory}). */
    public static boolean historyKept() {
        return LOADED && Hook.historyKept();
    }

    /** A player's past punishments, newest first (empty when no history is kept). */
    public static List<PunishView> history(UUID player) {
        return LOADED ? Hook.history(player) : List.of();
    }

    /** Everyone's latest punishments, newest first. */
    public static List<PunishView> recent(int limit) {
        return LOADED ? Hook.recent(limit) : List.of();
    }

    /**
     * When the player's active mute ends (epoch millis): 0 when not muted, {@link Long#MAX_VALUE} when permanent.
     * Reads BanHammer's database: call it off the server thread.
     */
    public static long mutedUntil(UUID player) {
        return LOADED ? Hook.mutedUntil(player) : 0;
    }

    /**
     * Runs {@code listener} with the player and when the mute ends (epoch millis, {@link Long#MAX_VALUE} = permanent)
     * whenever BanHammer mutes someone — taken from the punishment itself, which BanHammer announces before its
     * database has it (any thread).
     */
    public static void onMute(java.util.function.BiConsumer<UUID, Long> listener) {
        if (LOADED) {
            Hook.onMute(listener);
        }
    }

    /** Runs {@code listener} with the punished player whenever BanHammer punishes someone (any thread). */
    public static void onPunishment(Consumer<UUID> listener) {
        if (LOADED) {
            Hook.onPunishment(listener);
        }
    }

    /**
     * The active punishment of {@code type} (BanHammer's name: ban, ipban, mute, warn) given at {@code timeSeconds}, as
     * an opaque handle for {@link #remove} / {@link #restore} / {@link #view} (1.3.139's «Change»); null when it is gone
     * or expired. Reads BanHammer's database: call it off the server thread.
     */
    @Nullable
    public static Object findActive(UUID player, @Nullable String ip, String type, long timeSeconds) {
        return LOADED ? Hook.findActive(player, ip, type, timeSeconds) : null;
    }

    /** Removes exactly that one punishment (not every one of its type); false when nothing was removed. Off-thread. */
    public static boolean remove(Object handle) {
        return LOADED && Hook.remove(handle);
    }

    /**
     * Puts a {@link #remove removed} punishment back as it was (its own time and length): into BanHammer's active table
     * and cache only, not through its punish path (that would add a second history row, post webhooks and run warn
     * actions again); false when the database refused. Off-thread; then {@link #enforce} on the server thread.
     */
    public static boolean restore(Object handle) {
        return LOADED && Hook.restore(handle);
    }

    /** After a {@link #restore}: a put-back ban or IP ban disconnects whoever it covers that got in meanwhile. */
    public static void enforce(Object handle, net.minecraft.server.MinecraftServer server) {
        if (LOADED) {
            Hook.enforce(handle, server);
        }
    }

    /** The handle's punishment as the window shows it. */
    @Nullable
    public static PunishView view(Object handle) {
        return LOADED ? Hook.viewOf(handle) : null;
    }

    /** Whether the player has an active punishment of {@code type} given at or after {@code sinceSeconds}. Off-thread. */
    public static boolean issuedSince(UUID player, @Nullable String ip, String type, long sinceSeconds) {
        return LOADED && Hook.issuedSince(player, ip, type, sinceSeconds);
    }

    /** The only class touching BanHammer types. */
    private static final class Hook {
        private static final eu.pb4.banhammer.api.PunishmentType[] BY_PLAYER = {
                eu.pb4.banhammer.api.PunishmentType.BAN, eu.pb4.banhammer.api.PunishmentType.MUTE,
                eu.pb4.banhammer.api.PunishmentType.WARN};

        static List<PunishView> active(UUID player, @Nullable String ip) {
            List<PunishView> list = new ArrayList<>();
            try {
                for (var type : BY_PLAYER) {
                    for (var p : eu.pb4.banhammer.api.BanHammer.getPunishments(player, type)) {
                        list.add(view(p));
                    }
                }
                if (ip != null) {
                    for (var p : eu.pb4.banhammer.api.BanHammer.getPunishments(ip, eu.pb4.banhammer.api.PunishmentType.IP_BAN)) {
                        list.add(view(p));
                    }
                }
            } catch (Throwable e) {
                EdenLD.LOGGER.warn("Couldn't read BanHammer punishments", e);
            }
            list.sort(Comparator.comparingLong(PunishView::time).reversed());
            return list;
        }

        static long mutedUntil(UUID player) {
            long until = 0;
            try {
                for (var p : eu.pb4.banhammer.api.BanHammer.getPunishments(player, eu.pb4.banhammer.api.PunishmentType.MUTE)) {
                    if (p.isExpired()) {
                        continue;
                    }
                    until = Math.max(until, p.isTemporary() ? p.getExpirationDate().getTime() : Long.MAX_VALUE);
                }
            } catch (Throwable e) {
                EdenLD.LOGGER.warn("Couldn't read BanHammer mutes", e);
            }
            return until;
        }

        @Nullable
        static String lastIp(UUID player) {
            try {
                return eu.pb4.banhammer.impl.BanHammerImpl.UUID_TO_IP_CACHE.get(player);
            } catch (Throwable e) {
                return null;
            }
        }

        static boolean historyKept() {
            try {
                return eu.pb4.banhammer.impl.config.ConfigManager.getConfig().configData.storeAllPunishmentsInHistory;
            } catch (Throwable e) {
                return false;
            }
        }

        static List<PunishView> history(UUID player) {
            List<PunishView> list = new ArrayList<>();
            try {
                var database = eu.pb4.banhammer.impl.BanHammerImpl.DATABASE;
                if (database != null && historyKept()) {
                    database.getPunishmentsHistory(player.toString(), p -> list.add(view(p)));
                }
            } catch (Throwable e) {
                EdenLD.LOGGER.warn("Couldn't read BanHammer history", e);
            }
            list.sort(Comparator.comparingLong(PunishView::time).reversed());
            return list;
        }

        static List<PunishView> recent(int limit) {
            List<PunishView> list = new ArrayList<>();
            try {
                var database = eu.pb4.banhammer.impl.BanHammerImpl.DATABASE;
                if (database != null && historyKept()) {
                    database.getAllPunishmentsHistory(p -> list.add(view(p)));
                }
            } catch (Throwable e) {
                EdenLD.LOGGER.warn("Couldn't read BanHammer history", e);
            }
            list.sort(Comparator.comparingLong(PunishView::time).reversed());
            return list.size() > limit ? List.copyOf(list.subList(0, limit)) : list;
        }

        static void onMute(java.util.function.BiConsumer<UUID, Long> listener) {
            eu.pb4.banhammer.api.BanHammer.registerPunishmentEvent((punishment, silent, invisible) -> {
                if (punishment.type == eu.pb4.banhammer.api.PunishmentType.MUTE && punishment.playerUUID != null) {
                    listener.accept(punishment.playerUUID, punishment.isTemporary()
                            ? punishment.getExpirationDate().getTime() : Long.MAX_VALUE);
                }
            });
        }

        static void onPunishment(Consumer<UUID> listener) {
            eu.pb4.banhammer.api.BanHammer.registerPunishmentEvent((punishment, silent, invisible) ->
                    listener.accept(punishment.playerUUID));
        }

        @Nullable
        private static eu.pb4.banhammer.api.PunishmentType type(String name) {
            for (var type : eu.pb4.banhammer.api.PunishmentType.values()) {
                if (type.name.equals(name)) {
                    return type;
                }
            }
            return null;
        }

        private static java.util.Collection<eu.pb4.banhammer.api.PunishmentData.Synced> of(UUID player,
                                                                                         @Nullable String ip,
                                                                                         eu.pb4.banhammer.api.PunishmentType type) {
            if (type == eu.pb4.banhammer.api.PunishmentType.IP_BAN) {
                return ip == null ? List.of() : eu.pb4.banhammer.api.BanHammer.getPunishments(ip, type);
            }
            return eu.pb4.banhammer.api.BanHammer.getPunishments(player, type);
        }

        @Nullable
        static Object findActive(UUID player, @Nullable String ip, String typeName, long timeSeconds) {
            try {
                var type = type(typeName);
                if (type == null) {
                    return null;
                }
                for (var p : of(player, ip, type)) {
                    if (p.time == timeSeconds && !p.isExpired()) {
                        return p;
                    }
                }
            } catch (Throwable e) {
                EdenLD.LOGGER.warn("Couldn't read BanHammer punishments", e);
            }
            return null;
        }

        static boolean remove(Object handle) {
            boolean removed;
            try {
                removed = handle instanceof eu.pb4.banhammer.api.PunishmentData.Synced synced
                        && eu.pb4.banhammer.api.BanHammer.removePunishment(synced) > 0;
            } catch (Throwable e) {
                EdenLD.LOGGER.warn("Couldn't remove a BanHammer punishment", e);
                return false;
            }
            if (removed) {
                uncache((eu.pb4.banhammer.api.PunishmentData.Synced) handle);
            }
            return removed;
        }

        /**
         * BanHammer 0.11.1's removePunishment(Synced) only touches its database; with cachePunishmentsLocally on, its
         * chat-mute and login-ban checks read CACHED_PUNISHMENTS, which would keep enforcing the removed punishment
         * until a restart. Only its (String, type) overload clears the cache, and that one lifts every punishment of
         * the type: so the one matching entry is dropped here.
         */
        private static void uncache(eu.pb4.banhammer.api.PunishmentData.Synced synced) {
            try {
                eu.pb4.banhammer.impl.BanHammerImpl.CACHED_PUNISHMENTS.removeIf(p -> p.type == synced.type
                        && p.time == synced.time && java.util.Objects.equals(p.playerUUID, synced.playerUUID)
                        && (p.type != eu.pb4.banhammer.api.PunishmentType.IP_BAN
                        || java.util.Objects.equals(p.playerIP, synced.playerIP)));
            } catch (Throwable e) {
                EdenLD.LOGGER.warn("Couldn't drop a removed punishment from BanHammer's cache", e);
            }
        }

        /**
         * BanHammer 0.11.1's punish path also writes a history row (storeAllPunishmentsInHistory), posts the webhooks
         * and, for warnings, runs the warn actions; the original row is still in the history, so only the active
         * table and the cache get the punishment back.
         */
        static boolean restore(Object handle) {
            try {
                if (handle instanceof eu.pb4.banhammer.api.PunishmentData data
                        && eu.pb4.banhammer.impl.BanHammerImpl.DATABASE.insertPunishment(data)) {
                    if (eu.pb4.banhammer.impl.config.ConfigManager.getConfig().configData.cachePunishmentsLocally) {
                        eu.pb4.banhammer.impl.BanHammerImpl.CACHED_PUNISHMENTS.add(data);
                    }
                    return true;
                }
            } catch (Throwable e) {
                EdenLD.LOGGER.warn("Couldn't restore a BanHammer punishment", e);
            }
            return false;
        }

        static void enforce(Object handle, net.minecraft.server.MinecraftServer server) {
            try {
                if (!(handle instanceof eu.pb4.banhammer.api.PunishmentData data) || !data.type.kick || data.isExpired()) {
                    return;
                }
                for (var player : List.copyOf(server.getPlayerList().getPlayers())) {
                    boolean covered = data.type.ipBased ? java.util.Objects.equals(player.getIpAddress(), data.playerIP)
                            : player.getUUID().equals(data.playerUUID);
                    if (covered) {
                        player.connection.disconnect(data.getDisconnectMessage());
                    }
                }
            } catch (Throwable e) {
                EdenLD.LOGGER.warn("Couldn't enforce a put-back BanHammer punishment", e);
            }
        }

        @Nullable
        static PunishView viewOf(Object handle) {
            return handle instanceof eu.pb4.banhammer.api.PunishmentData data ? view(data) : null;
        }

        static boolean issuedSince(UUID player, @Nullable String ip, String typeName, long sinceSeconds) {
            try {
                var type = type(typeName);
                if (type == null) {
                    return false;
                }
                for (var p : of(player, ip, type)) {
                    if (p.time >= sinceSeconds && !p.isExpired()) {
                        return true;
                    }
                }
            } catch (Throwable e) {
                EdenLD.LOGGER.warn("Couldn't read BanHammer punishments", e);
            }
            return false;
        }

        private static PunishView view(eu.pb4.banhammer.api.PunishmentData p) {
            String admin = p.adminDisplayName == null ? "" : p.adminDisplayName.getString();
            return new PunishView(p.type.name, p.playerUUID, p.playerName == null ? "" : p.playerName, p.time,
                    p.duration, p.reason == null ? "" : p.reason, admin);
        }
    }
}
