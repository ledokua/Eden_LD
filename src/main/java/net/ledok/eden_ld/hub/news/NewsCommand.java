package net.ledok.eden_ld.hub.news;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import net.fabricmc.loader.api.FabricLoader;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.command.EdenPermissions;
import net.ledok.eden_ld.hub.HubPayloads.MailText;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * {@code /eden news export|publish|show|remove} (1.3.150, {@code eden_ld.admin.news}, console too): the Home tab's news
 * through files in {@code config/eden_ld/news/}, one {@code <language>.md} per language plus {@code news.json}
 * {@code {"default": "uk_ua"}}. Publish is safe by design: a language without a file, or with an empty one, keeps its
 * published text; only {@code remove} drops a language. Nothing is published if any file is unreadable or too long.
 */
public final class NewsCommand {

    public static final Path FOLDER = FabricLoader.getInstance().getConfigDir().resolve(EdenLD.MOD_ID).resolve("news");
    private static final Pattern LANGUAGE = Pattern.compile("[a-z]{2,3}_[a-z0-9]{2,4}");

    private NewsCommand() {
    }

    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("news").requires(EdenPermissions.require(EdenPermissions.NEWS))
                .then(Commands.literal("export").executes(NewsCommand::export))
                .then(Commands.literal("publish").executes(NewsCommand::publish))
                .then(Commands.literal("show").executes(NewsCommand::show))
                .then(Commands.literal("remove").then(Commands.argument("language", StringArgumentType.word())
                        .executes(NewsCommand::remove)));
    }

    private static String by(CommandSourceStack source) {
        return source.getEntity() == null ? "Console" : source.getTextName();
    }

    private static int export(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        NewsBoard board = NewsBoard.get(source.getServer());
        try {
            Files.createDirectories(FOLDER);
            // The folder mirrors the board: .md files of languages no longer on it would come back on publish.
            try (Stream<Path> files = Files.list(FOLDER)) {
                for (Path file : files.filter(f -> f.getFileName().toString().endsWith(".md")).toList()) {
                    Files.delete(file);
                }
            }
            // Whole or not at all (audit M-7): a cut .md would be published as it is by the next publish.
            for (MailText text : board.texts()) {
                net.ledok.eden_ld.config.ConfigFiles.write(FOLDER.resolve(text.language() + ".md"), text.body());
            }
            JsonObject json = new JsonObject();
            json.addProperty("default", board.defaultLanguage());
            net.ledok.eden_ld.config.ConfigFiles.write(FOLDER.resolve("news.json"), json + "\n");
        } catch (IOException e) {
            EdenLD.LOGGER.error("[News] Can't export to {}.", FOLDER, e);
            source.sendFailure(Component.translatable("message.eden_ld.news.io_failed", e.getMessage()));
            return 0;
        }
        int count = board.texts().size();
        source.sendSuccess(() -> Component.translatable("message.eden_ld.news.exported", count, FOLDER.toString()), true);
        return count;
    }

    private static int publish(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        Map<String, String> bodies = new LinkedHashMap<>();
        List<String> skipped = new java.util.ArrayList<>();
        String defaultLanguage = null;
        try {
            if (!Files.isDirectory(FOLDER)) {
                source.sendFailure(Component.translatable("message.eden_ld.news.no_folder", FOLDER.toString()));
                return 0;
            }
            try (Stream<Path> files = Files.list(FOLDER)) {
                for (Path file : files.sorted().toList()) {
                    String name = file.getFileName().toString();
                    if (!name.endsWith(".md")) {
                        continue;
                    }
                    String language = name.substring(0, name.length() - 3).toLowerCase(Locale.ROOT);
                    if (!LANGUAGE.matcher(language).matches()) {
                        source.sendFailure(Component.translatable("message.eden_ld.news.bad_name", name));
                        return 0;
                    }
                    String body = Files.readString(file, StandardCharsets.UTF_8).replace("\r\n", "\n").strip();
                    if (body.isEmpty()) {
                        skipped.add(language);
                        continue;
                    }
                    if (body.length() > NewsBoard.maxLength()) {
                        source.sendFailure(Component.translatable("message.eden_ld.news.too_long", name, body.length(),
                                NewsBoard.maxLength()));
                        return 0;
                    }
                    bodies.put(language, body);
                }
            }
            Path json = FOLDER.resolve("news.json");
            if (Files.exists(json)) {
                JsonObject object = JsonParser.parseString(Files.readString(json, StandardCharsets.UTF_8)).getAsJsonObject();
                if (object.has("default")) {
                    defaultLanguage = object.get("default").getAsString().toLowerCase(Locale.ROOT);
                }
            }
        } catch (IOException | RuntimeException e) {
            EdenLD.LOGGER.error("[News] Can't read {}.", FOLDER, e);
            source.sendFailure(Component.translatable("message.eden_ld.news.io_failed", e.getMessage()));
            return 0;
        }
        if (bodies.isEmpty()) {
            source.sendFailure(Component.translatable("message.eden_ld.news.nothing", FOLDER.toString()));
            return 0;
        }
        NewsBoard board = NewsBoard.get(source.getServer());
        board.publishFrom(source.getServer(), bodies, defaultLanguage, by(source));
        String languages = String.join(", ", bodies.keySet());
        source.sendSuccess(() -> Component.translatable("message.eden_ld.news.published", languages,
                board.defaultLanguage()), true);
        if (!skipped.isEmpty()) {
            source.sendSuccess(() -> Component.translatable("message.eden_ld.news.skipped_empty",
                    String.join(", ", skipped)), false);
        }
        return bodies.size();
    }

    private static int show(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        NewsBoard board = NewsBoard.get(source.getServer());
        String when = board.updatedAt() == 0 ? "-" : java.time.format.DateTimeFormatter.ISO_LOCAL_DATE_TIME.format(
                java.time.LocalDateTime.ofEpochSecond(board.updatedAt(), 0, java.time.ZoneOffset.UTC)) + " UTC";
        source.sendSuccess(() -> Component.translatable("message.eden_ld.news.show", board.defaultLanguage(), when,
                board.updatedBy().isEmpty() ? "-" : board.updatedBy()), false);
        for (MailText text : board.texts()) {
            String first = text.body().lines().filter(line -> !line.isBlank()).findFirst().orElse("");
            String preview = first.length() > 60 ? first.substring(0, 60) + "…" : first;
            source.sendSuccess(() -> Component.translatable("message.eden_ld.news.show_language", text.language(),
                    text.body().length(), preview), false);
        }
        return board.texts().size();
    }

    private static int remove(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        String language = StringArgumentType.getString(context, "language").toLowerCase(Locale.ROOT);
        if (!NewsBoard.get(source.getServer()).removeLanguage(source.getServer(), language, by(source))) {
            source.sendFailure(Component.translatable("message.eden_ld.news.no_language", language));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("message.eden_ld.news.removed", language), true);
        return 1;
    }
}
