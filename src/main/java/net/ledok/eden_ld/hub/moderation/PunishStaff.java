package net.ledok.eden_ld.hub.moderation;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.tree.CommandNode;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.command.EdenPermissions;
import net.ledok.eden_ld.compat.BanHammerCompat;
import net.ledok.eden_ld.compat.LuckPermsCompat;
import net.ledok.eden_ld.hub.HubPayloads;
import net.ledok.eden_ld.hub.HubPayloads.HomeData;
import net.ledok.eden_ld.hub.HubPayloads.PunishPlayer;
import net.ledok.eden_ld.hub.HubPayloads.PunishView;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.TextColor;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * The server side of the Moderation window's Players and Punishments sections, on top of
 * BanHammer. Punishing runs BanHammer's own commands as the admin — its permission nodes,
 * protected players, duration limits, messages, warn actions and Discord webhooks all apply, and
 * its replies come back as notices in the window. Reading (active punishments, history) uses its
 * database off the server thread.
 */
public final class PunishStaff {

    private static final int SEARCH_LIMIT = 40;
    /** The shortest name part searched for offline players (the window waits for this many too). */
    private static final int MIN_QUERY = 2;
    /** Offline players listed before anything is typed, most recently active first. */
    private static final int RECENT_LIMIT = 30;
    private static final int HISTORY_LIMIT = 100;
    private static final int LOG_SIZE = 150;
    /** BanHammer writes to its database on another thread: pages refresh a moment after a change. */
    private static final int REFRESH_TICKS = 30;
    private static final Pattern DURATION = Pattern.compile("[0-9][0-9a-z.]{0,11}");
    private static final TextColor RED = TextColor.fromLegacyFormat(ChatFormatting.RED);

    /** The player each admin's window shows. */
    private static final Map<UUID, UUID> VIEWING = new ConcurrentHashMap<>();
    /** Admins whose page is due for a refresh, and in how many ticks. */
    private static final Map<UUID, Integer> DUE = new ConcurrentHashMap<>();

    private PunishStaff() {
    }

    public static void initialize() {
        // The player search serves the whole player page, BanHammer or not.
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.PunishSearch.TYPE,
                (payload, context) -> context.server().execute(() -> search(context.player(), payload.query(), payload.seq())));
        NameIndex.initialize();
        if (!BanHammerCompat.LOADED) {
            return;
        }
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.PunishPageRequest.TYPE,
                (payload, context) -> context.server().execute(() -> {
                    // Each request starts BanHammer reads off-thread (audit M-2): staff only (page() checks), but not
                    // one per packet. Server-side refreshes (refreshViewers, tick) call page() directly, unthrottled.
                    if (allowed(context.player()) != 0
                            && net.ledok.eden_ld.hub.HubRateLimit.HUB_REQUEST.tryAcquire(context.player())) {
                        page(context.player(), payload.target());
                    }
                }));
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.PunishAction.TYPE,
                (payload, context) -> context.server().execute(() -> act(context.player(), payload)));
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.PunishLogRequest.TYPE,
                (payload, context) -> context.server().execute(() -> log(context.player())));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, s) -> net.ledok.eden_ld.util.OnServerThread.run(s, () -> {
            VIEWING.remove(handler.getPlayer().getUUID());
            DUE.remove(handler.getPlayer().getUUID());
        }));
        ServerLifecycleEvents.SERVER_STARTED.register(started ->
                BanHammerCompat.onPunishment(target -> net.ledok.eden_ld.util.OnServerThread.run(started, () -> refreshViewers(target))));
        // Before StaffAudit's own SERVER_STOPPING flush (default phase), so what the settling records still gets written.
        ServerLifecycleEvents.SERVER_STOPPING.addPhaseOrdering(SETTLE_PHASE, net.fabricmc.fabric.api.event.Event.DEFAULT_PHASE);
        ServerLifecycleEvents.SERVER_STOPPING.register(SETTLE_PHASE, PunishStaff::settleChanges);
        ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> {
            VIEWING.clear();
            DUE.clear();
            CHANGES.clear();
            CHANGING.clear();
        });
        ServerTickEvents.END_SERVER_TICK.register(PunishStaff::tick);
    }

    // ---------------------------------------------------------------- rights

    /** Which of {@link HubPayloads#PUNISH_COMMANDS} the player may run — exactly what the command tree allows them. */
    public static int allowed(ServerPlayer player) {
        if (!BanHammerCompat.LOADED) {
            return 0;
        }
        CommandSourceStack source = player.createCommandSourceStack();
        var root = player.server.getCommands().getDispatcher().getRoot();
        int bits = 0;
        for (int i = 0; i < HubPayloads.PUNISH_COMMANDS.size(); i++) {
            CommandNode<CommandSourceStack> node = root.getChild(HubPayloads.PUNISH_COMMANDS.get(i));
            if (node != null && node.canUse(source)) {
                bits |= 1 << i;
            }
        }
        return bits;
    }

    /**
     * The Moderation window rights BanHammer adds ({@code HomeData.STAFF_*} bits): punishing with any
     * of its commands, and the punishment log ({@code eden_ld.admin.punish.log}).
     */
    public static int staff(ServerPlayer player) {
        if (!BanHammerCompat.LOADED) {
            return 0;
        }
        int staff = 0;
        if (allowed(player) != 0) {
            staff |= HomeData.STAFF_MODERATION | HomeData.STAFF_PUNISH;
        }
        if (LuckPermsCompat.hasPermission(player, EdenPermissions.PUNISH_LOG)) {
            staff |= HomeData.STAFF_MODERATION | HomeData.STAFF_PUNISH_LOG;
        }
        return staff;
    }

    // ---------------------------------------------------------------- search

    /**
     * The Players search, from {@link NameIndex} only: no profile-cache scan and no folder walk on the server thread
     * (P0 of the 2026-11-27 rework). Blank: everyone online, then the {@value #RECENT_LIMIT} most recently active.
     * One character: online players only (a one-letter scan matches nearly everyone, and the window waits for two).
     * The reply carries the request's {@code seq}, so the window drops answers to queries it has typed past.
     */
    private static void search(ServerPlayer admin, String query, int seq) {
        if ((EdenPermissions.staff(admin) & HomeData.STAFF_PLAYER_TABS) == 0) {
            return;
        }
        if (!net.ledok.eden_ld.hub.HubRateLimit.MODERATION_SEARCH.tryAcquire(admin)) {
            // Dropped silently: the window keeps its last list, and the debounced client never gets here by typing.
            return;
        }
        MinecraftServer server = admin.server;
        String q = query.trim().toLowerCase(Locale.ROOT);
        Map<UUID, PunishPlayer> found = new LinkedHashMap<>();
        List<ServerPlayer> online = new ArrayList<>(server.getPlayerList().getPlayers());
        online.sort(Comparator.comparing(p -> p.getGameProfile().getName(), String.CASE_INSENSITIVE_ORDER));
        for (ServerPlayer player : online) {
            String name = player.getGameProfile().getName();
            // Vanished staff (1.3.140) aren't listed online to staff who may not see them.
            if (Vanish.hiddenFrom(admin, player.getUUID())) {
                continue;
            }
            if (q.isEmpty() || name.toLowerCase(Locale.ROOT).contains(q)) {
                found.put(player.getUUID(), new PunishPlayer(player.getUUID(), name, true, 0));
            }
        }
        if (q.isEmpty()) {
            recent(found);
        } else if (q.length() >= MIN_QUERY) {
            List<NameIndex.Entry> known = new ArrayList<>();
            for (NameIndex.Entry entry : NameIndex.all()) {
                if (!found.containsKey(entry.uuid()) && entry.name().toLowerCase(Locale.ROOT).contains(q)) {
                    known.add(entry);
                }
            }
            // Exact and prefix matches first.
            known.sort(Comparator.comparingInt((NameIndex.Entry e) -> rank(e.name(), q))
                    .thenComparing(NameIndex.Entry::name, String.CASE_INSENSITIVE_ORDER));
            for (NameIndex.Entry entry : known) {
                if (found.size() >= SEARCH_LIMIT) {
                    break;
                }
                found.put(entry.uuid(), new PunishPlayer(entry.uuid(), entry.name(), false, entry.lastSeen()));
            }
        }
        List<PunishPlayer> list = new ArrayList<>(found.values());
        if (list.size() > SEARCH_LIMIT) {
            list = list.subList(0, SEARCH_LIMIT);
        }
        ServerPlayNetworking.send(admin, new HubPayloads.PunishPlayers(query, seq, List.copyOf(list)));
    }

    /**
     * The most recently active offline players, by {@link NameIndex}'s last-seen dates (each player's data file date,
     * read once at start, then joins and quits). It used to walk the playerdata folder on every open (review finding
     * 47 cut that to one stat per file; now there is none).
     */
    private static void recent(Map<UUID, PunishPlayer> found) {
        List<NameIndex.Entry> offline = new ArrayList<>();
        for (NameIndex.Entry entry : NameIndex.all()) {
            if (!found.containsKey(entry.uuid()) && entry.lastSeen() > 0) {
                offline.add(entry);
            }
        }
        offline.sort(Comparator.comparingLong(NameIndex.Entry::lastSeen).reversed());
        for (int i = 0; i < offline.size() && i < RECENT_LIMIT; i++) {
            NameIndex.Entry entry = offline.get(i);
            found.put(entry.uuid(), new PunishPlayer(entry.uuid(), entry.name(), false, entry.lastSeen()));
        }
    }

    /** When an offline player was last here ({@link NameIndex}, no file IO); 0 when unknown. */
    static long lastSeen(UUID player) {
        return NameIndex.lastSeen(player);
    }

    private static int rank(String name, String query) {
        String lower = name.toLowerCase(Locale.ROOT);
        return lower.equals(query) ? 0 : lower.startsWith(query) ? 1 : 2;
    }

    // ---------------------------------------------------------------- a player's page

    private static void page(ServerPlayer admin, UUID target) {
        int allowed = allowed(admin);
        if (allowed == 0) {
            return;
        }
        VIEWING.put(admin.getUUID(), target);
        MinecraftServer server = admin.server;
        ServerPlayer online = server.getPlayerList().getPlayer(target);
        String name = online != null ? online.getGameProfile().getName()
                : server.getProfileCache() == null ? null
                : server.getProfileCache().get(target).map(GameProfile::getName).orElse(null);
        String ip = online != null ? online.getIpAddress() : BanHammerCompat.lastIp(target);
        UUID adminId = admin.getUUID();
        CompletableFuture.supplyAsync(() -> {
            List<PunishView> active = BanHammerCompat.active(target, ip);
            boolean kept = BanHammerCompat.historyKept();
            List<PunishView> history = BanHammerCompat.history(target);
            return new Object[]{active, kept, history.size() > HISTORY_LIMIT ? history.subList(0, HISTORY_LIMIT) : history};
        }).thenAccept(read -> net.ledok.eden_ld.util.OnServerThread.run(server, () -> {
            ServerPlayer viewer = server.getPlayerList().getPlayer(adminId);
            if (viewer == null || !target.equals(VIEWING.get(adminId))) {
                return;
            }
            @SuppressWarnings("unchecked") List<PunishView> active = (List<PunishView>) read[0];
            @SuppressWarnings("unchecked") List<PunishView> history = (List<PunishView>) read[2];
            String shown = name;
            if (shown == null) {
                shown = history.isEmpty() ? active.isEmpty() ? target.toString() : active.get(0).playerName()
                        : history.get(0).playerName();
            }
            ServerPlayNetworking.send(viewer, new HubPayloads.PunishPage(target, shown,
                    Vanish.visible(server, viewer, target) != null, allowed(viewer), (Boolean) read[1],
                    List.copyOf(active), List.copyOf(history)));
        }));
    }

    private static void refreshViewers(UUID target) {
        VIEWING.forEach((viewer, shown) -> {
            if (shown.equals(target)) {
                DUE.put(viewer, REFRESH_TICKS);
            }
        });
    }

    private static void tick(MinecraftServer server) {
        tickChanges(server);
        if (DUE.isEmpty()) {
            return;
        }
        Iterator<Map.Entry<UUID, Integer>> it = DUE.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Integer> entry = it.next();
            int left = entry.getValue() - 1;
            if (left > 0) {
                entry.setValue(left);
                continue;
            }
            it.remove();
            ServerPlayer viewer = server.getPlayerList().getPlayer(entry.getKey());
            UUID target = VIEWING.get(entry.getKey());
            if (viewer != null && target != null) {
                page(viewer, target);
            }
        }
    }

    // ---------------------------------------------------------------- punishing

    private static void act(ServerPlayer admin, HubPayloads.PunishAction action) {
        act(admin, action, -1);
    }

    /**
     * Runs one of {@link HubPayloads#PUNISH_COMMANDS}. {@code ref} (1.3.139): the report the punish form was opened
     * from, or -1; a punishment issued for a report adds a staff-only system line to that report's thread.
     */
    private static void act(ServerPlayer admin, HubPayloads.PunishAction action, long ref) {
        int index = HubPayloads.PUNISH_COMMANDS.indexOf(action.command());
        if (index < 0 || (allowed(admin) & (1 << index)) == 0) {
            notice(admin, Component.translatable("message.eden_ld.moderation.not_allowed"), false);
            return;
        }
        String command = action.command();
        if (CHANGING.contains(action.target()) && !command.equals("kick")) {
            // A Change on this player is being checked: a lift or another punishment now would be undone or doubled
            // by its put-back (1.3.139 review).
            notice(admin, Component.translatable("message.eden_ld.moderation.change_busy"), false);
            return;
        }
        if (command.equals("kick") && admin.server.getPlayerList().getPlayer(action.target()) == null) {
            // Nothing to kick: BanHammer would only record a kick that never happened (1.3.139).
            notice(admin, Component.translatable("message.eden_ld.moderation.kick_offline", targetName(admin.server,
                    action.target())), false);
            return;
        }
        StringBuilder line = new StringBuilder(command).append(' ').append(action.target());
        if (command.startsWith("temp")) {
            String duration = action.duration().trim().toLowerCase(Locale.ROOT);
            if (!DURATION.matcher(duration).matches()) {
                notice(admin, Component.translatable("message.eden_ld.moderation.bad_duration"), false);
                return;
            }
            line.append(' ').append(duration);
        }
        String reason = reason(action.reason());
        if (action.silent()) {
            line.append(" -s");
        }
        if (!reason.isEmpty()) {
            line.append(' ').append(reason);
        }
        EdenLD.LOGGER.info("{} ran /{} from the Moderation window", admin.getGameProfile().getName(), line);
        // Audited as asked (BanHammer may still refuse it: its reply comes back as a notice, and its own history keeps
        // what really happened). Lifts are punish.unban, punish.unmute, ….
        StaffAudit.record(admin, "punish." + command, action.target(), line.toString());
        run(admin, line.toString());
        if (ref > 0 && !command.startsWith("un") && !command.equals("pardon")) {
            ReportDesk.punishLine(admin, ref, "punish_issued|" + command + "|"
                    + targetName(admin.server, action.target()) + "|" + (command.startsWith("temp")
                    ? action.duration().trim().toLowerCase(Locale.ROOT) : ""));
        }
        refreshViewers(action.target());
        DUE.put(admin.getUUID(), REFRESH_TICKS);
    }

    /** Runs a BanHammer command line as the admin; its replies come back as notices in their window. */
    private static void run(ServerPlayer admin, String line) {
        MinecraftServer server = admin.server;
        UUID adminId = admin.getUUID();
        CommandSource replies = new CommandSource() {
            @Override
            public void sendSystemMessage(Component message) {
                // BanHammer answers from its own thread.
                net.ledok.eden_ld.util.OnServerThread.run(server, () -> {
                    ServerPlayer viewer = server.getPlayerList().getPlayer(adminId);
                    if (viewer != null) {
                        notice(viewer, message, !RED.equals(message.getStyle().getColor()));
                    }
                });
            }

            @Override
            public boolean acceptsSuccess() {
                return true;
            }

            @Override
            public boolean acceptsFailure() {
                return true;
            }

            @Override
            public boolean shouldInformAdmins() {
                return false;
            }
        };
        server.getCommands().performPrefixedCommand(admin.createCommandSourceStack().withSource(replies), line);
    }

    // ---------------------------------------------------------------- presets, report refs and Change (1.3.139)

    /**
     * {@code AdminAction} area (1.3.139) for what the fixed {@code PunishAction} codec can't carry: {@code punish}
     * (the form: {@code command}, {@code duration}, {@code reason}, {@code silent}, plus {@code rule}, the reason's rule
     * tag, and {@code ref}, the report the form was opened from) and {@code change} (an active punishment's
     * {@code type} and {@code time}, then the new {@code command}, {@code duration}, {@code reason}, {@code rule},
     * {@code ref}).
     */
    public static final String AREA = "punish";
    /** How long after a Change's reissue BanHammer must show the new punishment (it writes on its own thread). */
    private static final int VERIFY_TICKS = 60;
    /** Checks before a Change counts as failed (a slow BanHammer database gets a second look before the put-back). */
    private static final int VERIFY_TRIES = 2;
    private static final net.minecraft.resources.ResourceLocation SETTLE_PHASE =
            net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("eden_ld", "settle_punish_changes");
    private static final int MAX_REASON = 200;
    private static final Pattern CHANGED = Pattern.compile("\\s*\\((?:змінено, було|changed, was): [^)]*\\)\\s*$");

    /** A Change whose old punishment was removed and whose new one is awaited (server thread only). */
    private static final class Change {
        final UUID admin;
        final String adminName;
        final UUID target;
        @org.jetbrains.annotations.Nullable
        final String ip;
        final String oldType;
        final String newType;
        final Object old;
        final long since;
        final long ref;
        final String line;
        int ticks = VERIFY_TICKS;
        int tries;
        boolean checking;

        Change(UUID admin, String adminName, UUID target, @org.jetbrains.annotations.Nullable String ip, String oldType,
               String newType, Object old, long since, long ref, String line) {
            this.admin = admin;
            this.adminName = adminName;
            this.target = target;
            this.ip = ip;
            this.oldType = oldType;
            this.newType = newType;
            this.old = old;
            this.since = since;
            this.ref = ref;
            this.line = line;
        }
    }

    private static final List<Change> CHANGES = new ArrayList<>();
    /** Targets with a Change on its way (server thread only): a second one waits for the first. */
    private static final java.util.Set<UUID> CHANGING = new java.util.HashSet<>();

    /** Whether the area is open to this admin (any BanHammer command); each action checks its own commands. */
    public static boolean mayAct(ServerPlayer admin) {
        return allowed(admin) != 0;
    }

    /** {@code AdminAction} {@value #AREA}. Server thread. */
    static void adminAct(ServerPlayer admin, String action, UUID target, net.minecraft.nbt.CompoundTag args) {
        switch (action) {
            case "punish" -> {
                String command = args.getString("command");
                long ref = ReportDesk.refFor(admin, args.getLong("ref"), target);
                String reason = compose(admin.server, args.getString("rule"), args.getString("reason"), ref, "");
                act(admin, new HubPayloads.PunishAction(target, command, args.getString("duration"), reason,
                        args.getBoolean("silent")), ref);
            }
            case "change" -> change(admin, target, args);
            default -> notice(admin, Component.translatable("message.eden_ld.moderation.not_allowed"), false);
        }
    }

    /**
     * The final reason: "[R2.1] text #128 (tail)" — the rule's tag first when one was picked, the report it was issued
     * from last, then {@code tail}; neither repeated when the text already has it, the text cut to fit 200 characters.
     */
    static String compose(MinecraftServer server, String rule, String text, long ref, String tail) {
        String body = reason(text);
        String tag = rule == null ? "" : rule.trim();
        String prefix = !tag.isEmpty() && ModerationConfig.validTag(tag) && !body.startsWith("[" + tag + "]")
                ? "[" + tag + "] " : "";
        String suffix = ref > 0 && ReportDesk.exists(server, ref) && !Pattern.compile("#" + ref + "(?!\\d)").matcher(body).find()
                ? " #" + ref : "";
        int room = MAX_REASON - prefix.length() - suffix.length() - tail.length();
        if (body.length() > Math.max(0, room)) {
            body = body.substring(0, Math.max(0, room)).trim();
        }
        return (prefix + body + suffix + tail).trim();
    }

    /** BanHammer's type for a punishing command (tempmute → mute, tempban-ip → ipban). */
    @org.jetbrains.annotations.Nullable
    private static String typeOf(String command) {
        return switch (command) {
            case "ban", "tempban" -> "ban";
            case "ban-ip", "tempban-ip" -> "ipban";
            case "mute", "tempmute" -> "mute";
            case "warn", "tempwarn" -> "warn";
            default -> null;
        };
    }

    @org.jetbrains.annotations.Nullable
    private static String liftOf(String type) {
        return switch (type) {
            case "ban" -> "unban";
            case "ipban" -> "unban-ip";
            case "mute" -> "unmute";
            case "warn" -> "unwarn";
            default -> null;
        };
    }

    private static boolean may(int allowed, @org.jetbrains.annotations.Nullable String command) {
        int index = command == null ? -1 : HubPayloads.PUNISH_COMMANDS.indexOf(command);
        return index >= 0 && (allowed & (1 << index)) != 0;
    }

    /**
     * «Змінити / Change»: the active punishment ({@code type}, given at {@code time}) is lifted and the new one issued
     * as one audited action ({@code punish.change}), the reason ending in "(changed, was: mute 1h)". Needs the right
     * to lift that kind and to issue the new one. The old one is removed exactly (not every one of its kind), off the
     * server thread; then BanHammer's command issues the new one, and {@value #VERIFY_TICKS} ticks later its database
     * must have it. If it doesn't, the old one is put back as it was and the admin is told; {@code punish.change.failed}
     * goes to the audit. Warnings can't be changed (from or to): reissuing one runs BanHammer's warn actions again.
     */
    private static void change(ServerPlayer admin, UUID target, net.minecraft.nbt.CompoundTag args) {
        String oldType = args.getString("type");
        String command = args.getString("command");
        String newType = typeOf(command);
        int allowed = allowed(admin);
        // Warnings can't be changed: reissuing one runs BanHammer's warn actions again (e.g. its auto-tempban).
        if (newType == null || newType.equals("warn") || oldType.equals("warn") || !may(allowed, command)
                || !may(allowed, liftOf(oldType))) {
            notice(admin, Component.translatable("message.eden_ld.moderation.not_allowed"), false);
            return;
        }
        String duration = args.getString("duration").trim().toLowerCase(Locale.ROOT);
        if (command.startsWith("temp") && !DURATION.matcher(duration).matches()) {
            notice(admin, Component.translatable("message.eden_ld.moderation.bad_duration"), false);
            return;
        }
        if (!CHANGING.add(target)) {
            notice(admin, Component.translatable("message.eden_ld.moderation.change_busy"), false);
            return;
        }
        MinecraftServer server = admin.server;
        ServerPlayer online = server.getPlayerList().getPlayer(target);
        String ip = online != null ? online.getIpAddress() : BanHammerCompat.lastIp(target);
        UUID adminId = admin.getUUID();
        String adminName = admin.getGameProfile().getName();
        boolean english = net.ledok.eden_ld.hub.lang.ServerLang.locale(admin).startsWith("en");
        long time = args.getLong("time");
        String rule = args.getString("rule");
        String typed = args.getString("reason");
        long ref = ReportDesk.refFor(admin, args.getLong("ref"), target);
        boolean silent = args.getBoolean("silent");
        CompletableFuture.supplyAsync(() -> {
            Object old = BanHammerCompat.findActive(target, ip, oldType, time);
            if (old == null) {
                return null;
            }
            PunishView view = BanHammerCompat.view(old);
            return view != null && BanHammerCompat.remove(old) ? new Object[]{old, view} : null;
        }).whenComplete((removed, error) -> net.ledok.eden_ld.util.OnServerThread.run(server, () -> {
            ServerPlayer viewer = server.getPlayerList().getPlayer(adminId);
            if (error != null || removed == null) {
                CHANGING.remove(target);
                if (error != null) {
                    EdenLD.LOGGER.error("[Moderation] {}'s change of {}'s {} failed", adminName, target, oldType, error);
                }
                if (viewer != null) {
                    notice(viewer, Component.translatable("message.eden_ld.moderation.change_gone"), false);
                    page(viewer, target);
                }
                return;
            }
            Object old = removed[0];
            PunishView was = (PunishView) removed[1];
            String wasText = describe(was, english);
            String tail = english ? " (changed, was: " + wasText + ")" : " (змінено, було: " + wasText + ")";
            String text = typed.isBlank() ? CHANGED.matcher(was.reason()).replaceAll("") : typed;
            String reason = compose(server, rule, CHANGED.matcher(text).replaceAll(""), ref, tail);
            StringBuilder line = new StringBuilder(command).append(' ').append(target);
            if (command.startsWith("temp")) {
                line.append(' ').append(duration);
            }
            if (silent) {
                line.append(" -s");
            }
            if (!reason.isEmpty()) {
                line.append(' ').append(reason);
            }
            if (viewer == null) {
                // The admin left between the click and now: nothing to run the command as; the old one goes back.
                EdenLD.LOGGER.warn("[Moderation] {} left during the change of {}'s {}: put back", adminName, target, oldType);
                restoreOld(server, old, oldType, target, adminId, adminName, oldType + " " + wasText + " -> " + line
                        + " (admin left before it ran)");
                return;
            }
            EdenLD.LOGGER.info("{} changed {}'s {} ({}) to /{} from the Moderation window", adminName, target, oldType,
                    wasText, line);
            StaffAudit.record(viewer, "punish.change", target, oldType + " " + wasText + " -> " + line);
            run(viewer, line.toString());
            CHANGES.add(new Change(adminId, adminName, target, ip, oldType, newType, old,
                    System.currentTimeMillis() / 1000 - 1, ref, command + "|" + targetName(server, target) + "|"
                    + (command.startsWith("temp") ? duration : "")));
            refreshViewers(target);
        }));
    }

    /** Due Changes: BanHammer's database must have the new punishment by now. */
    private static void tickChanges(MinecraftServer server) {
        if (CHANGES.isEmpty()) {
            return;
        }
        for (Change change : List.copyOf(CHANGES)) {
            if (change.checking || --change.ticks > 0) {
                continue;
            }
            change.checking = true;
            CompletableFuture.supplyAsync(() -> BanHammerCompat.issuedSince(change.target, change.ip, change.newType,
                    change.since)).whenComplete((issued, error) -> net.ledok.eden_ld.util.OnServerThread.run(server, () -> {
                if (!CHANGES.contains(change)) {
                    // Settled meanwhile (the server is stopping).
                    return;
                }
                boolean ok = error == null && Boolean.TRUE.equals(issued);
                if (!ok && ++change.tries < VERIFY_TRIES) {
                    // Not there yet: one more look before anything is put back (a slow database write).
                    change.checking = false;
                    change.ticks = VERIFY_TICKS;
                    return;
                }
                CHANGES.remove(change);
                ServerPlayer admin = server.getPlayerList().getPlayer(change.admin);
                if (ok) {
                    CHANGING.remove(change.target);
                    if (change.ref > 0) {
                        ReportDesk.punishLine(server, change.adminName, change.ref, "punish_changed|" + change.line);
                    }
                    if (admin != null) {
                        notice(admin, Component.translatable("message.eden_ld.moderation.change_done"), true);
                    }
                    recheckMute(change);
                    refreshViewers(change.target);
                    return;
                }
                failed(server, change);
            }));
        }
    }

    /** A Change BanHammer didn't issue: the old punishment goes back (not a warning), audited once that is done. */
    private static void failed(MinecraftServer server, Change change) {
        boolean putBack = !change.oldType.equals("warn");
        EdenLD.LOGGER.warn("[Moderation] {}'s change of {}'s {} wasn't issued by BanHammer{}", change.adminName,
                change.target, change.oldType, putBack ? ": putting the old one back" : "");
        String detail = change.oldType + " -> " + change.line.replace('|', ' ');
        if (putBack) {
            restoreOld(server, change.old, change.oldType, change.target, change.admin, change.adminName, detail);
            return;
        }
        CHANGING.remove(change.target);
        audit(server, change.admin, change.adminName, "punish.change.failed", change.target,
                detail + " (old warning stays lifted)");
        ServerPlayer admin = server.getPlayerList().getPlayer(change.admin);
        if (admin != null) {
            notice(admin, Component.translatable("message.eden_ld.moderation.change_failed",
                    Component.translatable("gui.eden_ld.moderation.kind." + change.oldType)), false);
        }
    }

    /** A Change touching a mute: Eden's chat check reads BanHammer again instead of keeping the longer mute. */
    private static void recheckMute(Change change) {
        if (change.oldType.equals("mute") || change.newType.equals("mute")) {
            net.ledok.eden_ld.chat.ChatGuard.recheck(change.target);
        }
    }

    /**
     * Puts a removed punishment back (off the server thread), then lets the target be changed again; the
     * {@code punish.change.failed} audit entry and the admin's notice say whether that worked.
     */
    private static void restoreOld(MinecraftServer server, Object old, String type, UUID target, UUID adminId,
                                   String adminName, String detail) {
        CompletableFuture.supplyAsync(() -> BanHammerCompat.restore(old)).whenComplete((ok, error) ->
                net.ledok.eden_ld.util.OnServerThread.run(server, () -> {
                    CHANGING.remove(target);
                    boolean restored = error == null && Boolean.TRUE.equals(ok);
                    if (restored) {
                        BanHammerCompat.enforce(old, server);
                    }
                    restored(server, type, target, adminId, adminName, detail, restored, error);
                    refreshViewers(target);
                }));
    }

    private static void restored(MinecraftServer server, String type, UUID target, UUID adminId, String adminName,
                                 String detail, boolean restored, @org.jetbrains.annotations.Nullable Throwable error) {
        if (!restored) {
            EdenLD.LOGGER.error("[Moderation] Couldn't put {}'s {} back after a failed change", target, type, error);
        }
        audit(server, adminId, adminName, "punish.change.failed", target, detail
                + (restored ? " (old one put back)" : " (old one could NOT be put back: check by hand)"));
        ServerPlayer admin = server.getPlayerList().getPlayer(adminId);
        if (admin != null) {
            notice(admin, Component.translatable(restored ? "message.eden_ld.moderation.change_failed_restored"
                    : "message.eden_ld.moderation.change_restore_failed",
                    Component.translatable("gui.eden_ld.moderation.kind." + type)), false);
        }
        if (type.equals("mute")) {
            net.ledok.eden_ld.chat.ChatGuard.recheck(target);
        }
    }

    /** As the admin when online, else as the server with the admin's name in front. */
    private static void audit(MinecraftServer server, UUID adminId, String adminName, String action, UUID target,
                              String detail) {
        ServerPlayer admin = server.getPlayerList().getPlayer(adminId);
        if (admin != null) {
            StaffAudit.record(admin, action, target, detail);
        } else {
            StaffAudit.record(server.createCommandSourceStack(), action, target, adminName + ": " + detail);
        }
    }

    /**
     * The server is stopping with Changes still unchecked: each is checked now, on the server thread (the database is
     * still open, and a hop queued now might never run), and put back when BanHammer doesn't have the new one — before
     * StaffAudit's own flush, so the entries are written. Changes whose old punishment was still being removed (or put
     * back) can't be settled here: each gets a {@code punish.change.unverified} entry to check by hand.
     */
    private static void settleChanges(MinecraftServer server) {
        java.util.Set<UUID> settled = new java.util.HashSet<>();
        for (Change change : List.copyOf(CHANGES)) {
            CHANGES.remove(change);
            settled.add(change.target);
            if (BanHammerCompat.issuedSince(change.target, change.ip, change.newType, change.since)) {
                continue;
            }
            String detail = change.oldType + " -> " + change.line.replace('|', ' ') + " (checked at server stop)";
            if (change.oldType.equals("warn")) {
                audit(server, change.admin, change.adminName, "punish.change.failed", change.target,
                        detail + " (old warning stays lifted)");
                continue;
            }
            boolean restored = BanHammerCompat.restore(change.old);
            if (restored) {
                BanHammerCompat.enforce(change.old, server);
            }
            restored(server, change.oldType, change.target, change.admin, change.adminName, detail, restored, null);
        }
        for (UUID target : CHANGING) {
            if (!settled.contains(target)) {
                EdenLD.LOGGER.warn("[Moderation] The server stopped during a change of {}'s punishment: check it by hand",
                        target);
                StaffAudit.record(server.createCommandSourceStack(), "punish.change.unverified", target,
                        "the server stopped during a change: check this player's punishments by hand");
            }
        }
        CHANGING.clear();
    }

    /** "мут 1h" / "mute 1h", "бан назавжди" / "ban permanent": the old punishment in a reason's "(changed, was: …)". */
    private static String describe(PunishView view, boolean english) {
        String kind = switch (view.type()) {
            case "ban" -> english ? "ban" : "бан";
            case "ipban" -> english ? "IP ban" : "IP-бан";
            case "mute" -> english ? "mute" : "мут";
            case "warn" -> english ? "warning" : "попередження";
            default -> view.type();
        };
        if (view.permanent()) {
            return kind + (english ? " permanent" : " назавжди");
        }
        long seconds = view.duration();
        long days = seconds / 86_400, hours = seconds / 3_600 % 24, minutes = seconds / 60 % 60;
        StringBuilder out = new StringBuilder();
        if (days > 0) {
            out.append(days).append('d');
        }
        if (hours > 0) {
            out.append(hours).append('h');
        }
        if (minutes > 0 && days == 0) {
            out.append(minutes).append('m');
        }
        return kind + " " + (out.isEmpty() ? seconds + "s" : out);
    }

    /** The player's name from memory (online, {@link NameIndex}), else their UUID. */
    static String targetName(MinecraftServer server, UUID target) {
        ServerPlayer online = server.getPlayerList().getPlayer(target);
        if (online != null) {
            return online.getGameProfile().getName();
        }
        NameIndex.Entry entry = NameIndex.get(target);
        return entry != null ? entry.name() : target.toString();
    }

    /** One line, no leading dash (BanHammer would read it as flags), at most 200 characters. */
    private static String reason(String raw) {
        String reason = raw.replaceAll("[\\p{Cntrl}]", " ").trim();
        while (reason.startsWith("-")) {
            reason = reason.substring(1).trim();
        }
        return reason.length() > 200 ? reason.substring(0, 200) : reason;
    }

    private static void notice(ServerPlayer player, Component message, boolean ok) {
        ServerPlayNetworking.send(player, new HubPayloads.ModNotice(oneLine(message), ok));
    }

    /** BanHammer's messages have line breaks (for chat); a notice is one line, styles kept. */
    private static Component oneLine(Component message) {
        net.minecraft.network.chat.MutableComponent line = Component.empty();
        message.visit((style, text) -> {
            line.append(Component.literal(text.replace("\n", " · ")).withStyle(style));
            return java.util.Optional.empty();
        }, net.minecraft.network.chat.Style.EMPTY);
        return line;
    }

    // ---------------------------------------------------------------- log

    private static void log(ServerPlayer admin) {
        if ((staff(admin) & HomeData.STAFF_PUNISH_LOG) == 0) {
            return;
        }
        // An off-thread BanHammer read per request (audit M-2): dropped silently past the shared request bucket.
        if (!net.ledok.eden_ld.hub.HubRateLimit.HUB_REQUEST.tryAcquire(admin)) {
            return;
        }
        MinecraftServer server = admin.server;
        UUID adminId = admin.getUUID();
        CompletableFuture.supplyAsync(() -> new Object[]{BanHammerCompat.historyKept(), BanHammerCompat.recent(LOG_SIZE)})
                .thenAccept(read -> net.ledok.eden_ld.util.OnServerThread.run(server, () -> {
                    ServerPlayer viewer = server.getPlayerList().getPlayer(adminId);
                    if (viewer != null) {
                        @SuppressWarnings("unchecked") List<PunishView> entries = (List<PunishView>) read[1];
                        ServerPlayNetworking.send(viewer, new HubPayloads.PunishLog((Boolean) read[0], List.copyOf(entries)));
                    }
                }));
    }
}
