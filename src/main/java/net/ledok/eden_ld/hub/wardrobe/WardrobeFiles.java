package net.ledok.eden_ld.hub.wardrobe;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

/**
 * The wardrobe folder on disk: its layout, reading a player file (missing, fine, or broken) and writing any of its
 * files whole. Plain Java, so it is unit-tested without a game; the server side is {@link WardrobeStore}.
 */
public final class WardrobeFiles {

    public static final String DEFAULT_FOLDER = "eden_ld_wardrobe";
    public static final String PLAYERS = "players";
    public static final String THEMES = "themes";
    public static final String BACKGROUNDS = "backgrounds";
    public static final String TITLES = "titles";
    public static final String GRANTS = "grants";
    /** Under {@link #GRANTS}: lists already applied. */
    public static final String GRANTS_DONE = "done";
    public static final String RULES = "rules.json";
    /** Temp files end with this; a killed server's leftovers are deleted at the next start. */
    static final String TEMP_SUFFIX = ".tmp";
    private static final AtomicLong TEMP_NAMES = new AtomicLong();

    static final String README = """
            Eden_LD wardrobe folder
            =======================

            Everything players own and picked in the Wardrobe (hub themes, profile backgrounds, titles) and the
            sale/lock rules, kept OUTSIDE the world, so a new world or a season wipe doesn't take it along.

              players/<uuid>.json      one file per player: what they own and what they picked, one block per type
              themes/rules.json        hub themes: for sale, prices, group locks, hidden (Moderation -> Customization)
              backgrounds/rules.json   profile backgrounds: the same
              titles/                  title definitions: definitions.json (+ any other *.json, merged);
                                       read at the start and on /reload. The first start writes the autumn 2026
                                       titles once (titles/.defaults-written remembers it); the block reach of base
                                       contest places 2 and 3 is a proposal, edit the "amount" values and /reload
              grants/                  bulk title grant lists (<title id>.txt or a "title: <id>" line, then one
                                       "<uuid> [name]" or name per line); applied at every start and with
                                       /eden title grants apply, then moved to grants/done/
              grants/pending-by-name.json  titles given to names never seen here, applied at their next join;
                                       rewritten by the running server, edit it only while it is stopped

            Moving it to a new season or world: stop the server, copy this whole folder next to the new world (the
            server root, beside mods/ and world/), start. Nothing in world/ is needed for it. To start everyone's
            wardrobe empty, move this folder away before the start.

            Only one running server may use this folder at a time. Edit player files only while the server is stopped
            (a running server writes over them); rules.json edits apply with /reload. A player file it can't read is renamed to <uuid>.json.broken-<time>
            and logged; fix it and rename it back while the server is stopped.

            Where it lives: config/eden_ld/wardrobe.json -> "folder" (relative to the server root, or absolute).
            """;

    private WardrobeFiles() {
    }

    /** The folder from the config: {@code configured} relative to {@code serverRoot}, or absolute; blank = default. */
    public static Path resolveFolder(Path serverRoot, String configured) {
        String name = configured == null || configured.isBlank() ? DEFAULT_FOLDER : configured.trim();
        Path path = Path.of(name);
        return (path.isAbsolute() ? path : serverRoot.resolve(path)).toAbsolutePath().normalize();
    }

    /**
     * Creates the folder and its subfolders when missing, writes README.txt when missing, and (with {@code clearTemps})
     * deletes temp files a killed server left (the real files are whole: they are only ever replaced by a move). Pass
     * false while the writer may still be on a file (an integrated server restarted before its last write ended).
     * True when the root was new.
     */
    public static boolean prepare(Path root, boolean clearTemps) throws IOException {
        boolean created = !Files.isDirectory(root);
        for (Path folder : List.of(root, root.resolve(PLAYERS), root.resolve(THEMES), root.resolve(BACKGROUNDS),
                root.resolve(TITLES), root.resolve(GRANTS), root.resolve(GRANTS).resolve(GRANTS_DONE))) {
            Files.createDirectories(folder);
            if (clearTemps) {
                clearTemps(folder);
            }
        }
        Path readme = root.resolve("README.txt");
        if (!Files.exists(readme)) {
            write(readme, README);
        }
        return created;
    }

    public static Path playerFile(Path root, java.util.UUID player) {
        return root.resolve(PLAYERS).resolve(player + ".json");
    }

    /**
     * What reading a file found: MISSING; READ; BROKEN — its text isn't a wardrobe (renamed aside); UNREADABLE — the
     * disk wouldn't give it (I/O error, permissions, too many open files): left where it is, it may be fine.
     */
    public enum Status { MISSING, READ, BROKEN, UNREADABLE }

    /**
     * A player file read: {@code data} is the file's (READ) or empty defaults (otherwise); {@code brokenCopy} is
     * where a BROKEN file was moved (null when the move failed too), {@code error} why it couldn't be used.
     */
    public record Result(Status status, PlayerWardrobe data, Path brokenCopy, Exception error) {
    }

    /**
     * Reads a player file. A file that isn't a wardrobe (bad JSON, wrong shapes) is renamed to
     * {@code <name>.broken-<millis>}, so it is kept as it is and never written over; one the disk won't give is left
     * alone (UNREADABLE). Either way the player gets defaults.
     */
    public static Result readPlayer(Path file) {
        String text;
        try {
            text = readText(file);
        } catch (NoSuchFileException e) {
            return new Result(Status.MISSING, new PlayerWardrobe(), null, null);
        } catch (IOException e) {
            return new Result(Status.UNREADABLE, new PlayerWardrobe(), null, e);
        }
        try {
            return new Result(Status.READ, PlayerWardrobe.parse(text), null, null);
        } catch (RuntimeException e) {
            return new Result(Status.BROKEN, new PlayerWardrobe(), moveBroken(file), e);
        }
    }

    /** A file's text as UTF-8, without the byte-order mark some editors put first (Gson would refuse it). */
    public static String readText(Path file) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        return text.startsWith("\uFEFF") ? text.substring(1) : text;
    }

    /** Renames an unreadable file aside ({@code <name>.broken-<millis>}); null when even that failed. */
    public static Path moveBroken(Path file) {
        Path broken = file.resolveSibling(file.getFileName() + ".broken-" + System.currentTimeMillis());
        try {
            Files.move(file, broken);
            return broken;
        } catch (IOException e) {
            return null;
        }
    }

    /**
     * Writes a file whole: to a temp file beside it, then moved over the real one in one step, so a crash or full
     * disk mid-write leaves the old file, never half of the new one.
     */
    public static void write(Path file, String text) throws IOException {
        Files.createDirectories(file.getParent());
        Path temp = file.resolveSibling(file.getFileName() + "." + TEMP_NAMES.incrementAndGet() + TEMP_SUFFIX);
        try {
            Files.writeString(temp, text, StandardCharsets.UTF_8);
            try {
                Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }

    private static void clearTemps(Path folder) throws IOException {
        try (Stream<Path> files = Files.list(folder)) {
            for (Path path : (Iterable<Path>) files::iterator) {
                if (path.getFileName().toString().endsWith(TEMP_SUFFIX) && Files.isRegularFile(path)) {
                    Files.deleteIfExists(path);
                }
            }
        }
    }
}
