package net.ledok.eden_ld.hub.moderation;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.tree.CommandNode;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.command.EdenPermissions;
import net.ledok.eden_ld.compat.BanHammerCompat;
import net.ledok.eden_ld.compat.EconomyCompat;
import net.ledok.eden_ld.compat.LuckPermsCompat;
import net.ledok.eden_ld.hub.HubPayloads;
import net.ledok.eden_ld.hub.HubPayloads.HomeData;
import net.ledok.eden_ld.hub.HubPayloads.PunishView;
import net.ledok.eden_ld.hub.HubRateLimit;
import net.ledok.eden_ld.hub.HubSettings;
import net.ledok.eden_ld.hub.guild.Guild;
import net.ledok.eden_ld.hub.guild.GuildManager;
import net.ledok.eden_ld.hub.guild.GuildRank;
import net.ledok.eden_ld.hub.profile.ProfileServer;
import net.ledok.eden_ld.util.KnownPlayers;
import net.ledok.eden_ld.util.OnServerThread;
import net.minecraft.Util;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

/**
 * The Moderation player page's summary header and its buttons (1.3.138, plan 5.3 / P2 of the 2026-11-27 rework).
 * <p>
 * <b>Summary</b> (area {@value #INFO}, answered as {@code AdminData}): who the player is (uuid, online or last seen,
 * first seen — {@link NameIndex}, no file IO), this server's playtime, LuckPerms groups, guild and rank, LC balance,
 * active punishments and warnings (BanHammer, read as {@link PunishStaff} reads it) and the reports filed by and about
 * them. The slow parts (a statistics file, LuckPerms loading an offline user, Economy_LD's and BanHammer's databases)
 * are gathered off the server thread and the answer goes out once all of them are in or timed out, so one request
 * gives one answer. Each part a staff member has no right to is left out of the tag, and the window hides it:
 * punishments need a BanHammer command or the punishment log, reports {@link EdenPermissions#REPORTS}, LC Economy_LD's
 * {@code economy_ld.balance.others} (its own default, everyone, when unset). Playtime shows even when the player hid
 * their profile (LeDok's decision 9); that look is audited ({@code playtime.view}).
 * <p>
 * <b>Buttons</b> (area {@value #ACTIONS}): teleport to the player ({@link EdenPermissions#TELEPORT}, online targets),
 * InvView's inventory and ender chest, DeathsHelper_LD's death log, and (1.3.141) Ledger's search of the last 24 hours
 * (its results go to the staff member's chat; the window closes so they can read them). The last four run that mod's
 * own command as the staff member, so its nodes, protected players and messages apply exactly as if they had typed
 * it; Eden only checks the command tree first (to refuse cleanly) and audits. Every button is checked here, never trusted from the window.
 */
public final class PlayerSummary {

    public static final String INFO = "player_info", ACTIONS = "player";

    /** InvView (pack mod): {@code /view inv|echest <player>}, nodes {@code invview.command.inv|echest} (op 2). */
    public static final boolean INVVIEW = FabricLoader.getInstance().isModLoaded("invview");
    /** DeathsHelper_LD (LeDok's DeathLog fork): {@code /deaths view <player>} opens its log screen for the runner. */
    public static final boolean DEATHS = FabricLoader.getInstance().isModLoaded("deathshelper_ld");
    /**
     * DeathsHelper_LD 1.0.7+ writes every {@code /deaths view} into the Staff log itself (typed or from here, LeDok
     * 2026-12-25), as {@code deathshelper_ld:deaths.view}; Eden then doesn't, so a view is one line.
     */
    static final boolean DEATHS_LOGS_VIEWS = FabricLoader.getInstance().getModContainer("deathshelper_ld")
            .map(mod -> {
                try {
                    return mod.getMetadata().getVersion()
                            .compareTo(net.fabricmc.loader.api.Version.parse("1.0.7")) >= 0;
                } catch (net.fabricmc.loader.api.VersionParsingException e) {
                    return false;
                }
            }).orElse(false);
    /**
     * Ledger 1.3.5 (pack mod, 1.3.141): {@code /ledger search source:<player> after:1d}, node
     * {@code ledger.commands.search} (op 3). Its search runs async in Ledger and prints its own pages to chat.
     */
    public static final boolean LEDGER = FabricLoader.getInstance().isModLoaded("ledger");
    /** How far back the Ledger button searches. */
    private static final String LEDGER_RANGE = "1d";

    /** Economy_LD's node for another player's balance; unset, Economy_LD lets everyone (op level 0). */
    private static final String BALANCE_OTHERS = "economy_ld.balance.others";
    /** Reports listed per side (by / about); the counts are complete. */
    private static final int REPORT_ROWS = 15;
    /** How long a slow part (LuckPerms, BanHammer) may take before the summary goes out without it. */
    private static final long PART_TIMEOUT_SECONDS = 5;
    /** A hidden profile's playtime seen again by the same staff member within this time isn't audited twice. */
    private static final long PLAYTIME_AUDIT_GAP_MS = 10 * 60_000L;
    /** A name InvView and DeathsHelper can take as a command argument (no spaces, no selector). */
    private static final Pattern NAME = Pattern.compile("[A-Za-z0-9_]{1,16}");

    /** The player whose summary each staff member asked for last: an answer for anyone else is dropped. */
    private static final Map<UUID, UUID> LATEST = new ConcurrentHashMap<>();
    /** Staff with a summary being gathered (and for whom), so a repeat for the same player isn't gathered twice. */
    private static final Map<UUID, UUID> IN_FLIGHT = new ConcurrentHashMap<>();
    /** The last hidden playtime each staff member saw: target and when (see {@link #PLAYTIME_AUDIT_GAP_MS}). */
    private static final Map<UUID, Object[]> PLAYTIME_AUDITED = new ConcurrentHashMap<>();
    /** Staff already told their last summary request was rate-limited (until one gets through again). */
    private static final java.util.Set<UUID> LIMITED_TOLD = ConcurrentHashMap.newKeySet();

    private PlayerSummary() {
    }

    static void initialize() {
        // The Economy tab's server side (1.3.141) keeps per-staff state of its own.
        PlayerEconomy.initialize();
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> OnServerThread.run(server, () -> {
            UUID uuid = handler.getPlayer().getUUID();
            LATEST.remove(uuid);
            IN_FLIGHT.remove(uuid);
            PLAYTIME_AUDITED.remove(uuid);
            LIMITED_TOLD.remove(uuid);
        }));
        ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> {
            LATEST.clear();
            IN_FLIGHT.clear();
            PLAYTIME_AUDITED.clear();
            LIMITED_TOLD.clear();
        });
    }

    /** Whether the staff member has the Players section at all (the same rights the player search checks). */
    static boolean mayView(ServerPlayer staff) {
        return (EdenPermissions.staff(staff) & HomeData.STAFF_PLAYER_TABS) != 0;
    }

    // ---------------------------------------------------------------- summary

    /** Gathers {@code target}'s summary and sends it to {@code staff} (server thread; the reply may come later). */
    static void send(ServerPlayer staff, @Nullable UUID target) {
        if (target == null || Util.NIL_UUID.equals(target) || !mayView(staff)) {
            return;
        }
        UUID staffId = staff.getUUID();
        if (target.equals(IN_FLIGHT.get(staffId))) {
            // Already on its way: that answer serves this request too.
            LATEST.put(staffId, target);
            return;
        }
        if (!HubRateLimit.STAFF_PLAYER.tryAcquire(staff)) {
            // Checked before LATEST moves, so a dropped request never orphans the answer already being gathered.
            // The window is told, and asks again shortly (it shows "Loading…" until then).
            // Told once per run of refusals, so a flooding client gets no flood back.
            if (LIMITED_TOLD.add(staffId)) {
                ServerPlayNetworking.send(staff, new HubPayloads.AdminData(INFO, target, limitedTag()));
            }
            return;
        }
        LIMITED_TOLD.remove(staffId);
        LATEST.put(staffId, target);
        IN_FLIGHT.put(staffId, target);
        MinecraftServer server = staff.server;
        ServerPlayer real = server.getPlayerList().getPlayer(target);
        // Vanished staff (1.3.140 review) look offline to staff without the node, as in the states row.
        ServerPlayer online = Vanish.visible(server, staff, target);
        String name = nameOf(server, target);

        // Fast parts, on the server thread from memory.
        CompoundTag tag = new CompoundTag();
        tag.putString("name", name == null ? "" : name);
        tag.putBoolean("online", online != null);
        NameIndex.Entry known = NameIndex.get(target);
        long lastVisible = real != null && online == null ? Vanish.lastVisible(real) : 0;
        tag.putLong("last_seen", online != null ? System.currentTimeMillis()
                : lastVisible > 0 ? lastVisible : NameIndex.lastSeen(target));
        tag.putLong("first_seen", known == null ? 0 : known.firstSeen());
        boolean hidden = HubSettings.profileVisibleTo(server, target) != HubSettings.InvitesFrom.ANYONE;
        tag.putBoolean("playtime_hidden", hidden);
        Guild guild = GuildManager.get(server).guildOf(target);
        if (guild != null) {
            tag.putString("guild_tag", guild.tag);
            tag.putString("guild_name", guild.name);
            tag.putInt("guild_color", guild.color);
            GuildRank rank = guild.rank(target);
            tag.putString("guild_rank", rank.name().toLowerCase(Locale.ROOT));
        }
        if (LuckPermsCompat.hasPermission(staff, EdenPermissions.REPORTS)) {
            reports(server, staff, target, tag);
        }
        tag.put("actions", actions(staff, commandNameOk(server, target, name)));

        // Slow parts, each completing on its own thread; none of them fails the summary.
        CompletableFuture<Long> playtime = new CompletableFuture<>();
        ProfileServer.serverPlaytimeTicks(server, target, playtime::complete);
        playtime.completeOnTimeout(-1L, PART_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        CompletableFuture<List<String>> groups = LuckPermsCompat.loadGroups(target)
                .completeOnTimeout(List.of(), PART_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .exceptionally(error -> List.of());
        CompletableFuture<OptionalLong> balance = new CompletableFuture<>();
        if (name != null && EconomyCompat.available() && LuckPermsCompat.hasPermissionOr(staff, BALANCE_OTHERS, true)) {
            // Answers on the server thread, within EconomyCompat's own timeout.
            EconomyCompat.fetchBalance(server, target, name,
                    (has, lc) -> balance.complete(has ? OptionalLong.of(lc) : OptionalLong.empty()));
        } else {
            balance.complete(OptionalLong.empty());
        }
        boolean punishments = BanHammerCompat.LOADED && (PunishStaff.allowed(staff) != 0
                || LuckPermsCompat.hasPermission(staff, EdenPermissions.PUNISH_LOG));
        // BanHammer keeps the last IPs in memory (PunishStaff reads it here too); an IP ban counts as active.
        String ip = !punishments ? null : real != null ? real.getIpAddress() : BanHammerCompat.lastIp(target);
        CompletableFuture<Object[]> punish = !punishments ? CompletableFuture.completedFuture(null)
                : CompletableFuture.supplyAsync(() -> new Object[]{BanHammerCompat.active(target, ip),
                        BanHammerCompat.historyKept(), BanHammerCompat.history(target)}, Util.ioPool())
                .completeOnTimeout(null, PART_TIMEOUT_SECONDS, TimeUnit.SECONDS)
                .exceptionally(error -> {
                    EdenLD.LOGGER.warn("[Moderation] Reading the punishments of {} failed: {}", target, error.toString());
                    return null;
                });

        CompletableFuture.allOf(playtime, groups, balance, punish).whenComplete((ignored, error) ->
                OnServerThread.run(server, () -> {
                    IN_FLIGHT.remove(staffId, target);
                    ServerPlayer viewer = server.getPlayerList().getPlayer(staffId);
                    if (viewer == null || !target.equals(LATEST.get(staffId))) {
                        return;
                    }
                    long ticks = playtime.getNow(-1L);
                    tag.putLong("playtime", ticks);
                    if (hidden && ticks >= 0) {
                        auditPlaytime(viewer, target, ticks);
                    }
                    List<String> groupList = groups.getNow(List.of());
                    // Without LuckPerms (no groups at all) the line is left out.
                    if (!groupList.isEmpty() || !LuckPermsCompat.groupNames().isEmpty()) {
                        ListTag list = new ListTag();
                        groupList.forEach(group -> list.add(StringTag.valueOf(group)));
                        tag.put("groups", list);
                    }
                    OptionalLong lc = balance.getNow(OptionalLong.empty());
                    if (lc.isPresent()) {
                        tag.putLong("lc", lc.getAsLong());
                    }
                    if (punishments) {
                        punishmentsInto(tag, punish.getNow(null));
                    }
                    ServerPlayNetworking.send(viewer, new HubPayloads.AdminData(INFO, target, tag));
                }));
    }

    /** The answer to a summary request the rate limit refused: the window retries it after a short delay. */
    private static CompoundTag limitedTag() {
        CompoundTag tag = new CompoundTag();
        tag.putBoolean("limited", true);
        return tag;
    }

    /**
     * The reports filed by and about the player: counts, and the newest {@value #REPORT_ROWS} of each as rows the
     * window can open. A scan of the in-memory list (a few thousand at most, as {@link ReportDesk#data} does). Old
     * complaints that only named their target (no uuid stored, none backfilled) can't be tied to the player reliably
     * and are left out.
     */
    private static void reports(MinecraftServer server, ServerPlayer staff, UUID target, CompoundTag tag) {
        List<Report> all = Reports.get(server).all();
        ListTag by = new ListTag();
        ListTag about = new ListTag();
        int byCount = 0;
        int aboutCount = 0;
        int byOpen = 0;
        int aboutOpen = 0;
        for (int i = all.size() - 1; i >= 0; i--) {
            Report report = all.get(i);
            if (ReportDesk.hiddenFrom(staff, report)) {
                // A case about the viewing staff member (audit M-9): not on any player page they open.
                continue;
            }
            if (report.reporter.equals(target)) {
                byCount++;
                byOpen += report.handled() ? 0 : 1;
                if (by.size() < REPORT_ROWS) {
                    by.add(reportRow(report));
                }
            }
            if (target.equals(report.target)) {
                aboutCount++;
                aboutOpen += report.handled() ? 0 : 1;
                if (about.size() < REPORT_ROWS) {
                    about.add(reportRow(report));
                }
            }
        }
        CompoundTag reports = new CompoundTag();
        reports.putInt("by_count", byCount);
        reports.putInt("by_open", byOpen);
        reports.put("by", by);
        reports.putInt("about_count", aboutCount);
        reports.putInt("about_open", aboutOpen);
        reports.put("about", about);
        tag.put("reports", reports);
    }

    private static CompoundTag reportRow(Report report) {
        CompoundTag row = new CompoundTag();
        row.putLong("id", report.id);
        row.putLong("time", report.time);
        row.putString("category", report.category);
        row.putString("reference", report.reference);
        row.putInt("status", report.status);
        row.putInt("state", ReportRules.state(report));
        row.putString("reporter", report.reporterName);
        return row;
    }

    /** Active punishments (kind and end) and warning counts; {@code read} null when BanHammer didn't answer. */
    @SuppressWarnings("unchecked")
    private static void punishmentsInto(CompoundTag tag, @Nullable Object[] read) {
        CompoundTag out = new CompoundTag();
        if (read == null) {
            out.putBoolean("failed", true);
            tag.put("punish", out);
            return;
        }
        List<PunishView> active = (List<PunishView>) read[0];
        boolean kept = (Boolean) read[1];
        List<PunishView> history = (List<PunishView>) read[2];
        ListTag list = new ListTag();
        int warns = 0;
        for (PunishView view : active) {
            if (view.type().equals("warn")) {
                // Counted, not listed: the count is what staff need, and there can be many.
                warns++;
                continue;
            }
            CompoundTag entry = new CompoundTag();
            entry.putString("type", view.type());
            entry.putLong("end", view.permanent() ? -1 : view.time() + view.duration());
            entry.putString("reason", view.reason());
            entry.putString("admin", view.admin());
            list.add(entry);
        }
        out.put("active", list);
        out.putInt("warns", warns);
        int warnsEver = -1;
        if (kept) {
            warnsEver = 0;
            for (PunishView view : history) {
                if (view.type().equals("warn")) {
                    warnsEver++;
                }
            }
        }
        out.putInt("warns_ever", warnsEver);
        out.putInt("history", kept ? history.size() : -1);
        tag.put("punish", out);
    }

    /**
     * Which buttons the staff member has: what each one would check if pressed. {@code tp} needs the target online,
     * but the right is sent anyway so the window can say why it's off.
     */
    private static CompoundTag actions(ServerPlayer staff, boolean named) {
        CompoundTag actions = new CompoundTag();
        actions.putBoolean("tp", EdenPermissions.mayTeleport(staff));
        actions.putBoolean("inv", named && INVVIEW && canRun(staff, "view", "inv"));
        actions.putBoolean("echest", named && INVVIEW && canRun(staff, "view", "echest"));
        actions.putBoolean("deaths", named && DEATHS && canRun(staff, "deaths", "view"));
        actions.putBoolean("ledger", named && LEDGER && canRun(staff, "ledger", "search"));
        return actions;
    }

    /** Audits a look at a hidden profile's playtime, once per staff member and player per 10 minutes. */
    private static void auditPlaytime(ServerPlayer staff, UUID target, long ticks) {
        long now = System.currentTimeMillis();
        Object[] last = PLAYTIME_AUDITED.get(staff.getUUID());
        if (last != null && target.equals(last[0]) && now - (Long) last[1] < PLAYTIME_AUDIT_GAP_MS) {
            return;
        }
        PLAYTIME_AUDITED.put(staff.getUUID(), new Object[]{target, now});
        StaffAudit.record(staff, "playtime.view", target, "hidden profile, " + ticks / 72_000L + " h");
    }

    // ---------------------------------------------------------------- buttons

    /** A player page button: {@code tp}, {@code inv}, {@code echest}, {@code deaths} or {@code ledger}. Server thread. */
    static void act(ServerPlayer staff, String action, @Nullable UUID target) {
        if (target == null || Util.NIL_UUID.equals(target) || !mayView(staff)) {
            return;
        }
        if (!HubRateLimit.STAFF_PLAYER.allow(staff)) {
            return;
        }
        MinecraftServer server = staff.server;
        String staffName = staff.getGameProfile().getName();
        switch (action) {
            case "tp" -> {
                if (!EdenPermissions.mayTeleport(staff)) {
                    AdminTools.notice(staff, Component.translatable("message.eden_ld.moderation.not_allowed"), false);
                    return;
                }
                // A vanished target hidden from this staff member answers as offline (1.3.140 review).
                ServerPlayer player = Vanish.visible(server, staff, target);
                if (player == null) {
                    AdminTools.notice(staff, Component.translatable("message.eden_ld.moderation.player.offline"), false);
                    return;
                }
                if (player == staff) {
                    return;
                }
                String where = player.level().dimension().location() + " " + player.getBlockX() + " "
                        + player.getBlockY() + " " + player.getBlockZ();
                staff.teleportTo(player.serverLevel(), player.getX(), player.getY(), player.getZ(), player.getYRot(),
                        player.getXRot());
                EdenLD.LOGGER.info("[Moderation] {} teleported to {} ({})", staffName,
                        player.getGameProfile().getName(), where);
                StaffAudit.record(staff, "tp.player", target, player.getGameProfile().getName() + " @ " + where);
                AdminTools.notice(staff, Component.translatable("message.eden_ld.moderation.player.teleported",
                        player.getGameProfile().getName()), true);
            }
            case "inv", "echest" -> {
                String sub = action.equals("inv") ? "inv" : "echest";
                if (!INVVIEW || !canRun(staff, "view", sub)) {
                    AdminTools.notice(staff, Component.translatable("message.eden_ld.moderation.not_allowed"), false);
                    return;
                }
                String name = commandName(staff, target);
                if (name == null) {
                    return;
                }
                StaffAudit.record(staff, action.equals("inv") ? "inv.view" : "echest.view", target, name + " (InvView)");
                EdenLD.LOGGER.info("[Moderation] {} opened the {} of {} (InvView)", staffName,
                        action.equals("inv") ? "inventory" : "ender chest", name);
                run(staff, "view " + sub + " " + name);
            }
            case "deaths" -> {
                if (!DEATHS || !canRun(staff, "deaths", "view")) {
                    AdminTools.notice(staff, Component.translatable("message.eden_ld.moderation.not_allowed"), false);
                    return;
                }
                String name = commandName(staff, target);
                if (name == null) {
                    return;
                }
                if (!DEATHS_LOGS_VIEWS) {
                    StaffAudit.record(staff, "deaths.view", target, name + " (DeathsHelper_LD)");
                }
                EdenLD.LOGGER.info("[Moderation] {} opened the death log of {} (DeathsHelper_LD)", staffName, name);
                run(staff, "deaths view " + name);
            }
            case "ledger" -> {
                // The window closes as the button is pressed (Ledger answers in chat), so a refusal goes to chat as
                // well: the notice alone would land on a closed window and never be seen.
                if (!LEDGER || !canRun(staff, "ledger", "search")) {
                    Component refusal = Component.translatable("message.eden_ld.moderation.not_allowed");
                    AdminTools.notice(staff, refusal, false);
                    staff.sendSystemMessage(refusal.copy().withStyle(net.minecraft.ChatFormatting.RED));
                    return;
                }
                // Ledger resolves source:<name> through the user cache, so the name must resolve from memory, as
                // for InvView (no Mojang lookup on the server thread, no renamed player's old name).
                String name = commandName(staff, target);
                if (name == null) {
                    String known = nameOf(server, target);
                    staff.sendSystemMessage(Component.translatable("message.eden_ld.moderation.player.name_unresolved",
                            known == null ? target.toString() : known).withStyle(net.minecraft.ChatFormatting.RED));
                    return;
                }
                String command = "ledger search source:" + name + " after:" + LEDGER_RANGE;
                if (Vanish.hiddenFrom(staff, target)) {
                    // Vanished and hidden from this staff member: only what they did while still seen, so the search
                    // never shows them active now (Ledger's before:<n>s = earlier than n seconds ago).
                    ServerPlayer real = server.getPlayerList().getPlayer(target);
                    long since = real == null ? 0 : Vanish.lastVisible(real);
                    if (since <= 0) {
                        since = NameIndex.lastSeen(target);
                    }
                    long ago = since <= 0 ? 86_400L : Math.max(1L, (System.currentTimeMillis() - since) / 1000L);
                    command += " before:" + ago + "s";
                }
                StaffAudit.record(staff, "ledger.search", target, name + " (Ledger, " + LEDGER_RANGE + ")");
                EdenLD.LOGGER.info("[Moderation] {} searched Ledger for {} ({})", staffName, name, LEDGER_RANGE);
                run(staff, command);
            }
            default -> EdenLD.LOGGER.warn("[Moderation] {} sent an unknown player action {}; nothing done.", staffName,
                    action);
        }
    }

    /**
     * Runs another mod's command as the staff member, as if typed: its permission nodes and its messages (to their chat)
     * apply. The screen it opens (InvView's chest, DeathsHelper's log) replaces the Moderation window; the client's
     * {@code ModerationReturn} brings the staff member back to the player page when they close it with Esc.
     */
    private static void run(ServerPlayer staff, String command) {
        staff.server.getCommands().performPrefixedCommand(staff.createCommandSourceStack(), command);
    }

    /** Whether the staff member may run {@code /<root> <sub>} — exactly what the command tree allows them. */
    private static boolean canRun(ServerPlayer staff, String root, String sub) {
        CommandNode<CommandSourceStack> node = staff.server.getCommands().getDispatcher().getRoot().getChild(root);
        if (node == null) {
            return false;
        }
        CommandSourceStack source = staff.createCommandSourceStack();
        if (!node.canUse(source)) {
            return false;
        }
        CommandNode<CommandSourceStack> child = node.getChild(sub);
        return child != null && child.canUse(source);
    }

    /**
     * The player's name as a command argument, or null (with a notice to the staff member) when it isn't safe to use.
     * InvView and DeathsHelper_LD take a {@code GameProfileArgument}, which turns the name back into a profile through
     * the user cache; neither has an API by uuid. So the name is used only when it resolves back to {@code target} from
     * memory ({@link KnownPlayers#nameResolvesTo}): a renamed player's old name now owned by someone else would open
     * the wrong player's data, and a missing or expired cache entry would make that lookup ask Mojang on the server
     * thread. Nothing is audited for a refusal, since nothing opens.
     */
    @Nullable
    private static String commandName(ServerPlayer staff, UUID target) {
        String name = nameOf(staff.server, target);
        if (name != null && NAME.matcher(name).matches() && KnownPlayers.nameResolvesTo(staff.server, name, target)) {
            return name;
        }
        AdminTools.notice(staff, Component.translatable("message.eden_ld.moderation.player.name_unresolved",
                name == null ? target.toString() : name), false);
        return null;
    }

    /** Whether {@link #commandName} would accept the player's name (for the buttons; no notice). */
    private static boolean commandNameOk(MinecraftServer server, UUID target, @Nullable String name) {
        return name != null && NAME.matcher(name).matches() && KnownPlayers.nameResolvesTo(server, name, target);
    }

    /** Online name, else {@link NameIndex}'s, else the user cache's (memory only); null when unknown. */
    @Nullable
    static String nameOf(MinecraftServer server, UUID target) {
        ServerPlayer online = server.getPlayerList().getPlayer(target);
        if (online != null) {
            return online.getGameProfile().getName();
        }
        NameIndex.Entry entry = NameIndex.get(target);
        if (entry != null) {
            return entry.name();
        }
        var cache = server.getProfileCache();
        return cache == null ? null : cache.get(target).map(GameProfile::getName).orElse(null);
    }
}
