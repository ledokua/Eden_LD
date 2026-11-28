package net.ledok.eden_ld.client.hub;

import net.ledok.eden_ld.hub.moderation.ModerationConfig;
import net.minecraft.Util;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The server's {@code config/eden_ld/moderation.json} (1.3.139, {@link ModerationConfig}) as this staff client last
 * got it: rules, punish presets and reply templates. Asked for when the punish form or a report's composer is built
 * ({@link #ensure}), at most once a minute; an answer that changes nothing rebuilds nothing.
 */
final class ModerationPresets {

    private static final long ASK_EVERY_MILLIS = 60_000;

    record Rule(String tag, String uk, String en) {
        String name() {
            return english() ? en : uk;
        }
    }

    record Preset(String rule, String kind, String duration, String uk, String en) {
        String reason() {
            return english() ? en : uk;
        }
    }

    record Reply(String id, String titleUk, String titleEn, String textUk, String textEn, List<String> kinds,
                 int status) {
        String title() {
            return english() ? titleEn : titleUk;
        }

        /** The text in the reporter's language ("en" or "uk"). */
        String text(String language) {
            return "en".equals(language) ? textEn : textUk;
        }

        /** No kinds: every report; else the report's category by short name (bug, …), "mod" or full id. */
        boolean fits(String category) {
            if (kinds.isEmpty()) {
                return true;
            }
            String lower = category.toLowerCase(Locale.ROOT);
            String shortName = lower.startsWith("eden_ld:") ? lower.substring("eden_ld:".length()) : lower;
            // Players' own kinds (ReportDesk.PLAYER_KINDS); anything else came from a mod.
            boolean mod = !List.of("eden_ld:bug", "eden_ld:complaint", "eden_ld:idea", "eden_ld:other").contains(lower);
            for (String kind : kinds) {
                if (kind.equals(lower) || kind.equals(shortName) || kind.equals("mod") && mod) {
                    return true;
                }
            }
            return false;
        }
    }

    @Nullable
    private static CompoundTag data;
    private static List<Rule> rules = List.of();
    private static List<Preset> presets = List.of();
    private static List<Reply> replies = List.of();
    private static long askedAt;

    private ModerationPresets() {
    }

    /** Asks the server for the config unless it was asked for within the last minute. */
    static void ensure() {
        long now = System.currentTimeMillis();
        if (askedAt != 0 && now - askedAt < ASK_EVERY_MILLIS) {
            return;
        }
        askedAt = now;
        PlayerTabs.request(ModerationConfig.AREA, Util.NIL_UUID);
    }

    /** The server's answer; true when it differs from what was shown (the caller rebuilds then). */
    static boolean onData(CompoundTag tag) {
        if (tag.equals(data)) {
            return false;
        }
        data = tag;
        List<Rule> r = new ArrayList<>();
        ListTag list = tag.getList("rules", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag e = list.getCompound(i);
            r.add(new Rule(e.getString("tag"), e.getString("uk"), e.getString("en")));
        }
        List<Preset> p = new ArrayList<>();
        list = tag.getList("presets", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag e = list.getCompound(i);
            p.add(new Preset(e.getString("rule"), e.getString("kind"), e.getString("duration"), e.getString("uk"),
                    e.getString("en")));
        }
        List<Reply> q = new ArrayList<>();
        list = tag.getList("replies", Tag.TAG_COMPOUND);
        for (int i = 0; i < list.size(); i++) {
            CompoundTag e = list.getCompound(i);
            ListTag kindTags = e.getList("kinds", Tag.TAG_STRING);
            List<String> kinds = new ArrayList<>();
            for (int k = 0; k < kindTags.size(); k++) {
                kinds.add(kindTags.getString(k));
            }
            q.add(new Reply(e.getString("id"), e.getString("title_uk"), e.getString("title_en"),
                    e.getString("text_uk"), e.getString("text_en"), List.copyOf(kinds),
                    e.contains("status") ? e.getInt("status") : -1));
        }
        rules = List.copyOf(r);
        presets = List.copyOf(p);
        replies = List.copyOf(q);
        return true;
    }

    /** Left the server: the next window asks again. */
    static void reset() {
        data = null;
        rules = List.of();
        presets = List.of();
        replies = List.of();
        askedAt = 0;
    }

    static List<Rule> rules() {
        return rules;
    }

    @Nullable
    static Rule rule(String tag) {
        for (Rule rule : rules) {
            if (rule.tag().equals(tag)) {
                return rule;
            }
        }
        return null;
    }

    static List<Preset> presets() {
        return presets;
    }

    /** The templates for a report of {@code category}. */
    static List<Reply> replies(String category) {
        List<Reply> fitting = new ArrayList<>();
        for (Reply reply : replies) {
            if (reply.fits(category)) {
                fitting.add(reply);
            }
        }
        return fitting;
    }

    /** Whether staff-facing names read in English (the hub's language). */
    private static boolean english() {
        return HubLanguage.code().startsWith("en");
    }

    /** {player} {target} {id} {staff} filled in. */
    static String fill(String text, String player, String target, long id, String staff) {
        return text.replace("{player}", player).replace("{target}", target).replace("{id}", String.valueOf(id))
                .replace("{staff}", staff);
    }
}
