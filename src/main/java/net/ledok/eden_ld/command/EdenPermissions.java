package net.ledok.eden_ld.command;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.ledok.eden_ld.compat.LuckPermsCompat;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Predicate;

/**
 * Permission nodes of Eden's admin commands. With LuckPerms a node set on a player or group
 * decides (true grants it to non-ops, false takes it from an op); unset — or without LuckPerms —
 * op level 2 does, as before. {@code eden_ld.admin.*} covers them all.
 * <p>
 * A client only shows (and suggests) the commands it was sent, so a LuckPerms edit that changes
 * any of these resends that player's command list at once — no relog.
 */
public final class EdenPermissions {

    /** {@code /hub theme unlock|lock}. */
    public static final String THEMES = "eden_ld.admin.themes";
    /** {@code /hub background unlock|lock}, and background rules in the Moderation window. */
    public static final String BACKGROUNDS = "eden_ld.admin.backgrounds";
    /** {@code /emojis reload|bonus}. */
    public static final String EMOJIS = "eden_ld.admin.emojis";
    /** {@code /guild-admin}. */
    public static final String GUILDS = "eden_ld.admin.guilds";
    /** {@code /party-admin}. */
    public static final String PARTIES = "eden_ld.admin.parties";
    /**
     * {@code /activities complete|reset|level}, the Moderation window's Activities section and the player page's
     * Activities tab (area {@code dungeons}), and entering an activity closed for maintenance. The node keeps its old
     * name; {@code /dungeons unlock|lock} are gone.
     */
    public static final String DUNGEONS = "eden_ld.admin.dungeons";
    /** {@code /dailies give-rerolls|reset}. */
    public static final String DAILIES = "eden_ld.admin.dailies";
    /** {@code /eden commands dump}. */
    public static final String COMMANDS = "eden_ld.admin.commands";
    /** Writing and sending mail in the Moderation window (and recalling one's own). */
    public static final String MAIL = "eden_ld.admin.mail";
    /** Seeing (and recalling) every staff member's mail in the Moderation window's log. */
    public static final String MAIL_LOG = "eden_ld.admin.mail.log";
    /**
     * The Moderation window's punishment log (everyone's BanHammer punishments). Punishing itself
     * uses BanHammer's own nodes ({@code banhammer.punish.ban}, …).
     */
    public static final String PUNISH_LOG = "eden_ld.admin.punish.log";
    /** Writing and publishing the Home tab's news in the Moderation window. */
    public static final String NEWS = "eden_ld.admin.news";
    /** A dimension's own settings: {@code /eden gamerule|pvp|difficulty}, and Moderation → World settings (docs/PLAN-world-rules.md). */
    public static final String WORLD = "eden_ld.admin.world";
    /** {@code /eden tutorial start|finish|status} (docs/PLAN-tutorial.md). */
    public static final String TUTORIAL = "eden_ld.admin.tutorial";
    /** May enter the tutorial dimension without being in the tutorial (1.3.156; ops and spectators always may). */
    public static final String TUTORIAL_ENTER = "eden_ld.tutorial.enter";
    /** Players' reports (other mods file them): Moderation → Reports, {@code /hub reports}, and the chat lines about them. */
    public static final String REPORTS = "eden_ld.admin.reports";
    /** Reading a guild's chat history in Moderation → Guilds (the Chat sub-tab; with {@link #GUILDS}). */
    public static final String GUILD_CHAT = "eden_ld.admin.guild_chat";

    /** Starting and stopping polls: {@code /poll start|stop}, and Moderation → Polls (who voted what). */
    public static final String POLL = "eden_ld.admin.poll";

    /**
     * Titles (1.3.134): {@code /eden title give|take|list|set|grants}, and the player page's Titles tab (1.3.140). An
     * add-on to the Players section: alone it doesn't open the Moderation window.
     */
    public static final String TITLES = "eden_ld.admin.titles";

    /**
     * Staff teleports (1.3.138): Moderation → Reports' teleport to where a report was filed, and the player page's
     * teleport buttons. Its own node (moderation plan 2a decision 4) so it can be taken from one person without taking
     * the reports; helpers get it in their group so nobody silently loses it. Every teleport is audited
     * ({@link net.ledok.eden_ld.hub.moderation.StaffAudit}). An add-on like {@link #GUILD_CHAT}: alone it doesn't open
     * the Moderation window.
     */
    public static final String TELEPORT = "eden_ld.admin.teleport";

    /**
     * The staff audit for everyone (1.3.139, moderation plan 2a decision 8): Moderation → Staff log shows every staff
     * member's entries and lets the reader pick whose. Without it the section shows only one's own entries (any staff
     * member who can open the window has it). Checked on the server for every Staff log request. Alone it opens the
     * Moderation window on that section (an auditor needs nothing else).
     */
    public static final String AUDIT = "eden_ld.admin.audit";

    /**
     * Ending a player's rental build from the player page (1.3.140, moderation plan 5.8): the states row's rental part
     * and its «Завершити» button (their own items back from the stash, as {@code /eden rental end}). Checked on the
     * server for every request and action, every end audited. An add-on like {@link #TELEPORT}: alone it doesn't open
     * the Moderation window.
     */
    public static final String RENTAL = "eden_ld.admin.rental";

    /**
     * Staff chat (1.3.140, moderation plan 2a decision 10): {@code /s <message>} and the {@code /s} toggle, and receiving
     * its lines ({@link net.ledok.eden_ld.hub.moderation.StaffChat}). An add-on: alone it doesn't open the Moderation
     * window.
     */
    public static final String STAFFCHAT = "eden_ld.admin.staffchat";

    /**
     * Vanish (1.3.140, moderation plan 2a decision 11): {@code /vanish}, and seeing vanished staff (marked in the tab
     * list) ({@link net.ledok.eden_ld.hub.moderation.Vanish}). An add-on: alone it doesn't open the Moderation window.
     */
    public static final String VANISH = "eden_ld.admin.vanish";

    /**
     * Server tips (1.3.153): {@code /eden announce list|send|next|reload} ({@code chat.announce.Announcements}). Commands
     * only: alone it doesn't open the Moderation window.
     */
    public static final String ANNOUNCEMENTS = "eden_ld.admin.announcements";

    private static final List<String> ALL = List.of(THEMES, BACKGROUNDS, EMOJIS, GUILDS, PARTIES, DUNGEONS, DAILIES, COMMANDS, MAIL,
            MAIL_LOG, PUNISH_LOG, NEWS, WORLD, TUTORIAL, REPORTS, GUILD_CHAT, POLL, TITLES, TELEPORT, AUDIT, RENTAL,
            STAFFCHAT, VANISH, ANNOUNCEMENTS);

    /** Which nodes each online player had when their command list was last sent (bit per {@link #ALL} entry). */
    private static final Map<UUID, Integer> SENT = new ConcurrentHashMap<>();

    private EdenPermissions() {
    }

    /**
     * Whether the player may use staff teleports ({@link #TELEPORT}: the node when set, else op level 2). Checked on the
     * server for every teleport; the window only uses it to hide buttons.
     */
    public static boolean mayTeleport(ServerPlayer player) {
        return LuckPermsCompat.hasPermission(player, TELEPORT);
    }

    /**
     * Whether the player may read every staff member's Staff log entries ({@link #AUDIT}: the node when set, else op
     * level 2). Without it the server answers with their own entries only.
     */
    public static boolean mayAuditAll(ServerPlayer player) {
        return LuckPermsCompat.hasPermission(player, AUDIT);
    }

    /**
     * Whether the player may see and end other players' rental builds from the player page ({@link #RENTAL}: the node
     * when set, else op level 2).
     */
    public static boolean mayRental(ServerPlayer player) {
        return LuckPermsCompat.hasPermission(player, RENTAL);
    }

    /** A command's {@code requires}: the node, else op level 2. */
    public static Predicate<CommandSourceStack> require(String node) {
        return source -> LuckPermsCompat.hasPermission(source, node);
    }

    public static void initialize() {
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
                net.ledok.eden_ld.util.OnServerThread.run(server, () -> SENT.put(handler.getPlayer().getUUID(), granted(handler.getPlayer()))));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                net.ledok.eden_ld.util.OnServerThread.run(server, () -> SENT.remove(handler.getPlayer().getUUID())));
        // The event arrives off-thread, for any user's recalculation; only real changes resend.
        ServerLifecycleEvents.SERVER_STARTED.register(started ->
                LuckPermsCompat.onUserDataChange(() -> started.execute(() -> resendChanged(started))));
    }

    private static void resendChanged(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            int now = granted(player);
            Integer before = SENT.put(player.getUUID(), now);
            if (before != null && before != now) {
                server.getCommands().sendCommands(player);
            }
        }
    }

    /**
     * The Moderation window rights for Home data ({@code HomeData.STAFF_*} bits): the window at all
     * (any admin node, any BanHammer command, or op), writing mail, everyone's mail log, punishing,
     * the punishment log, the news.
     */
    public static int staff(ServerPlayer player) {
        int granted = granted(player);
        int punish = net.ledok.eden_ld.hub.moderation.PunishStaff.staff(player);
        // Reading guild chat is an add-on to the Guilds section: alone it opens nothing. Titles have only commands.
        // Teleport is an add-on to Reports and the player page (1.3.138), so it opens nothing alone either; nor does
        // rental (1.3.140, the player page's states row).
        if ((granted & ~(1 << ALL.indexOf(GUILD_CHAT)) & ~(1 << ALL.indexOf(TITLES)) & ~(1 << ALL.indexOf(TELEPORT))
                & ~(1 << ALL.indexOf(RENTAL)) & ~(1 << ALL.indexOf(STAFFCHAT)) & ~(1 << ALL.indexOf(VANISH))
                & ~(1 << ALL.indexOf(ANNOUNCEMENTS))) == 0) {
            // Another mod's Moderation section (1.3.162) opens the window by itself.
            return net.ledok.eden_ld.hub.moderation.ModerationSections.any(player)
                    ? punish | net.ledok.eden_ld.hub.HubPayloads.HomeData.STAFF_MODERATION : punish;
        }
        int staff = net.ledok.eden_ld.hub.HubPayloads.HomeData.STAFF_MODERATION | punish;
        if ((granted & (1 << ALL.indexOf(MAIL))) != 0) {
            staff |= net.ledok.eden_ld.hub.HubPayloads.HomeData.STAFF_MAIL;
        }
        if ((granted & (1 << ALL.indexOf(MAIL_LOG))) != 0) {
            staff |= net.ledok.eden_ld.hub.HubPayloads.HomeData.STAFF_MAIL_LOG;
        }
        if ((granted & (1 << ALL.indexOf(NEWS))) != 0) {
            staff |= net.ledok.eden_ld.hub.HubPayloads.HomeData.STAFF_NEWS;
        }
        String[] nodes = {BACKGROUNDS, THEMES, DAILIES, DUNGEONS, EMOJIS, GUILDS, PARTIES, COMMANDS, WORLD, REPORTS,
                GUILD_CHAT, POLL};
        int[] bits = {net.ledok.eden_ld.hub.HubPayloads.HomeData.STAFF_BACKGROUNDS,
                net.ledok.eden_ld.hub.HubPayloads.HomeData.STAFF_THEMES,
                net.ledok.eden_ld.hub.HubPayloads.HomeData.STAFF_DAILIES,
                net.ledok.eden_ld.hub.HubPayloads.HomeData.STAFF_DUNGEONS,
                net.ledok.eden_ld.hub.HubPayloads.HomeData.STAFF_EMOJIS,
                net.ledok.eden_ld.hub.HubPayloads.HomeData.STAFF_GUILDS,
                net.ledok.eden_ld.hub.HubPayloads.HomeData.STAFF_PARTIES,
                net.ledok.eden_ld.hub.HubPayloads.HomeData.STAFF_COMMANDS,
                net.ledok.eden_ld.hub.HubPayloads.HomeData.STAFF_WORLD,
                net.ledok.eden_ld.hub.HubPayloads.HomeData.STAFF_REPORTS,
                net.ledok.eden_ld.hub.HubPayloads.HomeData.STAFF_GUILD_CHAT,
                net.ledok.eden_ld.hub.HubPayloads.HomeData.STAFF_POLL};
        for (int i = 0; i < nodes.length; i++) {
            if ((granted & (1 << ALL.indexOf(nodes[i]))) != 0) {
                staff |= bits[i];
            }
        }
        return staff;
    }

    private static int granted(ServerPlayer player) {
        int bits = 0;
        for (int i = 0; i < ALL.size(); i++) {
            if (LuckPermsCompat.hasPermission(player, ALL.get(i))) {
                bits |= 1 << i;
            }
        }
        return bits;
    }
}
