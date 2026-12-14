package net.ledok.eden_ld.chat;

import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.compat.BanHammerCompat;
import net.minecraft.Util;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.StringUtil;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * What text Eden sends on a channel for a player ({@link ChatChannels#send}: the hub's party and guild chat, {@code /p},
 * {@code /g}, {@code /l}) is checked against — what typed chat gets from vanilla and BanHammer: no {@code §} or control
 * characters, at most 256 characters, not while muted, and a rate limit ({@code chat.rate_limit_messages} in a row,
 * as many again every {@code chat.rate_limit_seconds}). Private group-chat names go through {@link #check} too, since
 * every member reads them (review finding 26). Other player-written text (guild names and MOTD, party names, bank tab
 * names, gift notes) uses {@link #allowedText} and {@link #mutedNow}.
 * <p>
 * Mutes come from BanHammer, whose database is never read on the server thread:
 * <ul>
 *   <li>a new mute is taken from BanHammer's punish event itself (its database write may not have landed yet);</li>
 *   <li>each online player's mutes are read off-thread at join, again while a muted player keeps trying (at most
 *       every {@value #RECHECK_MS} ms — BanHammer has no unmute event), and every {@value #REFRESH_MS} ms while a
 *       player chats, which also corrects a read that failed (BanHammer reports database errors as "no punishments");
 *   <li>empty reads lift a known mute only when at least {@value #LIFT_READS} of them in a row, spanning
 *       {@value #LIFT_MS} ms, agree (audit L-8: two reads could both hit one database outage); a staff «Change»
 *       ({@link #recheck}) is taken as is;</li>
 *   <li>a read that started before a punish event never overwrites what the event set;</li>
 *   <li>until the first read after joining lands, the player counts as muted for Eden's channels (audit L-8), for at
 *       most {@value #UNKNOWN_MS} ms (a read that never lands must not lock them out).</li>
 * </ul>
 */
public final class ChatGuard {

    /** Vanilla's chat limit. */
    public static final int MAX_LENGTH = 256;
    private static final long RECHECK_MS = 10_000;
    private static final long REFRESH_MS = 60_000;
    /** Empty reads in a row, and the time they must span, before a known mute is lifted (audit L-8). */
    private static final int LIFT_READS = 3;
    private static final long LIFT_MS = 60_000;
    /** How long after joining a player whose mutes were never read counts as muted at most (audit L-8). */
    private static final long UNKNOWN_MS = 10_000;

    /**
     * An online player's mute: when it ends (epoch millis, 0 = not muted), when it was last read ({@link Util#getMillis}),
     * a counter bumped by every punish event (a read started before one is dropped), how many empty reads in a row
     * disagreed with a known mute and since when ({@link Util#getMillis}), whether any read or event landed yet, and
     * when the entry was made (join).
     */
    private record Mute(long until, long read, int events, int doubts, long doubtSince, boolean known, long since) {

        /** Never read yet, and joined less than {@link #UNKNOWN_MS} ago. */
        boolean unknown() {
            return !known && Util.getMillis() - since < UNKNOWN_MS;
        }
    }

    private static final Map<UUID, Mute> MUTES = new ConcurrentHashMap<>();
    private static final Set<UUID> READING = ConcurrentHashMap.newKeySet();
    /** Asked for a read while one was running: one more read when it's done. */
    private static final Set<UUID> AGAIN = ConcurrentHashMap.newKeySet();
    /** The next read of these players is taken as is (a staff «Change» just rewrote their mutes: audit L-8). */
    private static final Set<UUID> TRUSTED = ConcurrentHashMap.newKeySet();
    /** Per-player token buckets: tokens left and when they were last topped up (server thread only). */
    private static final Map<UUID, double[]> BUCKETS = new ConcurrentHashMap<>();

    private ChatGuard() {
    }

    public static void initialize() {
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> net.ledok.eden_ld.util.OnServerThread.run(server, () -> {
            UUID id = handler.getPlayer().getUUID();
            if (BanHammerCompat.LOADED) {
                MUTES.put(id, new Mute(0, 0, 0, 0, 0, false, Util.getMillis()));
                read(id);
            }
        }));
        // Forgotten once they're out of the player list, unless they're back already (review finding 91: the queued
        // check that stood here ran before the removal, so it kept everything).
        net.ledok.eden_ld.hub.HubServer.onLeft((server, id) -> {
            MUTES.remove(id);
            BUCKETS.remove(id);
            TRUSTED.remove(id);
        });
        BanHammerCompat.onMute(ChatGuard::muted);
        // Audit L-20: a punished (muted, banned) player's recent Global lines no longer replay to players joining.
        BanHammerCompat.onPunishment(ChatHistory::forget);
        net.fabricmc.fabric.api.message.v1.ServerMessageEvents.ALLOW_COMMAND_MESSAGE.register(
                (message, source, params) -> allowCommandMessage(message.signedContent(), source.getPlayer()));
    }

    /**
     * {@code /me} and {@code /say} from a player (features review finding 3): refused when it holds a role icon
     * ({@code RoleIcons}) they may not use — vanilla delivers those lines itself, and Eden clients draw the icon's
     * character as the staff icon. Other senders (console, command blocks) pass.
     */
    private static boolean allowCommandMessage(String text, @Nullable ServerPlayer sender) {
        if (sender == null || RoleIcons.stripForeign(text, sender) == text) {
            return true;
        }
        sender.sendSystemMessage(Component.translatable("message.eden_ld.chat.role_icon_refused")
                .withStyle(net.minecraft.ChatFormatting.RED));
        return false;
    }

    /** Why the player can't send {@code text} now, or null when they can (one rate-limit token is taken then). */
    @Nullable
    public static Component check(ServerPlayer sender, String text) {
        if (sender.hasDisconnected() || !sender.connection.isAcceptingMessages()) {
            return Component.empty();
        }
        if (text.length() > MAX_LENGTH) {
            return Component.translatable("message.eden_ld.chat.too_long", MAX_LENGTH);
        }
        // Role icons in a line are sorted out per sender where it's styled (ChatStyle.content: only their own role's).
        if (!allowedChatText(text)) {
            return Component.translatable("message.eden_ld.chat.illegal_characters");
        }
        Mute known = MUTES.get(sender.getUUID());
        if (known != null && known.unknown()) {
            // Audit L-8: their mutes are still being read (just joined); "wait a moment" rather than "muted".
            return Component.translatable("message.eden_ld.chat.rate_limited");
        }
        if (mutedNow(sender.getUUID())) {
            return Component.translatable("message.eden_ld.chat.muted");
        }
        if (!take(sender.getUUID())) {
            return Component.translatable("message.eden_ld.chat.rate_limited");
        }
        return null;
    }

    /**
     * What vanilla allows in chat, and no role icon ({@code RoleIcons}): for names and notes others read (guild and
     * party names, MOTDs, gift notes), where Eden clients would draw a staff icon's character as the icon.
     */
    public static boolean allowedText(String text) {
        return allowedChatText(text) && RoleIcons.stripForeign(text, null).equals(text);
    }

    /** No {@code §} and no control characters — what vanilla allows in chat. */
    private static boolean allowedChatText(String text) {
        for (int i = 0; i < text.length(); i++) {
            if (!StringUtil.isAllowedChatCharacter(text.charAt(i))) {
                return false;
            }
        }
        return true;
    }

    /** Whether the player is muted, as far as the cache knows (never blocks; schedules a read when it's due). */
    public static boolean mutedNow(UUID id) {
        Mute mute = MUTES.get(id);
        if (mute == null) {
            return false;
        }
        if (mute.unknown()) {
            // Audit L-8: not read yet since joining (the read is running): muted until it lands.
            return true;
        }
        boolean muted = mute.until() > System.currentTimeMillis();
        long age = Util.getMillis() - mute.read();
        if (age > (muted ? RECHECK_MS : REFRESH_MS)) {
            read(id);
        }
        return muted;
    }

    /**
     * Reads the player's mutes again now (1.3.139's «Change»: a mute replaced by a shorter one, or by another kind,
     * would otherwise be held at the longer one by {@link #muted}'s max until the next due read). Online players only.
     */
    public static void recheck(UUID id) {
        if (MUTES.containsKey(id)) {
            TRUSTED.add(id);
        }
        read(id);
    }

    /** BanHammer just muted the player until {@code until}: taken as is, no database read. */
    private static void muted(UUID id, long until) {
        MUTES.computeIfPresent(id, (key, old) ->
                new Mute(Math.max(old.until(), until), Util.getMillis(), old.events() + 1, 0, 0, true, old.since()));
    }

    /** Reads the player's mutes off the server thread (one read at a time per player; online players only). */
    private static void read(UUID id) {
        Mute start = MUTES.get(id);
        if (!BanHammerCompat.LOADED || start == null) {
            return;
        }
        if (!READING.add(id)) {
            AGAIN.add(id);
            // The running read may have finished between the two steps: then this one starts now.
            if (!READING.add(id)) {
                return;
            }
            AGAIN.remove(id);
        }
        int events = start.events();
        boolean trusted = TRUSTED.remove(id);
        CompletableFuture.runAsync(() -> {
            long until = BanHammerCompat.mutedUntil(id);
            MUTES.computeIfPresent(id, (key, old) -> {
                if (old.events() != events) {
                    // A punish event came in meanwhile: it's newer than what this read saw.
                    return old;
                }
                long now = System.currentTimeMillis();
                long millis = Util.getMillis();
                if (!trusted && until <= now && old.until() > now) {
                    // An empty read against a known mute: an unmute, or a database error (BanHammer reports those as
                    // "no punishments"). Audit L-8: it lifts the mute only once LIFT_READS empty reads in a row,
                    // spanning LIFT_MS, agree — two reads could both hit the same outage.
                    int doubts = old.doubts() + 1;
                    long doubtSince = old.doubts() == 0 ? millis : old.doubtSince();
                    if (doubts < LIFT_READS || millis - doubtSince < LIFT_MS) {
                        return new Mute(old.until(), millis, events, doubts, doubtSince, true, old.since());
                    }
                }
                return new Mute(until, millis, events, 0, 0, true, old.since());
            });
        }, Util.ioPool()).whenComplete((ok, error) -> {
            if (error != null) {
                EdenLD.LOGGER.warn("Couldn't check whether {} is muted", id, error);
            }
            READING.remove(id);
            if (AGAIN.remove(id)) {
                read(id);
            }
        });
    }

    /**
     * A token from the player's bucket; false when they've sent too much too fast. Public for actions that put no text
     * of the player's in front of others but still reach them (a group-chat invite: review finding 26), so they share
     * the chat's pace.
     */
    public static boolean take(UUID id) {
        int capacity = EdenLD.CONFIG.chat.rate_limit_messages;
        int seconds = EdenLD.CONFIG.chat.rate_limit_seconds;
        if (capacity <= 0 || seconds <= 0) {
            return true;
        }
        long now = Util.getMillis();
        double[] bucket = BUCKETS.computeIfAbsent(id, key -> new double[]{capacity, now});
        double perMs = capacity / (seconds * 1000.0);
        bucket[0] = Math.min(capacity, bucket[0] + (now - bucket[1]) * perMs);
        bucket[1] = now;
        if (bucket[0] < 1) {
            return false;
        }
        bucket[0] -= 1;
        return true;
    }
}
