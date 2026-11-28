package net.ledok.eden_ld.hub.moderation;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.ledok.eden_ld.compat.EconomyCompat;
import net.ledok.eden_ld.compat.LuckPermsCompat;
import net.ledok.eden_ld.hub.HubPayloads;
import net.ledok.eden_ld.hub.HubRateLimit;
import net.ledok.eden_ld.util.OnServerThread;
import net.minecraft.Util;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The player page's <b>Economy</b> tab (1.3.141, P5 of the 2026-11-27 moderation rework): read-only. The player's LC
 * balance, Economy_LD's transaction log for them (what {@code /ecoadmin history} shows: payments, staff gives / takes /
 * sets, coin deposits and withdrawals, shop buys and sells, auction buyouts, sales and fees) and their mailbox (what each mail carries and whether it was claimed). No money
 * is changed here; {@code /ecoadmin} stays the way to do that.
 * <p>
 * Area {@value PlayerRows#ECONOMY}, answered as {@code AdminData}. Viewing needs, on top of the Players section,
 * Economy_LD's {@code economy_ld.admin.history} (what {@code /ecoadmin history} needs; unset: op level 2, as in
 * Economy_LD) and {@code economy_ld.balance.others} (the node the summary's LC needs too; unset, Economy_LD's own default
 * lets everyone). Requests share the player page's rate limit ({@code HubRateLimit.STAFF_PLAYER}). All three parts are database reads on Economy_LD's thread
 * ({@link EconomyCompat}); the answer goes out once all are in or timed out. One gathering per staff member at a time:
 * a request for another player meanwhile is gathered next, repeats are dropped. A look is audited
 * ({@code economy.view}), once per staff member and player per 10 minutes.
 * <p>
 * Vanish: for a target hidden from this staff member (vanished, no {@code eden_ld.admin.vanish}) the balance is left
 * out (it moves with what they do), the transaction log is left out (a newest-N read would shrink as they act), only
 * mails from before they vanished are listed, and the mails' read / claimed marks are left out. A mail they deleted while vanished is missing from the list all the same.
 */
public final class PlayerEconomy {

    /** Transactions asked for (Economy_LD caps a read at 100). */
    private static final int HISTORY_ROWS = 60;
    /** Mails listed (the newest; the counts cover all of them). */
    private static final int MAIL_ROWS = 40;
    private static final int TEXT_CAP = 96;
    private static final long AUDIT_GAP_MS = 10 * 60_000L;

    /** Staff with a gathering running, and for whom. */
    private static final Map<UUID, UUID> IN_FLIGHT = new ConcurrentHashMap<>();
    /** The player each staff member asked for last (gathered after the running one when it differs). */
    private static final Map<UUID, UUID> LATEST = new ConcurrentHashMap<>();
    /** The last economy look audited per staff member: target and when. */
    private static final Map<UUID, Object[]> AUDITED = new ConcurrentHashMap<>();
    /** Staff already told their last economy request was rate-limited (until one gets through again). */
    private static final java.util.Set<UUID> LIMITED_TOLD = ConcurrentHashMap.newKeySet();

    private PlayerEconomy() {
    }

    static void initialize() {
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> OnServerThread.run(server, () -> {
            UUID uuid = handler.getPlayer().getUUID();
            IN_FLIGHT.remove(uuid);
            LATEST.remove(uuid);
            AUDITED.remove(uuid);
            LIMITED_TOLD.remove(uuid);
        }));
        ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> {
            IN_FLIGHT.clear();
            LATEST.clear();
            AUDITED.clear();
            LIMITED_TOLD.clear();
        });
    }

    /**
     * Whether the staff member has the tab: Economy_LD there, its node for the transaction log ({@code /ecoadmin
     * history}'s, with Economy_LD's default of op level 2) and its node for other players' balances.
     */
    static boolean mayView(ServerPlayer staff) {
        return EconomyCompat.available()
                && LuckPermsCompat.hasPermissionOr(staff, "economy_ld.admin.history", staff.hasPermissions(2))
                && LuckPermsCompat.hasPermissionOr(staff, "economy_ld.balance.others", true);
    }

    /** Gathers {@code target}'s economy and sends it to {@code staff} (server thread; the answer comes later). */
    static void send(ServerPlayer staff, @Nullable UUID target) {
        if (target == null || Util.NIL_UUID.equals(target) || !PlayerRows.mayView(staff) || !mayView(staff)) {
            return;
        }
        if (!HubRateLimit.STAFF_PLAYER.tryAcquire(staff)) {
            // ⟳ spam: three Economy_LD database reads a round, on the executor players' payments and mail use.
            // The window is told (once per run of refusals, as the summary does), so the tab shows ⟳ to try again
            // instead of "Loading…" forever.
            if (LIMITED_TOLD.add(staff.getUUID())) {
                CompoundTag limited = new CompoundTag();
                limited.putBoolean("limited", true);
                ServerPlayNetworking.send(staff, new HubPayloads.AdminData(PlayerRows.ECONOMY, target, limited));
            }
            return;
        }
        UUID staffId = staff.getUUID();
        LIMITED_TOLD.remove(staffId);
        LATEST.put(staffId, target);
        if (IN_FLIGHT.containsKey(staffId)) {
            // Gathered when the running one is done (if still the latest), so one staff member reads one at a time.
            return;
        }
        gather(staff.server, staffId, target);
    }

    private static void gather(MinecraftServer server, UUID staffId, UUID target) {
        IN_FLIGHT.put(staffId, target);
        String name = PlayerSummary.nameOf(server, target);

        CompletableFuture<OptionalLong> balance = new CompletableFuture<>();
        if (name != null) {
            // Economy_LD keeps the name with the wallet (and makes an empty one for a uuid it never saw), as the
            // summary's LC does; without a name only the log and the mail are read.
            EconomyCompat.fetchBalance(server, target, name,
                    (has, lc) -> balance.complete(has ? OptionalLong.of(lc) : OptionalLong.empty()));
        } else {
            balance.complete(OptionalLong.empty());
        }
        CompletableFuture<Optional<List<EconomyCompat.Transaction>>> history = new CompletableFuture<>();
        EconomyCompat.fetchHistory(server, target, HISTORY_ROWS, history::complete);
        CompletableFuture<Optional<List<EconomyCompat.MailRow>>> mail = new CompletableFuture<>();
        EconomyCompat.fetchMail(server, target, mail::complete);

        // Every part answers on the server thread exactly once (EconomyCompat's timeout), so allOf always completes.
        CompletableFuture.allOf(balance, history, mail).whenComplete((ignored, error) -> OnServerThread.run(server, () -> {
            IN_FLIGHT.remove(staffId, target);
            ServerPlayer staff = server.getPlayerList().getPlayer(staffId);
            if (staff == null) {
                LATEST.remove(staffId);
                return;
            }
            UUID latest = LATEST.get(staffId);
            if (latest != null && !latest.equals(target)) {
                // Another player was asked for meanwhile: that one is gathered now, this answer is dropped.
                if (PlayerRows.mayView(staff) && mayView(staff)) {
                    gather(server, staffId, latest);
                }
                return;
            }
            if (!PlayerRows.mayView(staff) || !mayView(staff)) {
                return;
            }
            CompoundTag tag = tag(staff, target, name, balance.getNow(OptionalLong.empty()),
                    history.getNow(Optional.empty()), mail.getNow(Optional.empty()));
            audit(staff, target, tag);
            ServerPlayNetworking.send(staff, new HubPayloads.AdminData(PlayerRows.ECONOMY, target, tag));
        }));
    }

    private static CompoundTag tag(ServerPlayer staff, UUID target, @Nullable String name, OptionalLong balance,
                                   Optional<List<EconomyCompat.Transaction>> history,
                                   Optional<List<EconomyCompat.MailRow>> mail) {
        CompoundTag tag = new CompoundTag();
        tag.putString("name", name == null ? "" : name);
        // A vanished target this staff member may not see: nothing from after they vanished.
        boolean hidden = Vanish.hiddenFrom(staff, target);
        long hiddenSince = 0;
        if (hidden) {
            ServerPlayer real = staff.server.getPlayerList().getPlayer(target);
            long lastVisible = real == null ? 0 : Vanish.lastVisible(real);
            hiddenSince = (lastVisible > 0 ? lastVisible : NameIndex.lastSeen(target)) / 1000L;
        }
        if (balance.isPresent() && !hidden) {
            // The balance is live: two looks apart would show a hidden player is active now.
            tag.putLong("lc", balance.getAsLong());
        }

        // A hidden target's log is left out whole: Economy_LD reads the newest rows first, so each transaction they made
        // while vanished would push an older, visible row out of the window, and the list would shrink as they act.
        tag.putBoolean("history_ok", history.isPresent() && !hidden);
        tag.putBoolean("history_hidden", hidden);
        if (history.isPresent() && !hidden) {
            ListTag rows = new ListTag();
            for (EconomyCompat.Transaction t : history.get()) {
                CompoundTag row = new CompoundTag();
                row.putString("type", cut(t.type()));
                row.putString("from", cut(t.from()));
                row.putString("to", cut(t.to()));
                row.putLong("amount", t.amount());
                row.putString("note", cut(t.note()));
                row.putLong("time", t.time());
                row.putInt("dir", direction(t, name));
                rows.add(row);
            }
            tag.put("history", rows);
            tag.putInt("history_cap", HISTORY_ROWS);
        }

        tag.putBoolean("mail_ok", mail.isPresent());
        if (mail.isPresent()) {
            List<EconomyCompat.MailRow> mails = mail.get();
            int unclaimed = 0;
            long unclaimedLc = 0;
            int unclaimedStacks = 0;
            int count = 0;
            ListTag rows = new ListTag();
            for (EconomyCompat.MailRow m : mails) {
                if (hidden && m.created() >= hiddenSince) {
                    continue;
                }
                count++;
                if (m.unclaimed()) {
                    unclaimed++;
                    unclaimedLc += Math.max(0, m.coins());
                    unclaimedStacks += m.stacks();
                }
                if (rows.size() >= MAIL_ROWS) {
                    continue;
                }
                CompoundTag row = new CompoundTag();
                row.putLong("id", m.id());
                row.putString("kind", m.kind().toLowerCase(Locale.ROOT));
                row.putString("sender", cut(m.sender()));
                row.putBoolean("sender_key", m.sender().startsWith("economy_ld.") || m.sender().startsWith("duels_ld.")
                        || m.sender().startsWith("eden_ld."));
                row.putString("title", cut(m.title()));
                row.putString("title_key", cut(m.titleKey()));
                ListTag args = new ListTag();
                for (String arg : m.args()) {
                    if (args.size() >= 8) {
                        break;
                    }
                    args.add(StringTag.valueOf(cut(arg)));
                }
                row.put("args", args);
                row.putLong("coins", m.coins());
                row.putInt("stacks", m.stacks());
                row.putInt("extras", m.extras());
                row.putLong("created", m.created());
                row.putLong("expires", m.expires());
                if (!hidden) {
                    row.putBoolean("read", m.read());
                    row.putBoolean("claimed", m.claimed());
                }
                rows.add(row);
            }
            tag.put("mail", rows);
            tag.putInt("mail_count", count);
            if (!hidden) {
                // Counts that move when they claim: left out for a hidden target, as the marks are.
                tag.putInt("mail_unclaimed", unclaimed);
                tag.putLong("mail_unclaimed_lc", unclaimedLc);
                tag.putInt("mail_unclaimed_stacks", unclaimedStacks);
            }
        }
        return tag;
    }

    /**
     * Whether the LC went to the player (1), from them (-1), or neither is known (0; {@code ADMIN_SET} sets the
     * balance). Economy_LD's log gives the wallets' names, not their uuids: the server side (coins, staff) is blank.
     */
    private static int direction(EconomyCompat.Transaction t, @Nullable String name) {
        if ("ADMIN_SET".equals(t.type())) {
            return 0;
        }
        boolean toThem = t.to() != null && name != null && t.to().equalsIgnoreCase(name);
        boolean fromThem = t.from() != null && name != null && t.from().equalsIgnoreCase(name);
        if (toThem != fromThem) {
            return toThem ? 1 : -1;
        }
        if (t.from() == null && t.to() != null) {
            return 1;
        }
        if (t.to() == null && t.from() != null) {
            return -1;
        }
        return 0;
    }

    private static String cut(@Nullable String value) {
        if (value == null) {
            return "";
        }
        return value.length() > TEXT_CAP ? value.substring(0, TEXT_CAP) : value;
    }

    private static void audit(ServerPlayer staff, UUID target, CompoundTag tag) {
        long now = System.currentTimeMillis();
        Object[] last = AUDITED.get(staff.getUUID());
        if (last != null && target.equals(last[0]) && now - (Long) last[1] < AUDIT_GAP_MS) {
            return;
        }
        AUDITED.put(staff.getUUID(), new Object[]{target, now});
        String detail = (tag.contains("lc") ? tag.getLong("lc") + " LC, " : "")
                + tag.getList("history", 10).size() + " transactions, " + tag.getInt("mail_count") + " mails";
        StaffAudit.record(staff, "economy.view", target, detail);
    }
}
