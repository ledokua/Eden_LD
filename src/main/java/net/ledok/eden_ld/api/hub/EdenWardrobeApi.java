package net.ledok.eden_ld.api.hub;

import net.ledok.eden_ld.hub.title.Titles;
import net.minecraft.server.MinecraftServer;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;
import java.util.function.Consumer;

/**
 * Wardrobe titles for other mods (source-stable, 1.3.134+): give or take a title defined in
 * {@code eden_ld_wardrobe/titles/}, e.g. as an event or contest reward. Server thread; works for offline players and
 * uuids the server has never seen (their wardrobe file is written). The player hears about a new title at once when
 * online, else at their next join.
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
     * Takes a title away (also from the shown spot and the passive slots); {@code done}: true when they had it and it
     * was taken (false also when their wardrobe can't be saved this session: nothing changed).
     */
    public static void takeTitle(MinecraftServer server, UUID player, String id, @Nullable Consumer<Boolean> done) {
        Titles.take(server, player, id, done == null ? null : result -> done.accept(result == Titles.Taken.TAKEN));
    }
}
