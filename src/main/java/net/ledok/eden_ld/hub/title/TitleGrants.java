package net.ledok.eden_ld.hub.title;

import com.mojang.authlib.GameProfile;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.hub.wardrobe.WardrobeFiles;
import net.ledok.eden_ld.hub.wardrobe.WardrobeStore;
import net.ledok.eden_ld.util.KnownPlayers;
import net.ledok.eden_ld.util.OnServerThread;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.stream.Stream;

/**
 * Bulk grant lists (plan 2026-11-27, "Granting"): {@code .txt} files dropped into {@code eden_ld_wardrobe/grants/}
 * ({@link TitleGrantList} has the format) are applied at every server start and with {@code /eden title grants apply}:
 * each player gets the title (offline ones and uuids never seen too: their wardrobe file is written; names never seen
 * are remembered for their next join), owning it already is skipped, a summary goes to the log, and the list moves to
 * {@code grants/done/}. Players whose wardrobe can't be saved this session are not given anything: their lines go into
 * a new list in {@code grants/} ({@code <name>-retry-<time>.txt}) to apply again after the problem is fixed, so nobody
 * is reported as given a title that is gone at the restart. A list naming a title that isn't defined stays where it
 * is, with an error, so a typo in a title id never hands out nothing silently. One run at a time. Files are read and
 * moved on the wardrobe writer thread; grants run on the server thread.
 */
public final class TitleGrants {

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");

    /** One list as read: its file, and what it says (null when it couldn't be read). */
    private record ListFile(Path path, @Nullable TitleGrantList.Parsed parsed, @Nullable String error) {
    }

    /**
     * A run is under way (from the listing until the last list's move): a second {@code grants apply} meanwhile would
     * read the same, not yet moved lists. Server thread.
     */
    private static boolean running;

    private TitleGrants() {
    }

    /** The server stopped: a run cut short by the stop doesn't block the next server's. */
    static void reset() {
        running = false;
    }

    /** Applies every list in {@code grants/}; {@code source} (may be null) hears how each went. */
    public static void apply(MinecraftServer server, @Nullable CommandSourceStack source) {
        Path folder = WardrobeStore.folder();
        if (folder == null) {
            tell(source, Component.translatable("message.eden_ld.title.no_folder"), false);
            return;
        }
        if (running) {
            tell(source, Component.translatable("message.eden_ld.title.grants_running"), false);
            return;
        }
        running = true;
        Path grants = folder.resolve(WardrobeFiles.GRANTS);
        WardrobeStore.afterWrites(() -> {
            List<ListFile> lists = new ArrayList<>();
            try (Stream<Path> files = Files.list(grants)) {
                files.filter(path -> Files.isRegularFile(path)
                                && path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".txt"))
                        .sorted()
                        .forEach(path -> lists.add(read(path)));
            } catch (IOException e) {
                EdenLD.LOGGER.error("[Titles] Can't list the grant lists in {}", grants, e);
            }
            OnServerThread.run(server, () -> {
                if (lists.isEmpty()) {
                    running = false;
                    tell(source, Component.translatable("message.eden_ld.title.grants_none"), false);
                    return;
                }
                int[] open = {lists.size()};
                Runnable listDone = () -> {
                    if (--open[0] == 0) {
                        running = false;
                    }
                };
                lists.forEach(list -> apply(server, folder, list, source, listDone));
            });
        });
    }

    /** Writer thread. */
    private static ListFile read(Path path) {
        try {
            String text = WardrobeFiles.readText(path);
            return new ListFile(path, TitleGrantList.parse(path.getFileName().toString(), text), null);
        } catch (IOException | RuntimeException e) {
            return new ListFile(path, null, e.toString());
        }
    }

    /** Server thread: one list's grants; the summary and the move once every player's wardrobe answered. */
    private static void apply(MinecraftServer server, Path folder, ListFile list, @Nullable CommandSourceStack source,
                              Runnable listDone) {
        String file = list.path().getFileName().toString();
        TitleGrantList.Parsed parsed = list.parsed();
        if (parsed == null) {
            EdenLD.LOGGER.error("[Titles] Grant list {} can't be read ({}); left in grants/.", file, list.error());
            tell(source, Component.translatable("message.eden_ld.title.grants_unreadable", file), false);
            listDone.run();
            return;
        }
        String id = parsed.titleId();
        if (!Titles.defined(id)) {
            EdenLD.LOGGER.error("[Titles] Grant list {} is for the title \"{}\", which isn't defined in titles/; left in "
                    + "grants/ (fix the title line or the definitions, then /eden title grants apply).", file, id);
            tell(source, Component.translatable("message.eden_ld.title.grants_unknown_title", file, id), false);
            listDone.run();
            return;
        }
        parsed.problems().forEach(problem -> EdenLD.LOGGER.warn("[Titles] Grant list {}: {}", file, problem));
        int[] counts = new int[3]; // given, had it already, remembered by name
        List<String> unsaved = new ArrayList<>();
        int[] waiting = {parsed.entries().size() + 1};
        Runnable oneDone = () -> {
            if (--waiting[0] == 0) {
                finished(server, folder, list.path(), id, parsed, counts, unsaved, source, listDone);
            }
        };
        for (TitleGrantList.Entry entry : parsed.entries()) {
            java.util.UUID uuid = entry.uuid();
            String name = entry.name();
            String line = uuid == null ? name : (uuid + (name.isEmpty() ? "" : "  " + name));
            if (uuid == null) {
                GameProfile known = KnownPlayers.byName(server, name).orElse(null);
                if (known == null) {
                    Boolean remembered = Titles.rememberByName(name, id);
                    if (remembered == null) {
                        unsaved.add(line);
                    } else {
                        counts[2]++;
                    }
                    oneDone.run();
                    continue;
                }
                uuid = known.getId();
                name = known.getName();
            }
            Titles.give(server, uuid, id, name, result -> {
                switch (result) {
                    case GIVEN -> counts[0]++;
                    case HAD_IT -> counts[1]++;
                    case UNSAVED -> unsaved.add(line);
                }
                oneDone.run();
            });
        }
        oneDone.run();
    }

    private static void finished(MinecraftServer server, Path folder, Path path, String id, TitleGrantList.Parsed parsed,
                                 int[] counts, List<String> unsaved, @Nullable CommandSourceStack source,
                                 Runnable listDone) {
        String file = path.getFileName().toString();
        EdenLD.LOGGER.info("[Titles] Grant list {} ({}): {} given, {} had it already, {} remembered by name for their "
                + "next join, {} not saveable now, {} bad line(s).", file, id, counts[0], counts[1], counts[2],
                unsaved.size(), parsed.problems().size());
        tell(source, Component.translatable("message.eden_ld.title.grants_applied", file, id, counts[0], counts[1],
                counts[2], unsaved.size(), parsed.problems().size()), true);
        Path grants = folder.resolve(WardrobeFiles.GRANTS);
        Path done = grants.resolve(WardrobeFiles.GRANTS_DONE);
        String stamp = LocalDateTime.now().format(STAMP);
        int dot = file.lastIndexOf('.');
        String base = dot > 0 ? file.substring(0, dot) : file;
        // After every player file queued so far: the list leaves grants/ only once its grants were written. That holds
        // for online recipients too (features review finding 7): a grant changes what they own, and WardrobeStore.update
        // hands such a change to the writer at once instead of waiting for the sweep's 5 s coalescing, so their files
        // are queued before this move; a hard kill can no longer leave the list in done/ with their titles lost.
        // Names remembered for the next join are queued the same way (Titles.savePending → writeLater).
        WardrobeStore.afterWrites(() -> {
            String retry = null;
            if (!unsaved.isEmpty()) {
                Path retryFile = grants.resolve(base + "-retry-" + stamp + ".txt");
                try {
                    WardrobeFiles.write(retryFile, "# Not applied on " + stamp + ": these players' wardrobes couldn't "
                            + "be saved (see the log). Apply again with /eden title grants apply.\ntitle: " + id + "\n"
                            + String.join("\n", unsaved) + "\n");
                    retry = retryFile.getFileName().toString();
                } catch (IOException e) {
                    EdenLD.LOGGER.error("[Titles] Grant list {}: can't write the retry list {} ({}); the list stays in "
                            + "grants/ to apply again.", file, retryFile, e.toString());
                    report(server, source, listDone, Component.translatable("message.eden_ld.title.grants_not_moved",
                            file), false);
                    return;
                }
            }
            boolean moved;
            try {
                Files.createDirectories(done);
                Path target = done.resolve(file);
                if (Files.exists(target)) {
                    target = done.resolve(base + "-" + stamp + (dot > 0 ? file.substring(dot) : ""));
                }
                Files.move(path, target);
                moved = true;
            } catch (IOException e) {
                moved = false;
                EdenLD.LOGGER.error("[Titles] Grant list {} was applied but can't be moved to grants/done/ ({}); "
                        + "applying it again changes nothing (owners are skipped).", file, e.toString());
            }
            if (retry != null) {
                EdenLD.LOGGER.warn("[Titles] Grant list {}: {} player(s) couldn't be saved; they are in grants/{} to "
                        + "apply again.", file, unsaved.size(), retry);
            }
            Component message = moved
                    ? (retry == null ? Component.translatable("message.eden_ld.title.grants_moved", file)
                    : Component.translatable("message.eden_ld.title.grants_retry", file, unsaved.size(), retry))
                    : Component.translatable("message.eden_ld.title.grants_not_moved", file);
            report(server, source, listDone, message, moved && retry == null);
        });
    }

    /** Writer thread → server thread: the list's last line to the command's sender, and the run's bookkeeping. */
    private static void report(MinecraftServer server, @Nullable CommandSourceStack source, Runnable listDone,
                               Component message, boolean ok) {
        OnServerThread.run(server, () -> {
            tell(source, message, ok);
            listDone.run();
        });
    }

    private static void tell(@Nullable CommandSourceStack source, Component message, boolean ok) {
        if (source == null) {
            return;
        }
        if (ok) {
            source.sendSuccess(() -> message, true);
        } else {
            source.sendFailure(message);
        }
    }
}
