package net.ledok.eden_ld.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.resources.ResourceLocation;
import java.util.Collection;
import java.util.List;
import net.ledok.eden_ld.chat.ChatChannels;
import net.ledok.eden_ld.hub.HubServer;
import net.ledok.eden_ld.hub.party.Party;
import net.ledok.eden_ld.hub.party.PartyManager;
import net.ledok.eden_ld.minestar.MinestarHook;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

public class EdenCommands {

    /** The hub tabs {@code /hub open <tab>} opens (the client's HubTab names; never Moderation). */
    private static final java.util.List<String> HUB_TABS = java.util.List.of("home", "mail", "profile", "wardrobe",
            "friends", "party", "guild", "waystones", "activities", "dailies", "kits", "reports", "settings");

    private static final SuggestionProvider<CommandSourceStack> ACTIVITY_IDS = (context, builder) ->
            SharedSuggestionProvider.suggestResource(net.ledok.eden_ld.hub.activity.Activities
                    .all(context.getSource().getServer()).stream().map(net.ledok.eden_ld.hub.activity.Activity::id), builder);

    /** Online names for a player argument (offline players are typed by name or uuid). */
    private static final SuggestionProvider<CommandSourceStack> ONLINE_NAMES = (context, builder) ->
            SharedSuggestionProvider.suggest(net.ledok.eden_ld.util.KnownPlayers.onlineNames(
                    context.getSource().getServer()), builder);

    /**
     * Who {@code /hub theme|background unlock|lock} is for. It was a GameProfileArgument, whose unknown names were
     * looked up at Mojang over HTTP on the server thread (review finding 22's class); now a typed {@code player} is a
     * name (online or in this server's user cache) or a uuid, never a remote lookup, and a selector ({@code @p}, as
     * quest and shop rewards use) still works through the {@code targets} branch (online players only). Brigadier tries
     * the name branch first, so a plain name never goes to the selector. Empty after a failure message.
     */
    private static List<com.mojang.authlib.GameProfile> wardrobeTargets(CommandContext<CommandSourceStack> context,
                                                                         boolean selector) throws CommandSyntaxException {
        if (selector) {
            return EntityArgument.getPlayers(context, "targets").stream().map(ServerPlayer::getGameProfile).toList();
        }
        String text = StringArgumentType.getString(context, "player");
        var profile = net.ledok.eden_ld.util.KnownPlayers.byNameOrUuid(context.getSource().getServer(), text).orElse(null);
        if (profile == null) {
            context.getSource().sendFailure(Component.translatable("message.eden_ld.title.unknown_player", text));
            return List.of();
        }
        return List.of(profile);
    }

    /** "Le_Dok, Demanis" (a uuid for a profile without a known name) for the command feedback. */
    private static String targetNames(List<com.mojang.authlib.GameProfile> targets) {
        return String.join(", ", targets.stream()
                .map(target -> target.getName().isEmpty() ? target.getId().toString() : target.getName()).toList());
    }

    private static com.mojang.brigadier.builder.ArgumentBuilder<CommandSourceStack, ?> themeCommand(
            String name, boolean unlock) {
        var byName = Commands.argument("player", StringArgumentType.word()).suggests(ONLINE_NAMES);
        var bySelector = Commands.argument("targets", EntityArgument.players());
        for (boolean selector : new boolean[]{false, true}) {
            (selector ? bySelector : byName).then(Commands.argument("theme", ResourceLocationArgument.id())
                    .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                            net.ledok.eden_ld.hub.HubSettings.BUILT_IN_THEMES, builder))
                    .executes(context -> {
                        String theme = ResourceLocationArgument.getId(context, "theme").toString();
                        var targets = wardrobeTargets(context, selector);
                        var server = context.getSource().getServer();
                        // Offline players too: their wardrobe file is changed.
                        for (var target : targets) {
                            java.util.UUID uuid = target.getId();
                            net.ledok.eden_ld.hub.HubSettings.unlock(server, uuid, true, theme, unlock, outcome -> {
                                if (outcome == net.ledok.eden_ld.hub.HubSettings.Unlock.UNSAVED) {
                                    unsaved(context.getSource(), target);
                                } else {
                                    HubServer.pushSettings(server, uuid);
                                }
                            });
                        }
                        if (!targets.isEmpty()) {
                            context.getSource().sendSuccess(() -> Component.translatable(
                                    unlock ? "message.eden_ld.theme.admin_unlocked"
                                            : "message.eden_ld.theme.admin_locked",
                                    theme, targetNames(targets)), true);
                        }
                        return targets.size();
                    }));
        }
        return Commands.literal(name).then(byName).then(bySelector);
    }

    /**
     * A staff unlock/lock refused: that player's wardrobe can't be saved this session (unreadable file, no wardrobe
     * folder; see the log). It may arrive after the success line when their file was still being read.
     */
    private static void unsaved(CommandSourceStack source, com.mojang.authlib.GameProfile target) {
        source.sendFailure(Component.translatable("message.eden_ld.wardrobe.unsaved_admin",
                target.getName().isEmpty() ? target.getId().toString() : target.getName()));
    }

    private static com.mojang.brigadier.builder.ArgumentBuilder<CommandSourceStack, ?> backgroundCommand(
            String name, boolean unlock) {
        var byName = Commands.argument("player", StringArgumentType.word()).suggests(ONLINE_NAMES);
        var bySelector = Commands.argument("targets", EntityArgument.players());
        for (boolean selector : new boolean[]{false, true}) {
            (selector ? bySelector : byName).then(Commands.argument("background", ResourceLocationArgument.id())
                    .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                            net.ledok.eden_ld.hub.HubSettings.BUILT_IN_BACKGROUNDS, builder))
                    .executes(context -> {
                        String background = ResourceLocationArgument.getId(context, "background").toString();
                        var targets = wardrobeTargets(context, selector);
                        var server = context.getSource().getServer();
                        for (var target : targets) {
                            java.util.UUID uuid = target.getId();
                            net.ledok.eden_ld.hub.HubSettings.unlock(server, uuid, false, background, unlock,
                                    outcome -> {
                                        ServerPlayer online = server.getPlayerList().getPlayer(uuid);
                                        if (outcome == net.ledok.eden_ld.hub.HubSettings.Unlock.UNSAVED) {
                                            unsaved(context.getSource(), target);
                                        } else if (outcome == net.ledok.eden_ld.hub.HubSettings.Unlock.CHANGED
                                                && online != null) {
                                            // An open Profile tab shows the new choice at once.
                                            net.ledok.eden_ld.hub.profile.ProfileServer.send(online, uuid);
                                        }
                                    });
                        }
                        if (!targets.isEmpty()) {
                            context.getSource().sendSuccess(() -> Component.translatable(
                                    unlock ? "message.eden_ld.background.admin_unlocked"
                                            : "message.eden_ld.background.admin_locked",
                                    background, targetNames(targets)), true);
                        }
                        return targets.size();
                    }));
        }
        return Commands.literal(name).then(byName).then(bySelector);
    }

    /** /activities complete: a won run for each player (stats, the complete_dungeon daily objective; not the run history). */
    private static int complete(CommandContext<CommandSourceStack> context, @org.jetbrains.annotations.Nullable String difficulty,
                                int seconds) throws CommandSyntaxException {
        ResourceLocation id = ResourceLocationArgument.getId(context, "id");
        Collection<ServerPlayer> players = EntityArgument.getPlayers(context, "players");
        net.ledok.eden_ld.hub.activity.ActivityServer.credit(context.getSource().getServer(), id, difficulty, true,
                seconds * 1000L, 0, players.stream().map(ServerPlayer::getUUID).toList());
        context.getSource().sendSuccess(() -> Component.translatable(
                "message.eden_ld.activities.admin_completed", id.toString(), players.size()), true);
        return players.size();
    }

    private static int resetActivities(CommandContext<CommandSourceStack> context,
                                       @org.jetbrains.annotations.Nullable ResourceLocation id) throws CommandSyntaxException {
        Collection<ServerPlayer> players = EntityArgument.getPlayers(context, "players");
        for (ServerPlayer target : players) {
            net.ledok.eden_ld.hub.activity.ActivityProgress.reset(context.getSource().getServer(), target.getUUID(), id);
        }
        context.getSource().sendSuccess(() -> Component.translatable("message.eden_ld.activities.admin_reset",
                id == null ? "*" : id.toString(), players.size()), true);
        return players.size();
    }

    public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("eden")
                .requires(EdenPermissions.require(EdenPermissions.COMMANDS).or(EdenPermissions.require(EdenPermissions.WORLD))
                        .or(EdenPermissions.require(EdenPermissions.TUTORIAL))
                        .or(EdenPermissions.require(EdenPermissions.TITLES))
                        .or(EdenPermissions.require(EdenPermissions.NEWS))
                        .or(EdenPermissions.require(EdenPermissions.ANNOUNCEMENTS)))
                // Server tips in the Global chat (1.3.153): list, post one now, reload the file.
                .then(net.ledok.eden_ld.chat.announce.Announcements.node())
                // The Home tab's news through files (1.3.150): export, publish, show, remove a language.
                .then(net.ledok.eden_ld.hub.news.NewsCommand.node())
                // Wardrobe titles: give, take, list, set the shown one, bulk grant lists.
                .then(net.ledok.eden_ld.hub.title.TitleCommand.node())
                // The tutorial: put players in, finish it for them (the guide's cleanup does), see where they are.
                .then(net.ledok.eden_ld.tutorial.TutorialCommand.node())
                // Rental builds: a player's session, ending a stuck one, testing a loadout.
                .then(net.ledok.eden_ld.rental.RentalCommand.node())
                .then(net.ledok.eden_ld.hub.mail.MailTestCommand.node())
                // A test click prompt (1.3.148), and clearing one's prompts.
                .then(net.ledok.eden_ld.prompt.ClickPromptCommand.node())
                // Sample allies in one's own ally frames (1.3.183), to look at and photograph them.
                .then(net.ledok.eden_ld.hub.ally.AllyPreviewCommand.node())
                // Ghost players (1.3.155): reproduce the bug on purpose, see where a player is registered, test players.
                .then(net.ledok.eden_ld.world.ghost.GhostDebugCommand.node())
                // Hits step by step, for staff (1.3.176, damage and armor work order A2).
                .then(net.ledok.eden_ld.combat.HitTraceCommand.node())
                // A dimension's own gamerules, PvP and difficulty.
                .then(WorldRulesCommand.gamerule())
                .then(WorldRulesCommand.pvp())
                .then(WorldRulesCommand.difficulty())
                // Every command on the server and the op level it needs, to a file (deciding player permissions).
                .then(Commands.literal("commands").requires(EdenPermissions.require(EdenPermissions.COMMANDS))
                        .then(Commands.literal("dump").executes(context -> {
                            try {
                                int[] counts = CommandDump.write(context.getSource().getServer());
                                context.getSource().sendSuccess(() -> Component.translatable(
                                        "message.eden_ld.commands.dumped", counts[0], counts[1], CommandDump.FILE), false);
                                return counts[0];
                            } catch (java.io.IOException e) {
                                net.ledok.eden_ld.EdenLD.LOGGER.error("[Commands] Can't write {}.", CommandDump.FILE, e);
                                context.getSource().sendFailure(Component.translatable("message.eden_ld.commands.dump_failed",
                                        e.getMessage()));
                                return 0;
                            }
                        }))));

        // Each player's own PvP switch (docs/PLAN-pvp-toggle.md).
        PvpCommand.register(dispatcher);

        dispatcher.register(Commands.literal("p")
                .then(Commands.argument("message", StringArgumentType.greedyString())
                        .executes(context -> {
                            ServerPlayer player = context.getSource().getPlayer();
                            if (player == null) {
                                context.getSource().sendFailure(Component.translatable("message.eden_ld.players_only"));
                                return 0;
                            }
                            Component error = ChatChannels.send(player, ChatChannels.Channel.PARTY,
                                    StringArgumentType.getString(context, "message"));
                            if (error != null) {
                                context.getSource().sendFailure(error);
                                return 0;
                            }
                            return 1;
                        })));

        // Guild chat.
        dispatcher.register(Commands.literal("g")
                .then(Commands.argument("message", StringArgumentType.greedyString())
                        .executes(context -> {
                            ServerPlayer player = context.getSource().getPlayer();
                            if (player == null) {
                                context.getSource().sendFailure(Component.translatable("message.eden_ld.players_only"));
                                return 0;
                            }
                            Component error = ChatChannels.send(player, ChatChannels.Channel.GUILD,
                                    StringArgumentType.getString(context, "message"));
                            if (error != null) {
                                context.getSource().sendFailure(error);
                                return 0;
                            }
                            return 1;
                        })));

        // Local chat (players nearby).
        dispatcher.register(Commands.literal("l")
                .then(Commands.argument("message", StringArgumentType.greedyString())
                        .executes(context -> {
                            ServerPlayer player = context.getSource().getPlayer();
                            if (player == null) {
                                context.getSource().sendFailure(Component.translatable("message.eden_ld.players_only"));
                                return 0;
                            }
                            Component error = ChatChannels.send(player, ChatChannels.Channel.LOCAL,
                                    StringArgumentType.getString(context, "message"));
                            if (error != null) {
                                context.getSource().sendFailure(error);
                                return 0;
                            }
                            return 1;
                        })));

        // Switch the chat channel (the chat screen's badge does the same).
        var channelCommand = Commands.literal("ch");
        for (ChatChannels.Channel channel : ChatChannels.Channel.values()) {
            channelCommand.then(Commands.literal(channel.name().toLowerCase(java.util.Locale.ROOT))
                    .executes(context -> {
                        ServerPlayer player = context.getSource().getPlayer();
                        if (player == null) {
                            context.getSource().sendFailure(Component.translatable("message.eden_ld.players_only"));
                            return 0;
                        }
                        if (!ChatChannels.select(player, channel)) {
                            context.getSource().sendFailure(Component.translatable("chat.eden_ld.channel_unavailable",
                                    Component.translatable("chat.eden_ld.channel." + channel.name().toLowerCase(java.util.Locale.ROOT))));
                            return 0;
                        }
                        context.getSource().sendSuccess(() -> Component.translatable("chat.eden_ld.channel_switched",
                                Component.translatable("chat.eden_ld.channel." + channel.name().toLowerCase(java.util.Locale.ROOT))), false);
                        return 1;
                    }));
        }
        dispatcher.register(channelCommand);

        // Discord emojis: re-read config/eden_ld/emoji.json, fetch new images, resend.
        dispatcher.register(Commands.literal("emojis")
                .requires(EdenPermissions.require(EdenPermissions.EMOJIS))
                .then(Commands.literal("reload").executes(context -> {
                    net.ledok.eden_ld.chat.emoji.EmojiRegistry.reload(context.getSource().getServer());
                    context.getSource().sendSuccess(() -> Component.translatable("message.eden_ld.emoji.reloading"), true);
                    return 1;
                }))
                // Extra favorite / saved-sticker slots (a shop item: "+20 for 30d"); grants stack.
                .then(Commands.literal("bonus")
                        .then(Commands.literal("add")
                                .then(Commands.argument("players", net.minecraft.commands.arguments.GameProfileArgument.gameProfile())
                                        .then(Commands.argument("kind", StringArgumentType.word()).suggests(BONUS_KINDS)
                                                .then(Commands.argument("amount", IntegerArgumentType.integer(-1000, 1000))
                                                        .executes(context -> bonusAdd(context, "permanent"))
                                                        .then(Commands.argument("duration", StringArgumentType.word())
                                                                .suggests((c, b) -> SharedSuggestionProvider.suggest(
                                                                        List.of("30d", "7d", "1d", "12h", "permanent"), b))
                                                                .executes(context -> bonusAdd(context,
                                                                        StringArgumentType.getString(context, "duration"))))))))
                        .then(Commands.literal("clear")
                                .then(Commands.argument("players", net.minecraft.commands.arguments.GameProfileArgument.gameProfile())
                                        .executes(context -> bonusClear(context, null))
                                        .then(Commands.argument("kind", StringArgumentType.word()).suggests(BONUS_KINDS)
                                                .executes(context -> bonusClear(context,
                                                        StringArgumentType.getString(context, "kind"))))))
                        .then(Commands.literal("list")
                                .then(Commands.argument("players", net.minecraft.commands.arguments.GameProfileArgument.gameProfile())
                                        .executes(EdenCommands::bonusList)))));

        // Guild maintenance by tag (works with every member offline).
        dispatcher.register(Commands.literal("guild-admin")
                .requires(EdenPermissions.require(EdenPermissions.GUILDS))
                .then(Commands.literal("list").executes(context -> {
                    var manager = net.ledok.eden_ld.hub.guild.GuildManager.get(context.getSource().getServer());
                    var all = manager.all();
                    context.getSource().sendSuccess(() -> Component.translatable(
                            "message.eden_ld.guild.admin_list", all.size()), false);
                    for (var guild : all) {
                        context.getSource().sendSuccess(() -> Component.literal("  [" + guild.tag + "] " + guild.name
                                + " (" + guild.members.size() + ") — " + guild.memberNames.getOrDefault(guild.leader(), "?")),
                                false);
                    }
                    return all.size();
                }))
                .then(Commands.literal("disband")
                        .then(Commands.argument("tag", StringArgumentType.word())
                                .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                                        net.ledok.eden_ld.hub.guild.GuildManager.get(context.getSource().getServer())
                                                .all().stream().map(guild -> guild.tag), builder))
                                .executes(context -> {
                                    var server = context.getSource().getServer();
                                    var manager = net.ledok.eden_ld.hub.guild.GuildManager.get(server);
                                    var guild = manager.byTag(StringArgumentType.getString(context, "tag"));
                                    if (guild == null) {
                                        context.getSource().sendFailure(Component.translatable("message.eden_ld.guild.unknown"));
                                        return 0;
                                    }
                                    String name = guild.name;
                                    manager.forceDisband(server, guild);
                                    net.ledok.eden_ld.hub.guild.GuildServer.syncAll(server);
                                    net.ledok.eden_ld.hub.HubServer.refreshWaystones(server);
                                    context.getSource().sendSuccess(() -> Component.translatable(
                                            "message.eden_ld.guild.admin_disbanded", name), true);
                                    return 1;
                                })))
                .then(Commands.literal("xp")
                        .then(guildTag()
                                .then(Commands.literal("add")
                                        .then(Commands.argument("amount", com.mojang.brigadier.arguments.LongArgumentType.longArg())
                                                .executes(context -> guildXp(context, false))))
                                .then(Commands.literal("set")
                                        .then(Commands.argument("amount", com.mojang.brigadier.arguments.LongArgumentType.longArg(0))
                                                .executes(context -> guildXp(context, true))))))
                .then(Commands.literal("quests")
                        .then(guildTag()
                                .then(Commands.literal("reset").executes(context -> {
                                    var server = context.getSource().getServer();
                                    var guild = guildByTag(context);
                                    if (guild == null) {
                                        return 0;
                                    }
                                    net.ledok.eden_ld.hub.guild.quest.GuildQuests.reset(server, guild);
                                    context.getSource().sendSuccess(() -> Component.translatable(
                                            "message.eden_ld.guild.admin_quests_reset", guild.name), true);
                                    return 1;
                                })))));

        // /ignore, /ignore <player>, /unignore <player>: chat, whispers, pings and invites from them.
        net.ledok.eden_ld.hub.IgnoreList.registerCommands(dispatcher);

        // Invite to your party — or, when solo, an invite whose acceptance creates one.
        dispatcher.register(Commands.literal("invite")
                .then(Commands.argument("player", EntityArgument.player())
                        .executes(context -> {
                            ServerPlayer player = context.getSource().getPlayer();
                            if (player == null) {
                                context.getSource().sendFailure(Component.translatable("message.eden_ld.players_only"));
                                return 0;
                            }
                            ServerPlayer target = EntityArgument.getPlayer(context, "player");
                            Component error = HubServer.invite(player, target);
                            if (error != null) {
                                context.getSource().sendFailure(error);
                                return 0;
                            }
                            return 1;
                        })));

        dispatcher.register(Commands.literal("hub")
                // Hub themes: unlock/lock per player (rewards, shop items, admins).
                .then(Commands.literal("theme")
                        .requires(EdenPermissions.require(EdenPermissions.THEMES))
                        .then(themeCommand("unlock", true))
                        .then(themeCommand("lock", false)))
                // Profile backgrounds, the same way.
                .then(Commands.literal("background")
                        .requires(EdenPermissions.require(EdenPermissions.BACKGROUNDS))
                        .then(backgroundCommand("unlock", true))
                        .then(backgroundCommand("lock", false)))
                // The hub on the Profile tab (the level-up message links here).
                .then(Commands.literal("profile").executes(context -> {
                    ServerPlayer player = context.getSource().getPlayer();
                    if (player == null) {
                        context.getSource().sendFailure(Component.translatable("message.eden_ld.players_only"));
                        return 0;
                    }
                    HubServer.openHub(player, "profile");
                    return 1;
                }))
                // The hub on a tab by name (1.3.153: server tips' [label](hub:<tab>) links). Moderation isn't one.
                .then(Commands.literal("open").then(Commands.argument("tab", StringArgumentType.word())
                        .suggests((context, builder) -> net.minecraft.commands.SharedSuggestionProvider.suggest(
                                HUB_TABS, builder))
                        .executes(context -> {
                            ServerPlayer player = context.getSource().getPlayer();
                            if (player == null) {
                                context.getSource().sendFailure(Component.translatable("message.eden_ld.players_only"));
                                return 0;
                            }
                            String tab = StringArgumentType.getString(context, "tab").toLowerCase(java.util.Locale.ROOT);
                            if (!HUB_TABS.contains(tab)) {
                                context.getSource().sendFailure(Component.translatable("message.eden_ld.hub.unknown_tab", tab));
                                return 0;
                            }
                            HubServer.openHub(player, tab);
                            return 1;
                        })))
                // The hub on the Mail tab (the join message about website purchases links here).
                .then(Commands.literal("mail").executes(context -> {
                    ServerPlayer player = context.getSource().getPlayer();
                    if (player == null) {
                        context.getSource().sendFailure(Component.translatable("message.eden_ld.players_only"));
                        return 0;
                    }
                    HubServer.openHub(player, "mail");
                    return 1;
                }))
                // The Moderation window on Reports (the staff chat lines about reports link here).
                .then(Commands.literal("reports")
                        .requires(EdenPermissions.require(EdenPermissions.REPORTS))
                        .executes(context -> {
                            ServerPlayer player = context.getSource().getPlayer();
                            if (player == null) {
                                context.getSource().sendFailure(Component.translatable("message.eden_ld.players_only"));
                                return 0;
                            }
                            HubServer.openHub(player, net.ledok.eden_ld.hub.moderation.ReportDesk.OPEN_TAB);
                            return 1;
                        })
                        // On one report (a staff chat line's [Open] about it): "moderation:reports:<id>".
                        .then(Commands.argument("id", com.mojang.brigadier.arguments.LongArgumentType.longArg(1))
                                .executes(context -> {
                                    ServerPlayer player = context.getSource().getPlayer();
                                    if (player == null) {
                                        context.getSource().sendFailure(Component.translatable("message.eden_ld.players_only"));
                                        return 0;
                                    }
                                    long id = com.mojang.brigadier.arguments.LongArgumentType.getLong(context, "id");
                                    boolean found = net.ledok.eden_ld.hub.moderation.ReportDesk.pick(player, id);
                                    HubServer.openHub(player, net.ledok.eden_ld.hub.moderation.ReportDesk.OPEN_TAB
                                            + (found ? ":" + id : ""));
                                    return 1;
                                })))
                .executes(context -> {
                    ServerPlayer player = context.getSource().getPlayer();
                    if (player == null) {
                        context.getSource().sendFailure(Component.translatable("message.eden_ld.players_only"));
                        return 0;
                    }
                    HubServer.openHub(player);
                    return 1;
                }));

        // Activities: record a clear (testing, rewards), forget stats, see a player's level.
        dispatcher.register(Commands.literal("activities")
                .requires(EdenPermissions.require(EdenPermissions.DUNGEONS))
                .then(Commands.literal("complete")
                        .then(Commands.argument("players", EntityArgument.players())
                                .then(Commands.argument("id", ResourceLocationArgument.id())
                                        .suggests(ACTIVITY_IDS)
                                        .executes(context -> complete(context, null, 0))
                                        .then(Commands.argument("difficulty", StringArgumentType.word())
                                                .executes(context -> complete(context,
                                                        StringArgumentType.getString(context, "difficulty"), 0))
                                                .then(Commands.argument("seconds", IntegerArgumentType.integer(0))
                                                        .executes(context -> complete(context,
                                                                StringArgumentType.getString(context, "difficulty"),
                                                                IntegerArgumentType.getInteger(context, "seconds"))))))))
                .then(Commands.literal("reset")
                        .then(Commands.argument("players", EntityArgument.players())
                                .executes(context -> resetActivities(context, null))
                                .then(Commands.argument("id", ResourceLocationArgument.id())
                                        .suggests(ACTIVITY_IDS)
                                        .executes(context -> resetActivities(context,
                                                ResourceLocationArgument.getId(context, "id"))))))
                .then(Commands.literal("level")
                        .then(Commands.argument("player", EntityArgument.player())
                                .executes(context -> {
                                    ServerPlayer target = EntityArgument.getPlayer(context, "player");
                                    boolean gated = net.ledok.eden_ld.hub.activity.ActivityLevels.gated();
                                    int level = net.ledok.eden_ld.hub.activity.ActivityLevels.level(target);
                                    context.getSource().sendSuccess(() -> gated
                                            ? Component.translatable("message.eden_ld.activities.admin_level",
                                                    target.getGameProfile().getName(), level)
                                            : Component.translatable("message.eden_ld.activities.admin_not_gated"), false);
                                    return level;
                                }))));

        // Daily quests: extra free rerolls for today (quest/shop rewards) and an admin reset.
        dispatcher.register(Commands.literal("dailies")
                .requires(EdenPermissions.require(EdenPermissions.DAILIES))
                .then(Commands.literal("give-rerolls")
                        .then(Commands.argument("players", EntityArgument.players())
                                .then(Commands.argument("amount", IntegerArgumentType.integer(1, 100))
                                        .executes(context -> {
                                            Collection<ServerPlayer> players = EntityArgument.getPlayers(context, "players");
                                            int amount = IntegerArgumentType.getInteger(context, "amount");
                                            for (ServerPlayer target : players) {
                                                net.ledok.eden_ld.api.hub.EdenDailyApi.grantExtraRerolls(
                                                        context.getSource().getServer(), target.getUUID(), amount);
                                            }
                                            context.getSource().sendSuccess(() -> Component.translatable(
                                                    "message.eden_ld.dailies.admin_rerolls", amount, players.size()), true);
                                            return players.size();
                                        }))))
                .then(Commands.literal("reset")
                        .then(Commands.argument("players", EntityArgument.players())
                                .executes(context -> {
                                    Collection<ServerPlayer> players = EntityArgument.getPlayers(context, "players");
                                    for (ServerPlayer target : players) {
                                        net.ledok.eden_ld.hub.daily.DailyQuests.resetToday(
                                                context.getSource().getServer(), target.getUUID());
                                        HubServer.pushDailies(target);
                                    }
                                    context.getSource().sendSuccess(() -> Component.translatable(
                                            "message.eden_ld.dailies.admin_reset", players.size()), true);
                                    return players.size();
                                }))));

        // Admin party maintenance: works on parties whose members are all offline
        // (tags identify parties; display names are not unique).
        dispatcher.register(Commands.literal("party-admin")
                .requires(EdenPermissions.require(EdenPermissions.PARTIES))
                .then(Commands.literal("list")
                        .executes(context -> {
                            PartyManager manager = PartyManager.get(context.getSource().getServer());
                            var all = manager.all();
                            context.getSource().sendSuccess(() -> Component.translatable(
                                    "message.eden_ld.party.admin_list", all.size()), false);
                            for (Party party : all) {
                                context.getSource().sendSuccess(() -> Component.literal(
                                        "  " + party.tag + " — \"" + party.name + "\" ("
                                                + party.members.size() + ")"), false);
                            }
                            return all.size();
                        }))
                .then(Commands.literal("disband")
                        .then(Commands.argument("tag", StringArgumentType.word())
                                .suggests((context, builder) -> {
                                    PartyManager manager =
                                            PartyManager.get(context.getSource().getServer());
                                    manager.all().forEach(party -> builder.suggest(party.tag));
                                    return builder.buildFuture();
                                })
                                .executes(context -> {
                                    var server = context.getSource().getServer();
                                    PartyManager manager = PartyManager.get(server);
                                    String tag = StringArgumentType.getString(context, "tag");
                                    Party party = manager.byTag(tag);
                                    if (party == null) {
                                        context.getSource().sendFailure(Component.translatable(
                                                "message.eden_ld.party.no_such_party"));
                                        return 0;
                                    }
                                    manager.forceDisband(server, party);
                                    HubServer.syncParties(server);
                                    context.getSource().sendSuccess(() -> Component.translatable(
                                            "message.eden_ld.party.admin_disbanded",
                                            party.name, party.tag), true);
                                    return 1;
                                }))));

        if (MinestarHook.platform()) {
            dispatcher.register(Commands.literal("shop-receive")
                    .executes(context -> {
                        ServerPlayer player = context.getSource().getPlayer();
                        if (player == null) {
                            context.getSource().sendFailure(Component.translatable("message.eden_ld.players_only"));
                            return 0;
                        }
                        MinestarHook.claimPurchases(player);
                        return 1;
                    }));
        }
    }

    // ---------------------------------------------------------------- /emojis bonus

    private static final SuggestionProvider<CommandSourceStack> BONUS_KINDS = (context, builder) ->
            SharedSuggestionProvider.suggest(List.of("emojis", "stickers"), builder);

    private static int bonusAdd(CommandContext<CommandSourceStack> context, String durationText) throws CommandSyntaxException {
        var kind = net.ledok.eden_ld.chat.emoji.FavoriteBonus.Kind.of(StringArgumentType.getString(context, "kind"));
        int amount = IntegerArgumentType.getInteger(context, "amount");
        long duration = net.ledok.eden_ld.chat.emoji.FavoriteBonus.parseDuration(durationText);
        if (kind == null || amount == 0 || duration < 0) {
            context.getSource().sendFailure(Component.translatable("message.eden_ld.emoji.bonus.usage"));
            return 0;
        }
        var server = context.getSource().getServer();
        var profiles = net.minecraft.commands.arguments.GameProfileArgument.getGameProfiles(context, "players");
        String signed = (amount > 0 ? "+" : "") + amount;
        Component time = duration == 0 ? Component.translatable("message.eden_ld.emoji.bonus.permanent")
                : Component.literal(durationText);
        Component what = Component.translatable("message.eden_ld.emoji.bonus.kind." + kind.id());
        for (var profile : profiles) {
            net.ledok.eden_ld.chat.emoji.FavoriteBonus.grant(server, profile.getId(), kind, amount, duration);
            net.ledok.eden_ld.chat.emoji.EmojiRegistry.limitsChanged(server, profile.getId());
            ServerPlayer online = server.getPlayerList().getPlayer(profile.getId());
            if (online != null) {
                int limit = kind == net.ledok.eden_ld.chat.emoji.FavoriteBonus.Kind.EMOJIS
                        ? net.ledok.eden_ld.chat.emoji.EmojiRegistry.favoritesLimit(online)
                        : net.ledok.eden_ld.chat.emoji.EmojiRegistry.stickersLimit(online);
                online.sendSystemMessage(Component.translatable("message.eden_ld.emoji.bonus.received",
                        signed, what, time, limit).withStyle(net.minecraft.ChatFormatting.GOLD));
            }
        }
        context.getSource().sendSuccess(() -> Component.translatable("message.eden_ld.emoji.bonus.added",
                signed, what, time, profiles.size()), true);
        return profiles.size();
    }

    private static int bonusClear(CommandContext<CommandSourceStack> context, String kindText) throws CommandSyntaxException {
        var kind = kindText == null ? null : net.ledok.eden_ld.chat.emoji.FavoriteBonus.Kind.of(kindText);
        if (kindText != null && kind == null) {
            context.getSource().sendFailure(Component.translatable("message.eden_ld.emoji.bonus.usage"));
            return 0;
        }
        var server = context.getSource().getServer();
        int removed = 0;
        List<String> names = new java.util.ArrayList<>();
        for (var profile : net.minecraft.commands.arguments.GameProfileArgument.getGameProfiles(context, "players")) {
            removed += net.ledok.eden_ld.chat.emoji.FavoriteBonus.clear(server, profile.getId(), kind);
            net.ledok.eden_ld.chat.emoji.EmojiRegistry.limitsChanged(server, profile.getId());
            names.add(profile.getName());
        }
        // The broadcast line below says only how many; the log says who cleared whose slots (staff audit trail).
        net.ledok.eden_ld.EdenLD.LOGGER.info("{} cleared {} bonus slot grants ({}) of {}", context.getSource().getTextName(),
                removed, kind == null ? "all" : kind.id(), names);
        int count = removed;
        context.getSource().sendSuccess(() -> Component.translatable("message.eden_ld.emoji.bonus.cleared", count), true);
        return removed;
    }

    private static int bonusList(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        var server = context.getSource().getServer();
        int shown = 0;
        for (var profile : net.minecraft.commands.arguments.GameProfileArgument.getGameProfiles(context, "players")) {
            var grants = net.ledok.eden_ld.chat.emoji.FavoriteBonus.grants(server, profile.getId());
            context.getSource().sendSuccess(() -> Component.translatable("message.eden_ld.emoji.bonus.list",
                    profile.getName(), grants.size()), false);
            for (var grant : grants) {
                String signed = (grant.amount() > 0 ? "+" : "") + grant.amount();
                String left = net.ledok.eden_ld.chat.emoji.FavoriteBonus.remaining(grant);
                context.getSource().sendSuccess(() -> Component.literal("  " + signed + " ").append(
                        Component.translatable("message.eden_ld.emoji.bonus.kind." + grant.kind().id())).append(" — ")
                        .append(left.isEmpty() ? Component.translatable("message.eden_ld.emoji.bonus.permanent")
                                : Component.translatable("message.eden_ld.emoji.bonus.left", left)), false);
            }
            shown += grants.size();
        }
        return shown;
    }

    /** {@code <tag>} argument with the guilds' tags suggested. */
    private static com.mojang.brigadier.builder.RequiredArgumentBuilder<net.minecraft.commands.CommandSourceStack, String> guildTag() {
        return Commands.argument("tag", StringArgumentType.word())
                .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                        net.ledok.eden_ld.hub.guild.GuildManager.get(context.getSource().getServer())
                                .all().stream().map(guild -> guild.tag), builder));
    }

    @org.jetbrains.annotations.Nullable
    private static net.ledok.eden_ld.hub.guild.Guild guildByTag(
            com.mojang.brigadier.context.CommandContext<net.minecraft.commands.CommandSourceStack> context) {
        var guild = net.ledok.eden_ld.hub.guild.GuildManager.get(context.getSource().getServer())
                .byTag(StringArgumentType.getString(context, "tag"));
        if (guild == null) {
            context.getSource().sendFailure(Component.translatable("message.eden_ld.guild.unknown"));
        }
        return guild;
    }

    private static int guildXp(com.mojang.brigadier.context.CommandContext<net.minecraft.commands.CommandSourceStack> context,
                               boolean set) {
        var server = context.getSource().getServer();
        var guild = guildByTag(context);
        if (guild == null) {
            return 0;
        }
        long amount = com.mojang.brigadier.arguments.LongArgumentType.getLong(context, "amount");
        if (set) {
            net.ledok.eden_ld.hub.guild.GuildLevels.setXp(server, guild, amount);
        } else {
            net.ledok.eden_ld.hub.guild.GuildLevels.addXp(server, guild, amount);
        }
        var progress = net.ledok.eden_ld.hub.guild.GuildLevels.progress(guild.xp);
        context.getSource().sendSuccess(() -> Component.translatable("message.eden_ld.guild.admin_xp",
                guild.name, guild.xp, progress.level()), true);
        return 1;
    }
}
