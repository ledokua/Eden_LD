package net.ledok.eden_ld.util;

import com.mojang.authlib.GameProfile;
import net.ledok.eden_ld.mixin.GameProfileCacheAccessor;
import net.ledok.eden_ld.mixin.GameProfileInfoAccessor;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.GameProfileCache;

import java.util.Locale;
import java.util.Optional;

/**
 * Players by a typed name, without asking Mojang: online first, then the server's user cache (everyone who has
 * joined). {@code GameProfileCache.get(String)} looks a name it doesn't know up over HTTP on the calling thread, which
 * froze the server thread for every unknown name a player typed or sent (review finding 22, 1.3.130).
 */
public final class KnownPlayers {

    private KnownPlayers() {
    }

    /** The player with this name (any case), if online or known to this server; never a remote lookup. */
    public static Optional<GameProfile> byName(MinecraftServer server, String name) {
        if (name == null || name.isBlank()) {
            return Optional.empty();
        }
        String trimmed = name.trim();
        ServerPlayer online = server.getPlayerList().getPlayerByName(trimmed);
        if (online != null) {
            return Optional.of(online.getGameProfile());
        }
        GameProfileCache cache = server.getProfileCache();
        if (cache == null) {
            return Optional.empty();
        }
        Object entry = ((GameProfileCacheAccessor) cache).eden_ld$profilesByName().get(trimmed.toLowerCase(Locale.ROOT));
        GameProfile profile = entry == null ? null : ((GameProfileInfoAccessor) entry).eden_ld$profile();
        return profile == null || profile.getId() == null ? Optional.empty() : Optional.of(profile);
    }

    /**
     * Whether a command argument {@code name} that another mod resolves with {@code GameProfileArgument} (that is,
     * {@code GameProfileCache.get(String)}) lands on {@code target}, answered from memory only: an online player with
     * that name must be the target, and the user cache's entry for the name must be the target's and not about to
     * expire. An expired or missing entry would make {@code get(String)} ask Mojang on the server thread and rewrite
     * usercache.json, and a name taken over by someone else would open that newcomer's data instead.
     */
    public static boolean nameResolvesTo(MinecraftServer server, String name, java.util.UUID target) {
        if (name == null || name.isBlank() || target == null) {
            return false;
        }
        ServerPlayer online = server.getPlayerList().getPlayerByName(name);
        if (online != null && !online.getUUID().equals(target)) {
            return false;
        }
        GameProfileCache cache = server.getProfileCache();
        if (cache == null) {
            return false;
        }
        Object entry = ((GameProfileCacheAccessor) cache).eden_ld$profilesByName().get(name.toLowerCase(Locale.ROOT));
        if (entry == null) {
            return false;
        }
        GameProfileInfoAccessor info = (GameProfileInfoAccessor) entry;
        GameProfile profile = info.eden_ld$profile();
        java.util.Date expires = info.eden_ld$expirationDate();
        // A minute's margin: the command runs right after this check, but never on an entry at its edge.
        return profile != null && target.equals(profile.getId()) && expires != null
                && expires.getTime() > System.currentTimeMillis() + 60_000L;
    }

    /**
     * A player typed in a command as a name ({@link #byName}) or a uuid (with or without dashes): any uuid counts, even
     * one this server has never seen — for staff commands that work on offline wardrobes. The profile's name is the
     * known one, else "" (only the user cache is asked, never Mojang: review finding 22).
     */
    public static Optional<GameProfile> byNameOrUuid(MinecraftServer server, String text) {
        java.util.UUID uuid = text == null ? null : net.ledok.eden_ld.hub.title.TitleGrantList.uuid(text);
        if (uuid == null) {
            return byName(server, text);
        }
        ServerPlayer online = server.getPlayerList().getPlayer(uuid);
        if (online != null) {
            return Optional.of(online.getGameProfile());
        }
        GameProfileCache cache = server.getProfileCache();
        String name = cache == null ? "" : cache.get(uuid).map(GameProfile::getName).orElse("");
        return Optional.of(new GameProfile(uuid, name));
    }

    /** Names for command suggestions: everyone online. */
    public static java.util.List<String> onlineNames(MinecraftServer server) {
        return java.util.Arrays.asList(server.getPlayerNames());
    }
}
