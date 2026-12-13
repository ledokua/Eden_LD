package net.ledok.eden_ld.api.rental;

import net.ledok.eden_ld.rental.RentalItems;
import net.ledok.eden_ld.rental.RentalPicker;
import net.ledok.eden_ld.rental.RentalPresets;
import net.ledok.eden_ld.rental.RentalStash;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Rental builds for other mods (Duels_LD ranked, Arenas_LD runs; source-stable). Server thread.
 *
 * <p>{@link #begin} puts the player's own items (inventory, armor, offhand, Trinkets, cursor, crafting grid) aside
 * (their Pufferfish skill tree too, only when Eden's {@code rental.keep_skill_tree} is off, or the begin call's own
 * {@code keepSkillTree} is false (1.3.159+); kept by default since 1.3.97), hands out a loadout and marks every loadout item {@code custom_data {eden_rental:
 * <session>}}. {@link #end} removes every rental item and gives everything back exactly. Between the two, rental items
 * can't leave the player (no dropping, containers, item frames, trades, graves), the player picks nothing up from the
 * ground, and a death drops nothing. A crash or restart during a session is undone at the player's next login.
 *
 * <p>Rental presets are Kits_LD's hidden kits {@code falleneden:rental/<level>/<preset>}. {@link #openPicker} shows the
 * player every preset at a kit level (items, the book's spell choice, their skill-tree class first) and hands the pick
 * to the caller; {@link #begin(ServerPlayer, String, Pick)} lends it with the picked spells (1.3.120+).
 */
public final class EdenRentalApi {

    private EdenRentalApi() {
    }

    /** A rental pick: a preset kit id (falleneden:rental/<level>/<preset>) and the spells for its book (may be empty). */
    public record Pick(String kitId, List<String> spells) {
        public Pick {
            spells = spells == null ? List.of() : List.copyOf(spells);
        }
    }

    /**
     * What the picker shows and where the answer goes.
     *
     * @param level      the kit level folder cap (presets via RentalPresets.forLevel(level))
     * @param title      heading line
     * @param subtitle   hint line under it, or null
     * @param current    the pick to highlight as current, or null
     * @param deadlineMs milliseconds until the caller stops waiting (shown as a draining bar + "N s"), 0 = no deadline
     * @param onPick     called with a validated pick each time the player picks (server thread)
     * @param onClose    called when the player closes the picker without picking (Esc/Close), or null
     * @param allowed    1.3.159+: the preset (kit) ids this call shows, in the level's own order; null or empty = every
     *                   preset at the level. Ids the level doesn't offer are ignored.
     */
    public record PickerRequest(int level, Component title, @Nullable Component subtitle, @Nullable Pick current,
                                long deadlineMs, Consumer<Pick> onPick, @Nullable Runnable onClose,
                                @Nullable List<String> allowed) {
        public PickerRequest {
            allowed = allowed == null || allowed.isEmpty() ? null : List.copyOf(allowed);
        }

        /** Every preset at the level (as before 1.3.159). */
        public PickerRequest(int level, Component title, @Nullable Component subtitle, @Nullable Pick current,
                             long deadlineMs, Consumer<Pick> onPick, @Nullable Runnable onClose) {
            this(level, title, subtitle, current, deadlineMs, onPick, onClose, null);
        }

        /** This request limited to these presets (null or empty = all). */
        public PickerRequest withAllowed(@Nullable List<String> allowed) {
            return new PickerRequest(level, title, subtitle, current, deadlineMs, onPick, onClose, allowed);
        }
    }

    /**
     * A ban step (1.3.159+): the same picker, where the player marks up to {@code bans} presets to ban and confirms.
     *
     * @param level      the kit level folder cap, as in {@link PickerRequest}
     * @param title      heading line
     * @param subtitle   hint line under it, or null
     * @param bans       how many presets the player may ban (0..bans; capped at the shown presets and 16)
     * @param allowed    the presets to show (null or empty = every preset at the level)
     * @param deadlineMs milliseconds until the caller stops waiting (shown only), 0 = no deadline
     * @param onBans     called once with the validated bans (shown ids only, no duplicates, at most {@code bans};
     *                   empty = the player banned nothing) when the player confirms; the request ends then
     * @param onClose    called when the player closes the ban step without confirming (Esc/Close), or null
     */
    public record BanRequest(int level, Component title, @Nullable Component subtitle, int bans,
                             @Nullable List<String> allowed, long deadlineMs, Consumer<List<String>> onBans,
                             @Nullable Runnable onClose) {
        public BanRequest {
            allowed = allowed == null || allowed.isEmpty() ? null : List.copyOf(allowed);
        }
    }

    // ---------------------------------------------------------------- the picker (1.3.120+)

    /**
     * Opens the picker for the player (replacing an open one, whose onClose is NOT called). False, nothing sent, when
     * no preset exists at that level or the client lacks Eden's payload.
     * <p>
     * A pick keeps the request: onPick runs for every pick until {@link #closePicker}, the player closes it without
     * picking (onClose), or they disconnect (no callback). The client closes its picker after a pick; open it again
     * (with the pick as {@code current}) to let them change it. The deadline is only shown: closing at 0 is the caller's.
     */
    public static boolean openPicker(ServerPlayer player, PickerRequest request) {
        return RentalPicker.open(player, request);
    }

    /**
     * Opens the ban step (1.3.159+) in the picker screen (replacing an open picker or ban step, whose onClose is NOT
     * called). False, nothing sent, when no preset is shown or the client is older than 1.3.159 (it can't receive
     * {@code eden_ld:rental_picker_ban_open}): the caller then skips the ban step (or bans for them).
     * <p>
     * onBans runs once, on confirm, and ends the request. The deadline is only shown: at 0 the caller calls
     * {@link #closePicker} (no callback) and treats it as no bans.
     */
    public static boolean openBanPicker(ServerPlayer player, BanRequest request) {
        return RentalPicker.openBans(player, request);
    }

    /** Whether the player's client can show the ban step (Eden 1.3.159+ on the client). */
    public static boolean canBan(ServerPlayer player) {
        return RentalPicker.canBan(player);
    }

    /** Closes the player's picker or ban step (client side too) without calling onClose. */
    public static void closePicker(ServerPlayer player) {
        RentalPicker.close(player);
    }

    /** Whether the player has a picker request (open, or picked from and not closed since). */
    public static boolean hasPicker(ServerPlayer player) {
        return RentalPicker.isOpen(player);
    }

    /** Kit ids offered at this level (RentalPresets.forLevel). */
    public static List<String> presets(int level) {
        return RentalPicker.presets(level);
    }

    /**
     * The recommended pick: the first preset at that level whose class matches the player's skill-tree class
     * (class_presets mapping), else the first preset; spells prefilled (saved pick → own book of same pool → kit
     * default). Null when there are no presets.
     */
    @Nullable
    public static Pick recommended(ServerPlayer player, int level) {
        return RentalPicker.recommended(player, level);
    }

    /** The pick checked against what the level offers: null when the kit isn't offered; spells validated (filled per tier). */
    @Nullable
    public static Pick validate(ServerPlayer player, int level, Pick pick) {
        return RentalPicker.validate(player, level, pick);
    }

    /**
     * begin(player, session, kit) + puts the pick's spells into the lent book; the spells are retried once a second
     * (server tick) until Spell Engine reads them back, giving up with a WARN after 10 tries or when the rental ended.
     * Saves the spell pick per player+preset. {@link #reequip} puts them in again. The pick isn't checked against a
     * level: {@link #validate} it first.
     */
    public static boolean begin(ServerPlayer player, String session, Pick pick) {
        return RentalPicker.begin(player, session, pick);
    }

    /**
     * As {@link #begin(ServerPlayer, String, Pick)}; {@code keepSkillTree} overrides {@code rental.keep_skill_tree}
     * for this session only (1.3.159+): false puts the skill tree aside (reset and locked) for the session, true keeps
     * it. {@link #end} gives a tree put aside back either way.
     */
    public static boolean begin(ServerPlayer player, String session, Pick pick, boolean keepSkillTree) {
        return RentalPicker.begin(player, session, pick, keepSkillTree);
    }

    /** "paladin" from ".../25/paladin_holy". */
    public static String classOf(String kitId) {
        return RentalPresets.classOf(kitId);
    }

    /** The kit level folder (25 from ".../25/paladin_holy"), -1 when none. */
    public static int kitLevel(String kitId) {
        return RentalPresets.kitLevel(kitId);
    }

    // ---------------------------------------------------------------- sessions

    /**
     * Starts a rental session with a Kits_LD kit (0.3.0+; hidden kits like {@code falleneden:rental/warrior/10}) as
     * the loadout. {@code session} is the caller's match or run id (any non-empty text). False and nothing changed
     * when the player already rents, is dead, or the kit is missing.
     */
    public static boolean begin(ServerPlayer player, String session, ResourceLocation kit) {
        return RentalStash.begin(player, session, kit);
    }

    /** As {@link #begin(ServerPlayer, String, ResourceLocation)} with a per-session skill-tree choice (1.3.159+). */
    public static boolean begin(ServerPlayer player, String session, ResourceLocation kit, boolean keepSkillTree) {
        return RentalStash.begin(player, session, kit, keepSkillTree);
    }

    /**
     * As {@link #begin(ServerPlayer, String, ResourceLocation)} with any loadout: {@code giveLoadout} fills the empty
     * inventory (everything in it afterwards becomes the session's). It may throw to refuse: everything is given back.
     */
    public static boolean begin(ServerPlayer player, String session, Consumer<ServerPlayer> giveLoadout) {
        return RentalStash.begin(player, session, null, giveLoadout);
    }

    /** As {@link #begin(ServerPlayer, String, Consumer)} with a per-session skill-tree choice (1.3.159+). */
    public static boolean begin(ServerPlayer player, String session, Consumer<ServerPlayer> giveLoadout,
                                boolean keepSkillTree) {
        return RentalStash.begin(player, session, null, keepSkillTree, giveLoadout);
    }

    /**
     * Own gear as copies (1.3.164+): stashes everything like {@code begin} (tree per {@code keepSkillTree}), then gives
     * the player copies of their own inventory, armor, offhand and Trinkets in the same slots, marked as the session's
     * rental items. {@link #end} removes the copies and gives the untouched originals back: durability and used
     * consumables don't count, and a crash can't duplicate anything. Cursor and crafting-grid items stay stashed (no
     * copies). For a fresh set each round: {@code end(player, Float.NaN)}, then this again with a new session id. A
     * death keeps the copies as for any rental ({@link #reequip} puts them back as they were at the death). False
     * (nothing changed) when the player already rents or is dead.
     * <p>Caveat: items whose contents live outside the stack (a backpack's storage id) share that storage with their
     * original, so what is taken out of such a container during the session stays taken.
     */
    public static boolean beginOwnCopy(ServerPlayer player, String session, boolean keepSkillTree) {
        return RentalStash.beginOwnCopy(player, session, keepSkillTree);
    }

    /**
     * Ends the player's session: rental items removed, their own items (and a skill tree put aside) back; anything else they got
     * meanwhile is kept. False when they weren't renting.
     */
    public static boolean end(ServerPlayer player) {
        return RentalStash.end(player);
    }

    /**
     * As {@link #end(ServerPlayer)}, for a caller that restores the player's health itself (review finding
     * 64): {@link #end(ServerPlayer)} sets health a few ticks later, once their own gear's max health is in, to the
     * share of max they had during the session, which overwrote health set by the caller right after it. Here those
     * ticks later their health becomes {@code health} instead (capped at their max then: set right after end, the
     * loadout's max health would still cap it), or with {@code Float.NaN} isn't touched at all. A player who is dead
     * gets it at the respawn, with their items. False when they weren't renting.
     */
    public static boolean end(ServerPlayer player, float health) {
        return RentalStash.end(player, health);
    }

    /** Ends a session of a player who may be offline: then everything comes back at their next login. */
    public static boolean end(MinecraftServer server, UUID player) {
        return RentalStash.end(server, player);
    }

    public static boolean isRenting(Player player) {
        return RentalStash.isRenting(player);
    }

    /** The player's running session id, or null. */
    @Nullable
    public static String sessionOf(Player player) {
        return RentalStash.sessionOf(player);
    }

    /**
     * Hands the session's kit out again (after a death in a run: a death empties the inventory and the session goes
     * on). Rental items still held go first; spells picked through {@link #begin(ServerPlayer, String, Pick)} go into
     * the new book again. False when they don't rent or the loadout wasn't a kit.
     */
    public static boolean reequip(ServerPlayer player) {
        boolean given = RentalStash.reequip(player);
        if (given) {
            RentalPicker.afterReequip(player); // the kit's own book came back: the picked spells go in again
        }
        return given;
    }

    /**
     * Keeps an item (a reward earned during the session) to give with their own items at the end, safe from the
     * cleanup. False when they don't rent: then give it normally.
     */
    public static boolean stashItem(ServerPlayer player, ItemStack stack) {
        return RentalStash.stashItem(player, stack);
    }

    /** Whether the stack is a rental item (of any session). */
    public static boolean isRentalItem(ItemStack stack) {
        return RentalItems.isRental(stack);
    }
}
