package net.ledok.eden_ld.hub.moderation;

import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
import net.minecraft.network.chat.OutgoingChatMessage;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The last {@link #KEEP} chat lines each player received (every channel, system lines and whispers), in memory only,
 * so a complaint can carry what its reporter saw ({@link ReportDesk}). Whispers remember who the other side was:
 * a complaint keeps only those between the reporter and the player they report. Kept across a relog (a reporter may
 * reconnect first) for {@link #KEEP_AFTER_LEAVE_MILLIS} after leaving, then dropped (audit L-11: offline players' rings
 * used to stay until the server stopped); all dropped on server stop. Lines arrive from any thread.
 */
public final class ChatRecall {

    static final int KEEP = 50;
    private static final int MAX_LINE = 300;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss").withZone(ZoneId.systemDefault());

    /** A received line; {@code whisperWith}: the other player's name for a whisper, else null. */
    record Line(long time, String text, @Nullable String whisperWith) {
    }

    private static final Map<UUID, Deque<Line>> LINES = new ConcurrentHashMap<>();
    /**
     * How long a player's ring outlives their leaving: as long as a complaint may still name a player who left
     * ({@code ReportsHub}'s recent list), so a reporter who reconnects to complain still has their evidence.
     */
    static final long KEEP_AFTER_LEAVE_MILLIS = 30 * 60_000L;
    /** When each offline player with a ring left; a join takes them off. */
    private static final Map<UUID, Long> LEFT = new ConcurrentHashMap<>();
    private static final int PRUNE_TICKS = 1200;
    /** Set while a private line is sent ({@link #sendPrivate}): it is kept as a whisper, not as a system line. */
    private static final ThreadLocal<Boolean> PRIVATE = ThreadLocal.withInitial(() -> false);

    private ChatRecall() {
    }

    /** The leave/join bookkeeping and a once-a-minute prune of rings past {@link #KEEP_AFTER_LEAVE_MILLIS}. */
    static void initialize() {
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                LEFT.put(handler.getPlayer().getUUID(), System.currentTimeMillis()));
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
                LEFT.remove(handler.getPlayer().getUUID()));
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % PRUNE_TICKS != 0 || LEFT.isEmpty()) {
                return;
            }
            long now = System.currentTimeMillis();
            LEFT.entrySet().removeIf(entry -> {
                if (now - entry.getValue() < KEEP_AFTER_LEAVE_MILLIS) {
                    return false;
                }
                // Back online meanwhile (a JOIN not seen, another mod's fake disconnect): keep their ring.
                if (server.getPlayerList().getPlayer(entry.getKey()) == null) {
                    LINES.remove(entry.getKey());
                }
                return true;
            });
        });
    }

    /**
     * The line's text, at most {@link #MAX_LINE} characters (audit L-11): the visit stops once that much is gathered,
     * where {@code getString()} flattened every part of every line (a long system line, a big hover-less tooltip
     * component) for every recipient only to keep its first 300 characters.
     */
    static String flatten(Component component) {
        StringBuilder out = new StringBuilder();
        component.visit((FormattedText.ContentConsumer<Boolean>) part -> {
            int room = MAX_LINE - out.length();
            if (part.length() >= room) {
                out.append(part, 0, room);
                return Optional.of(Boolean.TRUE);
            }
            out.append(part);
            return Optional.empty();
        });
        return out.toString();
    }

    /** A system line (Eden's channels, deaths, joins, notices); action-bar lines aren't kept. */
    public static void system(UUID player, Component line) {
        if (!PRIVATE.get()) {
            add(player, flatten(line), null);
        }
    }

    /**
     * Sends a line of a private conversation (1.3.94, {@code chat.dm.DirectMessages}) and keeps it as a whisper with
     * {@code with} (the other player's name in a DM): a complaint carries it only when {@code with} is the player
     * reported. Group lines pass a partner no name can match ({@code DmRules.GROUP_PARTNER}), so they never do.
     */
    public static void sendPrivate(net.minecraft.server.level.ServerPlayer player, Component line, String with) {
        add(player.getUUID(), flatten(line), with);
        PRIVATE.set(true);
        try {
            player.sendSystemMessage(line);
        } finally {
            PRIVATE.set(false);
        }
    }

    /** A signed chat line: a player's message, or a whisper (incoming or the sender's own copy). */
    public static void chat(UUID player, OutgoingChatMessage message, ChatType.Bound bound) {
        String text = flatten(bound.decorate(message.content()));
        String with = null;
        var key = bound.chatType().unwrapKey().orElse(null);
        if (key != null && key.equals(ChatType.MSG_COMMAND_INCOMING)) {
            with = bound.name().getString();
        } else if (key != null && key.equals(ChatType.MSG_COMMAND_OUTGOING)) {
            with = bound.targetName().map(Component::getString).orElse("");
        }
        add(player, text, with);
    }

    private static void add(UUID player, String text, @Nullable String whisperWith) {
        if (text == null || text.isBlank()) {
            return;
        }
        String line = text.length() > MAX_LINE ? text.substring(0, MAX_LINE) : text;
        Deque<Line> lines = LINES.computeIfAbsent(player, id -> new ArrayDeque<>());
        synchronized (lines) {
            lines.addLast(new Line(System.currentTimeMillis(), line, whisperWith));
            while (lines.size() > KEEP) {
                lines.removeFirst();
            }
        }
    }

    /**
     * What {@code player} received, oldest first, as "[HH:mm:ss] text" ("[HH:mm:ss] [whisper] …" for whispers):
     * whispers only with {@code whisperPartner} (none when null).
     */
    static List<String> recall(UUID player, @Nullable String whisperPartner) {
        Deque<Line> lines = LINES.get(player);
        List<String> out = new ArrayList<>();
        if (lines == null) {
            return out;
        }
        synchronized (lines) {
            for (Line line : lines) {
                if (line.whisperWith() != null) {
                    if (whisperPartner == null || !whisperPartner.equalsIgnoreCase(line.whisperWith())) {
                        continue;
                    }
                    out.add("[" + TIME.format(Instant.ofEpochMilli(line.time())) + "] [whisper] " + line.text());
                } else {
                    out.add("[" + TIME.format(Instant.ofEpochMilli(line.time())) + "] " + line.text());
                }
            }
        }
        return out;
    }

    static void clear() {
        LINES.clear();
        LEFT.clear();
    }
}
