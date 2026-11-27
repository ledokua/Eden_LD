package net.ledok.eden_ld.hub.title;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.ledok.eden_ld.command.EdenPermissions;
import net.ledok.eden_ld.hub.wardrobe.PlayerWardrobe;
import net.ledok.eden_ld.hub.wardrobe.WardrobeStore;
import net.ledok.eden_ld.util.KnownPlayers;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Map;

/**
 * {@code /eden title …} (permission {@code eden_ld.admin.titles}, else op 2): give, take, list, set the shown title,
 * apply the grant lists. Players are a name (online, or known to this server's user cache — never a Mojang lookup) or
 * a uuid (anyone, offline and never seen too: their wardrobe file changes); give and take also take a selector
 * ({@code @p}, online players), which brigadier tries after the name. {@code give} to a name the server has never
 * seen is remembered and applied at that name's next join.
 */
public final class TitleCommand {

    private static final SuggestionProvider<CommandSourceStack> PLAYERS = (context, builder) ->
            SharedSuggestionProvider.suggest(KnownPlayers.onlineNames(context.getSource().getServer()), builder);
    private static final SuggestionProvider<CommandSourceStack> TITLES = (context, builder) ->
            SharedSuggestionProvider.suggest(Titles.definitions().keySet(), builder);
    private static final java.util.regex.Pattern NAME = java.util.regex.Pattern.compile("[A-Za-z0-9_]{1,16}");

    private TitleCommand() {
    }

    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("title")
                .requires(EdenPermissions.require(EdenPermissions.TITLES))
                // A name or uuid first; a selector (@p in a quest reward) through "targets", online players only.
                .then(Commands.literal("give")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(PLAYERS)
                                .then(Commands.argument("title", StringArgumentType.greedyString()).suggests(TITLES)
                                        .executes(TitleCommand::give)))
                        .then(Commands.argument("targets", EntityArgument.players())
                                .then(Commands.argument("title", StringArgumentType.greedyString()).suggests(TITLES)
                                        .executes(context -> forTargets(context, true)))))
                .then(Commands.literal("take")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(PLAYERS)
                                .then(Commands.argument("title", StringArgumentType.greedyString()).suggests(TITLES)
                                        .executes(TitleCommand::take)))
                        .then(Commands.argument("targets", EntityArgument.players())
                                .then(Commands.argument("title", StringArgumentType.greedyString()).suggests(TITLES)
                                        .executes(context -> forTargets(context, false)))))
                .then(Commands.literal("list")
                        .executes(TitleCommand::listDefinitions)
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(PLAYERS)
                                .executes(TitleCommand::listPlayer)))
                .then(Commands.literal("set")
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(PLAYERS)
                                .then(Commands.literal("active")
                                        .then(Commands.argument("title", StringArgumentType.greedyString())
                                                .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                                                        java.util.stream.Stream.concat(java.util.stream.Stream.of("none"),
                                                                Titles.definitions().keySet().stream()), builder))
                                                .executes(TitleCommand::setActive)))))
                .then(Commands.literal("grants")
                        .then(Commands.literal("apply").executes(context -> {
                            TitleGrants.apply(context.getSource().getServer(), context.getSource());
                            return 1;
                        })));
    }

    private static String title(CommandContext<CommandSourceStack> context) {
        return StringArgumentType.getString(context, "title").strip();
    }

    /** The player argument as a profile; a failure message and null when it is neither a known name nor a uuid. */
    @org.jetbrains.annotations.Nullable
    private static GameProfile player(CommandContext<CommandSourceStack> context) {
        String text = StringArgumentType.getString(context, "player");
        GameProfile profile = KnownPlayers.byNameOrUuid(context.getSource().getServer(), text).orElse(null);
        if (profile == null) {
            context.getSource().sendFailure(Component.translatable("message.eden_ld.title.unknown_player", text));
        }
        return profile;
    }

    private static String shownName(GameProfile profile) {
        return profile.getName().isEmpty() ? profile.getId().toString() : profile.getName();
    }

    private static int give(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MinecraftServer server = source.getServer();
        String id = title(context);
        if (!Titles.defined(id)) {
            source.sendFailure(Component.translatable("message.eden_ld.title.unknown", id));
            return 0;
        }
        String text = StringArgumentType.getString(context, "player");
        GameProfile profile = KnownPlayers.byNameOrUuid(server, text).orElse(null);
        if (profile == null) {
            if (!NAME.matcher(text).matches()) {
                source.sendFailure(Component.translatable("message.eden_ld.title.unknown_player", text));
                return 0;
            }
            Boolean added = Titles.rememberByName(text, id);
            if (added == null) {
                source.sendFailure(Component.translatable("message.eden_ld.title.unsaved", text));
                return 0;
            }
            source.sendSuccess(() -> Component.translatable(added ? "message.eden_ld.title.remembered"
                    : "message.eden_ld.title.remembered_already", id, text), true);
            return 1;
        }
        Titles.give(server, profile.getId(), id, profile.getName(), result -> given(source, id, shownName(profile),
                result));
        return 1;
    }

    /** Feedback for a give: green when given or had it, red when their wardrobe can't be saved (nothing changed). */
    private static void given(CommandSourceStack source, String id, String name, Titles.Grant result) {
        switch (result) {
            case GIVEN -> source.sendSuccess(() -> Component.translatable("message.eden_ld.title.given", id, name), true);
            case HAD_IT -> source.sendSuccess(() -> Component.translatable("message.eden_ld.title.had_it", id, name),
                    true);
            case UNSAVED -> source.sendFailure(Component.translatable("message.eden_ld.title.unsaved", name));
        }
    }

    /** Feedback for a take. */
    private static void taken(CommandSourceStack source, String id, String name, Titles.Taken result) {
        switch (result) {
            case TAKEN -> source.sendSuccess(() -> Component.translatable("message.eden_ld.title.taken", id, name), true);
            case NOT_OWNED -> source.sendFailure(Component.translatable("message.eden_ld.title.not_theirs", name, id));
            case UNSAVED -> source.sendFailure(Component.translatable("message.eden_ld.title.unsaved", name));
        }
    }

    /** give/take for a selector's players (online). */
    private static int forTargets(CommandContext<CommandSourceStack> context, boolean give)
            throws com.mojang.brigadier.exceptions.CommandSyntaxException {
        CommandSourceStack source = context.getSource();
        String id = title(context);
        if (give && !Titles.defined(id)) {
            source.sendFailure(Component.translatable("message.eden_ld.title.unknown", id));
            return 0;
        }
        var players = EntityArgument.getPlayers(context, "targets");
        for (ServerPlayer player : players) {
            String name = player.getGameProfile().getName();
            if (give) {
                Titles.give(source.getServer(), player.getUUID(), id, name, result -> given(source, id, name, result));
            } else {
                Titles.take(source.getServer(), player.getUUID(), id, result -> taken(source, id, name, result));
            }
        }
        return players.size();
    }

    /**
     * Takes a title from a player; a grant still waiting for the typed name's next join is cancelled too (that is the
     * only way to undo a give to a name the server has never seen).
     */
    private static int take(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        String text = StringArgumentType.getString(context, "player");
        String id = title(context);
        boolean forgot = Titles.forgetByName(text, id);
        if (forgot) {
            source.sendSuccess(() -> Component.translatable("message.eden_ld.title.forgot", id, text), true);
        }
        GameProfile profile = KnownPlayers.byNameOrUuid(source.getServer(), text).orElse(null);
        if (profile == null) {
            if (!forgot) {
                source.sendFailure(Component.translatable("message.eden_ld.title.unknown_player", text));
            }
            return forgot ? 1 : 0;
        }
        Titles.take(source.getServer(), profile.getId(), id, result -> {
            // A cancelled waiting grant already answered; "they don't have it" would only confuse.
            if (!forgot || result != Titles.Taken.NOT_OWNED) {
                taken(source, id, shownName(profile), result);
            }
        });
        return 1;
    }

    private static int setActive(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        GameProfile profile = player(context);
        if (profile == null) {
            return 0;
        }
        String typed = title(context);
        String id = typed.equalsIgnoreCase("none") ? "" : typed;
        Titles.setShown(source.getServer(), profile.getId(), id, result -> {
            switch (result) {
                case CHANGED, UNCHANGED -> source.sendSuccess(() -> id.isEmpty()
                        ? Component.translatable("message.eden_ld.title.set_none", shownName(profile))
                        : Component.translatable("message.eden_ld.title.set", shownName(profile), id), true);
                case UNKNOWN -> source.sendFailure(Component.translatable("message.eden_ld.title.unknown", id));
                case UNSAVED -> source.sendFailure(Component.translatable("message.eden_ld.title.unsaved",
                        shownName(profile)));
                default -> source.sendFailure(Component.translatable("message.eden_ld.title.not_theirs",
                        shownName(profile), id));
            }
        });
        return 1;
    }

    /** Every defined title: id, name in both languages, effect counts; then grants waiting for a name. */
    private static int listDefinitions(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        Map<String, TitleDefinition> all = Titles.definitions();
        source.sendSuccess(() -> Component.translatable("message.eden_ld.title.list_defined", all.size()), false);
        for (TitleDefinition title : all.values()) {
            MutableComponent line = Component.literal("  " + title.id() + " — ").withStyle(ChatFormatting.GRAY)
                    .append(TitleText.render(title, "uk_ua")).append(Component.literal(" / ").withStyle(ChatFormatting.GRAY))
                    .append(TitleText.render(title, "en_us"))
                    .append(Component.literal("  (+" + title.active().size() + " / +" + title.passive().size() + ")")
                            .withStyle(ChatFormatting.DARK_GRAY));
            source.sendSuccess(() -> line, false);
        }
        Map<String, List<String>> pending = Titles.pendingByName();
        if (!pending.isEmpty()) {
            source.sendSuccess(() -> Component.translatable("message.eden_ld.title.list_pending", pending.size()), false);
            pending.forEach((name, ids) -> source.sendSuccess(() -> Component.literal("  " + name + ": "
                    + String.join(", ", ids)).withStyle(ChatFormatting.GRAY), false));
        }
        return all.size();
    }

    /**
     * A player's titles: ★ shown, ◆ in a passive slot, ? definition missing, (new) not announced yet; and grants
     * waiting for the typed name's next join (also for a name the server has never seen).
     */
    private static int listPlayer(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MinecraftServer server = source.getServer();
        String text = StringArgumentType.getString(context, "player");
        List<String> waiting = Titles.pendingByName().get(text.toLowerCase(java.util.Locale.ROOT));
        if (waiting != null) {
            source.sendSuccess(() -> Component.translatable("message.eden_ld.title.list_pending_name", text,
                    String.join(", ", waiting)), false);
        }
        GameProfile profile = KnownPlayers.byNameOrUuid(server, text).orElse(null);
        if (profile == null) {
            if (waiting == null) {
                source.sendFailure(Component.translatable("message.eden_ld.title.unknown_player", text));
            }
            return waiting == null ? 0 : 1;
        }
        WardrobeStore.whenLoaded(server, profile.getId(), () -> {
            PlayerWardrobe.Titles titles = WardrobeStore.peek(server, profile.getId()).titles();
            source.sendSuccess(() -> Component.translatable("message.eden_ld.title.list_player", shownName(profile),
                    titles.owned().size()), false);
            for (String id : titles.owned()) {
                TitleDefinition title = Titles.definition(id);
                String mark = id.equals(titles.active()) ? "★ " : titles.passive().contains(id) ? "◆ " : "  ";
                MutableComponent line = Component.literal("  " + mark + id).withStyle(ChatFormatting.GRAY);
                if (title == null) {
                    line.append(Component.literal(" ?").withStyle(ChatFormatting.RED));
                } else {
                    line.append(Component.literal(" — ").withStyle(ChatFormatting.GRAY))
                            .append(TitleText.render(title, "en_us"));
                }
                if (titles.unseen().contains(id)) {
                    line.append(Component.literal(" (new)").withStyle(ChatFormatting.DARK_GRAY));
                }
                source.sendSuccess(() -> line, false);
            }
        });
        return 1;
    }
}
