package net.ledok.eden_ld.hub.moderation;

import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.chat.ChatGuard;
import net.ledok.eden_ld.chat.ChatStyle;
import net.ledok.eden_ld.command.EdenPermissions;
import net.ledok.eden_ld.compat.LuckPermsCompat;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.StringUtil;
import org.jetbrains.annotations.Nullable;

import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Staff chat (1.3.140, moderation plan 2a decision 10): {@code /s <message>} sends a line to every online player with
 * {@link EdenPermissions#STAFFCHAT}, tagged [STAFF] / [ПЕРСОНАЛ] in its own colors. {@code /s} alone toggles routing
 * the player's typed chat here ({@code ChatChannels} asks {@link #routes}; a "!g"-style prefix still picks a channel),
 * with an action bar reminder ({@link Vanish}'s reminder shows both).
 * <p>
 * Kept out of everything a public line goes through: no Fabric chat event (Minestar's Discord bridge listens to
 * {@code CHAT_MESSAGE}), not in the recent Global chat, not in {@link ChatRecall} (sent as a raw system chat packet,
 * past {@code ServerPlayer#sendSystemMessage} where the recall listens), and not in the staff audit (it is chat). The
 * server log gets it as "[Staff chat] name: text", like Eden's other channels.
 * <p>
 * The checks of Eden's channels apply ({@link ChatGuard}: length, characters and role icons, the shared rate limit),
 * except mutes: a staff member muted in public chat may still talk to staff (decision documented in README).
 */
public final class StaffChat {

    /** Players whose typed chat goes to staff chat (in memory; off again after a relog). */
    private static final Set<UUID> TOGGLED = ConcurrentHashMap.newKeySet();

    private StaffChat() {
    }

    public static void initialize() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, environment) -> dispatcher.register(
                Commands.literal("s").requires(EdenPermissions.require(EdenPermissions.STAFFCHAT))
                        .executes(context -> toggle(context.getSource()))
                        .then(Commands.argument("message", StringArgumentType.greedyString())
                                .executes(context -> {
                                    ServerPlayer player = context.getSource().getPlayerOrException();
                                    Component refused = send(player, StringArgumentType.getString(context, "message"));
                                    if (refused != null) {
                                        context.getSource().sendFailure(refused);
                                        return 0;
                                    }
                                    return 1;
                                }))));
        net.ledok.eden_ld.hub.HubServer.onLeft((server, id) -> TOGGLED.remove(id));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> TOGGLED.clear());
    }

    public static boolean may(ServerPlayer player) {
        return LuckPermsCompat.hasPermission(player, EdenPermissions.STAFFCHAT);
    }

    private static int toggle(CommandSourceStack source) throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        ServerPlayer player = source.getPlayerOrException();
        boolean on = TOGGLED.add(player.getUUID());
        if (!on) {
            TOGGLED.remove(player.getUUID());
        } else {
            // A stale "!x" one-shot must not send the next staff line to a public channel (1.3.140 review).
            net.ledok.eden_ld.chat.ChatChannels.clearOneShot(player.getUUID());
        }
        player.sendSystemMessage(Component.translatable(on ? "message.eden_ld.staffchat.toggle_on"
                : "message.eden_ld.staffchat.toggle_off").withStyle(ChatFormatting.DARK_AQUA));
        return 1;
    }

    /** Whether the player's typed chat goes here (toggled on and still holding the node). */
    public static boolean routes(ServerPlayer player) {
        if (TOGGLED.isEmpty() || !TOGGLED.contains(player.getUUID())) {
            return false;
        }
        if (!may(player)) {
            TOGGLED.remove(player.getUUID());
            return false;
        }
        return true;
    }

    public static boolean toggled(UUID player) {
        return TOGGLED.contains(player);
    }

    /**
     * For a toggled player (the reminder, every few seconds): true while they still hold the node; otherwise the toggle
     * is switched off and they are told, so their next typed line goes to their channel knowingly.
     */
    static boolean keepsToggle(ServerPlayer player) {
        if (may(player)) {
            return true;
        }
        if (TOGGLED.remove(player.getUUID())) {
            player.sendSystemMessage(Component.translatable("message.eden_ld.staffchat.lost_toggle")
                    .withStyle(ChatFormatting.RED));
        }
        return false;
    }

    /**
     * Typed chat of a player whose toggle is on ({@code ChatChannels}): sent to staff chat, or, when they lost the node
     * meanwhile, dropped with a notice (and the toggle off) — never passed on to a public channel.
     */
    public static void typedWhileToggled(ServerPlayer sender, String text) {
        if (routes(sender)) {
            sendTyped(sender, text);
            return;
        }
        sender.sendSystemMessage(Component.translatable("message.eden_ld.staffchat.lost_line")
                .withStyle(ChatFormatting.RED));
    }

    static boolean anyToggled() {
        return !TOGGLED.isEmpty();
    }

    static Set<UUID> toggledIds() {
        return Set.copyOf(TOGGLED);
    }

    /**
     * Typed chat routed here ({@code ChatChannels}, server thread): sent, or the reason in red to the sender.
     */
    public static void sendTyped(ServerPlayer sender, String text) {
        Component refused = send(sender, text);
        if (refused != null && !refused.getString().isEmpty()) {
            sender.sendSystemMessage(refused.copy().withStyle(ChatFormatting.RED));
        }
    }

    /** Sends a staff chat line; null when sent, else why not. Server thread. */
    @Nullable
    public static Component send(ServerPlayer sender, String message) {
        String text = message == null ? "" : message.trim();
        if (text.isEmpty()) {
            return null;
        }
        MinecraftServer server = sender.getServer();
        if (server == null || !may(sender)) {
            return Component.translatable("message.eden_ld.staffchat.no_permission");
        }
        if (sender.hasDisconnected() || !sender.connection.isAcceptingMessages()) {
            return Component.empty();
        }
        if (text.length() > ChatGuard.MAX_LENGTH) {
            return Component.translatable("message.eden_ld.chat.too_long", ChatGuard.MAX_LENGTH);
        }
        for (int i = 0; i < text.length(); i++) {
            if (!StringUtil.isAllowedChatCharacter(text.charAt(i))) {
                return Component.translatable("message.eden_ld.chat.illegal_characters");
            }
        }
        // Mutes don't apply here (staff talk to staff); the rate limit is the chat's own.
        if (!ChatGuard.take(sender.getUUID())) {
            return Component.translatable("message.eden_ld.chat.rate_limited");
        }
        // Links, emojis and formatting as in chat; role icons only the sender's own (ChatStyle.content).
        Component body = ChatStyle.content(sender, text).component().copy().withStyle(ChatFormatting.AQUA);
        Component line = Component.empty()
                .append(Component.translatable("chat.eden_ld.staffchat.tag")
                        .withStyle(ChatFormatting.DARK_AQUA, ChatFormatting.BOLD))
                .append(" ")
                .append(Component.literal(sender.getGameProfile().getName()).withStyle(ChatFormatting.AQUA))
                .append(Component.literal(": ").withStyle(ChatFormatting.DARK_AQUA))
                .append(body);
        ClientboundSystemChatPacket packet = new ClientboundSystemChatPacket(line, false);
        for (ServerPlayer reader : server.getPlayerList().getPlayers()) {
            if (reader == sender || may(reader)) {
                // The raw packet: not ServerPlayer#sendSystemMessage, so ChatRecall never keeps it.
                reader.connection.send(packet);
            }
        }
        EdenLD.LOGGER.info("[Staff chat] {}: {}", sender.getGameProfile().getName(), text);
        return null;
    }
}
