package net.ledok.eden_ld.chat;

import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.compat.LuckPermsCompat;
import net.ledok.eden_ld.hub.HubPayloads;
import net.ledok.eden_ld.hub.HubRateLimit;
import net.ledok.eden_ld.hub.HubServer;
import net.ledok.eden_ld.hub.HubSettings;
import net.ledok.eden_ld.hub.guild.Guild;
import net.ledok.eden_ld.hub.guild.GuildManager;
import net.ledok.eden_ld.hub.guild.GuildServer;
import net.ledok.eden_ld.hub.party.Party;
import net.ledok.eden_ld.hub.party.PartyManager;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.ChatType;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.OutgoingChatMessage;
import net.minecraft.network.chat.PlayerChatMessage;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Eden's chat: every chat message goes to one channel — GLOBAL (everyone; the only one the
 * Minestar Discord bridge sees), LOCAL (players nearby), PARTY or GUILD. A player types into
 * their chosen channel (switched in the chat screen, or {@code /ch}); "!g" "!l" "!p" "!gd" at
 * the start send one message elsewhere. {@code /p}, {@code /g}, {@code /l} and the hub chat
 * panels come through here too.
 * <p>
 * Eden delivers every message itself (it replaces Styled Chat): typed chat stays signed player
 * chat, shown with Eden's chat type ("%s%s": the sender line from {@link ChatStyle}, then the
 * message). Minestar's bridge listens to Fabric's CHAT_MESSAGE, which only GLOBAL fires.
 */
public final class ChatChannels {

    public enum Channel {
        GLOBAL("!g"), LOCAL("!l"), PARTY("!p"), GUILD("!gd");

        public final String prefix;

        Channel(String prefix) {
            this.prefix = prefix;
        }

        /** Longest prefix first: "!gd" before "!g". */
        private static final Channel[] BY_PREFIX = {GUILD, GLOBAL, LOCAL, PARTY};
        private static final Channel[] VALUES = values();

        public static Channel of(int ordinal) {
            return ordinal >= 0 && ordinal < VALUES.length ? VALUES[ordinal] : GLOBAL;
        }

        /**
         * The channel a typed "!x message" asks for (the prefix in any case, then a space); null without a prefix.
         * Allocates nothing: the chat's input glyph asks every frame.
         */
        @Nullable
        public static Channel byPrefix(String text) {
            for (Channel channel : BY_PREFIX) {
                int length = channel.prefix.length();
                if (text.length() > length && text.charAt(length) == ' '
                        && text.regionMatches(true, 0, channel.prefix, 0, length)) {
                    return channel;
                }
            }
            return null;
        }
    }

    /** "%s%s": the sender line, then the message (data/eden_ld/chat_type/chat.json). */
    public static final ResourceKey<ChatType> CHAT_TYPE = ResourceKey.create(Registries.CHAT_TYPE,
            ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, "chat"));

    /** Grants the chat screen's emoji picker button (typing :name: works for everyone). */
    public static final String PERMISSION_EMOJI_PICKER = "eden_ld.emoji_picker";

    /**
     * A one-shot channel ("!g hi") the client announced just before the chat line. 1.3.140 review: kept only
     * {@link #ONE_SHOT_MILLIS} — a line that never arrived as chat (muted by BanHammer, "!g /cmd", hidden chat) must not
     * redirect a later one (a staff-chat line onto a public channel).
     */
    private static final Map<UUID, OneShot> ONE_SHOT = new ConcurrentHashMap<>();
    private static final long ONE_SHOT_MILLIS = 2000;

    private record OneShot(Channel channel, long at) {
    }
    /**
     * Each player's last message still waiting for a pasted emoji to be fetched: later messages
     * wait behind it — signed chat must reach everyone in the order it was sent.
     */
    private static final Map<UUID, java.util.concurrent.CompletableFuture<Void>> WAITING = new ConcurrentHashMap<>();
    /** Set while Eden re-broadcasts a join/leave message it restyled. */
    private static boolean announcing;
    /** The server's own system-only rules, cleaned once (on start and /reload) for every join to send. */
    private static HubPayloads.ChatSystemOnly systemOnly = new HubPayloads.ChatSystemOnly(List.of(), List.of(),
            List.of());

    private ChatChannels() {
    }

    public static void initialize() {
        if (net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("styledchat")) {
            EdenLD.LOGGER.warn("[Chat] Styled Chat is installed: it re-formats every chat message and breaks Eden's "
                    + "channels and chat format. Remove it (Eden replaces it).");
        }
        net.ledok.eden_ld.chat.emoji.EmojiRegistry.initialize();
        ChatGuard.initialize();
        ServerMessageEvents.ALLOW_CHAT_MESSAGE.register(ChatChannels::onChat);
        ServerMessageEvents.ALLOW_GAME_MESSAGE.register(ChatChannels::onGameMessage);
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.ChatChannelSelect.TYPE, (payload, context) -> {
            // Audit M-2: each switch writes the player's settings and pushes the state back.
            if (HubRateLimit.CHAT_SETTING.allow(context.player())) {
                select(context.player(), Channel.of(payload.channel()));
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.ChatOneShot.TYPE,
                (payload, context) -> ONE_SHOT.put(context.player().getUUID(),
                        new OneShot(Channel.of(payload.channel()), System.currentTimeMillis())));
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
                server.execute(() -> {
                    pushState(handler.getPlayer());
                    sendKnownGuests(server, handler.getPlayer());
                    ChatHistory.sendTo(handler.getPlayer());
                }));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> net.ledok.eden_ld.util.OnServerThread.run(server, () -> {
            ONE_SHOT.remove(handler.getPlayer().getUUID());
            WAITING.remove(handler.getPlayer().getUUID());
        }));
        // System-only lines (chat_system_only.json): sent at once on join, ahead of other mods' join lines where it
        // can be, and to everyone again on /reload.
        loadSystemOnly();
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
                net.ledok.eden_ld.util.OnServerThread.run(server, () -> pushSystemOnly(handler.getPlayer())));
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.END_DATA_PACK_RELOAD.register(
                (server, resources, success) -> {
                    EdenLD.CONFIG.reloadSystemOnly();
                    loadSystemOnly();
                    server.getPlayerList().getPlayers().forEach(ChatChannels::pushSystemOnly);
                });
        // Granting or revoking the emoji picker applies live.
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STARTED.register(started ->
                LuckPermsCompat.onUserDataChange(() -> started.execute(() -> pushStateAll(started))));
    }

    // ---------------------------------------------------------------- channel choice

    public static boolean available(ServerPlayer player, Channel channel) {
        MinecraftServer server = player.getServer();
        if (server == null) {
            return false;
        }
        return switch (channel) {
            case GLOBAL, LOCAL -> true;
            case PARTY -> PartyManager.get(server).partyOf(player.getUUID()) != null;
            case GUILD -> GuildManager.get(server).guildOf(player.getUUID()) != null;
        };
    }

    /** The channel the player types into; their choice falls back to GLOBAL while unavailable. */
    public static Channel selected(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        Channel chosen = server == null ? Channel.GLOBAL
                : Channel.of(HubSettings.chatChannel(server, player.getUUID()));
        return available(player, chosen) ? chosen : Channel.GLOBAL;
    }

    /** Switches the player's channel; false (and nothing stored) when it isn't open to them. */
    public static boolean select(ServerPlayer player, Channel channel) {
        MinecraftServer server = player.getServer();
        boolean ok = server != null && available(player, channel);
        if (ok) {
            HubSettings.setChatChannel(server, player.getUUID(), channel.ordinal());
        }
        pushState(player);
        return ok;
    }

    /** Tells the client its channel and which ones are open (the chat screen's badge). */
    public static void pushState(ServerPlayer player) {
        if (!player.hasDisconnected() && ServerPlayNetworking.canSend(player, HubPayloads.ChatChannelState.TYPE)) {
            ServerPlayNetworking.send(player, new HubPayloads.ChatChannelState(selected(player).ordinal(),
                    available(player, Channel.PARTY), available(player, Channel.GUILD),
                    LuckPermsCompat.hasPermission(player, PERMISSION_EMOJI_PICKER),
                    (net.ledok.eden_ld.command.EdenPermissions.staff(player) & HubPayloads.HomeData.STAFF_PUNISH) != 0));
        }
    }

    /** Party or guild membership changed somewhere: everyone's open channels may have. */
    public static void pushStateAll(MinecraftServer server) {
        server.getPlayerList().getPlayers().forEach(ChatChannels::pushState);
    }

    // ---------------------------------------------------------------- system-only lines

    /**
     * Tells the client the server's own system-only rules, on top of its built-in ones (1.3.2+ clients: older ones
     * don't know the payload, and nothing else changed for them).
     */
    public static void pushSystemOnly(ServerPlayer player) {
        if (!player.hasDisconnected() && ServerPlayNetworking.canSend(player, HubPayloads.ChatSystemOnly.TYPE)) {
            ServerPlayNetworking.send(player, systemOnly);
        }
    }

    /** Cleans chat_system_only.json's lists once, saying in the log what it leaves out and why. */
    private static void loadSystemOnly() {
        net.ledok.eden_ld.config.EdenConfig.SystemOnly lists = EdenLD.CONFIG.chat_system_only;
        systemOnly = new HubPayloads.ChatSystemOnly(cleanSystemOnly(lists.keys, SystemOnlyRules.Part.KEYS),
                cleanSystemOnly(lists.text, SystemOnlyRules.Part.TEXT),
                cleanSystemOnly(lists.keep, SystemOnlyRules.Part.KEEP));
    }

    private static List<String> cleanSystemOnly(List<String> list, SystemOnlyRules.Part part) {
        String name = part.name().toLowerCase(Locale.ROOT);
        return SystemOnlyRules.clean(list, part, (entry, why) ->
                EdenLD.LOGGER.warn("[Chat] chat_system_only.json: ignoring \"{}\" in {} ({})", entry, name, why));
    }

    // ---------------------------------------------------------------- sending

    /** Typed chat: routed to its channel and delivered by Eden, never by vanilla. */
    /** Drops a pending one-shot channel (the {@code /s} toggle was switched on, 1.3.140 review). */
    public static void clearOneShot(UUID player) {
        ONE_SHOT.remove(player);
    }

    private static boolean onChat(PlayerChatMessage message, ServerPlayer sender, ChatType.Bound params) {
        String text = message.signedContent();
        OneShot oneShot = ONE_SHOT.remove(sender.getUUID());
        Channel channel = oneShot != null && System.currentTimeMillis() - oneShot.at() <= ONE_SHOT_MILLIS
                ? oneShot.channel() : null;
        if (channel == null) {
            // A client without Eden sends "!l hi" as is: route it, and hide the prefix.
            Channel typed = Channel.byPrefix(text);
            if (typed != null) {
                channel = typed;
                text = text.substring(typed.prefix.length()).trim();
            } else if (net.ledok.eden_ld.hub.moderation.StaffChat.toggled(sender.getUUID())) {
                // The /s toggle (1.3.140): typed chat goes to staff chat, never through a channel or a chat event; a
                // toggle whose node is gone drops the line with a notice instead of making it public.
                net.ledok.eden_ld.hub.moderation.StaffChat.typedWhileToggled(sender, text);
                return false;
            } else {
                channel = selected(sender);
            }
        }
        if (net.ledok.eden_ld.hub.moderation.Vanish.refusesChat(sender)) {
            // Vanished (1.3.140): any channel line would show them; /s still works.
            sender.sendSystemMessage(net.ledok.eden_ld.hub.moderation.Vanish.chatRefused());
            return false;
        }
        if (!text.isEmpty()) {
            Channel target = channel;
            String body = text;
            inOrder(sender, body, () -> {
                Component error = deliver(sender, target, message, body);
                if (error != null) {
                    sender.sendSystemMessage(error.copy().withStyle(ChatFormatting.RED));
                }
            });
        }
        return false;
    }

    /**
     * Runs a player's delivery now — or, when the text pastes an emoji not known yet (a FakeNitro
     * image link) or an earlier message of theirs is still waiting, once that's done, in order.
     */
    private static void inOrder(ServerPlayer sender, String text, Runnable delivery) {
        MinecraftServer server = sender.getServer();
        if (server == null) {
            return;
        }
        java.util.concurrent.CompletableFuture<Void> guests =
                net.ledok.eden_ld.chat.emoji.EmojiRegistry.fetchGuests(server, text, sender.getUUID());
        java.util.concurrent.CompletableFuture<Void> previous = WAITING.get(sender.getUUID());
        boolean behind = previous != null && !previous.isDone();
        if (!behind && guests.isDone()) {
            delivery.run();
            return;
        }
        java.util.concurrent.CompletableFuture<Void> ready = behind
                ? java.util.concurrent.CompletableFuture.allOf(previous, guests) : guests;
        java.util.concurrent.CompletableFuture<Void> next = ready.handle((ok, error) -> null)
                .thenRunAsync(() -> {
                    if (!sender.hasDisconnected()) {
                        delivery.run();
                    }
                }, server);
        WAITING.put(sender.getUUID(), next);
    }

    /**
     * Sends plain text on a channel ({@code /p}, {@code /g}, {@code /l}, hub chat panels) —
     * shown like typed chat. Returns an error component, or null when delivered.
     */
    @Nullable
    public static Component send(ServerPlayer sender, Channel channel, String message) {
        String trimmed = message == null ? "" : message.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        // Checked now so the command can answer; delivered in order with the player's chat.
        Component unavailable = available(sender, channel) ? null : switch (channel) {
            case PARTY -> Component.translatable("message.eden_ld.party.not_in_party");
            case GUILD -> Component.translatable("message.eden_ld.guild.not_in_guild");
            default -> null;
        };
        if (unavailable != null) {
            return unavailable;
        }
        if (net.ledok.eden_ld.hub.moderation.Vanish.refusesChat(sender)) {
            return net.ledok.eden_ld.hub.moderation.Vanish.chatRefused();
        }
        // What typed chat gets from vanilla and BanHammer: allowed characters, length, mutes, a rate limit.
        Component refused = ChatGuard.check(sender, trimmed);
        if (refused != null) {
            return refused;
        }
        inOrder(sender, trimmed, () -> deliver(sender, channel, null, trimmed));
        return null;
    }

    /**
     * Delivers to the channel's audience. {@code signed} is the typed chat message (kept signed,
     * the styled text shown over it); null for command/hub text, sent as system messages.
     */
    @Nullable
    private static Component deliver(ServerPlayer sender, Channel channel, @Nullable PlayerChatMessage signed,
                                     String text) {
        MinecraftServer server = sender.getServer();
        if (server == null) {
            return null;
        }
        Party party = null;
        Guild guild = null;
        List<ServerPlayer> recipients = new ArrayList<>();
        switch (channel) {
            case GLOBAL -> recipients.addAll(server.getPlayerList().getPlayers());
            case LOCAL -> {
                double radius = EdenLD.CONFIG.chat.local_radius;
                for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                    if (player.level() == sender.level() && player.distanceToSqr(sender) <= radius * radius) {
                        recipients.add(player);
                    }
                }
            }
            case PARTY -> {
                party = PartyManager.get(server).partyOf(sender.getUUID());
                if (party == null) {
                    return Component.translatable("message.eden_ld.party.not_in_party");
                }
                addOnline(server, party.members.keySet(), recipients);
            }
            case GUILD -> {
                guild = GuildManager.get(server).guildOf(sender.getUUID());
                if (guild == null) {
                    return Component.translatable("message.eden_ld.guild.not_in_guild");
                }
                addOnline(server, guild.members.keySet(), recipients);
            }
        }

        ChatStyle.Content content = ChatStyle.content(sender, text);
        Component senderLine = ChatStyle.senderLine(sender, channel);
        ChatType.Bound plainBound = ChatType.bind(CHAT_TYPE, server.registryAccess(), RoleIcons.plain(senderLine));
        if (signed != null) {
            // The signed text stays verifiable; clients show the styled (and prefix-free) text.
            PlayerChatMessage shown = content.decorated() || !text.equals(signed.signedContent())
                    ? signed.withUnsignedContent(content.component()) : signed;
            OutgoingChatMessage outgoing = OutgoingChatMessage.create(shown);
            // The sender's role icon hover in each reader's language (RoleIcons): one bound per language.
            Map<String, ChatType.Bound> bounds = new java.util.HashMap<>();
            for (ServerPlayer recipient : recipients) {
                if (ignoredBy(server, recipient, sender)) {
                    continue;
                }
                ChatType.Bound forReader = bounds.computeIfAbsent(RoleIcons.locale(recipient), locale ->
                        ChatType.bind(CHAT_TYPE, server.registryAccess(), RoleIcons.localize(senderLine, locale)));
                recipient.sendChatMessage(outgoing, sender.shouldFilterMessageTo(recipient), forReader);
            }
            if (channel == Channel.GLOBAL) {
                // Other mods' chat listeners — Minestar's Discord bridge among them — see GLOBAL only,
                // as Discord should read it: no "!g", and :name: emojis as <:name:id>.
                String forDiscord = noMassPing(net.ledok.eden_ld.chat.emoji.EmojiRegistry.toDiscord(
                        ChatFormat.toDiscord(ChatStyle.expandShortcuts(sender, RoleIcons.stripForeign(text, sender)),
                                ChatStyle.formatOptions())));
                PlayerChatMessage relayed = forDiscord.equals(signed.signedContent()) ? shown
                        : PlayerChatMessage.unsigned(sender.getUUID(), forDiscord);
                ServerMessageEvents.CHAT_MESSAGE.invoker().onChatMessage(relayed, sender, plainBound);
            }
        } else {
            Component line = Component.empty().append(senderLine).append(content.component());
            // One copy per language, and none when the line holds no role icon (features review finding 19: each
            // recipient's copy was rebuilt on its own).
            Map<String, Component> localized = RoleIcons.holdsIcon(line) ? new java.util.HashMap<>() : null;
            for (ServerPlayer recipient : recipients) {
                if (ignoredBy(server, recipient, sender)) {
                    continue;
                }
                recipient.sendSystemMessage(localized == null ? line : localized.computeIfAbsent(
                        RoleIcons.locale(recipient), locale -> RoleIcons.localize(line, locale)));
            }
        }
        if (channel == Channel.GLOBAL) {
            // For players joining later: the recent Global chat (Settings may hide it, like any Global line).
            ChatHistory.add(Component.empty().append(senderLine).append(content.component()), sender.getUUID());
        }
        // The console reads role icons as "[Role]" (RoleIcons.plain), not a private-use character.
        server.logChatMessage(content.component(), plainBound,
                channel == Channel.GLOBAL ? null : channel.name().toLowerCase(Locale.ROOT));

        if (EdenLD.CONFIG.chat.mention_sound) {
            for (ServerPlayer mentioned : content.mentioned()) {
                int volume = HubSettings.mentionVolume(server, mentioned.getUUID());
                if (!recipients.contains(mentioned) || mentioned == sender || volume <= 0
                        || net.ledok.eden_ld.hub.IgnoreList.ignores(server, mentioned.getUUID(), sender.getUUID())
                        || HubSettings.channelNotify(server, mentioned.getUUID(), channel.ordinal())
                                == HubSettings.ChannelNotify.NOTHING) {
                    continue;
                }
                if (ServerPlayNetworking.canSend(mentioned, HubPayloads.MentionPing.TYPE)) {
                    // Eden's client plays it at the player's own volume, apart from the game's sliders.
                    ServerPlayNetworking.send(mentioned, new HubPayloads.MentionPing(channel.ordinal()));
                } else {
                    mentioned.playNotifySound(SoundEvents.EXPERIENCE_ORB_PICKUP, SoundSource.PLAYERS, volume / 100f, 1.4f);
                }
            }
        }
        if (channel == Channel.LOCAL && !heardByPlayer(sender, recipients)) {
            sender.sendSystemMessage(Component.translatable("chat.eden_ld.local.nobody").withStyle(ChatFormatting.GRAY));
        }
        String senderName = sender.getGameProfile().getName();
        // The hub's panels show the line as chat does: hovers (items, spoilers, emojis) and clicks.
        Component hubText = content.component();
        if (party != null) {
            Party.ChatLine line = new Party.ChatLine(sender.getUUID(), senderName, hubText);
            PartyManager.get(server).appendChat(party, line);
            HubServer.broadcastPartyChatLine(server, party, line);
        }
        if (guild != null) {
            Guild.ChatLine line = new Guild.ChatLine(sender.getUUID(), senderName, hubText, System.currentTimeMillis());
            GuildManager.get(server).appendChat(guild, line);
            GuildServer.broadcastChatLine(server, guild, line);
        }
        // Codex_LD's chat hints, on every channel (typed and hub panels alike).
        net.ledok.eden_ld.compat.CodexCompat.onChat(sender, text, channel.name().toLowerCase(Locale.ROOT));
        return null;
    }

    /**
     * Whether a Local line reached anyone but its sender. Spectators still hear it but don't count: "No one is close
     * enough to hear you" must not give away that someone is spectating nearby.
     */
    private static boolean heardByPlayer(ServerPlayer sender, List<ServerPlayer> recipients) {
        for (ServerPlayer recipient : recipients) {
            if (recipient != sender && !recipient.isSpectator()
                    && !net.ledok.eden_ld.hub.moderation.Vanish.isVanished(recipient)) {
                return true;
            }
        }
        return false;
    }

    /**
     * Audit L-19: whether {@code recipient} ignores {@code sender} and their client can't hide the line itself. Eden
     * clients hide ignored players' marked lines on their own (stopping to ignore brings earlier lines back), so they
     * still get it; unmodded clients would show it, so it isn't sent to them.
     */
    private static boolean ignoredBy(MinecraftServer server, ServerPlayer recipient, ServerPlayer sender) {
        return recipient != sender && !ServerPlayNetworking.canSend(recipient, HubPayloads.ChatChannelState.TYPE)
                && net.ledok.eden_ld.hub.IgnoreList.ignores(server, recipient.getUUID(), sender.getUUID());
    }

    private static final java.util.regex.Pattern MASS_PING = java.util.regex.Pattern.compile("@(everyone|here)");

    /**
     * Audit L-20: "@everyone" and "@here" reach Discord with a zero-width space after the "@", so whatever the bridge
     * does with mentions, a game line never pings the whole Discord server.
     */
    private static String noMassPing(String text) {
        return text.indexOf('@') < 0 ? text : MASS_PING.matcher(text).replaceAll("@\u200B$1");
    }

    private static void addOnline(MinecraftServer server, Iterable<UUID> members, List<ServerPlayer> into) {
        for (UUID member : members) {
            ServerPlayer online = server.getPlayerList().getPlayer(member);
            if (online != null) {
                into.add(online);
            }
        }
    }

    // ---------------------------------------------------------------- join / leave

    /**
     * Join and leave messages: none for players whose groups set {@code eden_ld.silent_join},
     * and leaving in red (config) as Styled Chat had it. The name inside is already Eden's
     * display name (prefix and color).
     */
    private static boolean onGameMessage(MinecraftServer server, Component message, boolean overlay) {
        if (announcing || overlay) {
            // Audit L-20: action-bar lines are left alone (re-sending them as chat lost the overlay flag).
            return true;
        }
        // Discord lines from Minestar's bridge (plain text, legacy colors): emojis as images
        // (unknown ones fetched as guests first — the line then goes out a moment later), links
        // clickable, GIFs as "[GIF]".
        // Discord lines go out marked as Discord's (players may hide them; they join the recent
        // Global chat new players get).
        if (message.getContents() instanceof net.minecraft.network.chat.contents.PlainTextContents.LiteralContents
                && message.getSiblings().isEmpty()) {
            if (isDiscordLine(message.getString())) {
                if (!net.ledok.eden_ld.chat.emoji.EmojiRegistry.showDiscordLine(server, message.getString(),
                        shown -> announceDiscord(server, withRootStyle(message, shown)))) {
                    announceDiscord(server, message);
                }
                return false;
            }
            return !net.ledok.eden_ld.chat.emoji.EmojiRegistry.showDiscordLine(server, message.getString(),
                    shown -> {
                        Component styled = withRootStyle(message, shown);
                        broadcastTo(server, styled, player -> styled);
                    });
        }
        if (!(message.getContents() instanceof TranslatableContents translatable)) {
            return true;
        }
        String key = translatable.getKey();
        // Deaths and advancements: each player chooses whose they see (everyone / party & guild /
        // nobody), so each copy is marked with whether it's about the reader's party or guild.
        ChatMarker.Kind kind = key.startsWith("death.") ? ChatMarker.Kind.DEATH
                : key.startsWith("chat.type.advancement.") ? ChatMarker.Kind.ADVANCEMENT : null;
        if (kind != null) {
            Object[] kindArgs = translatable.getArgs();
            UUID subject = kindArgs.length > 0 && kindArgs[0] instanceof Component name ? subjectOf(server, name) : null;
            // The subject rides in the mark too: players who ignore them don't see it.
            // A vanished player's death or advancement reaches only those who may see them (1.3.140).
            broadcastTo(server, message, viewer -> (subject != null
                    ? net.ledok.eden_ld.hub.moderation.Vanish.hiddenFrom(viewer, subject) : unknownHidden(viewer)) ? null
                    : ChatMarker.mark(message, kind, subject,
                    subject != null && sameParty(server, viewer.getUUID(), subject),
                    subject != null && sameGuild(server, viewer.getUUID(), subject)));
            return false;
        }
        boolean join = key.startsWith("multiplayer.player.joined");
        boolean leave = key.equals("multiplayer.player.left");
        if (!join && !leave) {
            return true;
        }
        Object[] args = translatable.getArgs();
        UUID player = args.length > 0 && args[0] instanceof Component name ? subjectOf(server, name) : null;
        if (player != null && LuckPermsCompat.metaBool(player, ChatStyle.META_SILENT_JOIN, false)) {
            return false;
        }
        Component line = leave && EdenLD.CONFIG.chat.red_leave_messages
                ? Component.translatable(key, args).withStyle(ChatFormatting.RED) : message;
        // Marked so the Party and Guild tabs show only their members' (no subject: ignoring someone keeps their joins).
        // Vanish (1.3.140): a fake line on (un)vanishing only non-viewers get, a real one of a vanished player only viewers.
        broadcastTo(server, line, viewer -> (player != null
                ? !net.ledok.eden_ld.hub.moderation.Vanish.showsJoinLine(viewer, player) : unknownHidden(viewer)) ? null
                : ChatMarker.mark(line, ChatMarker.Kind.JOIN, null,
                player != null && sameParty(server, viewer.getUUID(), player),
                player != null && sameGuild(server, viewer.getUUID(), player)));
        return false;
    }

    /** Guest emojis in the recent chat and the player's guild and party chat, before those lines show. */
    private static void sendKnownGuests(MinecraftServer server, ServerPlayer player) {
        List<Component> texts = new ArrayList<>(ChatHistory.recent());
        Guild guild = GuildManager.get(server).guildOf(player.getUUID());
        if (guild != null) {
            guild.chat.forEach(line -> texts.add(line.text()));
        }
        Party party = PartyManager.get(server).partyOf(player.getUUID());
        if (party != null) {
            party.chatHistory.forEach(line -> texts.add(line.text()));
        }
        net.ledok.eden_ld.chat.emoji.EmojiRegistry.sendGuestsIn(player, texts);
    }

    /** A line from Minestar's Discord bridge: starts with the configured marker (colors ignored). */
    private static boolean isDiscordLine(String line) {
        String marker = EdenLD.CONFIG.chat.discord_line_marker;
        String plain = ChatFormatting.stripFormatting(line);
        return marker != null && !marker.isBlank() && plain != null && plain.stripLeading().startsWith(marker);
    }

    /** Whether the viewer is the subject, or shares their party. */
    private static boolean sameParty(MinecraftServer server, UUID viewer, UUID subject) {
        if (viewer.equals(subject)) {
            return true;
        }
        Party party = PartyManager.get(server).partyOf(viewer);
        return party != null && party == PartyManager.get(server).partyOf(subject);
    }

    /** Whether the viewer is the subject, or shares their guild. */
    private static boolean sameGuild(MinecraftServer server, UUID viewer, UUID subject) {
        if (viewer.equals(subject)) {
            return true;
        }
        Guild guild = GuildManager.get(server).guildOf(viewer);
        return guild != null && guild == GuildManager.get(server).guildOf(subject);
    }

    /** A Discord line to everyone, marked as Discord's, and kept for players joining later. */
    private static void announceDiscord(MinecraftServer server, Component line) {
        Component marked = ChatMarker.mark(line, ChatMarker.Kind.DISCORD, false);
        broadcastTo(server, marked, player -> marked);
        ChatHistory.add(marked);
    }

    /**
     * A system broadcast of {@code message} (the console logs it, other mods hear it as usual),
     * each player's copy made by {@code copy}, role icons' hovers in their language. The console and other mods get
     * role icons as "[Role]" text ({@link RoleIcons#plain}).
     * <p>
     * Features review finding 19: copies are made from {@code message}, so a message without a role icon skips
     * {@link RoleIcons#localize} for everyone; a copy that is the same instance for several players (Discord lines) is
     * localized once per language.
     */
    private static void broadcastTo(MinecraftServer server, Component message,
                                    java.util.function.Function<ServerPlayer, Component> copy) {
        boolean icons = RoleIcons.holdsIcon(message);
        // Language → the copy it was made for, and that copy localized.
        Map<String, Component[]> localized = icons ? new java.util.HashMap<>() : null;
        announcing = true;
        try {
            server.getPlayerList().broadcastSystemMessage(RoleIcons.plain(message),
                    player -> {
                        Component shown = copy.apply(player);
                        if (shown == null || localized == null) {
                            return shown;
                        }
                        String locale = RoleIcons.locale(player);
                        Component[] known = localized.get(locale);
                        if (known != null && known[0] == shown) {
                            return known[1];
                        }
                        Component done = RoleIcons.localize(shown, locale);
                        localized.put(locale, new Component[]{shown, done});
                        return done;
                    }, false);
        } finally {
            announcing = false;
        }
    }

    /**
     * Audit L-10: the player a line is about — by the name's entity hover card, else (another mod rebuilt the name
     * without it) by the online player of that name; null when neither finds one.
     */
    @Nullable
    private static UUID subjectOf(MinecraftServer server, Component name) {
        UUID id = entityId(name);
        if (id != null) {
            return id;
        }
        ServerPlayer byName = server.getPlayerList().getPlayerByName(name.getString());
        return byName == null ? null : byName.getUUID();
    }

    /**
     * Audit L-10: a death, advancement or join line whose player isn't known can't be checked against vanish — while
     * anyone is vanished it goes only to those who may see vanished players, never to everyone.
     */
    private static boolean unknownHidden(ServerPlayer viewer) {
        return net.ledok.eden_ld.hub.moderation.Vanish.onlineCount() > 0
                && !net.ledok.eden_ld.hub.moderation.Vanish.mayView(viewer);
    }

    /**
     * Audit L-20: another mod's root literal, re-rendered from its text (emojis, links), keeps its own style — color,
     * click and hover — as the parent of the rendered parts.
     */
    private static Component withRootStyle(Component original, Component rendered) {
        return original.getStyle().isEmpty() ? rendered
                : Component.empty().withStyle(original.getStyle()).append(rendered);
    }

    /** The player a display name belongs to: vanilla puts an entity hover card on the name. */
    @Nullable
    private static UUID entityId(Component component) {
        HoverEvent hover = component.getStyle().getHoverEvent();
        if (hover != null) {
            HoverEvent.EntityTooltipInfo info = hover.getValue(HoverEvent.Action.SHOW_ENTITY);
            if (info != null) {
                return info.id;
            }
        }
        for (Component sibling : component.getSiblings()) {
            UUID id = entityId(sibling);
            if (id != null) {
                return id;
            }
        }
        return null;
    }
}
