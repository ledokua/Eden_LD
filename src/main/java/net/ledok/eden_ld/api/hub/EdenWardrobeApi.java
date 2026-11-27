package net.ledok.eden_ld.api.hub;

import net.ledok.eden_ld.hub.title.Titles;
import net.ledok.eden_ld.hub.wardrobe.WardrobeUnlock;
import net.minecraft.server.MinecraftServer;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.function.Consumer;

/**
 * Wardrobe titles for other mods (source-stable, 1.3.134+): give or take a title defined in
 * {@code eden_ld_wardrobe/titles/}, e.g. as an event or contest reward. Server thread; works for offline players and
 * uuids the server has never seen (their wardrobe file is written). The player hears about a new title at once when
 * online, else at their next join. Wardrobe unlocks (themes, backgrounds, titles) can also go out by mail
 * ({@link #mailExtra}).
 */
public final class EdenWardrobeApi {

    private EdenWardrobeApi() {
    }

    /** Whether a title with this id is defined right now (definitions reload with {@code /reload}). */
    public static boolean titleExists(String id) {
        return Titles.defined(id);
    }

    /**
     * Gives a title. False (and nothing happens) when no such title is defined. {@code done} (may be null) runs on the
     * server thread once applied: true when it was new to the player; false when they had it already, or when their
     * wardrobe can't be saved this session (then nothing changed; the log says why).
     */
    public static boolean giveTitle(MinecraftServer server, UUID player, String id, @Nullable Consumer<Boolean> done) {
        if (!Titles.defined(id)) {
            return false;
        }
        Titles.give(server, player, id, null, done == null ? null : result -> done.accept(result == Titles.Grant.GIVEN));
        return true;
    }

    /**
     * A wardrobe unlock to attach to an Economy_LD mail (1.3.135+), e.g. a contest reward sent with its items:
     * {@code MailDraft.builder(...).extra(EdenWardrobeApi.mailExtra("title", "base_contest_winter_2026_1"))}. The player
     * gets it when they claim the mail in the hub's Mail tab — refused (the mail waits) while their wardrobe can't be
     * saved, and counted as claimed when they own it already. {@code kind}: {@code theme}, {@code background} or
     * {@code title}; {@code id} a full look id ({@code eden_ld:dark}, not {@code dark}) or a title id that is defined
     * now. Needs Economy_LD 1.0.8+ on the classpath; any thread.
     *
     * @throws IllegalArgumentException for another kind, a look id without its namespace (or with characters a resource
     *                                  id can't have), or a title that isn't defined — so a typo can't use up a reward
     */
    public static net.ledok.economy_ld.mail.MailExtra mailExtra(String kind, String id) {
        WardrobeUnlock.Kind which = WardrobeUnlock.Kind.of(kind);
        if (which == null) {
            throw new IllegalArgumentException("Not a wardrobe kind (theme, background, title): " + kind);
        }
        if (which == WardrobeUnlock.Kind.TITLE && !Titles.defined(id)) {
            throw new IllegalArgumentException("No title is defined with the id " + id);
        }
        return new net.ledok.economy_ld.mail.MailExtra(WardrobeUnlock.MAIL_TYPE, new WardrobeUnlock(which, id).data());
    }

    /**
     * Takes a title away (also from the shown spot and the passive slots); {@code done}: true when they had it and it
     * was taken (false also when their wardrobe can't be saved this session: nothing changed).
     */
    public static void takeTitle(MinecraftServer server, UUID player, String id, @Nullable Consumer<Boolean> done) {
        Titles.take(server, player, id, done == null ? null : result -> done.accept(result == Titles.Taken.TAKEN));
    }
}
