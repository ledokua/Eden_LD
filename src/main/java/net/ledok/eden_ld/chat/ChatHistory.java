package net.ledok.eden_ld.chat;

import net.ledok.eden_ld.EdenLD;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.UUID;

/**
 * The recent Global chat (players and Discord), for players joining: they get the last
 * {@code chat.join_history} lines no older than {@code chat.join_history_minutes}, under a
 * header, so they can follow what's going on. Party and guild have their own history in the
 * hub; Local isn't kept. In memory only (a restart starts fresh).
 * <p>
 * Audit L-19/L-20: each line keeps its sender (null: Discord), so a joiner doesn't get lines of players they ignore,
 * lines of a sender muted now aren't replayed, and a sender BanHammer punishes ({@link #forget}) leaves the replay.
 */
public final class ChatHistory {

    private record Line(Component text, long time, @Nullable UUID sender) {
    }

    private static final Deque<Line> LINES = new ArrayDeque<>();

    private ChatHistory() {
    }

    /** A Discord line as everyone saw it (no player sender). */
    public static void add(Component line) {
        add(line, null);
    }

    /** A Global line as everyone saw it (marked, so a player hiding Global doesn't see it now either). */
    public static synchronized void add(Component line, @Nullable UUID sender) {
        int keep = EdenLD.CONFIG.chat.join_history;
        if (keep <= 0) {
            LINES.clear();
            return;
        }
        LINES.addLast(new Line(line, System.currentTimeMillis(), sender));
        while (LINES.size() > keep) {
            LINES.removeFirst();
        }
    }

    /**
     * Drops every kept line of {@code sender} (audit L-20: a muted or banned player's lines replayed to joiners for up to
     * {@code chat.join_history_minutes}). Any thread.
     */
    public static synchronized void forget(UUID sender) {
        LINES.removeIf(line -> sender.equals(line.sender()));
    }

    /** The lines a joining player gets now (see {@link #sendTo}). */
    public static synchronized java.util.List<Component> recent() {
        long oldest = System.currentTimeMillis() - EdenLD.CONFIG.chat.join_history_minutes * 60_000L;
        return LINES.stream().filter(line -> line.time() >= oldest).map(Line::text).toList();
    }

    public static synchronized void sendTo(ServerPlayer player) {
        long oldest = System.currentTimeMillis() - EdenLD.CONFIG.chat.join_history_minutes * 60_000L;
        MinecraftServer server = player.getServer();
        java.util.List<Line> recent = LINES.stream().filter(line -> line.time() >= oldest
                && (line.sender() == null || server == null || shown(server, player, line.sender()))).toList();
        if (recent.isEmpty() || EdenLD.CONFIG.chat.join_history <= 0) {
            return;
        }
        player.sendSystemMessage(ChatMarker.mark(Component.translatable("chat.eden_ld.history", recent.size())
                .withStyle(ChatFormatting.DARK_GRAY, ChatFormatting.ITALIC), ChatMarker.Kind.GLOBAL, false));
        String locale = RoleIcons.locale(player);
        for (Line line : recent) {
            player.sendSystemMessage(RoleIcons.localize(line.text(), locale));
        }
    }

    /** Whether a kept line of {@code sender} replays to {@code viewer}: not ignored, and the sender isn't muted now. */
    private static boolean shown(MinecraftServer server, ServerPlayer viewer, UUID sender) {
        return !net.ledok.eden_ld.hub.IgnoreList.ignores(server, viewer.getUUID(), sender)
                && !ChatGuard.mutedNow(sender);
    }
}
