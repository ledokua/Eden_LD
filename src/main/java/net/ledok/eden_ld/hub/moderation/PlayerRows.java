package net.ledok.eden_ld.hub.moderation;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.combat.PlayerPvp;
import net.ledok.eden_ld.command.EdenPermissions;
import net.ledok.eden_ld.compat.LuckPermsCompat;
import net.ledok.eden_ld.hub.HubData;
import net.ledok.eden_ld.hub.HubPayloads;
import net.ledok.eden_ld.hub.HubRateLimit;
import net.ledok.eden_ld.hub.title.TitleSlots;
import net.ledok.eden_ld.hub.title.Titles;
import net.ledok.eden_ld.hub.wardrobe.PlayerWardrobe;
import net.ledok.eden_ld.hub.wardrobe.WardrobeStore;
import net.ledok.eden_ld.rental.RentalStash;
import net.ledok.eden_ld.tutorial.Tutorial;
import net.ledok.eden_ld.world.WorldRules;
import net.minecraft.Util;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.UUID;

/**
 * The player page's P4 rows (1.3.140, plan 5.6 of the 2026-11-27 moderation rework): the <b>Titles</b> tab and the
 * <b>states</b> row (tutorial, rental, PvP). Both are AdminTools areas, so they reuse the request / data / action trio.
 * <p>
 * Area {@value #TITLES} ({@link EdenPermissions#TITLES}): the player's owned titles, the shown one and the passive
 * slots, read from their wardrobe (an offline player's file is read first, as {@code /eden title} does); actions
 * {@code give}, {@code take} and {@code set} call exactly what {@code /eden title give|take|set active} call
 * ({@link Titles}), online or offline.
 * <p>
 * Area {@value #STATES}: one answer for the row, each part only for its node, plus {@code rights} (which parts this
 * staff member has, also deciding whether the window shows the Titles tab). Tutorial ({@link EdenPermissions#TUTORIAL}:
 * {@code tutorial_start} / {@code tutorial_finish} = {@code /eden tutorial start|finish}, online players only), rental
 * ({@link EdenPermissions#RENTAL}: {@code rental_end} = {@code /eden rental end}, the stash given back; an offline
 * renter gets it at their next login), PvP ({@link EdenPermissions#WORLD}: {@code pvp} = {@code /eden pvp player
 * on|off}, offline too). Every action is checked here (never trusted from the window), answered with a notice and
 * fresh data, and recorded with {@link StaffAudit}.
 * <p>
 * Area {@value #ECONOMY} (1.3.141): the read-only Economy tab, gathered and answered by {@link PlayerEconomy}; it has
 * no actions.
 */
public final class PlayerRows {

    public static final String TITLES = "titles", STATES = "player_states";
    /** The Economy tab (1.3.141, read-only; {@link PlayerEconomy}); its right comes with the states row. */
    public static final String ECONOMY = "economy";

    private PlayerRows() {
    }

    /** The Players section at all; each part checks its own node too. */
    static boolean mayView(ServerPlayer staff) {
        return PlayerSummary.mayView(staff);
    }

    private static boolean mayTitles(ServerPlayer staff) {
        return LuckPermsCompat.hasPermission(staff, EdenPermissions.TITLES);
    }

    private static boolean mayTutorial(ServerPlayer staff) {
        return LuckPermsCompat.hasPermission(staff, EdenPermissions.TUTORIAL);
    }

    private static boolean mayPvp(ServerPlayer staff) {
        return LuckPermsCompat.hasPermission(staff, EdenPermissions.WORLD);
    }

    // ---------------------------------------------------------------- data

    /** Answers a request for {@code area} about {@code target} (server thread; titles may wait for a file read). */
    static void send(ServerPlayer staff, String area, @Nullable UUID target) {
        if (target == null || Util.NIL_UUID.equals(target) || !mayView(staff)) {
            return;
        }
        MinecraftServer server = staff.server;
        if (TITLES.equals(area)) {
            if (!mayTitles(staff)) {
                return;
            }
            // An offline player's wardrobe is read from their file first (off the server thread), as /eden title list.
            WardrobeStore.whenLoaded(server, target, () -> {
                if (!staff.hasDisconnected()) {
                    ServerPlayNetworking.send(staff, new HubPayloads.AdminData(TITLES, target, titles(staff, server, target)));
                }
            });
            return;
        }
        if (STATES.equals(area)) {
            ServerPlayNetworking.send(staff, new HubPayloads.AdminData(STATES, target, states(staff, server, target)));
            return;
        }
        if (ECONOMY.equals(area)) {
            // Economy_LD's database, read off the server thread; PlayerEconomy sends the answer itself.
            PlayerEconomy.send(staff, target);
        }
    }

    private static CompoundTag titles(ServerPlayer staff, MinecraftServer server, UUID target) {
        PlayerWardrobe.Titles titles = WardrobeStore.peek(server, target).titles();
        CompoundTag tag = new CompoundTag();
        ListTag owned = new ListTag();
        // Ids are bounded (64) for defined titles; a hand-edited file's odd id is cut so the tag stays small.
        for (String id : titles.owned()) {
            if (owned.size() >= 512) {
                break;
            }
            owned.add(StringTag.valueOf(cut(id)));
        }
        tag.put("owned", owned);
        tag.putString("shown", cut(TitleSlots.shown(titles, Titles::defined)));
        tag.putString("active_raw", cut(titles.active()));
        ListTag passive = new ListTag();
        for (String id : titles.passive()) {
            if (passive.size() >= 64) {
                break;
            }
            passive.add(StringTag.valueOf(cut(id)));
        }
        tag.put("passive", passive);
        // Vanished staff hidden from this staff member read as offline (1.3.140 review).
        ServerPlayer online = Vanish.visible(server, staff, target);
        // The slot count is a LuckPerms meta: known for online players only.
        tag.putInt("slots", online == null ? -1 : Titles.slots(online));
        tag.putBoolean("saveable", WardrobeStore.canSave(target));
        return tag;
    }

    private static String cut(String id) {
        return id.length() > 64 ? id.substring(0, 64) : id;
    }

    private static CompoundTag states(ServerPlayer staff, MinecraftServer server, UUID target) {
        // Vanished staff show as offline to staff who may not see them (as in the player search).
        ServerPlayer online = Vanish.visible(server, staff, target);
        CompoundTag tag = new CompoundTag();
        tag.putBoolean("online", online != null);
        CompoundTag rights = new CompoundTag();
        rights.putBoolean("titles", mayTitles(staff));
        rights.putBoolean("tutorial", mayTutorial(staff));
        rights.putBoolean("rental", EdenPermissions.mayRental(staff));
        rights.putBoolean("pvp", mayPvp(staff));
        // The Economy tab (1.3.141): no HomeData bit, so the window learns it here, as the Titles tab.
        rights.putBoolean("economy", PlayerEconomy.mayView(staff));
        tag.put("rights", rights);

        if (rights.getBoolean("tutorial")) {
            CompoundTag tutorial = new CompoundTag();
            if (online != null) {
                tutorial.putString("state", Tutorial.state(online).name().toLowerCase(Locale.ROOT));
            } else {
                // Offline: the history is in hub data (memory); whether they are in it now lives in their player file.
                String saved = HubData.get(server).peek(target).getCompound("tutorial").getString("state");
                tutorial.putString("state", saved.equals("done") || saved.equals("skipped") ? saved : "unknown");
            }
            tag.put("tutorial", tutorial);
        }

        if (rights.getBoolean("rental")) {
            CompoundTag rental = new CompoundTag();
            String session = RentalStash.sessionOf(target);
            CompoundTag record = online == null ? null : RentalStash.record(online);
            rental.putBoolean("renting", session != null || record != null);
            rental.putString("session", session != null ? session : record != null ? record.getString("session") : "");
            if (record != null) {
                rental.putString("kit", record.getString("kit"));
                rental.putLong("started", record.getLong("started"));
                // A stash without a live session: left over from a restart or crash (the "(!)" of /eden rental status).
                rental.putBoolean("stale", session == null && !record.getBoolean("owner_ended"));
                rental.putBoolean("dead", !online.isAlive());
                // Already ended while dead: everything comes back at the respawn; nothing left to end.
                // 1.3.140 review: a stale stash on a dead player is ended by the respawn as well (nothing to press).
                rental.putBoolean("ending", record.getBoolean("owner_ended")
                        || (session == null && !online.isAlive()));
            }
            tag.put("rental", rental);
        }

        if (rights.getBoolean("pvp")) {
            CompoundTag pvp = new CompoundTag();
            pvp.putBoolean("flag", PlayerPvp.flag(server, target));
            pvp.putLong("cooldown", PlayerPvp.cooldownLeft(server, target));
            if (online != null) {
                pvp.putString("dimension", online.level().dimension().location().toString());
                pvp.putString("mode", WorldRules.pvpMode(online.serverLevel()).key);
            }
            tag.put("pvp", pvp);
        }
        return tag;
    }

    // ---------------------------------------------------------------- actions

    /** A Titles tab or states row button. Server thread. */
    static void act(ServerPlayer staff, String area, String action, @Nullable UUID target, CompoundTag args) {
        if (target == null || Util.NIL_UUID.equals(target) || !mayView(staff)) {
            return;
        }
        if (!HubRateLimit.STAFF_PLAYER.allow(staff)) {
            return;
        }
        if (TITLES.equals(area)) {
            title(staff, action, target, args.getString("id").strip());
        } else if (STATES.equals(area)) {
            state(staff, action, target, args);
        }
    }

    private static void refuse(ServerPlayer staff, String key, Object... args) {
        AdminTools.notice(staff, Component.translatable(key, args), false);
    }

    private static String shownName(MinecraftServer server, UUID target) {
        String name = PlayerSummary.nameOf(server, target);
        return name == null ? target.toString() : name;
    }

    private static void title(ServerPlayer staff, String action, UUID target, String id) {
        if (!mayTitles(staff)) {
            refuse(staff, "message.eden_ld.moderation.not_allowed");
            return;
        }
        MinecraftServer server = staff.server;
        String name = shownName(server, target);
        String staffName = staff.getGameProfile().getName();
        switch (action) {
            case "give" -> {
                if (!Titles.defined(id)) {
                    refuse(staff, "message.eden_ld.title.unknown", id);
                    return;
                }
                Titles.give(server, target, id, PlayerSummary.nameOf(server, target), result -> {
                    switch (result) {
                        case GIVEN -> {
                            EdenLD.LOGGER.info("[Moderation] {} gave the title {} to {}.", staffName, id, name);
                            StaffAudit.record(staff, "title.give", target, id);
                            AdminTools.notice(staff, Component.translatable("message.eden_ld.title.given", id, name), true);
                        }
                        case HAD_IT -> AdminTools.notice(staff,
                                Component.translatable("message.eden_ld.title.had_it", id, name), true);
                        case UNSAVED -> refuse(staff, "message.eden_ld.title.unsaved", name);
                    }
                    resendTitles(staff, target);
                });
            }
            case "take" -> Titles.take(server, target, id, result -> {
                switch (result) {
                    case TAKEN -> {
                        EdenLD.LOGGER.info("[Moderation] {} took the title {} from {}.", staffName, id, name);
                        StaffAudit.record(staff, "title.take", target, id);
                        AdminTools.notice(staff, Component.translatable("message.eden_ld.title.taken", id, name), true);
                    }
                    case NOT_OWNED -> refuse(staff, "message.eden_ld.title.not_theirs", name, id);
                    case UNSAVED -> refuse(staff, "message.eden_ld.title.unsaved", name);
                }
                resendTitles(staff, target);
            });
            case "set" -> {
                if (!id.isEmpty() && !Titles.defined(id)) {
                    refuse(staff, "message.eden_ld.title.unknown", id);
                    return;
                }
                Titles.setShown(server, target, id, result -> {
                    switch (result) {
                        case CHANGED -> {
                            EdenLD.LOGGER.info("[Moderation] {} set the shown title of {} to {}.", staffName, name,
                                    id.isEmpty() ? "none" : id);
                            StaffAudit.record(staff, "title.set", target, id.isEmpty() ? "none" : id);
                            AdminTools.notice(staff, id.isEmpty()
                                    ? Component.translatable("message.eden_ld.title.set_none", name)
                                    : Component.translatable("message.eden_ld.title.set", name, id), true);
                        }
                        case UNCHANGED -> {
                        }
                        case UNKNOWN -> refuse(staff, "message.eden_ld.title.unknown", id);
                        case UNSAVED -> refuse(staff, "message.eden_ld.title.unsaved", name);
                        default -> refuse(staff, "message.eden_ld.title.not_theirs", name, id);
                    }
                    resendTitles(staff, target);
                });
            }
            default -> EdenLD.LOGGER.warn("[Moderation] {} sent an unknown titles action {}; nothing done.", staffName,
                    action);
        }
    }

    private static void resendTitles(ServerPlayer staff, UUID target) {
        if (!staff.hasDisconnected()) {
            send(staff, TITLES, target);
        }
    }

    private static void state(ServerPlayer staff, String action, UUID target, CompoundTag args) {
        MinecraftServer server = staff.server;
        String staffName = staff.getGameProfile().getName();
        ServerPlayer online = server.getPlayerList().getPlayer(target);
        // PvP works for offline players too, so it runs as for them (a refusal would tell vanished from offline).
        if (online != null && Vanish.hiddenFrom(staff, target) && !action.equals("pvp")) {
            // Vanished staff the sender may not see: the row showed them offline, and the offline paths (e.g. ending
            // a rental through the player file) must not run on an online player. Refused as offline.
            refuse(staff, "message.eden_ld.moderation.player.offline");
            send(staff, STATES, target);
            return;
        }
        String name = shownName(server, target);
        switch (action) {
            case "tutorial_start", "tutorial_finish" -> {
                if (!mayTutorial(staff)) {
                    refuse(staff, "message.eden_ld.moderation.not_allowed");
                    return;
                }
                if (online == null) {
                    refuse(staff, "message.eden_ld.moderation.player.offline");
                    return;
                }
                boolean active = Tutorial.isActive(online);
                if (action.equals("tutorial_start")) {
                    if (active) {
                        refuse(staff, "message.eden_ld.moderation.rows.tutorial_already", name);
                        return;
                    }
                    if (RentalStash.isRenting(online) || RentalStash.record(online) != null) {
                        // The tutorial would put the rental kit aside as if it were theirs.
                        refuse(staff, "message.eden_ld.moderation.rows.tutorial_renting", name);
                        return;
                    }
                    if (!online.isAlive() || net.ledok.busylib.BusyState.isBusy(online)
                            || net.ledok.eden_ld.compat.duels.DuelsHook.inMatch(target)) {
                        // An Arenas run, a duel or another busy activity (or a death screen): the tutorial would pull
                        // them out mid-way and put that activity's gear aside.
                        refuse(staff, "message.eden_ld.moderation.rows.tutorial_busy", name);
                        return;
                    }
                    if (!Tutorial.start(online)) {
                        refuse(staff, "message.eden_ld.tutorial.start_failed", online.getDisplayName());
                        return;
                    }
                    EdenLD.LOGGER.info("[Moderation] {} put {} into the tutorial.", staffName, name);
                    StaffAudit.record(staff, "tutorial.start", target, "");
                    AdminTools.notice(staff, Component.translatable("message.eden_ld.tutorial.started",
                            online.getDisplayName()), true);
                } else {
                    if (!active) {
                        // Finishing someone who isn't in it would still move them to the finish spot.
                        refuse(staff, "message.eden_ld.moderation.rows.tutorial_not_in", name);
                        return;
                    }
                    Tutorial.finish(online);
                    EdenLD.LOGGER.info("[Moderation] {} finished the tutorial for {}.", staffName, name);
                    StaffAudit.record(staff, "tutorial.finish", target, "");
                    AdminTools.notice(staff, Component.translatable("message.eden_ld.tutorial.finished",
                            online.getDisplayName()), true);
                }
            }
            case "rental_end" -> {
                if (!EdenPermissions.mayRental(staff)) {
                    refuse(staff, "message.eden_ld.moderation.not_allowed");
                    return;
                }
                String session = RentalStash.sessionOf(target);
                boolean ended;
                String key;
                CompoundTag pending = online == null ? null : RentalStash.record(online);
                if (pending != null && (pending.getBoolean("owner_ended")
                        // 1.3.140 review: a stale stash on a dead player (no live session) is ended at the respawn
                        // anyway; RentalStash.end changes nothing for it.
                        || (session == null && !online.isAlive()))) {
                    // Ended already while they are dead: everything comes back at the respawn.
                    refuse(staff, "message.eden_ld.moderation.rows.rental_ending", name);
                    send(staff, STATES, target);
                    return;
                }
                if (online != null) {
                    // As /eden rental end: on a dead player, everything comes back at the respawn (review finding 5).
                    boolean dead = !online.isAlive() && RentalStash.record(online) != null;
                    if (session == null && RentalStash.record(online) != null) {
                        session = RentalStash.record(online).getString("session");
                    }
                    ended = RentalStash.end(online);
                    key = dead ? "message.eden_ld.rental.ended_on_respawn" : "message.eden_ld.rental.ended";
                } else {
                    // Offline: the session is dropped, and their login gives everything back (RentalStash.onJoin).
                    ended = RentalStash.end(server, target);
                    key = "message.eden_ld.moderation.rows.rental_ended_offline";
                }
                if (!ended) {
                    refuse(staff, "message.eden_ld.rental.none", name);
                } else {
                    EdenLD.LOGGER.info("[Moderation] {} ended the rental session {} of {}.", staffName, session, name);
                    StaffAudit.record(staff, "rental.end", target, session == null ? "" : session);
                    AdminTools.notice(staff, Component.translatable(key, name), true);
                }
            }
            case "pvp" -> {
                if (!mayPvp(staff)) {
                    refuse(staff, "message.eden_ld.moderation.not_allowed");
                    return;
                }
                boolean on = args.getBoolean("on");
                if (PlayerPvp.adminSet(server, target, on, staffName)) {
                    StaffAudit.record(staff, on ? "pvp.on" : "pvp.off", target, "");
                    AdminTools.notice(staff, Component.translatable(on ? "message.eden_ld.moderation.rows.pvp_on"
                            : "message.eden_ld.moderation.rows.pvp_off", name), true);
                } else {
                    AdminTools.notice(staff, Component.translatable(on ? "message.eden_ld.moderation.rows.pvp_already_on"
                            : "message.eden_ld.moderation.rows.pvp_already_off", name), true);
                }
            }
            default -> EdenLD.LOGGER.warn("[Moderation] {} sent an unknown player state action {}; nothing done.",
                    staffName, action);
        }
        send(staff, STATES, target);
    }
}
