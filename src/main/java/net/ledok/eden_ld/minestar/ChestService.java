package net.ledok.eden_ld.minestar;

import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.hub.HubPayloads.ChestMilestone;
import net.ledok.eden_ld.hub.HubPayloads.ChestOwned;
import net.ledok.eden_ld.hub.HubPayloads.ChestsData;
import net.ledok.eden_ld.hub.WebsiteShop;
import net.ledok.eden_ld.util.OnServerThread;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import ua.com.minestar.model.Chest;
import ua.com.minestar.model.ChestInventoryEntry;
import ua.com.minestar.model.ChestOpening;
import ua.com.minestar.model.ChestProgress;
import ua.com.minestar.model.ChestRewardType;
import ua.com.minestar.model.ChestScope;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;

import static ua.com.minestar.Minestar.minestar;

/**
 * Minestar playtime chests in the hub (1.3.175): progress toward today's milestones, the chests the player holds, Claim
 * and Open. API calls stay on Minestar's executor; answers go to the player on the server thread.
 * <p>
 * An opening is never retried (Minestar: a chest can be used up even when the call fails); a failed one tells the
 * player to check before opening again. One claim or opening per player at a time. An item reward arrives as a normal
 * website purchase ({@link ShopClaim}), so the hub's purchase count is refreshed after it.
 */
final class ChestService {

    /** Players with a claim or opening in flight, and since when (a call never answered stops blocking after this). */
    private static final Map<UUID, Long> BUSY = new ConcurrentHashMap<>();
    private static final long BUSY_TIMEOUT_MS = 30_000;
    private static final int MAX_ROWS = 64;
    /** False once the installed Minestar turned out to have no chest API (an older build). */
    private static volatile boolean available = true;

    private ChestService() {
    }

    /** The player's chests; answers once, on the server thread. */
    static void fetch(ServerPlayer player, Consumer<ChestsData> onData) {
        MinecraftServer server = player.getServer();
        if (server == null) {
            return;
        }
        if (!available) {
            onData.accept(ChestsData.of(ChestsData.UNAVAILABLE));
            return;
        }
        UUID uuid = player.getUUID();
        AtomicReference<List<ChestProgress>> progress = new AtomicReference<>();
        AtomicReference<List<ChestInventoryEntry>> inventory = new AtomicReference<>();
        java.util.concurrent.atomic.AtomicBoolean answered = new java.util.concurrent.atomic.AtomicBoolean();
        Runnable done = () -> {
            if (progress.get() != null && inventory.get() != null && answered.compareAndSet(false, true)) {
                ChestsData data;
                try {
                    data = data(progress.get(), inventory.get());
                } catch (RuntimeException e) {
                    EdenLD.LOGGER.warn("[Chests] Couldn't read {}'s chests.", player.getGameProfile().getName(), e);
                    data = ChestsData.of(ChestsData.ERROR);
                }
                ChestsData answer = data;
                OnServerThread.run(server, () -> onData.accept(answer));
            }
        };
        Consumer<Throwable> failed = cause -> {
            if (answered.compareAndSet(false, true)) {
                EdenLD.LOGGER.warn("[Chests] Couldn't get {}'s chests from the website.",
                        player.getGameProfile().getName(), cause);
                OnServerThread.run(server, () -> onData.accept(ChestsData.of(ChestsData.ERROR)));
            }
        };
        try {
            minestar.getChestProgress(uuid).onSuccess(rows -> {
                progress.set(rows == null ? List.of() : rows);
                done.run();
            }).onFailure(failed::accept);
            minestar.getChestInventory(uuid).onSuccess(rows -> {
                inventory.set(rows == null ? List.of() : rows);
                done.run();
            }).onFailure(failed::accept);
        } catch (LinkageError e) {
            available = false;
            EdenLD.LOGGER.warn("[Chests] This Minestar build has no chest API; the hub's chests stay on the website.");
            answered.set(true);
            onData.accept(ChestsData.of(ChestsData.UNAVAILABLE));
        }
    }

    /** Claims a reached milestone, then sends the fresh chests with what happened. */
    static void claim(ServerPlayer player, long milestoneId, Consumer<ChestsData> onData) {
        act(player, onData, done -> minestar.claimChest(player.getUUID(), milestoneId)
                .onSuccess(unit -> done.accept(new Result(ChestsData.NOTICE_CLAIMED, "", "", -1)))
                .onFailure(cause -> {
                    EdenLD.LOGGER.warn("[Chests] {} couldn't claim milestone {}.", player.getGameProfile().getName(),
                            milestoneId, cause);
                    done.accept(new Result(ChestsData.NOTICE_CLAIM_FAILED, "", "", -1));
                }));
    }

    /** Opens one held chest (never retried), then sends the fresh chests with the reward. */
    static void open(ServerPlayer player, long caseId, Consumer<ChestsData> onData) {
        String name = player.getGameProfile().getName();
        act(player, onData, done -> minestar.openChest(player.getUUID(), caseId)
                .onSuccess(opening -> {
                    int type = rewardType(opening);
                    EdenLD.LOGGER.info("[Chests] {} opened \"{}\" (case {}): {} ({}).", name, opening.caseName(), caseId,
                            opening.rewardLabel(), opening.rewardType());
                    if (type == 1) {
                        // The item waits as a website purchase now.
                        net.ledok.eden_ld.hub.HubServer.forgetShopCount(player.getUUID());
                    }
                    done.accept(new Result(ChestsData.NOTICE_OPENED, text(opening.caseName()),
                            text(opening.rewardLabel()), type));
                })
                .onFailure(cause -> {
                    EdenLD.LOGGER.warn("[Chests] {} couldn't open case {} (not retried).", name, caseId, cause);
                    done.accept(new Result(ChestsData.NOTICE_OPEN_FAILED, "", "", -1));
                }));
    }

    private record Result(int notice, String chest, String reward, int rewardType) {
    }

    /** One claim/opening per player: runs {@code call}, then fetches the chests again and adds its result. */
    private static void act(ServerPlayer player, Consumer<ChestsData> onData,
                            Consumer<Consumer<Result>> call) {
        MinecraftServer server = player.getServer();
        if (server == null) {
            return;
        }
        if (!available) {
            onData.accept(ChestsData.of(ChestsData.UNAVAILABLE));
            return;
        }
        UUID uuid = player.getUUID();
        long now = System.currentTimeMillis();
        Long held = BUSY.putIfAbsent(uuid, now);
        if (held != null) {
            if (now - held < BUSY_TIMEOUT_MS || !BUSY.replace(uuid, held, now)) {
                fetch(player, data -> onData.accept(data.withNotice(ChestsData.NOTICE_BUSY, "", "", -1)));
                return;
            }
        }
        Consumer<Result> done = result -> OnServerThread.run(server, () -> {
            BUSY.remove(uuid, now);
            ServerPlayer online = server.getPlayerList().getPlayer(uuid);
            if (online == null) {
                return;
            }
            fetch(online, data -> onData.accept(data.withNotice(result.notice(), result.chest(), result.reward(),
                    result.rewardType())));
        });
        try {
            call.accept(done);
        } catch (LinkageError e) {
            BUSY.remove(uuid, now);
            available = false;
            onData.accept(ChestsData.of(ChestsData.UNAVAILABLE));
        } catch (RuntimeException e) {
            BUSY.remove(uuid, now);
            throw e;
        }
    }

    private static ChestsData data(List<ChestProgress> progress, List<ChestInventoryEntry> inventory) {
        List<ChestMilestone> milestones = new ArrayList<>();
        for (ChestProgress row : progress) {
            if (milestones.size() >= MAX_ROWS) {
                break;
            }
            milestones.add(new ChestMilestone(row.milestoneId(), text(row.chest().map(Chest::name).orElse("")),
                    row.scope() == ChestScope.GLOBAL, text(row.serverName().orElse("")), row.currentSeconds(),
                    row.thresholdSeconds(), row.claimed()));
        }
        // Closest to done first; claimed ones last.
        milestones.sort(java.util.Comparator.comparing(ChestMilestone::claimed)
                .thenComparing(m -> !m.ready())
                .thenComparingInt(ChestMilestone::thresholdSeconds));
        List<ChestOwned> owned = new ArrayList<>();
        for (ChestInventoryEntry entry : inventory) {
            if (entry.quantity() <= 0 || owned.size() >= MAX_ROWS) {
                continue;
            }
            Chest chest = entry.chest().orElse(null);
            owned.add(new ChestOwned(entry.caseId(), text(chest == null ? "" : chest.name()),
                    clip(chest == null ? "" : chest.description().orElse(""), 512), entry.quantity(),
                    chest != null && chest.isActive()));
        }
        return new ChestsData(ChestsData.OK, milestones, owned, ChestsData.NOTICE_NONE, "", "", -1);
    }

    private static int rewardType(ChestOpening opening) {
        ChestRewardType type = opening.rewardType();
        if (type == ChestRewardType.SERVER_ITEM) {
            return 1;
        }
        return type == ChestRewardType.PRIME_STATUS ? 2 : 0;
    }

    private static String text(String value) {
        return clip(value, 256);
    }

    private static String clip(String value, int max) {
        return value == null ? "" : WebsiteShop.clip(value, max);
    }
}
