package net.ledok.eden_ld.client.chat;

import net.ledok.eden_ld.chat.ChatChannels.Channel;
import net.ledok.eden_ld.client.chat.model.ChatTabSpec;
import net.ledok.eden_ld.client.chat.panel.ChatEntry;
import net.ledok.eden_ld.client.chat.panel.MessageText;
import net.ledok.eden_ld.client.hub.HubScreen;
import net.ledok.eden_ld.client.hub.HubState;
import net.ledok.eden_ld.client.hub.Ignoring;
import net.ledok.eden_ld.client.hub.ModerationScreen;
import net.ledok.eden_ld.hub.HubPayloads;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.network.chat.Component;

/**
 * What can be done with a chat message ({@code docs/PLAN-custom-chat.md}, phase 2): reply (its channel, "@Name " in
 * the input), copy its text, open the writer's profile, ignore them, and for staff open them in the Moderation window.
 * The hover toolbar and the right-click menu both come here.
 */
public final class MessageActions {

    private MessageActions() {
    }

    /** Someone else's line (not the server's, not the player's own). */
    public static boolean fromOther(ChatEntry entry) {
        return entry.sender() != null && !entry.own();
    }

    /** Staff who may punish (the Moderation window's Players section). */
    public static boolean staff() {
        return ClientChatChannel.moderate() || HubState.homeData != null
                && (HubState.homeData.staff() & HubPayloads.HomeData.STAFF_PUNISH) != 0;
    }

    /** Into the message's channel, with "@Name " in front of what's typed. */
    public static void reply(ChatEntry entry) {
        if (entry.dm()) {
            // A private line: its conversation's tab, where typing answers it.
            ChatTabSpec tab = entry.mark() == null ? null : Conversations.spec(entry.mark().conversation());
            if (tab != null && ChatFilter.newLook()) {
                ChatTabActions.show(tab, false);
            }
            return;
        }
        Channel channel = entry.channel();
        if (channel != null && ClientChatChannel.open(channel)) {
            ClientChatChannel.select(channel);
        }
        String name = MessageText.senderName(entry);
        if (name != null && Minecraft.getInstance().screen instanceof ChatScreen chat) {
            ((net.ledok.eden_ld.mixin.ChatScreenAccessor) chat).eden_ld$insertText("@" + name + " ", false);
        }
    }

    /** «Написати» applies: someone else's line, on a server that keeps conversations. */
    public static boolean canWrite(ChatEntry entry) {
        return fromOther(entry) && Conversations.available();
    }

    /**
     * «Написати»: the DM with the line's writer — its tab with the new look (the server answers with it, shown); the
     * 1.2 look has no tabs, so "/msg Name " goes in the input (the server files it in the conversation all the same).
     */
    public static void write(ChatEntry entry) {
        if (entry.sender() == null) {
            return;
        }
        if (ChatFilter.newLook()) {
            Conversations.write(entry.sender());
            return;
        }
        String name = MessageText.senderName(entry);
        if (name != null && Minecraft.getInstance().screen instanceof ChatScreen chat) {
            ((net.ledok.eden_ld.mixin.ChatScreenAccessor) chat).eden_ld$insertText("/msg " + name + " ", false);
        }
    }

    public static void copy(ChatEntry entry) {
        Minecraft minecraft = Minecraft.getInstance();
        minecraft.keyboardHandler.setClipboard(MessageText.copyText(entry));
        minecraft.gui.setOverlayMessage(Component.translatable("chat.eden_ld.action.copied"), false);
    }

    public static void profile(ChatEntry entry) {
        if (entry.sender() != null) {
            HubScreen.openProfileOf(entry.sender());
        }
    }

    public static void ignore(ChatEntry entry) {
        if (entry.sender() != null) {
            Ignoring.toggle(entry.sender());
        }
    }

    /** A clicked message as evidence at most (1.3.140): the punish reason has room for it and its "Chat: «…»". */
    private static final int EVIDENCE_MAX = 150;

    /** «Модерувати»: the writer's page in Moderation, the punish reason prefilled with this message (1.3.140). */
    public static void moderate(ChatEntry entry) {
        String name = MessageText.senderName(entry);
        if (entry.sender() != null && name != null) {
            ModerationScreen.openPlayerFrom(null, entry.sender(), name, evidence(entry));
        }
    }

    /** The message as plain text: no § codes, one line, at most {@link #EVIDENCE_MAX} characters. */
    private static String evidence(ChatEntry entry) {
        String plain = net.minecraft.ChatFormatting.stripFormatting(MessageText.copyText(entry));
        if (plain == null) {
            return "";
        }
        plain = plain.replace('§', ' ').replaceAll("\\s+", " ").strip();
        return plain.length() > EVIDENCE_MAX ? plain.substring(0, EVIDENCE_MAX - 1).strip() + "…" : plain;
    }
}
