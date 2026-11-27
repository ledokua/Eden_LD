package net.ledok.eden_ld.hub.title;

import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Pattern;

/**
 * A bulk grant list from {@code eden_ld_wardrobe/grants/} (plan 2026-11-27, "Granting"): one title for many players,
 * e.g. every beta player. Plain Java, so the format is unit-tested without a game.
 * <pre>
 * # beta_autumn_2026.txt — the title id comes from the file name, or from a "title:" line
 * title: beta_autumn_2026
 * 0f3c2a6e-…-uuid  Le_Dok     (a uuid, optionally followed by the name: it only helps staff read the list)
 * Demanis                     (a name alone: resolved from the server's known players, else remembered by name)
 * </pre>
 * {@code #} starts a comment anywhere on a line. A uuid may be written without dashes.
 */
public final class TitleGrantList {

    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{1,16}");
    private static final Pattern UNDASHED = Pattern.compile("[0-9a-fA-F]{32}");
    private static final Pattern DASHED = Pattern.compile(
            "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{4}-[0-9a-fA-F]{12}");

    /** One player: by {@code uuid} (then {@code name} is only a hint, maybe "") or, with no uuid, by {@code name}. */
    public record Entry(@Nullable UUID uuid, String name) {
    }

    /**
     * A parsed list: the title id ("" when neither the file nor its name gives one), the players (each once), and
     * one line per problem (bad lines are skipped, the rest still count).
     */
    public record Parsed(String titleId, List<Entry> entries, List<String> problems) {
    }

    private TitleGrantList() {
    }

    /** Reads a list; {@code fileName} gives the title id when no "title:" line does ({@code beta.txt} → {@code beta}). */
    public static Parsed parse(String fileName, String text) {
        String titleId = "";
        List<Entry> entries = new ArrayList<>();
        List<String> problems = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        String[] lines = text.split("\\R", -1);
        for (int index = 0; index < lines.length; index++) {
            String line = lines[index];
            int comment = line.indexOf('#');
            if (comment >= 0) {
                line = line.substring(0, comment);
            }
            line = line.strip();
            if (index == 0 && line.startsWith("﻿")) {
                line = line.substring(1).strip();
            }
            if (line.isEmpty()) {
                continue;
            }
            if (line.toLowerCase(Locale.ROOT).startsWith("title:")) {
                String id = line.substring("title:".length()).strip();
                if (titleId.isEmpty()) {
                    titleId = id;
                } else if (!titleId.equals(id)) {
                    problems.add("line " + (index + 1) + ": a second title (" + id + "); only " + titleId + " is given");
                }
                continue;
            }
            String[] parts = line.split("[\\s,;]+");
            UUID uuid = uuid(parts[0]);
            Entry entry;
            if (uuid != null) {
                entry = new Entry(uuid, parts.length > 1 && NAME.matcher(parts[1]).matches() ? parts[1] : "");
            } else if (NAME.matcher(parts[0]).matches() && parts.length == 1) {
                entry = new Entry(null, parts[0]);
            } else {
                problems.add("line " + (index + 1) + ": \"" + line + "\" is not a uuid or a player name; skipped");
                continue;
            }
            String key = entry.uuid() != null ? entry.uuid().toString() : "name:" + entry.name().toLowerCase(Locale.ROOT);
            if (seen.add(key)) {
                entries.add(entry);
            }
        }
        if (titleId.isEmpty()) {
            titleId = idFromFileName(fileName);
        }
        return new Parsed(titleId, entries, problems);
    }

    /** {@code beta_autumn_2026.txt} → {@code beta_autumn_2026}. */
    static String idFromFileName(String fileName) {
        String name = fileName == null ? "" : fileName.strip();
        int dot = name.lastIndexOf('.');
        return (dot > 0 ? name.substring(0, dot) : name).toLowerCase(Locale.ROOT);
    }

    /** A uuid with or without dashes; null when it isn't one. */
    @Nullable
    public static UUID uuid(String text) {
        String value = text.strip();
        if (UNDASHED.matcher(value).matches()) {
            value = value.substring(0, 8) + "-" + value.substring(8, 12) + "-" + value.substring(12, 16) + "-"
                    + value.substring(16, 20) + "-" + value.substring(20);
        }
        if (!DASHED.matcher(value).matches()) {
            return null;
        }
        return UUID.fromString(value);
    }
}
