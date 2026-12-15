package net.ledok.eden_ld.hub.moderation;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.command.EdenPermissions;
import net.ledok.eden_ld.compat.LuckPermsCompat;
import net.ledok.eden_ld.hub.HubPayloads;
import net.minecraft.ChatFormatting;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * One queue for everything players send staff: their own bug reports, complaints about players, ideas and anything
 * else (the hub tab «Звернення», the inventory button, {@code /report}), other mods' reports
 * ({@code EdenModerationApi.report}, e.g. Duels_LD's wager disputes) and suggestions ({@code EdenModerationApi.suggest},
 * e.g. Codex_LD entries, DataRewriter recipes). Filing (rate limit and caps, {@link ReportRules}), evidence for staff
 * (positions, version, and for a complaint what the reporter's chat showed, {@link ChatRecall}), telling staff
 * ({@code eden_ld.admin.reports}) in chat — at once, and on join while any are open — the Moderation window's Reports
 * section ({@link AdminTools} area {@code reports}: filters, status, reply, note, a suggestion's editor), and the
 * reporter's answer: the status and reply in their tab, and Eden mail when either changes. Server thread.
 */
public final class ReportDesk {

    public static final String OPEN_COMMAND = "/hub reports";
    /** The Moderation window on this section ({@code HubPayloads.OpenHub}). */
    public static final String OPEN_TAB = "moderation:reports";
    /** The player's own tab. */
    public static final String PLAYER_TAB = "reports";
    /** Who may file from the hub and {@code /report}: on unless LuckPerms sets it false. */
    public static final String SUBMIT_PERMISSION = "eden_ld.report.submit";
    /**
     * May see and handle cases about themselves (audit M-9): without it a staff member who is a complaint's target is
     * never told about it, doesn't see it in lists or counts, and can't open or change it. Unset means no (ops too).
     */
    public static final String SELF_PERMISSION = "eden_ld.admin.reports.self";

    /** The kinds players file themselves. */
    public static final String BUG = "eden_ld:bug", COMPLAINT = "eden_ld:complaint", IDEA = "eden_ld:idea",
            OTHER = "eden_ld:other";
    public static final List<String> PLAYER_KINDS = List.of(BUG, COMPLAINT, IDEA, OTHER);

    /** Status filters (the Moderation window): {@link ReportRules#TO_DO} … {@link ReportRules#CLOSED}. */
    static final int TO_DO = ReportRules.TO_DO, FIRST_FILTER = ReportRules.TO_DO, LAST_FILTER = ReportRules.CLOSED;
    /** Kind filters: {@link ReportRules#ANY_KIND} … {@link ReportRules#KIND_MODS}. */
    static final int ANY_KIND = ReportRules.ANY_KIND, KIND_MODS = ReportRules.KIND_MODS;
    /**
     * S2C area (1.3.137, {@code HubPayloads.AdminData}) pushed to every online staff member with the reports node when
     * reports changed: {@code todo} and {@code waiting} (the sidebar and hub tab counts), {@code ids} (the reports
     * others changed: the window shows an "updates" banner, or reloads when nothing is being typed) and {@code fresh}
     * (just filed: the toast). Never the 500-row view itself, and at most once per {@link #PUSH_MILLIS}.
     */
    public static final String DIRTY_AREA = "reports_dirty";
    private static final long PUSH_MILLIS = 1000;

    private static final int ROWS = 500;
    /** The player's own list. */
    private static final int MINE = 100;
    private static final String VERSION = FabricLoader.getInstance().getModContainer(EdenLD.MOD_ID)
            .map(mod -> mod.getMetadata().getVersion().getFriendlyString()).orElse("?");

    /** What one staff member looks at: filters, the search ({@link ReportRules#query normalized}) and the pick. */
    private record View(int filter, int kind, String query, long selected) {
    }

    private static final View DEFAULT_VIEW = new View(TO_DO, ANY_KIND, "", -1);
    private static final Map<UUID, View> VIEWS = new ConcurrentHashMap<>();
    /**
     * The one report a staff member's last action touched (1.3.137): the answer that follows it ({@link #data}) is
     * that report's row and detail with the counts, not the whole view again (an action used to resend 500 rows).
     */
    private static final Map<UUID, Long> PARTIAL = new ConcurrentHashMap<>();
    /** Staff whose last save was refused by the edit lock, with who changed it: the window keeps their typed text. */
    private static final Map<UUID, String> REFUSED = new ConcurrentHashMap<>();
    /**
     * Staff whose last message did nothing (the thread is full, or nothing to send): the answer says {@code kept}, so
     * the window keeps the typed reply and the picked status, as for a refusal, instead of taking them as sent.
     */
    private static final java.util.Set<UUID> KEPT = ConcurrentHashMap.newKeySet();
    /**
     * The window's own number for a reply it sent ({@code message} with {@code submit}) and the report it went to: the
     * answer that follows echoes it with the {@code outcome} (accepted, refused, kept), so the window clears a draft
     * only when the server took exactly that submission (1.3.137).
     */
    private static final Map<UUID, long[]> SUBMIT = new ConcurrentHashMap<>();
    /**
     * A report a staff member looked up by #id to merge into ({@code merge_lookup}, 1.3.141): {source, target}. The case
     * of {@code source} then offers {@code target} ({@code merge_preview}, fresh with every answer) beside the
     * candidates. Dropped by the merge, another lookup, or leaving.
     */
    private static final Map<UUID, long[]> MERGE_PREVIEW = new ConcurrentHashMap<>();
    /** The OPAC claim lookup failed once (a different OPAC API): logged once, then the case just has no land line. */
    private static volatile boolean claimLookupFailed;
    /**
     * How long a complaint's name is trusted to be the same player when only the name was kept (filed before the uuid
     * was): a Minecraft name changed away is held for 37 days before anyone else may take it.
     */
    private static final long NAME_TRUSTED_MILLIS = 37L * 24 * 3_600_000L;
    /** Reports changed since the last push, each with who changed it ("" for the reporter or a mod). */
    private static final Map<Long, java.util.Set<String>> DIRTY = new ConcurrentHashMap<>();
    /** Reports filed since the last push (the toast), oldest first. */
    private static final java.util.Queue<Long> FRESH = new java.util.concurrent.ConcurrentLinkedQueue<>();
    private static long lastPush;
    /** When each report's linked mail was last asked of Economy_LD for staff opening the case (1.3.139). */
    private static final Map<Long, Long> MAIL_CHECKED = new ConcurrentHashMap<>();
    private static final long MAIL_CHECK_MILLIS = 30_000;
    /**
     * A reporter's mail opens and claims ask their mailbox at most this often (each ask is a full mailbox read on
     * Economy_LD's database); one coming sooner is run when the pause is over, so a claim is never missed.
     */
    private static final long MAIL_TOUCH_MILLIS = 5_000;
    private static final Map<UUID, Long> MAIL_TOUCHED = new ConcurrentHashMap<>();
    private static final java.util.Set<UUID> MAIL_TOUCH_DUE = ConcurrentHashMap.newKeySet();
    /** A promise's own words, and how far ahead it may be due. */
    static final int MAX_PROMISE = 120;
    private static final long MAX_PROMISE_AHEAD_MILLIS = 366L * 24 * 3_600_000L;

    /** Opens a suggestion of a category in its mod's review screen, for a staff member. */
    public interface Editor {
        void open(ServerPlayer staff, long id, UUID author, String authorName, String reference, String text, String payload);
    }

    private static final Map<String, Editor> EDITORS = new ConcurrentHashMap<>();
    /** Called when a report's status or reply changed: the player's tab follows ({@code ReportsHub}). */
    private static Consumer<UUID> changed = player -> { };

    private ReportDesk() {
    }

    public static void initialize() {
        ChatRecall.initialize();
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                net.ledok.eden_ld.util.OnServerThread.run(server, () -> {
                    UUID uuid = handler.getPlayer().getUUID();
                    VIEWS.remove(uuid);
                    PARTIAL.remove(uuid);
                    REFUSED.remove(uuid);
                    KEPT.remove(uuid);
                    SUBMIT.remove(uuid);
                    MERGE_PREVIEW.remove(uuid);
                }));
        // Staff get the counts on join, so the hub tab and the Moderation window's landing rule know them at once.
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
                net.ledok.eden_ld.util.OnServerThread.run(server, () -> {
                    if (!handler.getPlayer().hasDisconnected()) {
                        pushCounts(handler.getPlayer());
                    }
                }));
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(ReportDesk::push);
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(ReportDesk::mailTouchesDue);
        ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> {
            VIEWS.clear();
            PARTIAL.clear();
            REFUSED.clear();
            KEPT.clear();
            SUBMIT.clear();
            MERGE_PREVIEW.clear();
            DIRTY.clear();
            FRESH.clear();
            lastPush = 0;
            MAIL_CHECKED.clear();
            MAIL_TOUCHED.clear();
            MAIL_TOUCH_DUE.clear();
            ChatRecall.clear();
        });
    }

    // ---------------------------------------------------------------- live updates for staff (1.3.137)

    /** A report changed by {@code by} (a staff name, or "" for the reporter or a mod): pushed with the next flush. */
    private static void dirty(long id, String by) {
        DIRTY.computeIfAbsent(id, key -> ConcurrentHashMap.newKeySet()).add(by == null ? "" : by);
    }

    /** A change staff should see: the edit lock moves on, and staff hear of it ({@link #push}). */
    private static void touched(Reports store, Report report, String by) {
        store.touch(report, by);
        dirty(report.id, by);
    }

    /** {@link #touched} for a change {@code Reports} makes to a second report (a merge undone by a reopen). */
    static void touchedElsewhere(Reports store, Report report, String by) {
        touched(store, report, by);
    }

    /**
     * Once a tick, at most once per {@link #PUSH_MILLIS}: the {@link #DIRTY_AREA} push to staff. A staff member's own
     * changes aren't listed back to them (their action's answer already showed it), only the counts.
     */
    private static void push(MinecraftServer server) {
        if (DIRTY.isEmpty() && FRESH.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        if (now - lastPush < PUSH_MILLIS) {
            return;
        }
        lastPush = now;
        Map<Long, java.util.Set<String>> changes = new java.util.HashMap<>();
        for (Long id : List.copyOf(DIRTY.keySet())) {
            java.util.Set<String> by = DIRTY.remove(id);
            if (by != null) {
                changes.put(id, by);
            }
        }
        List<Long> fresh = new ArrayList<>();
        for (Long id; (id = FRESH.poll()) != null; ) {
            fresh.add(id);
        }
        Reports store = Reports.get(server);
        int[] counts = store.counts();
        // On-duty staff first (1.3.140): while an active one other than the report's own people is online, only they get
        // its toast; the data goes to everyone.
        Map<Long, Boolean> anyOnDuty = new java.util.HashMap<>();
        for (long id : fresh) {
            Report report = store.byId(id);
            if (report != null) {
                anyOnDuty.put(id, StaffDuty.anyOnDuty(server, report, true));
            }
        }
        for (ServerPlayer staff : server.getPlayerList().getPlayers()) {
            if (!ServerPlayNetworking.canSend(staff, HubPayloads.AdminData.TYPE) || !mayHandle(staff)) {
                continue;
            }
            String name = staff.getGameProfile().getName();
            List<Long> ids = new ArrayList<>();
            changes.forEach((id, by) -> {
                if ((by.size() > 1 || !by.contains(name)) && !hiddenFrom(staff, store.byId(id))) {
                    ids.add(id);
                }
            });
            ListTag toasts = new ListTag();
            for (long id : fresh) {
                Report report = store.byId(id);
                if (report != null && !report.reporter.equals(staff.getUUID()) && !hiddenFrom(staff, report)) {
                    CompoundTag line = new CompoundTag();
                    line.putLong("id", report.id);
                    line.putString("category", report.category);
                    line.putString("reference", report.reference);
                    line.putString("reporter", report.reporterName);
                    // Never a toast to the complained-about staff member, even with the override node (audit M-9).
                    if (!party(staff, report) && StaffDuty.notified(staff, anyOnDuty.getOrDefault(id, false), true)) {
                        toasts.add(line);
                    }
                    if (!ids.contains(id)) {
                        ids.add(id);
                    }
                }
            }
            CompoundTag tag = counts(countsFor(staff, store, counts));
            tag.putLongArray("ids", ids.stream().mapToLong(Long::longValue).toArray());
            if (!toasts.isEmpty()) {
                tag.put("fresh", toasts);
            }
            ServerPlayNetworking.send(staff, new HubPayloads.AdminData(DIRTY_AREA, net.minecraft.Util.NIL_UUID, tag));
        }
    }

    /** Just the counts, to one staff member (on join). */
    private static void pushCounts(ServerPlayer player) {
        if (!ServerPlayNetworking.canSend(player, HubPayloads.AdminData.TYPE) || !mayHandle(player)) {
            return;
        }
        Reports store = Reports.get(player.server);
        CompoundTag tag = counts(countsFor(player, store, store.counts()));
        tag.putLongArray("ids", new long[0]);
        ServerPlayNetworking.send(player, new HubPayloads.AdminData(DIRTY_AREA, net.minecraft.Util.NIL_UUID, tag));
    }

    private static CompoundTag counts(int[] counts) {
        CompoundTag tag = new CompoundTag();
        tag.putInt("todo", counts[0]);
        tag.putInt("waiting", counts[1]);
        return tag;
    }

    static void onChanged(Consumer<UUID> listener) {
        changed = listener;
    }

    /** May see and handle reports. */
    public static boolean mayHandle(ServerPlayer player) {
        return LuckPermsCompat.hasPermission(player, EdenPermissions.REPORTS);
    }

    /**
     * The case is about {@code staff} (they are its complaint's target: by uuid, or by name for old complaints that
     * kept only the name) and they lack {@link #SELF_PERMISSION} (audit M-9): it is left out of their notifications,
     * lists and counts, and refused when they try to open or change it.
     */
    static boolean hiddenFrom(ServerPlayer staff, @Nullable Report report) {
        if (report == null) {
            return false;
        }
        boolean aboutThem = staff.getUUID().equals(report.target) || (report.target == null
                && !report.targetName.isEmpty() && report.targetName.equalsIgnoreCase(staff.getGameProfile().getName()));
        return aboutThem && !LuckPermsCompat.hasPermissionOr(staff, SELF_PERMISSION, false);
    }

    /** A notification about {@code report} skips its reporter and its target (audit M-9: "target never told"). */
    private static boolean party(ServerPlayer staff, Report report) {
        return staff.getUUID().equals(report.reporter) || staff.getUUID().equals(report.target);
    }

    /** {@link Reports#counts} as {@code staff} sees them: cases {@link #hiddenFrom hidden} from them not counted. */
    private static int[] countsFor(ServerPlayer staff, Reports store, int[] counts) {
        int open = counts[0];
        int waiting = counts[1];
        for (Report report : store.all()) {
            if (!report.handled() && hiddenFrom(staff, report)) {
                open--;
                if (ReportRules.waiting(report)) {
                    waiting--;
                }
            }
        }
        return new int[]{Math.max(0, open), Math.max(0, waiting)};
    }

    /** May file from the hub and {@code /report}: everyone, unless LuckPerms takes it away. */
    public static boolean maySubmit(ServerPlayer player) {
        return LuckPermsCompat.hasPermissionOr(player, SUBMIT_PERMISSION, true);
    }

    // ---------------------------------------------------------------- filing

    /** The new report's id, or -1 when refused (blank text, the reporter's rate limit, or too many open reports). */
    public static long file(MinecraftServer server, UUID reporter, String category, String reference, String text,
                            List<String> log) {
        Report report = add(server, reporter, category, reference, text, log, null, "", "");
        return report == null ? -1 : report.id;
    }

    /** Files and tells staff; null when refused (blank text, the reporter's rate limit, or too many open reports). */
    @Nullable
    private static Report add(MinecraftServer server, UUID reporter, String category, String reference, String text,
                              List<String> log, @Nullable UUID target, String targetName, String payload) {
        String body = ReportRules.clip(text, ReportRules.MAX_TEXT);
        if (body.isEmpty()) {
            return null;
        }
        long now = System.currentTimeMillis();
        Reports reports = Reports.get(server);
        if (!reports.mayFile(reporter, now)) {
            return null;
        }
        // Open reports are never pruned any more (review finding 30), so the store's bound is here: past MAX_OPEN open
        // ones nothing more is filed. Players stop earlier (submit), so this only catches other mods' filings.
        int open = reports.openCount();
        if (!ReportRules.mayOpen(open, 0, false)) {
            alertFull(server, open, now);
            return null;
        }
        Report report = reports.add(reporter, name(server, reporter), ReportRules.clip(category, ReportRules.MAX_LABEL),
                ReportRules.clip(reference, ReportRules.MAX_LABEL), body, ReportRules.log(log), now);
        if (target != null || !payload.isEmpty()) {
            reports.details(report, target, targetName, payload.length() > ReportRules.MAX_PAYLOAD
                    ? payload.substring(0, ReportRules.MAX_PAYLOAD) : payload);
        }
        EdenLD.LOGGER.info("[Reports] #{} ({}) from {}", report.id, label(report), report.reporterName);
        dirty(report.id, "");
        FRESH.add(report.id);
        Component line = Component.translatable("message.eden_ld.reports.new", report.id, label(report), report.reporterName)
                .withStyle(ChatFormatting.GOLD)
                .append(" ")
                .append(openButton(report.id));
        // On-duty staff first (1.3.140): while an active one other than the reporter or the complained-about player is
        // online, only they get the line.
        boolean anyOnDuty = StaffDuty.anyOnDuty(server, report, false);
        for (ServerPlayer staff : server.getPlayerList().getPlayers()) {
            // Never the reporter or the complained-about player (audit M-9): the line names the target.
            if (mayHandle(staff) && !party(staff, report) && StaffDuty.notified(staff, anyOnDuty, false)) {
                staff.sendSystemMessage(line);
            }
        }
        changed.accept(reporter);
        return report;
    }

    /**
     * A player's own submission from the hub ({@code kind} one of {@link #PLAYER_KINDS}; {@code target} a complaint's
     * player). Evidence is added for staff. Null when filed, else why not (for the player).
     */
    @Nullable
    public static Component submit(ServerPlayer player, String kind, @Nullable UUID target, String text) {
        if (!maySubmit(player)) {
            return Component.translatable("message.eden_ld.reports.not_allowed");
        }
        if (!PLAYER_KINDS.contains(kind)) {
            return Component.translatable("message.eden_ld.reports.bad_kind");
        }
        if (ReportRules.clip(text, ReportRules.MAX_TEXT).isEmpty()) {
            return Component.translatable("message.eden_ld.reports.empty");
        }
        MinecraftServer server = player.server;
        boolean complaint = kind.equals(COMPLAINT);
        if (complaint && (target == null || target.equals(player.getUUID()))) {
            return Component.translatable("message.eden_ld.reports.no_target");
        }
        // Caps on open reports (review finding 30): one player can't hold more than MAX_OPEN_PER_REPORTER, and players
        // stop PLAYER_HEADROOM short of the store's cap, so other mods' filings still fit.
        Reports store = Reports.get(server);
        int open = store.openCount();
        if (!ReportRules.mayOpen(open, 0, true)) {
            alertFull(server, open, System.currentTimeMillis());
            return Component.translatableWithFallback("message.eden_ld.reports.queue_full",
                    "Staff have too many open submissions right now. Please try again later.");
        }
        if (!ReportRules.mayOpen(open, ReportRules.openBy(store.all(), player.getUUID(), PLAYER_KINDS), true)) {
            return Component.translatableWithFallback("message.eden_ld.reports.too_many_open",
                    "You have %s open submissions. Wait for staff to answer them, or close the solved ones.",
                    ReportRules.MAX_OPEN_PER_REPORTER);
        }
        String targetName = complaint ? name(server, target) : "";
        List<String> evidence = new ArrayList<>();
        evidence.add("Reporter: " + player.getGameProfile().getName() + " @ " + where(player));
        evidence.add("Time: " + Instant.now() + " (Eden_LD " + VERSION + ")");
        if (complaint) {
            ServerPlayer online = server.getPlayerList().getPlayer(target);
            evidence.add("Target: " + targetName + (online != null ? " @ " + where(online) : " — offline"));
            List<String> chat = ChatRecall.recall(player.getUUID(), targetName);
            evidence.add("Chat the reporter received (last " + chat.size() + " lines):");
            evidence.addAll(chat);
        }
        Report report = add(server, player.getUUID(), kind, complaint ? targetName : "", text, evidence,
                complaint ? target : null, targetName, "");
        if (report == null) {
            return Component.translatable("message.eden_ld.reports.too_many", ReportRules.RATE_LIMIT);
        }
        return null;
    }

    /**
     * Another mod's suggestion ({@code EdenModerationApi.suggest}): {@code payload} its proposed content, opaque here.
     * The new id, or -1 when refused: blank text, the rate limit, or an open suggestion of the same category and
     * reference from this player.
     */
    public static long suggest(MinecraftServer server, UUID author, String category, String reference, String text,
                               String payload, List<String> log) {
        Reports reports = Reports.get(server);
        if (reports.hasOpen(author, category, reference)) {
            return -1;
        }
        Report report = add(server, author, category, reference, text, log, null, "", payload == null ? "" : payload);
        return report == null ? -1 : report.id;
    }

    /** A mod's review screen for its category ({@code EdenModerationApi.registerSuggestionEditor}). */
    public static void registerEditor(String category, Editor editor) {
        EDITORS.put(category, editor);
    }

    /**
     * The owning mod's verdict on a suggestion: accepted or rejected with {@code reason} (shown to the author and
     * mailed). False when there's no such report.
     */
    public static boolean resolve(MinecraftServer server, long id, boolean accepted, String reason, String by) {
        Reports store = Reports.get(server);
        Report report = store.byId(id);
        if (report == null) {
            return false;
        }
        update(server, store, report, accepted ? Report.ACCEPTED : Report.REJECTED,
                ReportRules.clip(reason, ReportRules.MAX_REPLY), null, by);
        return true;
    }

    /** "dimension x y z". */
    private static String where(ServerPlayer player) {
        return player.level().dimension().location() + " " + player.blockPosition().getX() + " "
                + player.blockPosition().getY() + " " + player.blockPosition().getZ();
    }

    // ---------------------------------------------------------------- staff alerts

    /** When staff were last told the store is full of open reports (at most every ten minutes). */
    private static volatile long lastFullAlert;

    /** A filing was refused because too many reports are open (review finding 30): the log and online staff hear it. */
    private static void alertFull(MinecraftServer server, int open, long now) {
        if (now - lastFullAlert < ReportRules.RATE_WINDOW_MILLIS) {
            return;
        }
        lastFullAlert = now;
        EdenLD.LOGGER.warn("[Reports] {} reports are open: new filings are refused until staff handle some.", open);
        Component line = Component.translatableWithFallback("message.eden_ld.reports.store_full",
                        "%s submissions are open: new ones are refused until some are handled.", open)
                .withStyle(ChatFormatting.RED)
                .append(" ")
                .append(openButton());
        for (ServerPlayer staff : server.getPlayerList().getPlayers()) {
            if (mayHandle(staff)) {
                staff.sendSystemMessage(line);
            }
        }
    }

    /** "1 open report [Open]" / "N open reports [Open]" to staff who may handle them, while any are open. */
    public static void joinLine(ServerPlayer player) {
        if (!mayHandle(player)) {
            return;
        }
        Reports store = Reports.get(player.server);
        int open = countsFor(player, store, store.counts())[0];
        if (open > 0) {
            player.sendSystemMessage(Component.translatable(open == 1 ? "message.eden_ld.reports.open_one"
                            : "message.eden_ld.reports.open_many", open)
                    .withStyle(ChatFormatting.GOLD)
                    .append(" ")
                    .append(openButton()));
        }
    }

    private static Component openButton() {
        return openButton(OPEN_COMMAND);
    }

    /** [Open] on one report: the window opens on it ({@code /hub reports <id>}, {@link #pick}). */
    private static Component openButton(long id) {
        return openButton(OPEN_COMMAND + " " + id);
    }

    private static Component openButton(String command) {
        return Component.translatable("message.eden_ld.reports.open_button")
                .withStyle(ChatFormatting.AQUA, ChatFormatting.UNDERLINE)
                .withStyle(style -> style.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                Component.translatable("message.eden_ld.reports.open_hover"))));
    }

    /** "duels_ld:wager #1042", or the category alone. */
    private static String label(Report report) {
        return report.reference.isEmpty() ? report.category : report.category + " " + report.reference;
    }

    /** The player's name: online, else the server's profile cache, else the uuid. */
    static String name(MinecraftServer server, UUID player) {
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        if (online != null) {
            return online.getGameProfile().getName();
        }
        var cache = server.getProfileCache();
        return cache == null ? player.toString()
                : cache.get(player).map(com.mojang.authlib.GameProfile::getName).orElse(player.toString());
    }

    // ---------------------------------------------------------------- the conversation (1.3.93)

    /** Messages one report may hold; and the reporter's pause between their own messages. */
    static final int MAX_MESSAGES = 60;
    /**
     * Staff-only bookkeeping lines (promise, mail, punishment) one report keeps besides its {@link #MAX_MESSAGES}: they
     * don't count toward that cap (the reporter never sees them), and past this many the oldest is dropped.
     */
    static final int MAX_BOOKKEEPING = 40;
    private static final long PLAYER_PAUSE_MILLIS = 10_000;
    private static final Map<UUID, Long> LAST_PLAYER_MESSAGE = new ConcurrentHashMap<>();

    /** The reporter writes in their own open submission. Null when added, else why not. */
    @Nullable
    public static Component playerMessage(ServerPlayer player, long id, String text) {
        // eden_ld.report.submit covers replies too (review finding 31): with it taken away a player could still ping
        // every staff member from their open threads. Closing and reading stay allowed.
        if (!maySubmit(player)) {
            return Component.translatable("message.eden_ld.reports.not_allowed");
        }
        Reports store = Reports.get(player.server);
        Report report = store.byId(id);
        if (report == null || !report.reporter.equals(player.getUUID())) {
            return Component.translatable("message.eden_ld.reports.gone");
        }
        if (report.handled()) {
            return Component.translatable("message.eden_ld.reports.closed");
        }
        String body = ReportRules.clip(text, ReportRules.MAX_TEXT);
        if (body.isEmpty()) {
            return Component.translatable("message.eden_ld.reports.empty");
        }
        if (report.conversationSize() >= MAX_MESSAGES) {
            return Component.translatable("message.eden_ld.reports.thread_full");
        }
        long now = System.currentTimeMillis();
        Long last = LAST_PLAYER_MESSAGE.get(player.getUUID());
        if (last != null && now - last < PLAYER_PAUSE_MILLIS) {
            return Component.translatable("message.eden_ld.reports.slow_down");
        }
        LAST_PLAYER_MESSAGE.put(player.getUUID(), now);
        store.addMessage(report, new Report.Message(now, player.getGameProfile().getName(), Report.PLAYER, body));
        store.markRead(report, now);
        touched(store, report, player.getGameProfile().getName());
        Component line = Component.translatable("message.eden_ld.reports.player_reply", report.id, report.reporterName)
                .withStyle(ChatFormatting.GOLD).append(" ").append(openButton());
        // On-duty staff first (1.3.140); the report's assignee always hears about replies in their thread.
        boolean anyOnDuty = StaffDuty.anyOnDuty(player.server, report, false);
        for (ServerPlayer staff : player.server.getPlayerList().getPlayers()) {
            if (mayHandle(staff) && !party(staff, report) && (StaffDuty.notified(staff, anyOnDuty, false)
                    || (!report.assignee.isEmpty() && report.assignee.equals(staff.getGameProfile().getName())))) {
                staff.sendSystemMessage(line);
            }
        }
        changed.accept(report.reporter);
        return null;
    }

    /**
     * The reporter replaces the first text of their own submission (1.3.172, player idea #47), while
     * {@link Report#editableByReporter()}: new, not taken, no staff answer. The old text goes into the staff-only log
     * and an «edited» line into the conversation, so staff see that it changed. Staff aren't pinged. Null when saved,
     * else why not.
     */
    @Nullable
    public static Component playerEdit(ServerPlayer player, long id, String text) {
        if (!maySubmit(player)) {
            return Component.translatable("message.eden_ld.reports.not_allowed");
        }
        Reports store = Reports.get(player.server);
        Report report = store.byId(id);
        if (report == null || !report.reporter.equals(player.getUUID())) {
            return Component.translatable("message.eden_ld.reports.gone");
        }
        if (!report.editableByReporter()) {
            return Component.translatable("message.eden_ld.reports.edit_locked");
        }
        String body = ReportRules.clip(text, ReportRules.MAX_TEXT);
        if (body.isEmpty()) {
            return Component.translatable("message.eden_ld.reports.empty");
        }
        if (body.equals(report.text)) {
            return null;
        }
        if (report.conversationSize() >= MAX_MESSAGES) {
            return Component.translatable("message.eden_ld.reports.thread_full");
        }
        long now = System.currentTimeMillis();
        Long last = LAST_PLAYER_MESSAGE.get(player.getUUID());
        if (last != null && now - last < PLAYER_PAUSE_MILLIS) {
            return Component.translatable("message.eden_ld.reports.slow_down");
        }
        LAST_PLAYER_MESSAGE.put(player.getUUID(), now);
        String name = player.getGameProfile().getName();
        String old = report.text;
        store.editText(report, body, "Text before the edit at " + java.time.Instant.ofEpochMilli(now) + ": " + old, now);
        store.addMessage(report, new Report.Message(now, name, Report.SYSTEM, "edited"));
        store.markRead(report, now);
        touched(store, report, name);
        EdenLD.LOGGER.info("[Reports] {} edited their #{}", name, report.id);
        changed.accept(report.reporter);
        return null;
    }

    /** The reporter closes their own submission ("Питання вирішено"). Null when closed, else why not. */
    @Nullable
    public static Component playerClose(ServerPlayer player, long id) {
        Reports store = Reports.get(player.server);
        Report report = store.byId(id);
        if (report == null || !report.reporter.equals(player.getUUID())) {
            return Component.translatable("message.eden_ld.reports.gone");
        }
        if (report.handled()) {
            return null;
        }
        long now = System.currentTimeMillis();
        String name = player.getGameProfile().getName();
        store.addMessage(report, new Report.Message(now, name, Report.SYSTEM, "closed_by_player"));
        store.setStatus(report, Report.ACCEPTED, name, now);
        store.markRead(report, now);
        touched(store, report, name);
        EdenLD.LOGGER.info("[Reports] {} closed their #{}", name, report.id);
        changed.accept(report.reporter);
        return null;
    }

    /** The reporter opened the thread: staff replies so far are read. */
    public static void playerRead(ServerPlayer player, long id) {
        Reports store = Reports.get(player.server);
        Report report = store.byId(id);
        if (report != null && report.reporter.equals(player.getUUID()) && report.unreadForPlayer()) {
            store.markRead(report, System.currentTimeMillis());
            changed.accept(report.reporter);
        }
    }

    // ---------------------------------------------------------------- the reporter's side

    /** The player's own submissions, newest first: what their tab shows. */
    static List<Report> mine(MinecraftServer server, UUID player) {
        return Reports.get(server).byReporter(player, MINE);
    }

    /** Status and/or reply changed: stored, the reporter's tab follows, and they get mail. */
    private static void update(MinecraftServer server, Reports store, Report report, int status, @Nullable String reply,
                               @Nullable String note, String by) {
        long now = System.currentTimeMillis();
        boolean statusChanged = store.setStatus(report, status, by, now);
        boolean replyChanged = reply != null && store.setReply(report, reply);
        boolean noteChanged = note != null && !note.equals(report.note);
        if (note != null) {
            store.setNote(report, note);
        }
        if (statusChanged || replyChanged || noteChanged) {
            touched(store, report, by);
        }
        if (statusChanged || replyChanged) {
            EdenLD.LOGGER.info("[Reports] {} set #{} to status {}{}", by, report.id, report.status,
                    report.reply.isEmpty() ? "" : " (reply: " + report.reply + ")");
            net.ledok.eden_ld.hub.mail.MailHub.reportMail(report.reporter, report.id, report.status,
                    excerpt(report.text), report.reply);
            changed.accept(report.reporter);
        }
    }

    private static String excerpt(String text) {
        String line = text.replace('\n', ' ');
        return line.length() > 80 ? line.substring(0, 79) + "…" : line;
    }

    // ---------------------------------------------------------------- the Moderation window

    /**
     * The admin's view: {@code filter}, {@code kind} and {@code q} (the search), the counts ({@code open} to do,
     * {@code waiting} for staff, {@code mine} taken by this admin), {@code total} (matching), {@code rows} (newest
     * first, at most {@link #ROWS}), and the picked report's {@code detail} — kept shown after it leaves the filter
     * (just handled), so it can be changed again.
     * <p>
     * After an action on one report (1.3.137) the answer is {@code partial}: that report's {@code row} (and whether it
     * is still {@code in_view}) and {@code detail} with the counts, not every row again. {@code refused} names who
     * changed the report when the edit lock refused this admin's save (the window keeps their typed text);
     * {@code kept} says their message did nothing for another reason (thread full), with the same effect.
     */
    static CompoundTag data(ServerPlayer admin, MinecraftServer server) {
        UUID uuid = admin.getUUID();
        View view = VIEWS.getOrDefault(uuid, DEFAULT_VIEW);
        Long only = PARTIAL.remove(uuid);
        String refusedBy = REFUSED.remove(uuid);
        Reports store = Reports.get(server);
        String me = admin.getGameProfile().getName();
        List<Report> all = store.all();
        Report partial = only == null ? null : store.byId(only);
        if (hiddenFrom(admin, partial)) {
            partial = null;
        }
        ListTag rows = new ListTag();
        int total = 0;
        int open = 0;
        int waiting = 0;
        int mine = 0;
        Report first = null;
        // One pass (at most a few thousand reports, no I/O): the counts and the matching rows together.
        for (int i = all.size() - 1; i >= 0; i--) {
            Report report = all.get(i);
            if (hiddenFrom(admin, report)) {
                // A case about this staff member (audit M-9): not listed, not counted.
                continue;
            }
            if (!report.handled()) {
                open++;
                if (ReportRules.waiting(report)) {
                    waiting++;
                }
                if (ReportRules.matchesFilter(ReportRules.MINE, report, me)) {
                    mine++;
                }
            }
            if (!ReportRules.matches(view.filter(), view.kind(), view.query(), me, report)) {
                continue;
            }
            total++;
            if (first == null) {
                first = report;
            }
            if (partial == null && rows.size() < ROWS) {
                rows.add(row(report));
            }
        }
        CompoundTag tag = new CompoundTag();
        tag.putInt("filter", view.filter());
        tag.putInt("kind", view.kind());
        tag.putString("q", view.query());
        tag.putInt("open", open);
        tag.putInt("waiting", waiting);
        tag.putInt("mine", mine);
        tag.putInt("total", total);
        // The online staff line (1.3.140): names, on duty marked; vanished ones only for those who may see them.
        tag.put("staff_online", StaffDuty.onlineStaff(admin));
        if (refusedBy != null) {
            tag.putString("refused", refusedBy);
        }
        boolean kept = KEPT.remove(uuid);
        if (kept) {
            tag.putBoolean("kept", true);
        }
        long[] submit = SUBMIT.remove(uuid);
        if (submit != null) {
            tag.putInt("submit", (int) submit[0]);
            tag.putLong("submit_id", submit[1]);
            tag.putString("outcome", refusedBy != null ? "refused" : kept ? "kept" : "accepted");
        }
        if (partial != null) {
            tag.putBoolean("partial", true);
            tag.putBoolean("in_view", ReportRules.matches(view.filter(), view.kind(), view.query(), me, partial));
            tag.put("row", row(partial));
            tag.put("detail", withPreview(admin, store, partial,
                    detail(admin, server, store, partial, EdenPermissions.mayTeleport(admin))));
            return tag;
        }
        Report selected = view.selected() >= 0 ? store.byId(view.selected()) : null;
        if (selected == null || hiddenFrom(admin, selected)) {
            selected = first;
        }
        tag.put("rows", rows);
        if (selected != null) {
            tag.put("detail", withPreview(admin, store, selected,
                    detail(admin, server, store, selected, EdenPermissions.mayTeleport(admin))));
        }
        return tag;
    }

    /** The report this staff member looked up to merge {@code report} into, when it still can be ({@link #MERGE_PREVIEW}). */
    private static CompoundTag withPreview(ServerPlayer admin, Reports store, Report report, CompoundTag detail) {
        long[] preview = MERGE_PREVIEW.get(admin.getUUID());
        if (preview != null && preview[0] == report.id) {
            Report into = ReportRules.mergeRoot(store.byId(preview[1]), store::byId);
            if (into != null && !hiddenFrom(admin, into) && ReportRules.mergeRefusal(report, into) == null) {
                detail.put("merge_preview", candidate(report, into, "found"));
            }
        }
        return detail;
    }

    /**
     * An explicit «Open report» ({@code /hub reports <id>}): the staff member's view picks that report (filters and
     * search stay; the detail shows it even when the filter doesn't list it). The {@link #OPEN_TAB} tab that follows
     * names it, so the window opens on the case. False when there is no such report.
     */
    public static boolean pick(ServerPlayer admin, long id) {
        Report report = Reports.get(admin.server).byId(id);
        if (report == null || hiddenFrom(admin, report)) {
            return false;
        }
        View view = VIEWS.getOrDefault(admin.getUUID(), DEFAULT_VIEW);
        VIEWS.put(admin.getUUID(), new View(view.filter(), view.kind(), view.query(), id));
        return true;
    }

    /**
     * Staff to where the reporter (or a complaint's target) was when it was filed: the evidence's
     * "Reporter: name @ dimension x y z" / "Target: …" line.
     */
    @Nullable
    private static Component teleport(ServerPlayer admin, Report report, boolean target) {
        Position at = position(report, target ? "Target: " : "Reporter: ");
        var level = at == null ? null : admin.server.getLevel(net.minecraft.resources.ResourceKey.create(
                net.minecraft.core.registries.Registries.DIMENSION, at.dimension()));
        if (level == null) {
            return Component.translatable("message.eden_ld.reports.no_position");
        }
        // Audited before it happens (audit L-9): a teleport that throws is still on record.
        StaffAudit.record(admin, "tp.report", target ? report.target : report.reporter,
                "#" + report.id + " " + (target ? "target" : "reporter") + " @ " + at.dimension() + " "
                        + at.pos().getX() + " " + at.pos().getY() + " " + at.pos().getZ());
        admin.teleportTo(level, at.pos().getX() + 0.5, at.pos().getY(), at.pos().getZ() + 0.5, admin.getYRot(),
                admin.getXRot());
        EdenLD.LOGGER.info("[Reports] {} teleported to #{}'s {}", admin.getGameProfile().getName(), report.id,
                target ? "target" : "reporter");
        return null;
    }

    /** Where a report's evidence puts someone: the dimension and block. */
    private record Position(net.minecraft.resources.ResourceLocation dimension, net.minecraft.core.BlockPos pos) {
    }

    /**
     * The first evidence line {@code prefix} … " @ dimension x y z" ("Reporter: ", "Target: ") as a position; null when
     * there is none or it doesn't parse.
     */
    @Nullable
    private static Position position(Report report, String prefix) {
        for (String line : report.log) {
            if (!line.startsWith(prefix) || !line.contains(" @ ")) {
                continue;
            }
            String[] parts = line.substring(line.indexOf(" @ ") + 3).trim().split(" ");
            if (parts.length < 4) {
                return null;
            }
            net.minecraft.resources.ResourceLocation dimension = net.minecraft.resources.ResourceLocation.tryParse(parts[0]);
            try {
                return dimension == null ? null : new Position(dimension, new net.minecraft.core.BlockPos(
                        Integer.parseInt(parts[1]), Integer.parseInt(parts[2]), Integer.parseInt(parts[3])));
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

    /**
     * Who owns the land claim (Open Parties and Claims, 1.3.141) where the evidence puts the reporter or the target, as
     * it is now: {@code state} unclaimed / server / expired / owned, and for an owned one {@code name} and {@code party}.
     * Null without OPAC, without a position, or when OPAC's API doesn't answer (logged once). In-memory, server thread.
     */
    @Nullable
    private static CompoundTag claimAt(MinecraftServer server, Report report, String prefix) {
        if (!net.ledok.eden_ld.compat.opac.OpacCompat.LOADED) {
            return null;
        }
        Position at = position(report, prefix);
        if (at == null) {
            return null;
        }
        try {
            CompoundTag claim = net.ledok.eden_ld.compat.opac.OpacClaimOwner.at(server, at.dimension(), at.pos());
            if (claim.hasUUID("owner") && claim.getString("name").isEmpty()) {
                claim.putString("name", name(server, claim.getUUID("owner")));
            }
            return claim;
        } catch (RuntimeException | LinkageError e) {
            if (!claimLookupFailed) {
                claimLookupFailed = true;
                EdenLD.LOGGER.warn("[Reports] Open Parties and Claims claim lookup failed; cases show no land owner.", e);
            }
            return null;
        }
    }

    private static CompoundTag row(Report report) {
        CompoundTag row = new CompoundTag();
        row.putLong("id", report.id);
        row.putLong("time", report.time);
        row.putString("reporter", report.reporterName);
        row.putString("category", report.category);
        row.putString("reference", report.reference);
        row.putBoolean("handled", report.handled());
        row.putInt("status", report.status);
        row.putString("assignee", report.assignee);
        // The edit lock for «Close selected» (1.3.141): each ticked report goes with the rev it was listed at.
        row.putInt("rev", report.rev);
        if (report.merged()) {
            row.putLong("merged_into", report.mergedInto);
        }
        int state = ReportRules.state(report);
        // "waiting" (the ● mark) is the reporter's word last; "state" the pill (1.3.137).
        row.putBoolean("waiting", state == ReportRules.STATE_WAITING_STAFF);
        row.putInt("state", state);
        // The queue's ⏳ (1.3.139): an open promise, red once its day has passed.
        if (report.openPromise()) {
            row.putBoolean("promised", true);
            row.putBoolean("overdue", System.currentTimeMillis() > report.promise.due);
        }
        return row;
    }

    /** {@code teleport}: whether the viewer has {@link EdenPermissions#TELEPORT}; without it the TP buttons are hidden. */
    private static CompoundTag detail(ServerPlayer viewer, MinecraftServer server, Reports store, Report report,
                                      boolean teleport) {
        CompoundTag tag = row(report);
        tag.putUUID("reporter_uuid", report.reporter);
        tag.putString("text", report.text);
        ListTag log = new ListTag();
        report.log.forEach(line -> log.add(StringTag.valueOf(line)));
        tag.put("log", log);
        tag.putString("handled_by", report.handledBy);
        tag.putLong("handled_at", report.handledAt);
        tag.putString("note", report.note);
        tag.putString("reply", report.reply);
        tag.putString("target", report.targetName);
        // The complaint's player, so staff go from it to their page (1.3.137). Complaints filed before the uuid was
        // kept have only the name: found in the user cache (never Mojang, KnownPlayers) and kept from then on, but only
        // while nobody else can have taken that name since (NAME_TRUSTED_MILLIS). Older ones get no link: the window
        // shows the name alone rather than a page that may be someone else's.
        UUID target = report.target;
        if (target == null && !report.targetName.isEmpty()
                && System.currentTimeMillis() - report.time < NAME_TRUSTED_MILLIS) {
            var known = net.ledok.eden_ld.util.KnownPlayers.byName(server, report.targetName);
            if (known.isPresent()) {
                target = known.get().getId();
                store.backfillTarget(report, target);
            }
        }
        if (target != null) {
            tag.putUUID("target_uuid", target);
        }
        tag.putInt("rev", report.rev);
        tag.putString("changed_by", report.changedBy);
        // The reporter's language for reply templates (1.3.139): "en" or "uk" (uk when unknown).
        tag.putString("reporter_lang", reporterLanguage(server, report.reporter));
        tag.putInt("payload", report.payload.length());
        tag.putBoolean("editor", EDITORS.containsKey(report.category));
        ListTag messages = new ListTag();
        // Before 1.3.93 a report had one note and one reply: shown as the thread's first messages.
        if (!report.note.isEmpty()) {
            messages.add(message(new Report.Message(report.handledAt, report.handledBy, Report.NOTE, report.note)));
        }
        if (!report.reply.isEmpty()) {
            messages.add(message(new Report.Message(report.handledAt, report.handledBy, Report.STAFF, report.reply)));
        }
        report.messages.forEach(message -> messages.add(message(message)));
        tag.put("messages", messages);
        // Staff without the teleport node (1.3.138) see no TP buttons: the window offers a button only for a position
        // it has. The server refuses the action anyway ("tp" in act).
        tag.putBoolean("has_reporter_pos", teleport && hasPosition(report, "Reporter: "));
        tag.putBoolean("has_target_pos", teleport && hasPosition(report, "Target: "));
        tag.putBoolean("may_tp", teleport);
        // Who owns the land there now (OPAC, 1.3.141): beside the reporter's and the target's rows.
        CompoundTag reporterClaim = claimAt(server, report, "Reporter: ");
        if (reporterClaim != null) {
            tag.put("claim_reporter", reporterClaim);
        }
        CompoundTag targetClaim = claimAt(server, report, "Target: ");
        if (targetClaim != null) {
            tag.put("claim_target", targetClaim);
        }
        // Duplicates (1.3.141): what this one was merged into, what was merged here, and open reports about the same
        // people to merge it into.
        if (report.merged()) {
            tag.putLong("merged_into", report.mergedInto);
        }
        if (!report.mergedFrom.isEmpty()) {
            tag.putLongArray("merged_from", report.mergedFrom.stream().mapToLong(Long::longValue).toArray());
        }
        ListTag candidates = new ListTag();
        for (Report other : ReportRules.mergeCandidates(store.all(), report)) {
            // Not a case about the viewer (audit M-9): a candidate names its target and reporter.
            if (!hiddenFrom(viewer, other) && ReportRules.mergeRefusal(report, other) == null) {
                candidates.add(candidate(report, other, ReportRules.sameTarget(report, other)));
            }
        }
        if (!candidates.isEmpty()) {
            tag.put("merge_candidates", candidates);
        }
        if (report.promise != null) {
            Report.Promise promise = report.promise;
            CompoundTag p = new CompoundTag();
            p.putString("text", promise.text);
            p.putLong("due", promise.due);
            p.putString("by", promise.byName);
            p.putLong("set_at", promise.setAt);
            p.putLong("mail_id", promise.mailId);
            p.putBoolean("done", promise.done);
            p.putLong("done_at", promise.doneAt);
            tag.put("promise", p);
        }
        if (!report.mails.isEmpty()) {
            ListTag mails = new ListTag();
            for (Report.LinkedMail mail : report.mails) {
                CompoundTag m = new CompoundTag();
                m.putLong("id", mail.id);
                m.putLong("sent_at", mail.sentAt);
                m.putString("by", mail.by);
                m.putBoolean("read", mail.read);
                m.putBoolean("claimed", mail.claimed);
                m.putBoolean("gone", mail.gone);
                mails.add(m);
            }
            tag.put("mails", mails);
            // The case shows the mail's state as Economy_LD last told it; ask again (off-thread, at most every 30 s).
            checkMails(server, report);
        }
        return tag;
    }

    /** A report to merge {@code report} into, as the case lists it: {@code same} is "target", "reporter" or "found". */
    private static CompoundTag candidate(Report report, Report other, @Nullable String same) {
        CompoundTag tag = new CompoundTag();
        tag.putLong("id", other.id);
        tag.putLong("time", other.time);
        tag.putString("category", other.category);
        tag.putString("reference", other.reference);
        tag.putString("reporter", other.reporterName);
        tag.putString("target", other.targetName);
        tag.putInt("rev", other.rev);
        tag.putString("same", same == null ? "found" : same);
        return tag;
    }

    /**
     * "en" when the reporter reads English (their hub language, else, while online, their client's), else "uk": the
     * language a reply template's text is picked in (1.3.139). From memory only.
     */
    private static String reporterLanguage(MinecraftServer server, UUID reporter) {
        ServerPlayer online = server.getPlayerList().getPlayer(reporter);
        String code = online != null ? net.ledok.eden_ld.hub.lang.ServerLang.locale(online)
                : net.ledok.eden_ld.hub.HubSettings.hubLanguage(server, reporter);
        return code.toLowerCase(java.util.Locale.ROOT).startsWith("en") ? "en" : "uk";
    }

    /** Whether report {@code id} exists (a punishment's "#128"). */
    public static boolean exists(MinecraftServer server, long id) {
        return Reports.get(server).byId(id) != null;
    }

    /**
     * The report a punishment of {@code punished} may name ({@code PunishStaff}'s client-sent {@code ref}): {@code id}
     * when the admin may handle reports and the report is about that player (its target) or by them (its reporter),
     * else -1 — so a punish form can't write into, or bump the edit lock of, an unrelated case.
     */
    public static long refFor(ServerPlayer admin, long id, UUID punished) {
        if (id <= 0 || !mayHandle(admin)) {
            return -1;
        }
        Report report = Reports.get(admin.server).byId(id);
        return report != null && !hiddenFrom(admin, report)
                && (punished.equals(report.target) || punished.equals(report.reporter)) ? id : -1;
    }

    /**
     * A punishment issued or changed from report {@code id}'s player page (1.3.139, {@code PunishStaff}): a system line
     * in its thread, {@code punish_issued|tempmute|Bob|1h} or {@code punish_changed|…} — staff only, like the promise
     * and mail lines. The punishment itself is audited by PunishStaff. Nothing when the report is gone or its thread
     * full.
     */
    public static void punishLine(ServerPlayer admin, long id, String line) {
        punishLine(admin.server, admin.getGameProfile().getName(), id, line);
    }

    /** {@link #punishLine(ServerPlayer, long, String)} by name: the admin may have left (a Change verified later). */
    public static void punishLine(MinecraftServer server, String name, long id, String line) {
        Reports store = Reports.get(server);
        Report report = store.byId(id);
        if (report == null) {
            return;
        }
        store.addBookkeeping(report, new Report.Message(System.currentTimeMillis(), name, Report.SYSTEM, line),
                MAX_BOOKKEEPING);
        touched(store, report, name);
    }

    private static CompoundTag message(Report.Message message) {
        CompoundTag tag = new CompoundTag();
        tag.putLong("time", message.time());
        tag.putString("author", message.author());
        tag.putInt("role", message.role());
        tag.putString("text", message.text());
        return tag;
    }

    private static boolean hasPosition(Report report, String prefix) {
        for (String line : report.log) {
            if (line.startsWith(prefix) && line.contains(" @ ")) {
                return true;
            }
        }
        return false;
    }

    /** Actions that change a report, so the edit lock ({@code rev}) applies; a staff-only note never overwrites. */
    private static boolean locked(String action, CompoundTag args) {
        return switch (action) {
            case "save", "assign", "handle", "reopen", "note", "promise", "promise_done", "promise_remove", "merge" -> true;
            case "message" -> !args.getBoolean("note") || args.contains("status");
            default -> false;
        };
    }

    /**
     * {@code view} ({@code filter}, {@code kind}, {@code q} and/or {@code id}: what the admin looks at — no notice);
     * {@code save} ({@code status}, {@code reply}, {@code note}); {@code message} (a reply or a staff note; with
     * {@code status}, «Send and save»: the reply and the status in one step and one mail); {@code assign};
     * {@code tp}; the older {@code handle} / {@code reopen} / {@code note}; {@code editor} (the suggestion's review
     * screen); since 1.3.141 {@code merge_lookup} ({@code into}), {@code merge} ({@code into}, {@code into_rev}) and
     * {@code bulk_close} ({@code ids}, {@code revs}, {@code status}, {@code reply}; no {@code id}). Changes carry the {@code rev} they were made on (the edit lock). Null when there's nothing to say.
     */
    @Nullable
    static Component act(ServerPlayer admin, String action, CompoundTag args) {
        UUID uuid = admin.getUUID();
        View view = VIEWS.getOrDefault(uuid, DEFAULT_VIEW);
        if (action.equals("view")) {
            int filter = args.contains("filter")
                    ? Math.max(FIRST_FILTER, Math.min(LAST_FILTER, args.getInt("filter"))) : view.filter();
            int kind = args.contains("kind") ? Math.max(ANY_KIND, Math.min(KIND_MODS, args.getInt("kind"))) : view.kind();
            String query = args.contains("q") ? ReportRules.query(args.getString("q")) : view.query();
            // Another filter or search starts from its newest report.
            boolean refiltered = filter != view.filter() || kind != view.kind() || !query.equals(view.query());
            long selected = args.contains("id") ? args.getLong("id") : refiltered ? -1 : view.selected();
            VIEWS.put(uuid, new View(filter, kind, query, selected));
            if (!refiltered && args.contains("id")) {
                // Only another pick: its detail, not the list again.
                PARTIAL.put(uuid, selected);
            }
            return null;
        }
        if (action.equals("bulk_close")) {
            // Many reports at once (1.3.141): the answer is the whole view again, the pick unchanged.
            return bulkClose(admin, args);
        }
        Reports store = Reports.get(admin.server);
        Report report = store.byId(args.getLong("id"));
        // A case about this staff member is refused as if it didn't exist (audit M-9), without the override node.
        if (report == null || hiddenFrom(admin, report)) {
            return Component.translatable("message.eden_ld.reports.gone");
        }
        VIEWS.put(uuid, new View(view.filter(), view.kind(), view.query(), report.id));
        PARTIAL.put(uuid, report.id);
        if (action.equals("message") && args.contains("submit", Tag.TAG_INT)) {
            SUBMIT.put(uuid, new long[]{args.getInt("submit"), report.id});
        }
        String name = admin.getGameProfile().getName();
        String by = locked(action, args) ? ReportRules.staleBy(report, args.contains("rev"), args.getInt("rev"), name) : null;
        if (by != null) {
            // Someone else changed it since this admin loaded it: nothing is saved; the answer is the fresh report.
            REFUSED.put(uuid, by);
            EdenLD.LOGGER.info("[Reports] {}'s {} on #{} was refused: changed by {} first", name, action, report.id, by);
            AdminTools.notice(admin, Component.translatableWithFallback("message.eden_ld.reports.stale",
                    "#%s was changed by %s: reloaded. Check it and try again.", report.id, by), false);
            return null;
        }
        // Fields the client didn't send stay as they are (1.3.93's Save sends only the status).
        // Each change below is audited before it is made and before any mail goes out (audit L-9), so a failure halfway
        // never leaves a change or a mail without its staff log line.
        String note = args.contains("note") && !action.equals("message")
                ? ReportRules.clip(args.getString("note"), ReportRules.MAX_NOTE) : null;
        return switch (action) {
            case "save" -> {
                String reply = args.contains("reply") ? ReportRules.clip(args.getString("reply"), ReportRules.MAX_REPLY) : null;
                int status = args.contains("status") ? args.getInt("status") : report.status;
                StaffAudit.record(admin, "report.save", report.reporter, "#" + report.id + " status "
                        + Report.validStatus(status) + (reply == null || reply.isEmpty() ? "" : " reply: " + reply));
                update(admin.server, store, report, status, reply, note, name);
                yield Component.translatable("message.eden_ld.reports.saved", report.id);
            }
            case "message" -> message(admin, store, report, args, name);
            case "merge_lookup" -> mergeLookup(admin, store, report, args.getLong("into"));
            case "merge" -> merge(admin, store, report, args, name);
            case "promise" -> promise(admin, store, report, args, name);
            case "promise_done" -> {
                if (!report.openPromise()) {
                    yield Component.translatable("message.eden_ld.reports.no_promise");
                }
                StaffAudit.record(admin, "report.promise.done", report.reporter, "#" + report.id + ": " + report.promise.text);
                long now = System.currentTimeMillis();
                store.promiseDone(report, now);
                store.addBookkeeping(report, new Report.Message(now, name, Report.SYSTEM, "promise_done"), MAX_BOOKKEEPING);
                touched(store, report, name);
                yield null;
            }
            case "promise_remove" -> {
                if (report.promise == null) {
                    yield Component.translatable("message.eden_ld.reports.no_promise");
                }
                StaffAudit.record(admin, "report.promise.remove", report.reporter, "#" + report.id + ": "
                        + report.promise.text);
                long now = System.currentTimeMillis();
                store.setPromise(report, null);
                store.addBookkeeping(report, new Report.Message(now, name, Report.SYSTEM, "promise_removed"),
                        MAX_BOOKKEEPING);
                touched(store, report, name);
                yield null;
            }
            // «Нагородити» (1.3.139): the window started a mail draft to the reporter; sent, it is linked here.
            case "reward" -> {
                if (!net.ledok.eden_ld.hub.mail.MailStaff.linkDraft(admin, args.getLong("draft"), report.id)) {
                    yield Component.translatable("message.eden_ld.moderation.not_allowed");
                }
                StaffAudit.record(admin, "report.reward", report.reporter, "#" + report.id + " draft " + args.getLong("draft"));
                yield null;
            }
            case "assign" -> {
                String assignee = report.assignee.equals(name) ? "" : name;
                StaffAudit.record(admin, assignee.isEmpty() ? "report.unassign" : "report.assign", report.reporter,
                        "#" + report.id);
                store.setAssignee(report, assignee);
                touched(store, report, name);
                yield null;
            }
            // Its own node since 1.3.138 (plan 2a decision 4), checked here: the Reports node alone no longer teleports.
            case "tp" -> EdenPermissions.mayTeleport(admin) ? teleport(admin, report, args.getBoolean("target"))
                    : Component.translatable("message.eden_ld.moderation.not_allowed");
            case "handle" -> {
                StaffAudit.record(admin, "report.handle", report.reporter, "#" + report.id);
                update(admin.server, store, report, Report.ACCEPTED, null, note, name);
                yield Component.translatable("message.eden_ld.reports.handled", report.id);
            }
            case "reopen" -> {
                StaffAudit.record(admin, "report.reopen", report.reporter, "#" + report.id);
                update(admin.server, store, report, Report.REVIEWING, null, note, name);
                yield Component.translatable("message.eden_ld.reports.reopened", report.id);
            }
            case "editor" -> {
                Editor editor = EDITORS.get(report.category);
                if (editor == null) {
                    yield Component.translatable("message.eden_ld.reports.no_editor", report.category);
                }
                try {
                    editor.open(admin, report.id, report.reporter, report.reporterName, report.reference, report.text,
                            report.payload);
                    StaffAudit.record(admin, "report.editor", report.reporter, "#" + report.id + " " + report.category);
                } catch (RuntimeException e) {
                    EdenLD.LOGGER.error("[Reports] The editor for {} failed on #{}", report.category, report.id, e);
                    yield Component.translatable("message.eden_ld.reports.editor_failed", report.category);
                }
                yield null;
            }
            default -> {
                if (note != null && !note.equals(report.note)) {
                    StaffAudit.record(admin, "report.note", report.reporter, "#" + report.id + ": " + note);
                    store.setNote(report, note);
                    touched(store, report, name);
                }
                yield Component.translatable("message.eden_ld.reports.note_saved", report.id);
            }
        };
    }

    /**
     * A reply to the player (mailed) or a staff-only note. With {@code status} («Send and save», 1.3.137) the status
     * changes in the same step, and the reporter gets one mail (the status's, with the reply) instead of two. A reply
     * without a status takes a new report under review, as before.
     */
    @Nullable
    private static Component message(ServerPlayer admin, Reports store, Report report, CompoundTag args, String name) {
        String text = ReportRules.clip(args.getString("text"), ReportRules.MAX_REPLY);
        boolean noteOnly = args.getBoolean("note");
        boolean withStatus = args.contains("status");
        if (text.isEmpty()) {
            if (withStatus) {
                // Send and save with nothing typed: just the status, as Save.
                StaffAudit.record(admin, "report.save", report.reporter, "#" + report.id + " status "
                        + Report.validStatus(args.getInt("status")));
                update(admin.server, store, report, args.getInt("status"), null, null, name);
                return Component.translatable("message.eden_ld.reports.saved", report.id);
            }
            KEPT.add(admin.getUUID());
            return Component.translatable("message.eden_ld.reports.empty");
        }
        if (report.conversationSize() >= MAX_MESSAGES) {
            KEPT.add(admin.getUUID());
            return Component.translatable("message.eden_ld.reports.thread_full");
        }
        long now = System.currentTimeMillis();
        if (noteOnly) {
            StaffAudit.record(admin, "report.note", report.reporter, "#" + report.id
                    + (withStatus ? " status " + Report.validStatus(args.getInt("status")) : "") + ": " + text);
        }
        store.addMessage(report, new Report.Message(now, name, noteOnly ? Report.NOTE : Report.STAFF, text));
        if (noteOnly) {
            if (withStatus && store.setStatus(report, args.getInt("status"), name, now)) {
                mailStatus(report, "");
            }
            touched(store, report, name);
            return withStatus ? Component.translatable("message.eden_ld.reports.saved", report.id) : null;
        }
        int status = withStatus ? args.getInt("status") : report.status == Report.NEW ? Report.REVIEWING : report.status;
        boolean statusChanged = store.setStatus(report, status, name, now);
        // Before the mail (audit L-9); the message and status are in memory only so far.
        StaffAudit.record(admin, "report.reply", report.reporter, "#" + report.id
                + (statusChanged ? " status " + report.status : "") + ": " + text);
        touched(store, report, name);
        EdenLD.LOGGER.info("[Reports] {} replied to #{}{}: {}", name, report.id,
                statusChanged ? " (status " + report.status + ")" : "", text);
        if (statusChanged && withStatus) {
            mailStatus(report, text);
        } else {
            net.ledok.eden_ld.hub.mail.MailHub.reportReplyMail(report.reporter, report.id, excerpt(report.text), text);
        }
        changed.accept(report.reporter);
        return withStatus ? Component.translatable("message.eden_ld.reports.saved", report.id) : null;
    }

    // ---------------------------------------------------------------- duplicates and bulk close (1.3.141)

    /** Why {@code from} can't go into {@code into}: {@link ReportRules#mergeRefusal}'s key as a notice. */
    private static Component mergeRefused(String why, Report from, @Nullable Report into, long typed) {
        return switch (why) {
            case "merge_source_closed", "merge_promise" -> Component.translatable("message.eden_ld.reports." + why, from.id);
            case "merge_closed" -> Component.translatable("message.eden_ld.reports." + why, into == null ? typed : into.id);
            case "merge_full" -> Component.translatable("message.eden_ld.reports." + why, into == null ? typed : into.id,
                    Report.MAX_MERGED);
            default -> Component.translatable("message.eden_ld.reports." + why);
        };
    }

    /**
     * «Find #id» in the merge picker: report {@code typed}, followed to its {@link ReportRules#mergeRoot root} when it
     * was merged itself, is offered in the case ({@code merge_preview}) when {@code report} can go into it.
     */
    @Nullable
    private static Component mergeLookup(ServerPlayer admin, Reports store, Report report, long typed) {
        MERGE_PREVIEW.remove(admin.getUUID());
        Report found = store.byId(typed);
        Report into = found == null ? null : ReportRules.mergeRoot(found, store::byId);
        if (hiddenFrom(admin, into)) {
            into = null;
        }
        String why = ReportRules.mergeRefusal(report, into);
        if (why != null) {
            return mergeRefused(why, report, into, typed);
        }
        MERGE_PREVIEW.put(admin.getUUID(), new long[]{report.id, into.id});
        return into.id != typed ? Component.translatable("message.eden_ld.reports.merge_followed", typed, into.id) : null;
    }

    /**
     * Merges {@code report} (a duplicate) into {@code into} (1.3.141): it closes as accepted and "merged into #N", its
     * text and evidence are copied into #N's thread as a staff-only block, both list each other, and its reporter gets a
     * neutral line and mail (never the other report's number or reporter). The edit lock applies to both: {@code rev}
     * (checked in {@link #act}) and {@code into_rev}. A report that was merged itself is followed to the report it went
     * into ({@link ReportRules#mergeRoot}); closed ones, itself, and one with an open promise are refused. The answer is
     * the whole view, on #N.
     */
    @Nullable
    private static Component merge(ServerPlayer admin, Reports store, Report report, CompoundTag args, String name) {
        long typed = args.getLong("into");
        Report found = store.byId(typed);
        Report into = found == null ? null : ReportRules.mergeRoot(found, store::byId);
        if (hiddenFrom(admin, into)) {
            into = null;
        }
        String why = ReportRules.mergeRefusal(report, into);
        if (why != null) {
            return mergeRefused(why, report, into, typed);
        }
        // The window offers only reports it was sent with their rev (candidates, the looked-up one): a merge without one
        // never saw #N, and one made on an older rev of it is refused like any stale save.
        String by = into.id != typed || !args.contains("into_rev") ? "?"
                : ReportRules.staleBy(into, true, args.getInt("into_rev"), name);
        if (by != null) {
            EdenLD.LOGGER.info("[Reports] {}'s merge of #{} into #{} was refused: #{} changed by {} first", name, report.id,
                    into.id, into.id, by);
            return Component.translatableWithFallback("message.eden_ld.reports.stale",
                    "#%s was changed by %s: reloaded. Check it and try again.", into.id, by);
        }
        StaffAudit.record(admin, "report.merge", report.reporter, "#" + report.id + " into #" + into.id);
        long now = System.currentTimeMillis();
        // The merged one: the reporter's neutral line, staff's link, closed.
        store.addMessage(report, new Report.Message(now, name, Report.SYSTEM, "merged"));
        store.addBookkeeping(report, new Report.Message(now, name, Report.SYSTEM, "merge_into|" + into.id),
                MAX_BOOKKEEPING);
        store.setStatus(report, Report.ACCEPTED, name, now);
        store.linkMerge(report, into);
        touched(store, report, name);
        // The one it went into: the merged report's words, for staff.
        store.addMergeBlock(into, report.id,
                new Report.Message(now, name, Report.SYSTEM, ReportRules.mergeBlock(report)));
        touched(store, into, name);
        MERGE_PREVIEW.remove(admin.getUUID());
        // The whole view, on #N (both rows changed).
        UUID uuid = admin.getUUID();
        PARTIAL.remove(uuid);
        View view = VIEWS.getOrDefault(uuid, DEFAULT_VIEW);
        VIEWS.put(uuid, new View(view.filter(), view.kind(), view.query(), into.id));
        EdenLD.LOGGER.info("[Reports] {} merged #{} into #{}", name, report.id, into.id);
        net.ledok.eden_ld.hub.mail.MailHub.reportMergedMail(report.reporter, report.id, excerpt(report.text));
        changed.accept(report.reporter);
        return Component.translatable("message.eden_ld.reports.merged", report.id, into.id);
    }

    /**
     * «Close selected» (1.3.141): {@code ids} with the {@code revs} they were listed at (at most
     * {@link ReportRules#MAX_BULK}), {@code status} accepted or rejected, and an optional public {@code reply} sent to
     * each. Each report is closed on its own, as «Send and save» would (the reply in its thread, one mail); one that is
     * gone, already closed or changed since it was listed (the edit lock) is skipped. One audit entry names them all.
     */
    private static Component bulkClose(ServerPlayer admin, CompoundTag args) {
        long[] ids = args.getLongArray("ids");
        int[] revs = args.getIntArray("revs");
        int status = args.getInt("status");
        if (ids.length == 0) {
            return Component.translatable("message.eden_ld.reports.bulk_empty");
        }
        if (ids.length > ReportRules.MAX_BULK) {
            return Component.translatable("message.eden_ld.reports.bulk_limit", ReportRules.MAX_BULK);
        }
        if (status != Report.ACCEPTED && status != Report.REJECTED) {
            return Component.translatable("message.eden_ld.moderation.not_allowed");
        }
        String reply = ReportRules.clip(args.getString("reply"), ReportRules.MAX_REPLY);
        String name = admin.getGameProfile().getName();
        Reports store = Reports.get(admin.server);
        long now = System.currentTimeMillis();
        List<Long> closed = new ArrayList<>();
        List<Long> skipped = new ArrayList<>();
        List<Long> promised = new ArrayList<>();
        java.util.Set<Long> seen = new java.util.HashSet<>();
        for (int i = 0; i < ids.length; i++) {
            if (!seen.add(ids[i])) {
                continue;
            }
            Report report = store.byId(ids[i]);
            if (report == null || report.handled() || hiddenFrom(admin, report) || i >= revs.length
                    || ReportRules.staleBy(report, true, revs[i], name) != null) {
                skipped.add(ids[i]);
                continue;
            }
            if (report.openPromise()) {
                // As merge refuses: a promise to this reporter would be left open on a closed report.
                promised.add(report.id);
                continue;
            }
            // Per report too, with its reporter, so their player page and the Staff log by player show it; before the
            // change and its mail (audit L-9).
            StaffAudit.record(admin, "report.bulk_close", report.reporter, "#" + report.id + " status " + status
                    + (reply.isEmpty() ? "" : ": " + reply));
            if (!reply.isEmpty()) {
                store.addMessage(report, new Report.Message(now, name, Report.STAFF, reply));
            }
            store.setStatus(report, status, name, now);
            touched(store, report, name);
            mailStatus(report, reply);
            closed.add(report.id);
        }
        EdenLD.LOGGER.info("[Reports] {} closed {} reports as status {} (skipped {}, promised {}){}", name, closed, status,
                skipped, promised, reply.isEmpty() ? "" : ": " + reply);
        StaffAudit.record(admin, "report.bulk_close", null, "status " + status + " closed " + ids(closed)
                + (skipped.isEmpty() ? "" : " skipped " + ids(skipped))
                + (promised.isEmpty() ? "" : " promised " + ids(promised)) + (reply.isEmpty() ? "" : " reply: " + reply));
        Component done = Component.translatable("message.eden_ld.reports.bulk_done", closed.size(), skipped.size());
        return promised.isEmpty() ? done : Component.empty().append(done).append(" ")
                .append(Component.translatable("message.eden_ld.reports.bulk_promised", ids(promised)));
    }

    /** "#1, #2, #3", or "-" for none. */
    private static String ids(List<Long> ids) {
        if (ids.isEmpty()) {
            return "-";
        }
        StringBuilder out = new StringBuilder();
        for (long id : ids) {
            out.append(out.isEmpty() ? "#" : ", #").append(id);
        }
        return out.toString();
    }

    // ---------------------------------------------------------------- promises and linked mail (1.3.139)

    /**
     * Sets or edits the promise: {@code text} (may be empty: just the date) and {@code due} (epoch millis, the end of
     * the promised day as the staff member's client counts it). Editing an open promise keeps who made it and its
     * mail; a kept one is replaced by a new one.
     */
    @Nullable
    private static Component promise(ServerPlayer admin, Reports store, Report report, CompoundTag args, String name) {
        String text = ReportRules.clip(args.getString("text"), MAX_PROMISE);
        long due = args.getLong("due");
        long now = System.currentTimeMillis();
        if (due < now - 24 * 3_600_000L || due > now + MAX_PROMISE_AHEAD_MILLIS) {
            return Component.translatable("message.eden_ld.reports.promise_bad_date");
        }
        boolean edit = report.openPromise();
        if (edit && report.promise.text.equals(text) && report.promise.due == due) {
            return null;
        }
        StaffAudit.record(admin, edit ? "report.promise.edit" : "report.promise.set", report.reporter, "#" + report.id
                + " due " + java.time.Instant.ofEpochMilli(due) + (text.isEmpty() ? "" : ": " + text));
        if (edit) {
            Report.Promise promise = report.promise;
            promise.text = text;
            promise.due = due;
            store.setPromise(report, promise);
        } else {
            store.setPromise(report, new Report.Promise(text, due, admin.getUUID(), name, now));
        }
        store.addBookkeeping(report, new Report.Message(now, name, Report.SYSTEM,
                (edit ? "promise_edited|" : "promise_set|") + due), MAX_BOOKKEEPING);
        touched(store, report, name);
        return null;
    }

    /**
     * A staff mail drafted from {@code reportId}'s «Нагородити» was sent ({@code MailStaff}): listed on the case, a
     * system line in the thread, and an open promise without a mail takes it (its claim then keeps the promise). Only
     * when the reporter is among the recipients: a draft readdressed to someone else isn't the report's reward.
     */
    public static void mailSent(ServerPlayer admin, long reportId, long mailId, boolean all, java.util.Set<UUID> players) {
        Reports store = Reports.get(admin.server);
        Report report = store.byId(reportId);
        if (report == null) {
            return;
        }
        if (!all && !players.contains(report.reporter)) {
            EdenLD.LOGGER.info("[Reports] Mail #{} from #{}'s reward went to others, not linked", mailId, report.id);
            return;
        }
        long now = System.currentTimeMillis();
        String name = admin.getGameProfile().getName();
        boolean promised = report.openPromise() && report.promise.mailId == 0;
        StaffAudit.record(admin, "report.mail", report.reporter, "#" + report.id + " mail #" + mailId
                + (promised ? " (keeps the promise)" : ""));
        store.addMail(report, new Report.LinkedMail(mailId, now, name));
        store.addBookkeeping(report, new Report.Message(now, name, Report.SYSTEM, "mail_sent|" + mailId), MAX_BOOKKEEPING);
        if (promised) {
            store.addBookkeeping(report, new Report.Message(now, name, Report.SYSTEM, "promise_linked|" + mailId),
                    MAX_BOOKKEEPING);
        }
        touched(store, report, name);
        EdenLD.LOGGER.info("[Reports] {} sent mail #{} for #{}", name, mailId, report.id);
    }

    /**
     * The reporter opened or claimed mail (MailHub): when any of their reports has a linked mail not claimed yet, its
     * state is asked of Economy_LD (off-thread) — a claimed promise mail keeps the promise.
     */
    public static void mailTouched(MinecraftServer server, UUID reporter) {
        mailTouched(server, reporter, false);
    }

    /**
     * The reporter claimed mail in the hub: asked at once, past the {@link #MAIL_TOUCH_MILLIS} pause (one per click
     * already). A held-back look could come after the reporter deleted the claimed mail, which then reads as gone and
     * the promise would never be kept.
     */
    public static void mailClaimed(MinecraftServer server, UUID reporter) {
        mailTouched(server, reporter, true);
    }

    private static void mailTouched(MinecraftServer server, UUID reporter, boolean claimed) {
        long now = System.currentTimeMillis();
        Long last = MAIL_TOUCHED.get(reporter);
        if (!claimed && last != null && now - last < MAIL_TOUCH_MILLIS) {
            MAIL_TOUCH_DUE.add(reporter);
            return;
        }
        MAIL_TOUCHED.put(reporter, now);
        List<Long> ids = new ArrayList<>();
        for (Report report : Reports.get(server).byReporter(reporter, MINE)) {
            if (unsettled(report)) {
                ids.add(report.id);
            }
        }
        if (!ids.isEmpty()) {
            refreshMails(server, reporter, ids);
        }
    }

    /** Mail touches held back by {@link #MAIL_TOUCH_MILLIS}, run once their pause is over. */
    private static void mailTouchesDue(MinecraftServer server) {
        if (MAIL_TOUCH_DUE.isEmpty()) {
            return;
        }
        long now = System.currentTimeMillis();
        for (UUID reporter : List.copyOf(MAIL_TOUCH_DUE)) {
            Long last = MAIL_TOUCHED.get(reporter);
            if (last == null || now - last >= MAIL_TOUCH_MILLIS) {
                MAIL_TOUCH_DUE.remove(reporter);
                mailTouched(server, reporter);
            }
        }
    }

    /** A case shown to staff: its unsettled mail is asked about, at most every {@link #MAIL_CHECK_MILLIS}. */
    private static void checkMails(MinecraftServer server, Report report) {
        if (!unsettled(report)) {
            return;
        }
        long now = System.currentTimeMillis();
        Long last = MAIL_CHECKED.get(report.id);
        if (last != null && now - last < MAIL_CHECK_MILLIS) {
            return;
        }
        MAIL_CHECKED.put(report.id, now);
        refreshMails(server, report.reporter, List.of(report.id));
    }

    /** Has a linked mail whose state can still change (not claimed, still in the mailbox). */
    private static boolean unsettled(Report report) {
        for (Report.LinkedMail mail : report.mails) {
            if (!mail.claimed && !mail.gone) {
                return true;
            }
        }
        return false;
    }

    /** Asks the reporter's mailbox (MailHub, off-thread) and stores what changed; the answer runs on the server thread. */
    private static void refreshMails(MinecraftServer server, UUID reporter, List<Long> ids) {
        net.ledok.eden_ld.hub.mail.MailHub.mailStates(server, reporter, states -> {
            Reports store = Reports.get(server);
            long now = System.currentTimeMillis();
            for (long id : ids) {
                Report report = store.byId(id);
                if (report == null) {
                    continue;
                }
                boolean changed = false;
                List<Long> claimed = new ArrayList<>();
                for (Report.LinkedMail mail : report.mails) {
                    if (mail.claimed || mail.gone) {
                        continue;
                    }
                    boolean[] state = states.get(mail.id);
                    if (state == null) {
                        mail.gone = true;
                        changed = true;
                        continue;
                    }
                    if (state[0] && !mail.read) {
                        mail.read = true;
                        changed = true;
                    }
                    if (state[1]) {
                        mail.claimed = true;
                        mail.read = true;
                        changed = true;
                        claimed.add(mail.id);
                    }
                }
                if (!changed) {
                    continue;
                }
                store.mailsChanged();
                if (report.openPromise() && report.promise.mailId != 0 && claimed.contains(report.promise.mailId)) {
                    // The reporter took the promised reward: the promise is kept.
                    store.promiseDone(report, now);
                    store.addBookkeeping(report, new Report.Message(now, "", Report.SYSTEM,
                            "promise_done_auto|" + report.promise.mailId), MAX_BOOKKEEPING);
                    touched(store, report, "");
                    EdenLD.LOGGER.info("[Reports] #{}'s promise kept: mail #{} claimed", report.id, report.promise.mailId);
                } else {
                    // Only what Economy_LD said changed: no edit lock step, but staff see it.
                    dirty(report.id, "");
                }
            }
        });
    }

    /** The reporter's mail for a new status ({@code reply}: what staff wrote with it, or ""). */
    private static void mailStatus(Report report, String reply) {
        net.ledok.eden_ld.hub.mail.MailHub.reportMail(report.reporter, report.id, report.status, excerpt(report.text), reply);
        changed.accept(report.reporter);
    }
}
