package net.ledok.eden_ld.config;

import com.google.gson.JsonParseException;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Reading and writing Eden's hand-editable files (audit M-7): written whole through a temp file beside the target and
 * one atomic move (the pattern of {@code EdenConfig} and {@code WardrobeFiles}), so a crash or a full disk mid-write
 * leaves the old file, never an empty or half-written one; and read so that a blank file counts as unreadable instead
 * of as "no settings" (which reset everything in it to defaults and then wrote those over it).
 */
public final class ConfigFiles {

    private static final AtomicLong TEMP_NAMES = new AtomicLong();

    private ConfigFiles() {
    }

    /** Writes {@code text} (UTF-8) to {@code file} whole: temp file beside it, then moved over it in one step. */
    public static void write(Path file, String text) throws IOException {
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Path temp = file.resolveSibling(file.getFileName() + "." + TEMP_NAMES.incrementAndGet() + ".tmp");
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

    /**
     * The file's text (UTF-8). A file that is empty or only whitespace throws: it is a truncated write or a mistake,
     * never a deliberate "use the defaults", so callers treat it like any file they can't parse.
     */
    public static String readNonBlank(Path file) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        if (text.isBlank()) {
            throw new JsonParseException(file.getFileName() + " is empty");
        }
        return text;
    }
}
