package net.ledok.eden_ld.hub.moderation;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.command.EdenPermissions;
import net.ledok.eden_ld.hub.HubPayloads;
import net.ledok.eden_ld.hub.HubPayloads.HomeData;
import net.ledok.eden_ld.hub.HubRateLimit;
import net.ledok.eden_ld.util.OnServerThread;
import net.minecraft.Util;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * Moderation → Staff log (1.3.139, plan 5.5 / P3 of the 2026-11-27 rework): pages through the {@link StaffAudit}
 * entries, newest first, {@value #PAGE_SIZE} a page.
 * <p>
 * <b>Who sees what</b> (LeDok's decision 8): anyone who can open the Moderation window sees their own entries;
 * {@link EdenPermissions#AUDIT} sees everyone's and may filter by staff member. Both are decided here for every request;
 * a staff filter from a window without the node is ignored.
 * <p>
 * <b>Filters</b> (area {@value #AREA}; {@code AdminAction "query"} with {@code staff} (uuid or ""), {@code section}
 * ({@link StaffAuditLog#SECTIONS} or ""), {@code player} (a name part or uuid), {@code views} (view actions only),
 * {@code month} and {@code page}). A plain {@code AdminRequest} repeats the staff member's last query.
 * <p>
 * <b>Where from:</b> by default the in-memory ring, the newest {@value StaffAuditLog#RING_SIZE} actions (this run plus
 * what was read back at start), filtered on the server thread (2000 rows: cheap). With {@code month} the audit thread
 * reads this and last month's files ({@link StaffAudit#searchFiles}, the newest {@value #MONTH_MAX} matches), and the
 * answer comes back to the server thread; the result is kept per staff member for {@value #MONTH_CACHE_SECONDS} s so
 * paging through it doesn't read the files again. Older months stay on disk only (the files are plain JSONL).
 * <p>
 * Reading the log isn't itself audited (paging would flood it); nothing here changes anything.
 */
public final class StaffLogDesk {

    public static final String AREA = "staff_log";
    public static final int PAGE_SIZE = 50;
    /** The month search keeps at most this many (the newest) matches. */
    static final int MONTH_MAX = 5000;
    private static final long MONTH_CACHE_SECONDS = 60;
    private static final int MAX_PLAYER_QUERY = 36;

    /** One Staff log query as the window sent it (the staff filter not yet checked against the node). */
    private record Query(String staff, String section, String player, boolean views, boolean month, int page) {
        static final Query DEFAULT = new Query("", "", "", false, false, 0);

        static Query of(CompoundTag args) {
            String section = args.getString("section");
            if (!StaffAuditLog.SECTIONS.contains(section)) {
                section = "";
            }
            String player = args.getString("player").strip();
            if (player.length() > MAX_PLAYER_QUERY) {
                player = player.substring(0, MAX_PLAYER_QUERY);
            }
            return new Query(args.getString("staff"), section, player, args.getBoolean("views"),
                    args.getBoolean("month"), Math.max(0, args.getInt("page")));
        }

        /** The same search (all but the page) under the given staff filters: a cached month result serves it. */
        boolean sameSearch(Query other, @Nullable UUID staffFilter, @Nullable UUID otherStaffFilter) {
            return java.util.Objects.equals(staffFilter, otherStaffFilter) && section.equals(other.section)
                    && player.equalsIgnoreCase(other.player) && views == other.views && month == other.month;
        }
    }

    /** A month search's result for one staff member: what it was for, and when. */
    private record MonthResult(Query query, @Nullable UUID staffFilter, List<StaffAuditLog.Entry> rows, long at) {
    }

    /** Each staff member's last query (a plain request repeats it; an answer for an older one is dropped). */
    private static final Map<UUID, Query> LAST = new ConcurrentHashMap<>();
    private static final Map<UUID, MonthResult> MONTH = new ConcurrentHashMap<>();
    /** Staff with a month search running: one at a time each. */
    private static final java.util.Set<UUID> SEARCHING = ConcurrentHashMap.newKeySet();

    /** A target's current name for entries recorded without one (any thread: NameIndex is concurrent). */
    private static final Function<UUID, String> NAMES = uuid -> {
        NameIndex.Entry entry = NameIndex.get(uuid);
        return entry == null ? null : entry.name();
    };

    private StaffLogDesk() {
    }

    static void initialize() {
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> OnServerThread.run(server, () -> {
            UUID uuid = handler.getPlayer().getUUID();
            LAST.remove(uuid);
            MONTH.remove(uuid);
        }));
        ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> {
            LAST.clear();
            MONTH.clear();
            SEARCHING.clear();
        });
    }

    /** Whether the staff member has the section: anyone who can open the Moderation window. */
    static boolean mayView(ServerPlayer staff) {
        return (EdenPermissions.staff(staff) & HomeData.STAFF_MODERATION) != 0;
    }

    /** A plain request: the last query again (the first time: everything, page 1). Server thread. */
    static void request(ServerPlayer staff) {
        answer(staff, LAST.getOrDefault(staff.getUUID(), Query.DEFAULT));
    }

    /** {@code AdminAction "query"}: a new filter or page. Server thread. */
    static void act(ServerPlayer staff, String action, CompoundTag args) {
        if (!"query".equals(action)) {
            EdenLD.LOGGER.warn("[Moderation] {} sent an unknown staff log action {}; nothing done.",
                    staff.getGameProfile().getName(), action);
            return;
        }
        answer(staff, Query.of(args == null ? new CompoundTag() : args));
    }

    private static void answer(ServerPlayer staff, Query query) {
        if (!mayView(staff) || !HubRateLimit.STAFF_LOG.allow(staff)) {
            return;
        }
        run(staff, query);
    }

    /** Answers {@code query} (rights checked, rate limit already taken). Server thread. */
    private static void run(ServerPlayer staff, Query query) {
        UUID viewer = staff.getUUID();
        LAST.put(viewer, query);
        boolean all = EdenPermissions.mayAuditAll(staff);
        // Without the node the filter is always one's own entries, whatever the window sent.
        UUID staffFilter = all ? parseUuid(query.staff()) : viewer;
        StaffAuditLog.Filter filter = new StaffAuditLog.Filter(staffFilter, query.section(), query.player(),
                query.views());
        if (!query.month()) {
            List<StaffAuditLog.Entry> rows = StaffAudit.matching(entry -> filter.matches(entry, NAMES));
            send(staff, query, all, rows, false);
            return;
        }
        MonthResult cached = MONTH.get(viewer);
        if (cached != null && cached.query().sameSearch(query, cached.staffFilter(), staffFilter)
                && System.currentTimeMillis() - cached.at() < MONTH_CACHE_SECONDS * 1000) {
            send(staff, query, all, cached.rows(), false);
            return;
        }
        if (!SEARCHING.add(viewer)) {
            // One month search at a time: when it ends, the last query is answered (from it, or by a new search).
            send(staff, query, all, List.of(), true);
            return;
        }
        send(staff, query, all, List.of(), true);
        MinecraftServer server = staff.server;
        StaffAudit.searchFiles(entry -> filter.matches(entry, NAMES), MONTH_MAX).whenComplete((rows, error) ->
                OnServerThread.run(server, () -> {
                    SEARCHING.remove(viewer);
                    ServerPlayer reader = server.getPlayerList().getPlayer(viewer);
                    if (reader == null) {
                        return;
                    }
                    if (error != null) {
                        EdenLD.LOGGER.warn("[Moderation] The staff log month search failed: {}", error.toString());
                        CompoundTag failed = new CompoundTag();
                        failed.putBoolean("failed", true);
                        ServerPlayNetworking.send(reader, new HubPayloads.AdminData(AREA, Util.NIL_UUID, failed));
                        return;
                    }
                    MONTH.put(viewer, new MonthResult(query, staffFilter, rows, System.currentTimeMillis()));
                    Query latest = LAST.get(viewer);
                    if (latest != null && latest.month() && mayView(reader)) {
                        // The last query (maybe another page or filter since): the result just kept serves it when it's
                        // the same search under the reader's current rights, else a new search starts.
                        run(reader, latest);
                    }
                }));
    }

    /** One page of {@code rows} (newest first) with the filters echoed; {@code searching} while a month search runs. */
    private static void send(ServerPlayer staff, Query query, boolean all, List<StaffAuditLog.Entry> rows,
                             boolean searching) {
        CompoundTag tag = new CompoundTag();
        tag.putBoolean("all", all);
        tag.putString("staff", all ? query.staff() : "");
        tag.putString("section", query.section());
        tag.putString("player", query.player());
        tag.putBoolean("views", query.views());
        tag.putBoolean("month", query.month());
        tag.putBoolean("searching", searching);
        tag.putInt("page_size", PAGE_SIZE);
        tag.putInt("ring_size", StaffAuditLog.RING_SIZE);
        tag.putBoolean("ring_full", StaffAudit.ringFull());
        tag.putLong("ring_oldest", StaffAudit.ringOldest());
        tag.putInt("month_max", MONTH_MAX);
        int pages = Math.max(1, (rows.size() + PAGE_SIZE - 1) / PAGE_SIZE);
        int page = Math.min(query.page(), pages - 1);
        tag.putInt("page", page);
        tag.putInt("pages", pages);
        tag.putInt("total", rows.size());
        ListTag list = new ListTag();
        for (int i = page * PAGE_SIZE; i < Math.min(rows.size(), (page + 1) * PAGE_SIZE); i++) {
            list.add(row(rows.get(i)));
        }
        tag.put("rows", list);
        if (all) {
            // The "who" menu: everyone in the ring (newest first), the console as its name.
            ListTag staffList = new ListTag();
            for (Map.Entry<UUID, String> entry : StaffAudit.ringStaff().entrySet()) {
                CompoundTag who = new CompoundTag();
                who.putString("uuid", entry.getKey().toString());
                who.putString("name", entry.getValue());
                staffList.add(who);
            }
            tag.put("staff_list", staffList);
        }
        ServerPlayNetworking.send(staff, new HubPayloads.AdminData(AREA, Util.NIL_UUID, tag));
    }

    private static CompoundTag row(StaffAuditLog.Entry entry) {
        CompoundTag row = new CompoundTag();
        row.putLong("time", entry.time());
        row.putString("staff_name", entry.staffName());
        row.putBoolean("console", Util.NIL_UUID.equals(entry.staff()));
        row.putString("action", entry.action());
        row.putString("section", StaffAuditLog.section(entry.action()));
        if (entry.target() != null) {
            row.putUUID("target", entry.target());
            String name = entry.targetName();
            if (name.isEmpty()) {
                String current = NAMES.apply(entry.target());
                name = current == null ? "" : current;
            }
            row.putString("target_name", name);
        }
        row.putString("detail", entry.detail());
        row.putLong("report", StaffAuditLog.reportId(entry));
        return row;
    }

    @Nullable
    private static UUID parseUuid(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        try {
            return UUID.fromString(text.strip());
        } catch (IllegalArgumentException e) {
            return null;
        }
    }
}
