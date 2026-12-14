package net.ledok.eden_ld.chat.announce;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.chat.ChatMarker;
import net.ledok.eden_ld.command.EdenPermissions;
import net.ledok.eden_ld.compat.PlaceholdersCompat;
import net.ledok.eden_ld.hub.HubSettings;
import net.ledok.eden_ld.hub.lang.AssetLang;
import net.ledok.eden_ld.hub.lang.ServerLang;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.TextColor;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Server tips in the Global chat (1.3.153, brief 2026-12-06): every {@code interval_min_minutes} to
 * {@code interval_max_minutes} of time with at least {@code min_players} online, one tip from
 * {@code config/eden_ld/announcements.json} (by weight, never the same twice in a row) goes to every player in their
 * language, as a server line of the Global channel ({@link ChatMarker.Kind#GLOBAL}, no sender). Players in the tutorial
 * and players who turned tips off (Settings → Chat, or {@code /tips off}, or the line's [hide]) get none.
 * <p>
 * Commands: {@code /eden announce list|send <id>|next|reload} ({@code eden_ld.admin.announcements}, console too) and
 * {@code /tips on|off} for everyone (works with clients older than the Settings switch).
 */
public final class Announcements {

    public static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve(EdenLD.MOD_ID)
            .resolve("announcements.json");
    /** The prefix's color: Eden's soft purple. */
    private static final TextColor PREFIX_COLOR = TextColor.fromRgb(0xB48CFF);

    private static AnnouncementsConfig config = new AnnouncementsConfig();
    /** Seconds of counted time (enough players online) until the next tip. */
    private static int remaining = -1;
    @Nullable
    private static String lastId;

    private Announcements() {
    }

    public static void initialize() {
        ServerLifecycleEvents.SERVER_STARTING.register(server -> {
            load(true);
            lastId = null;
            restartTimer();
        });
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, resources, success) -> load(false));
        ServerTickEvents.END_SERVER_TICK.register(Announcements::tick);
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, environment) -> registerTips(dispatcher));
    }

    // ---------------------------------------------------------------- config

    /**
     * Reads the file. A missing file gets the defaults written; one that can't be read keeps the tips in use (the
     * defaults at startup) and is left as it is. {@code atStart}: a file that reads is written back too, so settings
     * added by a newer Eden appear in it. Returns an error message, or null when it read.
     */
    @Nullable
    static String load(boolean atStart) {
        try {
            if (!Files.exists(FILE)) {
                config = new AnnouncementsConfig();
                write(config);
                EdenLD.LOGGER.info("[Tips] Wrote the default {}.", FILE.getFileName());
                afterLoad();
                return null;
            }
            AnnouncementsConfig read = AnnouncementsConfig.parse(
                    net.ledok.eden_ld.config.ConfigFiles.readNonBlank(FILE));
            config = read;
            if (atStart) {
                write(read);
            }
            afterLoad();
            EdenLD.LOGGER.info("[Tips] {} read: {} tip(s), {} pickable, {}.", FILE.getFileName(), read.messages.size(),
                    read.messages.stream().filter(AnnouncementsConfig.Message::pickable).count(),
                    read.enabled ? "every " + read.interval_min_minutes + "-" + read.interval_max_minutes + " min"
                            : "off");
            return null;
        } catch (Exception e) {
            EdenLD.LOGGER.error("[Tips] Can't read {}, keeping the tips in use; the file is left as it is.",
                    FILE.getFileName(), e);
            return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
        }
    }

    private static void afterLoad() {
        for (String id : config.duplicateIds()) {
            EdenLD.LOGGER.warn("[Tips] announcements.json: the id \"{}\" is used more than once; the random pick and "
                    + "/eden announce send use the first.", id);
        }
        for (AnnouncementsConfig.Message message : config.messages) {
            if (message.id.isBlank()) {
                EdenLD.LOGGER.warn("[Tips] announcements.json: a tip has no id; give it one.");
            } else if (!message.hasText()) {
                EdenLD.LOGGER.warn("[Tips] announcements.json: the tip \"{}\" has no text.", message.id);
            }
        }
        // A shorter interval applies at once instead of after the old wait. Only a wait longer than the new maximum is
        // redrawn (audit L-25): redrawing one shorter than the minimum too meant a /reload in the last minutes of the
        // countdown (any /reload, not only an edit of this file) postponed the next tip by a whole new interval.
        if (remaining > config.interval_max_minutes * 60) {
            restartTimer();
        }
    }

    private static void write(AnnouncementsConfig value) throws java.io.IOException {
        Files.createDirectories(FILE.getParent());
        Path temp = FILE.resolveSibling(FILE.getFileName() + ".tmp");
        Files.writeString(temp, value.toJson() + "\n", StandardCharsets.UTF_8);
        try {
            Files.move(temp, FILE, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(temp, FILE, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    // ---------------------------------------------------------------- timer

    private static void restartTimer() {
        remaining = AnnouncementPicker.nextDelaySeconds(config.interval_min_minutes, config.interval_max_minutes,
                ThreadLocalRandom.current()::nextDouble);
    }

    private static boolean enoughPlayers(MinecraftServer server) {
        return server.getPlayerList().getPlayerCount() >= Math.max(1, config.min_players);
    }

    private static void tick(MinecraftServer server) {
        if (server.getTickCount() % 20 != 0 || !config.enabled || !enoughPlayers(server)) {
            return;
        }
        if (remaining < 0) {
            restartTimer();
        }
        if (--remaining > 0) {
            return;
        }
        restartTimer();
        AnnouncementsConfig.Message message = AnnouncementPicker.pick(config.messages, lastId,
                ThreadLocalRandom.current()::nextDouble);
        if (message != null) {
            post(server, message);
        }
    }

    // ---------------------------------------------------------------- posting

    /** Sends the tip to everyone who gets tips; logs it once. Returns how many got it. */
    static int post(MinecraftServer server, AnnouncementsConfig.Message message) {
        lastId = message.id;
        // One line per language, unless the text holds per-player placeholders.
        Map<String, Component> byLocale = new HashMap<>();
        int sent = 0;
        for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers())) {
            if (!receives(player)) {
                continue;
            }
            String locale = ServerLang.locale(player);
            String text = message.text(locale, config.default_language);
            if (text == null) {
                continue;
            }
            Component line = personal(text) ? line(locale, PlaceholdersCompat.fill(text, player))
                    : byLocale.computeIfAbsent(locale, key -> line(key, text));
            player.sendSystemMessage(line);
            sent++;
        }
        EdenLD.LOGGER.info("[Tips] Posted \"{}\" to {} player(s).", message.id, sent);
        return sent;
    }

    /** Whether the player gets tips: not in the tutorial, not turned off. */
    private static boolean receives(ServerPlayer player) {
        return !player.hasDisconnected() && !net.ledok.eden_ld.tutorial.Tutorial.isActive(player)
                && HubSettings.flag(player.server, player.getUUID(), HubSettings.CHAT_SERVER_TIPS);
    }

    private static boolean personal(String text) {
        return text.contains("{player") || text.indexOf('%') >= 0;
    }

    /** "ⓘ Tip: <text> [hide]", marked as a Global line with no sender. */
    private static Component line(String locale, String text) {
        MutableComponent prefix = Component.literal("ⓘ ").append(tr(locale, "chat.eden_ld.tip.prefix"))
                .append(": ").withStyle(style -> style.withColor(PREFIX_COLOR));
        MutableComponent body = AnnouncementText.format(text, (key, args) -> tr(locale, key, args))
                .withStyle(ChatFormatting.GRAY);
        MutableComponent hide = tr(locale, "chat.eden_ld.tip.hide").withStyle(style -> style
                .withColor(ChatFormatting.DARK_GRAY)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/tips off"))
                .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, tr(locale, "chat.eden_ld.tip.hide.hover"))));
        return ChatMarker.mark(Component.empty().append(prefix).append(body).append(" ").append(hide),
                ChatMarker.Kind.GLOBAL, false);
    }

    /**
     * A translatable line whose fallback is Eden's own text in that language (read from the jar), so clients older
     * than these keys read it too.
     */
    private static MutableComponent tr(String locale, String key, Object... args) {
        String fallback = AssetLang.get(locale, key);
        return fallback == null ? Component.translatable(key, args)
                : Component.translatableWithFallback(key, fallback, args);
    }

    private static MutableComponent tr(CommandSourceStack source, String key, Object... args) {
        ServerPlayer player = source.getPlayer();
        return tr(player == null ? "en_us" : ServerLang.locale(player), key, args);
    }

    // ---------------------------------------------------------------- /tips

    private static void registerTips(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("tips")
                .executes(context -> tipsStatus(context.getSource()))
                .then(Commands.literal("on").executes(context -> setTips(context.getSource(), true)))
                .then(Commands.literal("off").executes(context -> setTips(context.getSource(), false))));
    }

    private static int tipsStatus(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.translatable("message.eden_ld.players_only"));
            return 0;
        }
        boolean on = HubSettings.flag(player.server, player.getUUID(), HubSettings.CHAT_SERVER_TIPS);
        source.sendSuccess(() -> tr(source, on ? "message.eden_ld.tips.status_on" : "message.eden_ld.tips.status_off")
                .append(" ").append(toggle(source, !on)), false);
        return on ? 1 : 0;
    }

    private static int setTips(CommandSourceStack source, boolean on) {
        ServerPlayer player = source.getPlayer();
        if (player == null) {
            source.sendFailure(Component.translatable("message.eden_ld.players_only"));
            return 0;
        }
        HubSettings.set(player.server, player.getUUID(), HubSettings.CHAT_SERVER_TIPS, on ? 1 : 0);
        // An open Settings tab (a client with the switch) follows.
        net.ledok.eden_ld.hub.HubServer.sendSettings(player);
        source.sendSuccess(() -> tr(source, on ? "message.eden_ld.tips.on" : "message.eden_ld.tips.off")
                .withStyle(ChatFormatting.GRAY).append(" ").append(toggle(source, !on)), false);
        return 1;
    }

    /** "[turn on]" / "[turn off]": runs {@code /tips on|off}. */
    private static MutableComponent toggle(CommandSourceStack source, boolean on) {
        String command = on ? "/tips on" : "/tips off";
        return tr(source, on ? "message.eden_ld.tips.turn_on" : "message.eden_ld.tips.turn_off")
                .withStyle(style -> style.withColor(ChatFormatting.AQUA)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, Component.literal(command))));
    }

    // ---------------------------------------------------------------- /eden announce

    /** {@code /eden announce …} for the {@code /eden} root. */
    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("announce").requires(EdenPermissions.require(EdenPermissions.ANNOUNCEMENTS))
                .then(Commands.literal("list").executes(Announcements::list))
                .then(Commands.literal("send").then(Commands.argument("id", StringArgumentType.word())
                        .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                                config.messages.stream().map(message -> message.id).filter(id -> !id.isBlank()),
                                builder))
                        .executes(Announcements::send)))
                .then(Commands.literal("next").executes(Announcements::next))
                .then(Commands.literal("reload").executes(Announcements::reload));
    }

    private static int list(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        MinecraftServer server = source.getServer();
        Component next;
        if (!config.enabled) {
            next = tr(source, "message.eden_ld.announce.state.off");
        } else if (!enoughPlayers(server)) {
            next = tr(source, "message.eden_ld.announce.paused", AnnouncementPicker.clock(remaining),
                    Math.max(1, config.min_players));
        } else {
            next = Component.literal(AnnouncementPicker.clock(remaining));
        }
        source.sendSuccess(() -> tr(source, "message.eden_ld.announce.list_header",
                tr(source, config.enabled ? "message.eden_ld.announce.state.on" : "message.eden_ld.announce.state.off"),
                config.interval_min_minutes, config.interval_max_minutes, config.min_players, config.default_language,
                next), false);
        if (config.messages.isEmpty()) {
            source.sendSuccess(() -> tr(source, "message.eden_ld.announce.list_empty"), false);
        }
        for (AnnouncementsConfig.Message message : config.messages) {
            String languages = message.texts.entrySet().stream()
                    .filter(entry -> entry.getValue() != null && !entry.getValue().isBlank())
                    .map(Map.Entry::getKey).reduce((a, b) -> a + ", " + b).orElse("-");
            Component state = tr(source, message.pickable() ? "message.eden_ld.announce.state.on"
                    : message.enabled ? "message.eden_ld.announce.state.not_picked" : "message.eden_ld.announce.state.off");
            source.sendSuccess(() -> tr(source, "message.eden_ld.announce.list_entry",
                    Component.literal(message.id).withStyle(style -> style.withColor(ChatFormatting.AQUA)
                            .withClickEvent(new ClickEvent(ClickEvent.Action.SUGGEST_COMMAND,
                                    "/eden announce send " + message.id))),
                    state, String.valueOf(message.weight), languages, message.id.equals(lastId) ? " ←" : ""),
                    false);
        }
        return config.messages.size();
    }

    private static int send(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        String id = StringArgumentType.getString(context, "id");
        AnnouncementsConfig.Message message = config.byId(id);
        if (message == null || !message.hasText()) {
            source.sendFailure(tr(source, message == null ? "message.eden_ld.announce.unknown"
                    : "message.eden_ld.announce.no_text", id));
            return 0;
        }
        int sent = post(source.getServer(), message);
        preview(source, message);
        source.sendSuccess(() -> tr(source, "message.eden_ld.announce.sent", message.id, sent), true);
        return Math.max(1, sent);
    }

    private static int next(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        AnnouncementsConfig.Message message = AnnouncementPicker.pick(config.messages, lastId,
                ThreadLocalRandom.current()::nextDouble);
        restartTimer();
        if (message == null) {
            source.sendFailure(tr(source, "message.eden_ld.announce.none"));
            return 0;
        }
        int sent = post(source.getServer(), message);
        preview(source, message);
        source.sendSuccess(() -> tr(source, "message.eden_ld.announce.next", message.id, sent,
                AnnouncementPicker.clock(remaining)), true);
        return Math.max(1, sent);
    }

    /** The console (which gets no tips) sees the line as posted, in the default language. */
    private static void preview(CommandSourceStack source, AnnouncementsConfig.Message message) {
        if (source.getEntity() != null) {
            return;
        }
        String text = message.text(config.default_language, config.default_language);
        if (text != null) {
            Component line = line(config.default_language, text);
            source.sendSuccess(() -> line, false);
        }
    }

    private static int reload(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        String error = load(false);
        if (error != null) {
            source.sendFailure(tr(source, "message.eden_ld.announce.reload_failed", error));
            return 0;
        }
        source.sendSuccess(() -> tr(source, "message.eden_ld.announce.reloaded", config.messages.size(),
                config.messages.stream().filter(AnnouncementsConfig.Message::pickable).count()), true);
        return Math.max(1, config.messages.size());
    }
}
