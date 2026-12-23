package net.ledok.eden_ld.hub;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.ledok.busylib.BusyState;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.chat.ChatChannels;
import net.ledok.eden_ld.compat.CombatTeamsCompat;
import net.ledok.eden_ld.compat.EconomyCompat;
import net.ledok.eden_ld.compat.waystones.WaystonesHook;
import net.ledok.eden_ld.hub.daily.DailyObjectives;
import net.ledok.eden_ld.hub.daily.DailyProgressHooks;
import net.ledok.eden_ld.hub.daily.DailyReward;
import net.ledok.eden_ld.hub.lang.ServerLang;
import net.ledok.eden_ld.hub.daily.DailyQuestRegistry;
import net.ledok.eden_ld.hub.daily.DailyQuests;
import net.ledok.eden_ld.hub.party.Party;
import net.ledok.eden_ld.hub.waystone.HubTeleportRules;
import net.ledok.eden_ld.hub.party.PartyManager;
import net.ledok.eden_ld.minestar.FriendSnapshot;
import net.ledok.eden_ld.minestar.MinestarHook;
import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Server side of the hub: payload receivers, tab data assembly, and cross-cutting
 * rules (BusyLib gating, party PvP protection). All async lookups come back on the
 * server thread before anything is sent.
 */
public final class HubServer {

    private HubServer() {
    }

    public static void initialize() {
        // Registered first so party lifecycle (grace, succession, last-logout
        // disband) runs before the sync handlers below build their payloads.
        PartyManager.initialize();
        net.ledok.eden_ld.hub.ally.AllySync.initialize();
        HubPayloads.register();
        HubRateLimit.initialize();
        // Review finding 37: a flood of Home requests is dropped past the bucket (the tab keeps its last data).
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.HomeDataRequest.TYPE, (payload, context) -> {
            if (HubRateLimit.HOME_REQUEST.tryAcquire(context.player())) {
                sendHomeData(context.player());
            }
        });
        // Audit M-2: the read-only requests below share one silent bucket (the tab keeps what it shows).
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.PartyDataRequest.TYPE, (payload, context) -> {
            if (HubRateLimit.HUB_REQUEST.tryAcquire(context.player())) {
                sendPartyData(context.player());
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.PartyAction.TYPE,
                (payload, context) -> handlePartyAction(context.player(), payload));
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.FriendsDataRequest.TYPE, (payload, context) -> {
            if (HubRateLimit.HUB_REQUEST.tryAcquire(context.player())) {
                sendFriendsData(context.player(), false, null);
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.FriendAction.TYPE,
                (payload, context) -> handleFriendAction(context.player(), payload));
        // Before flushParties, so a leave's party sync goes out in the same tick (review finding 91).
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(HubServer::drainLeft);
        // Review findings 41 and 45: syncParties only marks the parties dirty; the rebuild runs here, once a tick.
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(HubServer::flushParties);
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(HubServer::flushHomePushes);
        // Features review finding 1: syncNameStyles only marks the styles dirty; they go out here, spaced out.
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(HubServer::flushNameStyles);
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> {
            partiesDirty = false;
            nameStylesDirty = false;
            nameStylesSentAt = Integer.MIN_VALUE / 2;
            BACKGROUND_WAITS.clear();
            lastPartyData = new java.util.HashMap<>();
            lastFriendsData = new java.util.HashMap<>();
            SHOP_COUNTS.clear();
            HOME_PUSHES.clear();
            REQUEST_NOTICES.clear();
            LEFT.clear();
        });
        IgnoreList.initialize();
        net.ledok.eden_ld.hub.activity.ActivityServer.initialize();
        net.ledok.eden_ld.hub.duels.DuelsHub.initialize();
        net.ledok.eden_ld.hub.duels.WagersHub.initialize();
        net.ledok.eden_ld.hub.profile.Wardrobe.initialize();
        ServerLang.initialize();
        DailyQuestRegistry.initialize();
        DailyProgressHooks.initialize();
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.DailiesDataRequest.TYPE, (payload, context) -> {
            // Review finding 52: a spammed request rebuilt the tab (and looked up the balance) every time.
            if (HubRateLimit.DAILIES_REQUEST.tryAcquire(context.player())) {
                pushDailies(context.player());
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.DailyAction.TYPE, (payload, context) -> {
            // Audit M-2: claims and rerolls had no rate limit; they share the hub-request bucket ("slow down").
            if (HubRateLimit.HUB_REQUEST.allow(context.player())) {
                handleDailyAction(context.player(), payload);
            }
        });
        // 1.3.175: Minestar playtime chests (Dailies tab, «Скрині»).
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.ChestsRequest.TYPE, (payload, context) -> {
            ServerPlayer player = context.player();
            if (HubRateLimit.HUB_REQUEST.tryAcquire(player)) {
                net.ledok.eden_ld.minestar.MinestarHook.fetchChests(player, data -> sendChests(player, data));
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.ChestAction.TYPE, (payload, context) -> {
            ServerPlayer player = context.player();
            if (HubRateLimit.CHEST_ACTION.allow(player)) {
                net.ledok.eden_ld.minestar.MinestarHook.chestAction(player, payload, data -> sendChests(player, data));
            }
        });
        WaystonesHook.initialize(HubServer::sendWaystones, () -> {
            MinecraftServer server = currentServer;
            if (server != null) {
                refreshWaystones(server);
            }
        });
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STARTED.register(
                started -> currentServer = started);
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(
                stopped -> currentServer = null);
        // Audit M-2: each waystone list rescans every stone and sorts them, so the request shares the silent bucket,
        // the actions have their own, and the lists they ask for go out once per tick (queueWaystones).
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.WaystonesDataRequest.TYPE, (payload, context) -> {
            if (HubRateLimit.HUB_REQUEST.tryAcquire(context.player())) {
                queueWaystones(context.player());
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.WaystoneTeleport.TYPE, (payload, context) -> {
            if (HubRateLimit.WAYSTONE_ACTION.allow(context.player())) {
                teleportToWaystone(context.player(), payload.waystone());
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.WaystoneFavorite.TYPE, (payload, context) -> {
            ServerPlayer player = context.player();
            if (WaystonesHook.LOADED && HubRateLimit.WAYSTONE_ACTION.allow(player)) {
                WaystonesHook.setFavorite(player, payload.waystone(), payload.favorite());
                queueWaystones(player);
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.WaystoneOrder.TYPE, (payload, context) -> {
            if (WaystonesHook.LOADED && HubRateLimit.WAYSTONE_ACTION.allow(context.player())) {
                setFavoriteOrder(context.server(), context.player().getUUID(), payload.favorites());
                queueWaystones(context.player());
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.WaystoneForget.TYPE, (payload, context) -> {
            if (WaystonesHook.LOADED && HubRateLimit.WAYSTONE_ACTION.allow(context.player())) {
                WaystonesHook.forget(context.player(), payload.waystone());
                queueWaystones(context.player());
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.WaystoneRename.TYPE, (payload, context) -> {
            if (WaystonesHook.LOADED && HubRateLimit.WAYSTONE_ACTION.allow(context.player())) {
                WaystonesHook.setAlias(context.player(), payload.waystone(), payload.alias());
                queueWaystones(context.player());
            }
        });
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(HubServer::flushWaystones);
        HubTeleportRules.initialize();
        net.ledok.eden_ld.hub.profile.ProfileServer.initialize();
        net.ledok.eden_ld.hub.guild.GuildServer.initialize();
        ChatChannels.initialize();
        net.ledok.eden_ld.chat.TabList.initialize();
        net.ledok.eden_ld.hub.guild.GuildBankServer.initialize();
        net.ledok.eden_ld.hub.guild.quest.GuildQuests.initialize();
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.SettingsDataRequest.TYPE, (payload, context) -> {
            if (HubRateLimit.HUB_REQUEST.tryAcquire(context.player())) {
                sendSettings(context.player());
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.SettingChange.TYPE, (payload, context) -> {
            if (settingAllowed(context.player())) {
                changeSetting(context.player(), payload);
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.ThemeSelect.TYPE, (payload, context) -> {
            ServerPlayer player = context.player();
            MinecraftServer server = player.getServer();
            if (server != null && settingAllowed(player)) {
                HubSettings.selectTheme(server, player.getUUID(), payload.theme());
                sendSettings(player);
                net.ledok.eden_ld.hub.profile.Wardrobe.send(player);
            }
        });

        // Push party + friends data to everyone on join and disconnect: client combat matchers
        // need the party without the hub ever opening, and open tabs (Party, Friends' "On this
        // server" and invite buttons, Home's invite count) update live. JOIN is deferred one task:
        // Fabric's JOIN fires inside placeNewPlayer before the player is in the list. DISCONNECT
        // usually fires on netty while the player stays in the list until the next connection tick,
        // so a server.execute ran before the removal (review finding 91): the leave work waits in
        // LEFT until the player is out of the list (drainLeft).
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
                server.execute(() -> {
                    syncParties(server);
                    syncNameStyles(server);
                    // The hub theme applies from login, before the hub is ever opened.
                    if (!handler.getPlayer().hasDisconnected()) {
                        sendSettings(handler.getPlayer());
                    }
                }));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                LEFT.put(handler.getPlayer().getUUID(), new Left(handler.getPlayer(), server.getTickCount())));
        // LuckPerms edits (groups, prefixes) recolor names live; the event arrives off-thread.
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STARTED.register(started ->
                net.ledok.eden_ld.compat.LuckPermsCompat.onUserDataChange(() ->
                        started.execute(() -> syncNameStyles(started))));

        // No damage between friends (party, guild, run team) or players who ignore each other (PvP off, a duel
        // outsider — docs/PLAN-pvp-toggle.md) — players and their pets alike: they can't hurt each other or each
        // other's pets, and pets can't hurt them. With no damage landing, pets never get a reason to retaliate either.
        // The gate lives in PvpIgnore, which also covers bed and anchor blasts a player set off (review finding 58).
        ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) ->
                net.ledok.eden_ld.combat.PvpIgnore.allowsDamage(entity, source));
    }

    public static void openHub(ServerPlayer player) {
        ServerPlayNetworking.send(player, HubPayloads.OpenHub.INSTANCE);
    }

    /** Opens the hub on a tab ({@code HubTab} name in lower case, e.g. "profile"). */
    public static void openHub(ServerPlayer player, String tab) {
        ServerPlayNetworking.send(player, new HubPayloads.OpenHub(tab));
    }

    /** The {@code /invite} command's path — same rules as the hub INVITE action. */
    @Nullable
    public static Component invite(ServerPlayer inviter, ServerPlayer target) {
        MinecraftServer server = inviter.getServer();
        if (server == null) {
            return null;
        }
        if (BusyState.isBusy(inviter)) {
            return Component.translatable("message.eden_ld.party.busy");
        }
        if (net.ledok.eden_ld.hub.moderation.Vanish.hiddenFrom(inviter, target.getUUID())) {
            // Vanished staff (1.3.140) answer as if offline.
            return Component.translatable("message.eden_ld.party.not_online");
        }
        PartyManager manager = PartyManager.get(server);
        Party party = manager.partyOf(inviter.getUUID());
        Component error = manager.invite(inviter, target);
        if (error == null) {
            notifyInvited(target, party, inviter);
            syncParties(server);
        }
        return error;
    }

    // ---------------------------------------------------------------- home

    /** Fresh Home data for everyone online (the news changed). */
    public static void refreshHomeForAll(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            sendHomeData(player);
        }
    }

    /** The player's LC balance changed: the hub's tabs show the new amount (no full Home resend, no web calls). */
    public static void sendBalance(ServerPlayer player) {
        EconomyCompat.fetchBalance(player, (hasEconomy, balance) -> {
            if (hasEconomy && !player.hasDisconnected()) {
                ServerPlayNetworking.send(player, new HubPayloads.Balance(balance));
            }
        });
    }

    private static void sendHomeData(ServerPlayer player) {
        // Fresh after any forgetShopCount (the count cache is gone), so no separate push is needed.
        HOME_PUSHES.remove(player.getUUID());
        String group = MinestarHook.platformGroup(player.getUUID()).orElse("");
        boolean prime = MinestarHook.isPrime(player.getUUID());
        long playtimeTicks = player.getStats().getValue(Stats.CUSTOM.get(Stats.PLAY_TIME));
        MinecraftServer server = player.getServer();
        HubPayloads.NewsView news = server == null ? HubPayloads.NewsView.EMPTY
                : net.ledok.eden_ld.hub.news.NewsBoard.get(server).forReader(player);
        int partyInvites = server == null ? 0
                : PartyManager.get(server).invitesFor(player.getUUID()).size();
        DailyQuests.State dailies = server == null ? null : DailyQuests.state(server, player.getUUID());
        FriendSnapshot friends = MinestarHook.cachedFriends(player.getUUID());
        // Requests from ignored players wait in the panel but don't count toward the badge.
        int friendRequests = friends == null || server == null ? 0 : (int) friends.incoming().stream()
                .filter(request -> !IgnoreList.ignores(server, player.getUUID(), request.uuid())).count();
        net.ledok.eden_ld.minestar.ProfileSnapshot profile = MinestarHook.profile(player.getUUID()).orElse(null);
        String background = server == null ? HubSettings.DEFAULT_BACKGROUND
                : HubSettings.background(server, player.getUUID());

        EconomyCompat.fetchBalance(player, (hasEconomy, balance) ->
                fetchShopCount(player, shopPending -> {
                    if (player.hasDisconnected()) {
                        return;
                    }
                    // Other mods' events first (1.3.163): Home's cards read them.
                    net.ledok.eden_ld.hub.events.HubEvents.send(player);
                    ServerPlayNetworking.send(player, new HubPayloads.HomeData(
                            group, prime, hasEconomy, balance, playtimeTicks, news,
                            shopPending, partyInvites, MinestarHook.social(), friendRequests,
                            WaystonesHook.LOADED,
                            dailies == null ? 0 : dailies.claimableCount(),
                            dailies == null ? 0 : dailies.claimedCount(),
                            dailies == null ? 0 : dailies.bonusTotal(),
                            profile != null, profile == null ? 0 : profile.level(),
                            profile == null ? 0 : profile.levelXp(),
                            profile == null ? 0 : profile.levelXpNeeded(), background,
                            net.ledok.eden_ld.command.EdenPermissions.staff(player), net.ledok.eden_ld.compat.duels.DuelsHook.LOADED,
                            MinestarHook.local()));
                }));
    }

    /**
     * How long a pending-purchase count is reused for Home (review finding 37: every Home request asked the website
     * for the pending list, one HTTP call per packet). A count a few seconds old is fine for the Home badge; the Mail
     * tab and claims still ask the website themselves.
     */
    private static final long SHOP_COUNT_FRESH_MS = 5_000;
    /** Per player: the last count and when, or the callbacks waiting on the fetch in flight. Server thread. */
    private static final Map<UUID, ShopCount> SHOP_COUNTS = new java.util.HashMap<>();

    private static final class ShopCount {
        int count;
        long at;
        /** Non-null while the website call is in flight: everyone asking meanwhile shares its answer. */
        @Nullable
        List<java.util.function.IntConsumer> waiting = new ArrayList<>();
    }

    /** The pending-purchase count, shared with a call in flight or reused while fresh; answers on the server thread. */
    private static void fetchShopCount(ServerPlayer player, java.util.function.IntConsumer onCount) {
        UUID uuid = player.getUUID();
        ShopCount entry = SHOP_COUNTS.get(uuid);
        if (entry != null) {
            if (entry.waiting != null) {
                entry.waiting.add(onCount);
                return;
            }
            if (System.currentTimeMillis() - entry.at < SHOP_COUNT_FRESH_MS) {
                onCount.accept(entry.count);
                return;
            }
        }
        ShopCount fetch = new ShopCount();
        fetch.waiting.add(onCount);
        SHOP_COUNTS.put(uuid, fetch);
        // Answers exactly once on the server thread (after 3 s at most), so the waiters always hear back.
        MinestarHook.fetchPendingShopCount(player, count -> {
            List<java.util.function.IntConsumer> waiting = fetch.waiting;
            fetch.waiting = null;
            fetch.count = count;
            fetch.at = System.currentTimeMillis();
            if (waiting != null) {
                waiting.forEach(callback -> callback.accept(count));
            }
        });
    }

    private static void sendChests(ServerPlayer player, HubPayloads.ChestsData data) {
        ServerPlayer online = player.getServer() == null ? null
                : player.getServer().getPlayerList().getPlayer(player.getUUID());
        if (online != null && ServerPlayNetworking.canSend(online, HubPayloads.ChestsData.TYPE)) {
            ServerPlayNetworking.send(online, data);
        }
    }

    /**
     * Forgets the player's cached pending-purchase count, so the next Home asks the website again. For a website
     * purchase delivery to call (review finding 37: the cache is invalidated after a claim).
     */
    public static void forgetShopCount(UUID player) {
        MinecraftServer server = currentServer;
        if (server == null) {
            return;
        }
        net.ledok.eden_ld.util.OnServerThread.run(server, () -> {
            SHOP_COUNTS.remove(player);
            // The Home card shows the new count without waiting for the player to ask (a request right after the
            // claim may have read the old count); sent at the end of the tick unless a Home goes out before then.
            HOME_PUSHES.add(player);
        });
    }

    // ---------------------------------------------------------------- leaving (review finding 91)

    /** A player who left, and the tick it was noticed. */
    private record Left(ServerPlayer player, int tick) {
    }

    /** Players who left and the player list may still hold; any thread puts, the server thread drains. */
    private static final Map<UUID, Left> LEFT = new java.util.concurrent.ConcurrentHashMap<>();
    /** A leaver still listed after this many ticks is handled anyway (a stuck removal must not hold the syncs). */
    private static final int LEFT_MAX_WAIT_TICKS = 100;
    /** {@link #onLeft} listeners. */
    private static final List<java.util.function.BiConsumer<MinecraftServer, UUID>> LEFT_LISTENERS =
            new java.util.concurrent.CopyOnWriteArrayList<>();

    /**
     * Runs {@code listener} on the server thread once a player who disconnected is out of the player list (review
     * finding 91), so syncs made then show them offline. Not called when the same player is already back (a rejoin
     * within the wait): their maps belong to the new session.
     */
    public static void onLeft(java.util.function.BiConsumer<MinecraftServer, UUID> listener) {
        LEFT_LISTENERS.add(listener);
    }

    /** End of tick: the leave work of everyone who is out of the player list now. */
    private static void drainLeft(MinecraftServer server) {
        if (LEFT.isEmpty()) {
            return;
        }
        boolean any = false;
        for (java.util.Iterator<Map.Entry<UUID, Left>> it = LEFT.entrySet().iterator(); it.hasNext(); ) {
            Map.Entry<UUID, Left> entry = it.next();
            ServerPlayer listed = server.getPlayerList().getPlayer(entry.getKey());
            Left left = entry.getValue();
            if (listed == left.player() && server.getTickCount() - left.tick() < LEFT_MAX_WAIT_TICKS) {
                continue;
            }
            it.remove();
            any = true;
            if (listed != null && listed != left.player()) {
                // Already back under a new session: its state stays, only the syncs below run.
                continue;
            }
            SHOP_COUNTS.remove(entry.getKey());
            REQUEST_NOTICES.remove(entry.getKey());
            for (java.util.function.BiConsumer<MinecraftServer, UUID> listener : LEFT_LISTENERS) {
                listener.accept(server, entry.getKey());
            }
        }
        if (any) {
            syncParties(server);
            syncNameStyles(server);
        }
    }

    /** Players owed a fresh Home after {@link #forgetShopCount}; any Home sent to them meanwhile settles it. */
    private static final java.util.Set<UUID> HOME_PUSHES = new java.util.HashSet<>();

    private static void flushHomePushes(MinecraftServer server) {
        if (HOME_PUSHES.isEmpty()) {
            return;
        }
        List<UUID> owed = List.copyOf(HOME_PUSHES);
        HOME_PUSHES.clear();
        for (UUID uuid : owed) {
            ServerPlayer online = server.getPlayerList().getPlayer(uuid);
            if (online != null) {
                sendHomeData(online);
            }
        }
    }

    // ---------------------------------------------------------------- party

    private static void sendPartyData(ServerPlayer player) {
        HubPayloads.PartyData data = buildPartyData(player);
        ServerPlayNetworking.send(player, data);
        remember(lastPartyData, player, data);
    }

    /** Set by {@link #syncParties}; the end of the tick rebuilds once (review findings 41 and 45). */
    private static volatile boolean partiesDirty;
    /**
     * What each online player was last sent, so the once-a-tick rebuild only sends what changed (review finding 41:
     * every sync sent about 3N payloads of O(N) size). Keyed by uuid, checked against the player object, so a
     * reconnect or respawn always gets a fresh copy; replaced every flush, so it only holds online players. Server
     * thread.
     */
    private static Map<UUID, Sent<HubPayloads.PartyData>> lastPartyData = new java.util.HashMap<>();
    private static Map<UUID, Sent<HubPayloads.FriendsData>> lastFriendsData = new java.util.HashMap<>();

    private record Sent<T>(ServerPlayer player, T data) {
    }

    private static <T> void remember(Map<UUID, Sent<T>> sent, ServerPlayer player, T data) {
        sent.put(player.getUUID(), new Sent<>(player, data));
    }

    /**
     * Party data (and the cached friends data, whose party-invite buttons follow the same party state) goes out to
     * everyone at the end of this tick. Review findings 41 and 45: this used to rebuild every player's data on the
     * spot, an O(N²) pass on every party or friend packet; now any number of calls in one tick cost one rebuild, and
     * players whose data didn't change get nothing. Any thread (it only sets a flag).
     */
    public static void syncParties(MinecraftServer server) {
        partiesDirty = true;
    }

    private static void flushParties(MinecraftServer server) {
        if (!partiesDirty) {
            return;
        }
        partiesDirty = false;
        Map<UUID, Sent<HubPayloads.PartyData>> sent = new java.util.HashMap<>();
        for (ServerPlayer online : server.getPlayerList().getPlayers()) {
            HubPayloads.PartyData data = buildPartyData(online);
            Sent<HubPayloads.PartyData> last = lastPartyData.get(online.getUUID());
            if (last == null || last.player() != online || !last.data().equals(data)) {
                ServerPlayNetworking.send(online, data);
            }
            sent.put(online.getUUID(), new Sent<>(online, data));
        }
        lastPartyData = sent;
        // Joining or leaving a party opens or closes the PARTY chat channel.
        ChatChannels.pushStateAll(server);
        pushCachedFriends(server);
    }

    /** Set by {@link #syncNameStyles}; {@link #flushNameStyles} sends once it may (features review finding 1). */
    private static volatile boolean nameStylesDirty;
    /** The server tick of the last name-style send (server thread). */
    private static int nameStylesSentAt = Integer.MIN_VALUE / 2;
    /** At most one name-style send per this many ticks; any number of calls in between cost one more send. */
    private static final int NAME_STYLES_GAP_TICKS = 10;

    /**
     * Everyone's LuckPerms prefix/suffix to everyone (online players only — LuckPerms only has their data loaded),
     * at the end of this tick, or {@link #NAME_STYLES_GAP_TICKS} after the last send when one just went out. Sent on
     * join/leave and when LuckPerms recalculates anyone. Features review finding 1: this rebuilt and sent every
     * player's styles to every player on the spot, so a flood of setting changes queued hundreds of kilobytes per
     * packet; now it only sets a flag, like {@link #syncParties}. Any thread.
     */
    public static void syncNameStyles(MinecraftServer server) {
        nameStylesDirty = true;
    }

    private static void flushNameStyles(MinecraftServer server) {
        int now = server.getTickCount();
        if (!nameStylesDirty || now - nameStylesSentAt < NAME_STYLES_GAP_TICKS) {
            return;
        }
        nameStylesDirty = false;
        nameStylesSentAt = now;
        sendNameStyles(server);
    }

    /**
     * Builds and sends the name styles now. A role icon ({@link net.ledok.eden_ld.chat.RoleIcons}) replaces the
     * prefix; its hover is in each receiver's language, so receivers get one payload per language.
     */
    private static void sendNameStyles(MinecraftServer server) {
        /** One player's style; {@code icon} null without a role icon. */
        record Shown(UUID uuid, String prefix, String suffix, String guildTag, int guildColor, int nameColor,
                     net.ledok.eden_ld.chat.RoleIcons.Icon icon, String title) {
        }
        List<Shown> styles = new ArrayList<>();
        var guilds = net.ledok.eden_ld.hub.guild.GuildManager.get(server);
        for (ServerPlayer online : server.getPlayerList().getPlayers()) {
            String[] parts = net.ledok.eden_ld.compat.LuckPermsCompat.prefixSuffix(online);
            var guild = HubSettings.showGuildTag(server, online.getUUID()) ? guilds.guildOf(online.getUUID()) : null;
            // Only a group's own name color: the config default is for the dark chat, not parchment.
            var nameColor = net.ledok.eden_ld.chat.LegacyText.color(net.ledok.eden_ld.compat.LuckPermsCompat.metaString(
                    online, net.ledok.eden_ld.chat.ChatStyle.META_NAME_COLOR));
            // The icon replaces only a role group's prefix (RoleIcons.look); another group's stays after it.
            var look = net.ledok.eden_ld.chat.RoleIcons.look(online, parts[0]);
            var icon = look.icon();
            // The shown title (1.3.134): clients draw it above the head, on hover cards and friends' cards.
            String title = net.ledok.eden_ld.hub.title.Titles.shown(server, online.getUUID());
            if (icon != null || !parts[0].isEmpty() || !parts[1].isEmpty() || guild != null || nameColor != null
                    || !title.isEmpty()) {
                styles.add(new Shown(online.getUUID(), look.prefix(), parts[1],
                        guild != null ? guild.tag : "", guild != null ? guild.color : 0,
                        nameColor != null ? nameColor.getValue() : -1, icon, title));
            }
        }
        // Vanished staff (1.3.140) are left out of what players who may not see them get: per language, a payload with
        // everyone (viewers) and one without them (the same object when nobody is vanished).
        java.util.Map<String, HubPayloads.NameStyles> byLocale = new java.util.HashMap<>();
        boolean anyVanished = net.ledok.eden_ld.hub.moderation.Vanish.onlineCount() > 0;
        for (ServerPlayer online : server.getPlayerList().getPlayers()) {
            boolean seesAll = !anyVanished || net.ledok.eden_ld.hub.moderation.Vanish.mayView(online);
            String language = net.ledok.eden_ld.chat.RoleIcons.locale(online);
            HubPayloads.NameStyles payload = byLocale.computeIfAbsent((seesAll ? "all:" : "shown:") + language,
                    key -> new HubPayloads.NameStyles(styles.stream()
                            .filter(style -> seesAll || !net.ledok.eden_ld.hub.moderation.Vanish.isVanished(style.uuid()))
                            .map(style -> new HubPayloads.NameStyle(
                            style.uuid(), style.prefix(), style.suffix(), style.guildTag(), style.guildColor(),
                            style.nameColor(),
                            style.icon() == null ? "" : Character.toString(style.icon().emoji().codepoint()),
                            style.icon() == null ? "" : net.ledok.eden_ld.chat.RoleIcons.shortName(
                                    style.icon().entry(), language), style.title())).toList()));
            ServerPlayNetworking.send(online, payload);
        }
    }

    public static void broadcastPartyChatLine(MinecraftServer server, Party party, Party.ChatLine line) {
        HubPayloads.PartyChatLine payload = new HubPayloads.PartyChatLine(
                new HubPayloads.ChatEntry(line.sender(), line.name(), line.text()));
        for (UUID member : party.members.keySet()) {
            ServerPlayer online = server.getPlayerList().getPlayer(member);
            // Audit L-19: the hub panel's party chat skips members who ignore the sender, server-side.
            if (online != null && (line.sender() == null || !IgnoreList.ignores(server, member, line.sender()))) {
                ServerPlayNetworking.send(online, payload);
            }
        }
    }

    private static HubPayloads.PartyData buildPartyData(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        boolean busy = BusyState.isBusy(player);
        if (server == null) {
            return emptyPartyData(busy);
        }
        PartyManager manager = PartyManager.get(server);
        Party party = manager.partyOf(player.getUUID());
        int maxSize = Math.max(2, EdenLD.CONFIG.hub.party_max_size);

        if (party == null) {
            List<HubPayloads.InviteRef> myInvites = new ArrayList<>();
            manager.invitesFor(player.getUUID()).forEach((inviter, invite) -> {
                Party inviting = invite.partyId() == null ? null : manager.byId(invite.partyId());
                myInvites.add(new HubPayloads.InviteRef(inviter, invite.inviterName(),
                        inviting == null ? "" : inviting.name));
            });
            List<HubPayloads.PartyRef> joinable = new ArrayList<>();
            for (Party open : manager.joinableFor(player)) {
                java.util.UUID openLeader = open.leader();
                joinable.add(new HubPayloads.PartyRef(open.id, open.name,
                        openLeader == null ? "?" : open.memberNames.getOrDefault(openLeader, "?"),
                        open.members.size(), maxSize));
            }
            // Solo players invite too — accepting creates the party.
            List<HubPayloads.PartyMember> candidates =
                    inviteCandidates(server, manager, player, null);
            List<HubPayloads.PartyMember> outgoing = new ArrayList<>();
            manager.soloOutgoingInvites(player.getUUID()).forEach((uuid, invite) ->
                    outgoing.add(new HubPayloads.PartyMember(uuid, invite.targetName(),
                            0, false, "", false)));
            return new HubPayloads.PartyData(busy, false, "", "", 0, 0, 0, maxSize,
                    List.of(), outgoing, candidates, List.of(), myInvites, joinable);
        }

        List<HubPayloads.PartyMember> members = new ArrayList<>();
        java.util.Set<UUID> viewerFriends = MinestarHook.friendUuids(player.getUUID());
        party.members.forEach((uuid, rank) -> {
            // A vanished member shows offline to those who may not see them (1.3.140).
            ServerPlayer online = net.ledok.eden_ld.hub.moderation.Vanish.visible(server, player, uuid);
            members.add(new HubPayloads.PartyMember(uuid,
                    party.memberNames.getOrDefault(uuid, "?"), rank.level,
                    online != null,
                    online != null ? online.level().dimension().location().getPath() : "", false,
                    manager.friendlyFireProtectionSuspended(uuid),
                    net.ledok.eden_ld.hub.profile.ProfileServer.mayView(server, player.getUUID(), uuid,
                            viewerFriends.contains(uuid))));
        });
        members.sort((a, b) -> b.rank() - a.rank());

        List<HubPayloads.PartyMember> outgoing = new ArrayList<>();
        manager.outgoingInvites(party.id).forEach((uuid, invite) ->
                outgoing.add(new HubPayloads.PartyMember(uuid, invite.targetName(),
                        0, false, "", false)));

        List<HubPayloads.PartyMember> candidates = party.mayInvite(player.getUUID())
                ? inviteCandidates(server, manager, player, party)
                : List.of();

        List<HubPayloads.ChatEntry> chat = new ArrayList<>(party.chatHistory.size());
        for (Party.ChatLine line : party.chatHistory) {
            chat.add(new HubPayloads.ChatEntry(line.sender(), line.name(), line.text()));
        }

        return new HubPayloads.PartyData(busy, true, party.tag, party.name,
                party.rank(player.getUUID()).level,
                party.invitePolicy.ordinal(), party.joinPolicy.ordinal(), maxSize,
                members, outgoing, candidates, chat, List.of(), List.of());
    }

    /** Online, party-less players this player hasn't already invited. */
    private static List<HubPayloads.PartyMember> inviteCandidates(MinecraftServer server,
            PartyManager manager, ServerPlayer player, Party party) {
        java.util.Set<UUID> friends = MinestarHook.friendUuids(player.getUUID());
        List<HubPayloads.PartyMember> candidates = new ArrayList<>();
        // The inviter's side once, not once per online player (review finding 41).
        PartyManager.InviterView view = manager.inviterView(player);
        for (ServerPlayer online : server.getPlayerList().getPlayers()) {
            if (online != player && view.stateFor(online) == PartyManager.InviteState.OK
                    && !net.ledok.eden_ld.hub.moderation.Vanish.hiddenFrom(player, online.getUUID())) {
                candidates.add(new HubPayloads.PartyMember(online.getUUID(),
                        online.getGameProfile().getName(), 0, true, "",
                        friends.contains(online.getUUID())));
            }
        }
        return candidates;
    }

    /**
     * {@link PartyManager#inviteState} plus the BusyLib gate the invite action applies, for one inviter and many
     * targets: the inviter's side is worked out once (review finding 41). Null view (no server): always IN_PARTY.
     */
    private static java.util.function.Function<ServerPlayer, PartyManager.InviteState> inviteStates(
            @Nullable PartyManager manager, ServerPlayer inviter) {
        if (manager == null) {
            return target -> PartyManager.InviteState.IN_PARTY;
        }
        if (BusyState.isBusy(inviter)) {
            return target -> PartyManager.InviteState.BUSY;
        }
        return manager.inviterView(inviter)::stateFor;
    }

    private static HubPayloads.PartyData emptyPartyData(boolean busy) {
        return new HubPayloads.PartyData(busy, false, "", "", 0, 0, 0, 2,
                List.of(), List.of(), List.of(), List.of(), List.of(), List.of());
    }

    private static void handlePartyAction(ServerPlayer player, HubPayloads.PartyAction action) {
        MinecraftServer server = player.getServer();
        if (server == null) {
            return;
        }
        PartyManager manager = PartyManager.get(server);
        Party party = manager.partyOf(player.getUUID());
        HubPayloads.PartyAction.Action kind = action.kind();

        // Review finding 41: a flood of party actions is cut to the bucket's rate (chat has its own guard).
        if (kind != HubPayloads.PartyAction.Action.CHAT && !HubRateLimit.PARTY_ACTION.tryAcquire(player)) {
            if (HubRateLimit.PARTY_ACTION.warnNow(player)) {
                fail(player, Component.translatable("message.eden_ld.hub.too_fast"));
            }
            return;
        }

        // Busy players may not grow a party (send invites, accept invites, join);
        // leaving/kicking/settings stay available.
        boolean growsParty = switch (kind) {
            case INVITE, ACCEPT_INVITE, JOIN -> true;
            default -> false;
        };
        if (growsParty && BusyState.isBusy(player)) {
            fail(player, Component.translatable("message.eden_ld.party.busy"));
            return;
        }

        // Review finding 41: only a real change resyncs everyone; a no-op (cancelling or declining an invite that
        // isn't there, a party setting while in no party) or a refusal only answers the actor.
        boolean changed = true;
        Component result = switch (kind) {
            case INVITE -> {
                // Solo players invite too — the party is created on acceptance.
                // Vanished staff (1.3.140) answer as if offline (a stale candidate list or a crafted packet).
                ServerPlayer target = net.ledok.eden_ld.hub.moderation.Vanish.visible(server, player, action.target());
                if (target == null) {
                    yield Component.translatable("message.eden_ld.party.not_online");
                }
                Component err = manager.invite(player, target);
                if (err == null) {
                    notifyInvited(target, party, player);
                }
                yield err;
            }
            case CANCEL_INVITE -> {
                changed = manager.cancelInvite(player.getUUID(), action.target());
                yield null;
            }
            case ACCEPT_INVITE -> manager.acceptInvite(player, action.target());
            case DECLINE_INVITE -> {
                changed = manager.declineInvite(player.getUUID(), action.target());
                yield null;
            }
            case JOIN -> manager.joinDirect(player, action.target());
            case LEAVE -> manager.leave(player);
            case KICK -> party == null ? null : manager.kick(server, party, player.getUUID(), action.target());
            case PROMOTE -> party == null ? null : manager.promote(party, player.getUUID(), action.target());
            case DEMOTE -> party == null ? null : manager.demote(party, player.getUUID(), action.target());
            case TRANSFER -> party == null ? null : manager.transfer(party, player.getUUID(), action.target());
            case DISBAND -> party == null ? null : manager.disband(server, party, player.getUUID());
            case RENAME -> party == null ? null : manager.rename(party, player.getUUID(), action.text());
            case SET_INVITE_POLICY -> party == null ? null : manager.setInvitePolicy(party, player.getUUID(),
                    Party.InvitePolicy.values()[Math.floorMod(action.value(), Party.InvitePolicy.values().length)]);
            case SET_JOIN_POLICY -> party == null ? null : manager.setJoinPolicy(party, player.getUUID(),
                    Party.JoinPolicy.values()[Math.floorMod(action.value(), Party.JoinPolicy.values().length)]);
            case CHAT -> ChatChannels.send(player, ChatChannels.Channel.PARTY, action.text());
        };

        if (result != null) {
            fail(player, result);
        }
        if (kind == HubPayloads.PartyAction.Action.CHAT) {
            return;
        }
        boolean needsParty = switch (kind) {
            case KICK, PROMOTE, DEMOTE, TRANSFER, DISBAND, RENAME, SET_INVITE_POLICY, SET_JOIN_POLICY -> true;
            default -> false;
        };
        // The actor always hears back at once (their tab resets after a refusal); everyone else at the end of the
        // tick, and only when something changed.
        sendPartyData(player);
        if (result == null && changed && !(needsParty && party == null)) {
            syncParties(server);
        }
    }

    // ---------------------------------------------------------------- dailies

    /** Sends the Dailies tab data (also keeps the Home card live). */
    public static void pushDailies(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        if (server == null || player.hasDisconnected()) {
            return;
        }
        DailyQuests.State state = DailyQuests.state(server, player.getUUID());
        // Guild XP shows on the cards only for players in a guild.
        boolean inGuild = net.ledok.eden_ld.hub.guild.GuildManager.get(server).guildOf(player.getUUID()) != null;
        List<HubPayloads.DailyEntry> entries = new ArrayList<>();
        for (int i = 0; i < state.slots().size(); i++) {
            DailyQuests.Slot slot = state.slots().get(i);
            var quest = slot.quest();
            if (quest == null) {
                entries.add(new HubPayloads.DailyEntry(i, Component.empty(), Component.empty(),
                        net.minecraft.resources.ResourceLocation.withDefaultNamespace("barrier"),
                        slot.progress(), 1, slot.claimed(), DailyReward.NONE.view(player), 0));
                continue;
            }
            // Titles/objectives are translate components: the client localizes game names,
            // ServerLang fills in server-authored keys for this player's language.
            entries.add(new HubPayloads.DailyEntry(i,
                    ServerLang.localize(player, quest.cardTitle()),
                    quest.name().isPresent()
                            ? ServerLang.localize(player, DailyObjectives.goal(quest.objective(), quest.target()))
                            : Component.empty(),
                    quest.icon(), DailyObjectives.shown(quest.objective(), quest.target(), slot.progress(), false),
                    DailyObjectives.shown(quest.objective(), quest.target(), quest.count(), true), slot.claimed(),
                    quest.rewards().view(player), inGuild ? quest.guildXpOrDefault() : 0));
        }
        int freeLeft = DailyQuests.freeRerollsLeft(player, state);
        long cost = DailyQuests.nextRerollCost(player, state);
        HubPayloads.RewardView bonus = DailyQuests.bonusReward().view(player);
        // The balance is only needed to price a paid reroll; skip the lookup otherwise.
        if (freeLeft > 0 || cost <= 0 || !EconomyCompat.available()) {
            ServerPlayNetworking.send(player, new HubPayloads.DailiesData(DailyQuests.millisUntilReset(), freeLeft,
                    cost, EconomyCompat.available(), -1, entries, bonus, state.bonusClaimed(), MinestarHook.platform()));
            return;
        }
        EconomyCompat.fetchBalance(player, (hasEconomy, balance) -> {
            if (!player.hasDisconnected()) {
                ServerPlayNetworking.send(player, new HubPayloads.DailiesData(DailyQuests.millisUntilReset(),
                        freeLeft, cost, hasEconomy, hasEconomy ? balance : -1, entries, bonus, state.bonusClaimed(),
                        MinestarHook.platform()));
            }
        });
    }

    public static void pushDailies(MinecraftServer server, UUID player) {
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        if (online != null) {
            pushDailies(online);
        }
    }

    private static void handleDailyAction(ServerPlayer player, HubPayloads.DailyAction action) {
        // Rewards and rerolls wait until the run or the tutorial is over.
        if (BusyLocks.refuse(player)) {
            pushDailies(player);
            return;
        }
        switch (action.kind()) {
            case CLAIM -> {
                Component error = DailyQuests.claim(player, action.slot());
                if (error != null) {
                    fail(player, error);
                }
                pushDailies(player);
            }
            case CLAIM_BONUS -> {
                Component error = DailyQuests.claimBonus(player);
                if (error != null) {
                    fail(player, error);
                }
                pushDailies(player);
            }
            case REROLL -> DailyQuests.reroll(player, action.slot(), error -> {
                if (error != null) {
                    fail(player, error);
                }
                pushDailies(player);
            });
        }
    }

    // ---------------------------------------------------------------- waystones

    private static volatile MinecraftServer currentServer;

    /** Everyone's destinations changed (a stone edited or removed, guild membership changed). */
    public static void refreshWaystones(MinecraftServer server) {
        server.getPlayerList().getPlayers().forEach(HubServer::sendWaystones);
    }

    /** Players whose waystone list goes out at the end of this tick, once (audit M-2). Server thread. */
    private static final java.util.Set<UUID> WAYSTONES_PENDING = new java.util.LinkedHashSet<>();

    /** {@link #sendWaystones} at the end of this tick, once however many requests and actions asked (audit M-2). */
    private static void queueWaystones(ServerPlayer player) {
        WAYSTONES_PENDING.add(player.getUUID());
    }

    private static void flushWaystones(MinecraftServer server) {
        if (WAYSTONES_PENDING.isEmpty()) {
            return;
        }
        List<UUID> pending = new ArrayList<>(WAYSTONES_PENDING);
        WAYSTONES_PENDING.clear();
        for (UUID uuid : pending) {
            ServerPlayer online = server.getPlayerList().getPlayer(uuid);
            if (online != null) {
                sendWaystones(online);
            }
        }
    }

    private static void sendWaystones(ServerPlayer player) {
        if (!WaystonesHook.LOADED || player.hasDisconnected()) {
            return;
        }
        MinecraftServer server = player.getServer();
        if (server == null) {
            return;
        }
        java.util.Set<UUID> friends = MinestarHook.friendUuids(player.getUUID());
        net.ledok.eden_ld.hub.guild.Guild guild = net.ledok.eden_ld.hub.guild.GuildManager.get(server)
                .guildOf(player.getUUID());
        List<HubPayloads.WaystoneEntry> entries = new ArrayList<>();
        for (WaystonesHook.Stone stone : WaystonesHook.targets(player)) {
            boolean sameDimension = stone.dimension().equals(player.level().dimension().location());
            int distance = sameDimension
                    ? (int) Math.round(Math.sqrt(player.blockPosition().distSqr(stone.pos())))
                    : -1;
            // Section precedence: yours, a guildmate's, a friend's, global, then anything else you activated.
            int category = player.getUUID().equals(stone.owner()) ? HubPayloads.WaystoneEntry.MINE
                    : stone.owner() != null && guild != null && guild.isMember(stone.owner()) ? HubPayloads.WaystoneEntry.GUILD
                    : stone.owner() != null && friends.contains(stone.owner()) ? HubPayloads.WaystoneEntry.FRIEND
                    : stone.global() ? HubPayloads.WaystoneEntry.GLOBAL
                    : HubPayloads.WaystoneEntry.ACTIVATED;
            String ownerName = stone.owner() == null ? "" : ownerName(server, stone);
            entries.add(new HubPayloads.WaystoneEntry(stone.id(),
                    stone.alias() != null ? stone.alias() : stone.name(),
                    stone.alias() != null ? stone.name() : Component.empty(),
                    stone.dimension().toString(), distance, category, ownerName, stone.favorite()));
        }
        entries.sort(java.util.Comparator.comparing(e -> e.name().getString().toLowerCase(java.util.Locale.ROOT)));
        ServerPlayNetworking.send(player, new HubPayloads.WaystonesData(BusyState.isBusy(player),
                HubTeleportRules.cooldownMillisLeft(player.getUUID()),
                HubTeleportRules.pvpMillisLeft(player.getUUID()), entries, favoriteOrder(server, player.getUUID())));
    }

    /** Where the player's own order of favorite waystones is kept (hub data). */
    private static final String WAYSTONE_ORDER = "waystone_order";

    /** The player's order of their favorite waystones (ids; favorites not in it follow, by name). */
    static List<java.util.UUID> favoriteOrder(MinecraftServer server, java.util.UUID player) {
        net.minecraft.nbt.ListTag list = HubData.get(server).peek(player)
                .getList(WAYSTONE_ORDER, net.minecraft.nbt.Tag.TAG_INT_ARRAY);
        List<java.util.UUID> order = new ArrayList<>(list.size());
        for (net.minecraft.nbt.Tag tag : list) {
            order.add(net.minecraft.nbt.NbtUtils.loadUUID(tag));
        }
        return order;
    }

    private static void setFavoriteOrder(MinecraftServer server, java.util.UUID player, List<java.util.UUID> order) {
        net.minecraft.nbt.ListTag list = new net.minecraft.nbt.ListTag();
        java.util.Set<java.util.UUID> seen = new java.util.HashSet<>();
        for (java.util.UUID id : order) {
            if (list.size() >= HubPayloads.WaystoneOrder.MAX) {
                break;
            }
            if (seen.add(id)) {
                list.add(net.minecraft.nbt.NbtUtils.createUUID(id));
            }
        }
        HubData.get(server).player(player).put(WAYSTONE_ORDER, list);
    }

    /** Live name when online, else Waystones' remembered name, else the server's profile cache. */
    private static String ownerName(MinecraftServer server, WaystonesHook.Stone stone) {
        ServerPlayer online = server.getPlayerList().getPlayer(stone.owner());
        if (online != null) {
            return online.getGameProfile().getName();
        }
        if (!stone.ownerName().isEmpty()) {
            return stone.ownerName();
        }
        return server.getProfileCache() == null ? ""
                : server.getProfileCache().get(stone.owner()).map(com.mojang.authlib.GameProfile::getName).orElse("");
    }

    /** Eden's rules first (busy, PvP block, cooldown); Waystones then only validates and moves the player. */
    private static void teleportToWaystone(ServerPlayer player, UUID waystone) {
        if (!WaystonesHook.LOADED) {
            return;
        }
        Component refused = BusyState.isBusy(player)
                ? BusyState.getReasons(player.getUUID()).contains(BusyLocks.TUTORIAL) ? BusyLocks.reason(player)
                : Component.translatable("message.eden_ld.waystones.busy")
                : HubTeleportRules.pvpMillisLeft(player.getUUID()) > 0
                ? Component.translatable("message.eden_ld.waystones.pvp")
                : HubTeleportRules.cooldownMillisLeft(player.getUUID()) > 0
                ? Component.translatable("message.eden_ld.waystones.cooldown")
                : null;
        if (refused == null && teleportInFlight(player.getUUID())) {
            refused = Component.translatable("message.eden_ld.waystones.cooldown");
        }
        if (refused != null) {
            ServerPlayNetworking.send(player, new HubPayloads.WaystoneTeleportResult(false, refused));
            queueWaystones(player);
            return;
        }
        // Audit L-3: the cooldown is stamped only when Waystones reports back, so several packets could each queue a
        // teleport before it. A provisional in-flight mark refuses the others until the first one finishes.
        UUID uuid = player.getUUID();
        TELEPORT_IN_FLIGHT.put(uuid, System.currentTimeMillis() + TELEPORT_IN_FLIGHT_MS);
        try {
            WaystonesHook.teleport(player, waystone, error -> {
                TELEPORT_IN_FLIGHT.remove(uuid);
                teleportDone(player, error);
            });
        } catch (RuntimeException e) {
            TELEPORT_IN_FLIGHT.remove(uuid);
            throw e;
        }
    }

    /**
     * Players with a hub waystone teleport queued and not reported back yet (audit L-3), with when the mark lapses: a
     * Waystones path that never calls back must not lock the player out.
     */
    private static final Map<UUID, Long> TELEPORT_IN_FLIGHT = new java.util.concurrent.ConcurrentHashMap<>();
    private static final long TELEPORT_IN_FLIGHT_MS = 10_000;

    private static boolean teleportInFlight(UUID player) {
        Long until = TELEPORT_IN_FLIGHT.get(player);
        if (until == null) {
            return false;
        }
        if (until < System.currentTimeMillis()) {
            TELEPORT_IN_FLIGHT.remove(player);
            return false;
        }
        return true;
    }

    private static void teleportDone(ServerPlayer player, @Nullable Component error) {
        if (player.hasDisconnected()) {
            return;
        }
        if (error == null) {
            HubTeleportRules.markTeleported(player);
        }
        ServerPlayNetworking.send(player, new HubPayloads.WaystoneTeleportResult(error == null,
                error == null ? Component.empty() : error));
        if (error != null) {
            sendWaystones(player);
        }
    }

    // ---------------------------------------------------------------- settings

    /** Settings (and with them the hub theme) to an online player — on join, unlock, or lock. */
    public static void pushSettings(MinecraftServer server, UUID player) {
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        if (online != null) {
            sendSettings(online);
        }
    }

    public static void sendSettings(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        if (server == null) {
            return;
        }
        // The chat flags first: the Settings page rebuilt for SettingsData then shows them as they are.
        if (ServerPlayNetworking.canSend(player, HubPayloads.ChatFlags.TYPE)) {
            ServerPlayNetworking.send(player, new HubPayloads.ChatFlags(HubSettings.chatFlags(server, player.getUUID())));
        }
        ServerPlayNetworking.send(player, new HubPayloads.SettingsData(
                HubSettings.partyInvitesFrom(server, player.getUUID()).ordinal(), MinestarHook.social(),
                HubSettings.theme(server, player.getUUID()),
                HubSettings.availableThemes(server, player.getUUID()),
                net.ledok.eden_ld.hub.guild.GuildManager.get(server).guildOf(player.getUUID()) != null,
                HubSettings.showGuildTag(server, player.getUUID()),
                HubSettings.messagesFrom(server, player.getUUID(), HubSettings.CHAT_DEATHS).ordinal(),
                HubSettings.messagesFrom(server, player.getUUID(), HubSettings.CHAT_ADVANCEMENTS).ordinal(),
                HubSettings.hiddenMask(server, player.getUUID()),
                HubSettings.hidden(server, player.getUUID(), HubSettings.CHAT_FOCUS),
                HubSettings.mentionVolume(server, player.getUUID()),
                HubSettings.profileVisibleTo(server, player.getUUID()).ordinal(),
                HubSettings.intSetting(server, player.getUUID(), HubSettings.NOTIFY_STYLE),
                HubSettings.intSetting(server, player.getUUID(), HubSettings.NOTIFY_COLOR),
                HubSettings.intSetting(server, player.getUUID(), HubSettings.NOTIFY_OFF),
                HubSettings.intSetting(server, player.getUUID(), HubSettings.SEEN_TABS),
                HubSettings.intSetting(server, player.getUUID(), HubSettings.HUB_LANGUAGE),
                net.ledok.eden_ld.hub.profile.LookRules.get(server, net.ledok.eden_ld.hub.profile.LookRules.Kind.THEME)
                        .offersFor(HubSettings.availableThemes(server, player.getUUID())),
                HubSettings.themeIconsOff(server, player.getUUID()),
                HubSettings.intSetting(server, player.getUUID(), HubSettings.CHAT_NOTIFY),
                HubSettings.chatMutes(server, player.getUUID()),
                HubSettings.duels(server, player.getUUID(), HubSettings.DUELS_SKIP_LOSS_WARNING),
                HubSettings.duels(server, player.getUUID(), HubSettings.DUELS_PERSONAL_CHALLENGES),
                HubSettings.tabShows(server, player.getUUID())));
        // Only with Xaero's minimap on the server: otherwise the map switches would do nothing.
        if (net.ledok.eden_ld.compat.xaero.XaeroHook.LOADED
                && ServerPlayNetworking.canSend(player, HubPayloads.MapSharingData.TYPE)) {
            ServerPlayNetworking.send(player, new HubPayloads.MapSharingData(
                    HubSettings.mapHidden(server, player.getUUID())));
        }
        if (ServerPlayNetworking.canSend(player, HubPayloads.DmPrivacyData.TYPE)) {
            ServerPlayNetworking.send(player, new HubPayloads.DmPrivacyData(
                    HubSettings.dmOff(server, player.getUUID())));
        }
        // Only while Arenas_LD asks Eden about invites: otherwise the switches would do nothing.
        if (net.ledok.eden_ld.compat.arenas.ArenasHook.invitesFiltered()
                && ServerPlayNetworking.canSend(player, HubPayloads.ActivityInvitesData.TYPE)) {
            ServerPlayNetworking.send(player, new HubPayloads.ActivityInvitesData(
                    HubSettings.activityInvitesOff(server, player.getUUID())));
        }
    }

    /**
     * Whether a setting change or theme pick may run (features review finding 1: these had no rate limit). A refused
     * one is dropped; at most once a second the player hears "slow down" and gets their real settings back, so a
     * switch that moved on their screen snaps back to what the server kept.
     */
    private static boolean settingAllowed(ServerPlayer player) {
        if (HubRateLimit.SETTING_CHANGE.tryAcquire(player)) {
            return true;
        }
        if (HubRateLimit.SETTING_CHANGE.warnNow(player)) {
            player.displayClientMessage(Component.translatable("message.eden_ld.hub.too_fast")
                    .withStyle(net.minecraft.ChatFormatting.YELLOW), true);
            sendSettings(player);
        }
        return false;
    }

    private static void changeSetting(ServerPlayer player, HubPayloads.SettingChange change) {
        MinecraftServer server = player.getServer();
        if (server == null) {
            return;
        }
        // Features review finding 1: HubSettings.set says "changed" for any valid value, the same one included, so a
        // repeated packet re-ran the server-wide syncs below. Those keys count as changed only when the stored data
        // really differs (a copy of the player's small hub tag, at most a couple of times a second).
        boolean resyncs = HubSettings.PARTY_INVITES_FROM.equals(change.key())
                || HubSettings.SHOW_GUILD_TAG.equals(change.key()) || HubSettings.HUB_LANGUAGE.equals(change.key())
                || HubSettings.PROFILE_VISIBLE_TO.equals(change.key());
        net.minecraft.nbt.CompoundTag before = resyncs ? HubData.get(server).peek(player.getUUID()).copy() : null;
        boolean changed = HubSettings.set(server, player.getUUID(), change.key(), change.value())
                && (before == null || !before.equals(HubData.get(server).peek(player.getUUID())));
        // A new hub language: role icons' hovers (name styles) follow it.
        if (changed && (HubSettings.PARTY_INVITES_FROM.equals(change.key()) || HubSettings.SHOW_GUILD_TAG.equals(change.key())
                || HubSettings.HUB_LANGUAGE.equals(change.key()))) {
            // Who may invite this player changed: everyone's candidate lists and buttons follow.
            syncParties(server);
            syncNameStyles(server);
        }
        if (changed && HubSettings.PROFILE_VISIBLE_TO.equals(change.key())) {
            // Everyone's Profile buttons for this player follow (Friends, party and guild lists).
            syncParties(server);
            net.ledok.eden_ld.hub.guild.GuildServer.syncAll(server);
        }
        sendSettings(player);
        if (changed && HubSettings.HUB_LANGUAGE.equals(change.key())) {
            // Server-side texts (daily quest names, reward notes) follow the hub language.
            pushDailies(player);
        }
    }

    // ---------------------------------------------------------------- friends

    /**
     * Fetches the player's friends (throttled unless {@code force}) and sends the tab data;
     * {@code then} runs on the server thread after sending.
     */
    private static void sendFriendsData(ServerPlayer player, boolean force, @Nullable Runnable then) {
        MinestarHook.fetchFriends(player, force, snapshot -> {
            if (player.hasDisconnected()) {
                return;
            }
            sendFriends(player, snapshot);
            if (then != null) {
                then.run();
            }
        });
    }

    /**
     * Server population changed: re-send friends data built from each player's cached
     * profile (no platform calls) so "on this server" markers stay live.
     */
    private static void pushCachedFriends(MinecraftServer server) {
        if (!MinestarHook.social()) {
            return;
        }
        Map<UUID, Sent<HubPayloads.FriendsData>> sent = new java.util.HashMap<>();
        for (ServerPlayer online : server.getPlayerList().getPlayers()) {
            FriendSnapshot snapshot = MinestarHook.cachedFriends(online.getUUID());
            if (snapshot != null) {
                HubPayloads.FriendsData data = buildFriendsData(online, snapshot);
                // Review finding 41: unchanged data isn't sent again.
                Sent<HubPayloads.FriendsData> last = lastFriendsData.get(online.getUUID());
                if (last == null || last.player() != online || !last.data().equals(data)) {
                    ServerPlayNetworking.send(online, data);
                }
                sent.put(online.getUUID(), new Sent<>(online, data));
            }
        }
        lastFriendsData = sent;
    }

    /** Friends data straight to one player (a request or their own change), remembered for the next flush. */
    private static void sendFriends(ServerPlayer player, @Nullable FriendSnapshot snapshot) {
        HubPayloads.FriendsData data = buildFriendsData(player, snapshot);
        ServerPlayNetworking.send(player, data);
        remember(lastFriendsData, player, data);
    }

    /**
     * A friend or player card's background. Features review finding 9: backgrounds live in the wardrobe files since
     * 1.3.134, and until a player's file is read their background is the default, so cards built meanwhile (every
     * fresh join, offline friends) stayed blank until some later resend. Once the file is in, the parties and friends
     * resync (one coalesced rebuild; players whose data didn't change get nothing).
     */
    private static String cardBackground(MinecraftServer server, UUID player) {
        String background = HubSettings.background(server, player);
        if (!net.ledok.eden_ld.hub.wardrobe.WardrobeStore.isLoaded(player) && BACKGROUND_WAITS.add(player)) {
            net.ledok.eden_ld.hub.wardrobe.WardrobeStore.whenLoaded(server, player, () -> {
                BACKGROUND_WAITS.remove(player);
                syncParties(server);
            });
        }
        return background;
    }

    /** Players whose wardrobe read already has a card resync waiting ({@link #cardBackground}); server thread. */
    private static final java.util.Set<UUID> BACKGROUND_WAITS = new java.util.HashSet<>();

    /**
     * A vanished friend's "last seen" for someone who may not see them (1.3.140 review): when they were last visible,
     * so the card neither turns into plain "offline" nor says "just now"; unknown: what the friends data says unless
     * that is about now (local mode stamps online players), else 0.
     */
    private static long hiddenLastSeen(MinecraftServer server, FriendSnapshot.Friend friend) {
        ServerPlayer real = server.getPlayerList().getPlayer(friend.uuid());
        long visible = real == null ? 0 : net.ledok.eden_ld.hub.moderation.Vanish.lastVisible(real);
        if (visible > 0) {
            return visible;
        }
        long seen = friend.lastSeenMillis();
        return seen > 0 && System.currentTimeMillis() - seen > 5 * 60_000L ? seen : 0L;
    }

    private static HubPayloads.FriendsData buildFriendsData(ServerPlayer player, @Nullable FriendSnapshot snapshot) {
        MinecraftServer server = player.getServer();
        PartyManager manager = server == null ? null : PartyManager.get(server);
        java.util.function.Function<ServerPlayer, PartyManager.InviteState> inviteState = inviteStates(manager, player);
        List<HubPayloads.FriendEntry> friends = new ArrayList<>();
        List<HubPayloads.RequestEntry> incoming = new ArrayList<>();
        List<HubPayloads.RequestEntry> outgoing = new ArrayList<>();
        java.util.Map<UUID, Integer> relations = new java.util.HashMap<>();

        if (snapshot != null) {
            for (FriendSnapshot.Friend friend : snapshot.friends()) {
                ServerPlayer inGame = server == null ? null : net.ledok.eden_ld.hub.moderation.Vanish.visible(server, player, friend.uuid());
                // A vanished friend (1.3.140) shows offline, not "online elsewhere".
                boolean hidden = server != null && net.ledok.eden_ld.hub.moderation.Vanish.hiddenFrom(player, friend.uuid());
                int presence = inGame != null ? HubPayloads.FriendEntry.ON_SERVER
                        : friend.online() && !hidden ? HubPayloads.FriendEntry.ONLINE
                        : HubPayloads.FriendEntry.OFFLINE;
                // Hidden: no "last seen just now" (local mode stamps online players) and no pack they play.
                String packSearch = hidden ? "" : (String.join(" ", friend.playing()) + " "
                        + String.join(" ", friend.playingIds())).toLowerCase(java.util.Locale.ROOT);
                friends.add(new HubPayloads.FriendEntry(friend.uuid(), friend.nickname(), presence,
                        hidden ? hiddenLastSeen(server, friend) : friend.lastSeenMillis(),
                        hidden ? "" : String.join(", ", friend.playing()),
                        packSearch,
                        inGame != null ? inGame.level().dimension().location().toString() : "",
                        inGame != null ? inviteState.apply(inGame).ordinal()
                                : PartyManager.InviteState.IN_PARTY.ordinal(),
                        server != null && net.ledok.eden_ld.hub.profile.ProfileServer.mayView(
                                server, player.getUUID(), friend.uuid(), true),
                        server == null ? "" : cardBackground(server, friend.uuid())));
                relations.put(friend.uuid(), HubPayloads.ServerPlayerEntry.FRIEND);
            }
            for (FriendSnapshot.Request request : snapshot.incoming()) {
                incoming.add(new HubPayloads.RequestEntry(request.uuid(), request.nickname(), request.sentAtMillis()));
                relations.put(request.uuid(), HubPayloads.ServerPlayerEntry.INCOMING);
            }
            for (FriendSnapshot.Request request : snapshot.outgoing()) {
                outgoing.add(new HubPayloads.RequestEntry(request.uuid(), request.nickname(), request.sentAtMillis()));
                relations.put(request.uuid(), HubPayloads.ServerPlayerEntry.OUTGOING);
            }
        }
        // On this server first, then online elsewhere, then offline; by name within each.
        friends.sort(java.util.Comparator
                .comparingInt((HubPayloads.FriendEntry f) -> -f.presence())
                .thenComparing(f -> f.name().toLowerCase(java.util.Locale.ROOT)));

        List<HubPayloads.ServerPlayerEntry> players = new ArrayList<>();
        if (server != null) {
            for (ServerPlayer online : server.getPlayerList().getPlayers()) {
                if (online != player && !net.ledok.eden_ld.hub.moderation.Vanish.hiddenFrom(player, online.getUUID())) {
                    int relation = relations.getOrDefault(online.getUUID(), HubPayloads.ServerPlayerEntry.NONE);
                    players.add(new HubPayloads.ServerPlayerEntry(online.getUUID(),
                            online.getGameProfile().getName(), relation,
                            inviteState.apply(online).ordinal(),
                            net.ledok.eden_ld.hub.profile.ProfileServer.mayView(server, player.getUUID(),
                                    online.getUUID(), relation == HubPayloads.ServerPlayerEntry.FRIEND),
                            // The card shows their background whatever their privacy setting (that guards the page).
                            cardBackground(server, online.getUUID())));
                }
            }
        }
        players.sort(java.util.Comparator.comparing(e -> e.name().toLowerCase(java.util.Locale.ROOT)));
        return new HubPayloads.FriendsData(snapshot != null, friends, incoming, outgoing, players);
    }

    private static void handleFriendAction(ServerPlayer player, HubPayloads.FriendAction action) {
        MinecraftServer server = player.getServer();
        UUID target = action.target();
        if (server == null || !MinestarHook.social() || target.equals(player.getUUID())) {
            return;
        }
        // Review findings 37 and 45: a cooldown in every mode (local actions used to run unthrottled).
        if (!HubRateLimit.FRIEND_ACTION.tryAcquire(player)) {
            if (HubRateLimit.FRIEND_ACTION.warnNow(player)) {
                fail(player, Component.translatable("message.eden_ld.friends.rate_limited"));
            }
            return;
        }
        String targetName = friendName(server, player, target);
        HubPayloads.FriendAction.Action kind = action.kind();

        MinestarHook.FriendCallback done = (error, accepted) -> {
            if (error != null) {
                fail(player, error);
                // Review findings 37 and 45: a refusal changed nothing, so no forced platform re-fetch for both
                // sides and no resync; the actor's tab is re-sent from the throttled fetch so its buttons reset.
                if (!player.hasDisconnected()) {
                    sendFriendsData(player, false, null);
                }
                return;
            }
            player.sendSystemMessage(friendMessage(kind, accepted, targetName)
                    .withStyle(ChatFormatting.GREEN));
            ServerPlayer other = server.getPlayerList().getPlayer(target);
            if (other != null && (kind == HubPayloads.FriendAction.Action.ADD
                    || kind == HubPayloads.FriendAction.Action.ACCEPT)) {
                notifyFriendTarget(other, player, accepted);
            }
            refreshAfterFriendChange(server, player, target);
        };

        switch (kind) {
            case ADD, ACCEPT -> MinestarHook.addFriend(player, target, targetName, done);
            case DECLINE, CANCEL, REMOVE -> MinestarHook.removeFriend(player, target, done);
        }
    }

    private static net.minecraft.network.chat.MutableComponent friendMessage(
            HubPayloads.FriendAction.Action kind, boolean accepted, String name) {
        String key = switch (kind) {
            case ADD, ACCEPT -> accepted ? "now_friends" : "request_sent";
            case DECLINE -> "declined";
            case CANCEL -> "cancelled";
            case REMOVE -> "removed";
        };
        return Component.translatable("message.eden_ld.friends." + key, name);
    }

    private static void notifyFriendTarget(ServerPlayer target, ServerPlayer actor, boolean accepted) {
        String actorName = actor.getGameProfile().getName();
        MinecraftServer server = target.getServer();
        if (!accepted && server != null && IgnoreList.ignores(server, target.getUUID(), actor.getUUID())) {
            // A request from someone they ignore waits in the panel without a notice.
            return;
        }
        if (accepted) {
            target.sendSystemMessage(Component.translatable("message.eden_ld.friends.accepted_you", actorName)
                    .withStyle(ChatFormatting.GREEN));
            return;
        }
        // Review finding 45: an ADD/CANCEL loop used to put a request line in the target's chat every time.
        Map<UUID, Long> heard = REQUEST_NOTICES.computeIfAbsent(target.getUUID(), uuid -> new java.util.HashMap<>());
        long now = System.currentTimeMillis();
        heard.values().removeIf(at -> now - at >= REQUEST_NOTICE_GAP_MS);
        if (heard.putIfAbsent(actor.getUUID(), now) != null) {
            return;
        }
        target.sendSystemMessage(Component.translatable("message.eden_ld.friends.incoming", actorName)
                .withStyle(ChatFormatting.GOLD)
                .append(Component.translatable("message.eden_ld.party.invited_open")
                        .withStyle(ChatFormatting.AQUA, ChatFormatting.UNDERLINE)
                        .withStyle(style -> style.withClickEvent(
                                new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/hub")))));
    }

    /**
     * A friend request notice goes to the same target from the same sender at most this often (review finding 45).
     * Target → (sender → when they last heard); a target's entry goes when they leave. Server thread.
     */
    private static final long REQUEST_NOTICE_GAP_MS = 60_000;
    private static final Map<UUID, Map<UUID, Long>> REQUEST_NOTICES = new java.util.HashMap<>();

    /**
     * Both sides re-fetch (the change lands in both profiles) and get fresh tab data; party data follows, since friend
     * flags drive invite sorting, the friends-only invite and join modes and profile buttons. All of those are about
     * this pair only, so only the two players get new party data (review finding 45: each friend action used to run
     * two server-wide syncParties); each side's fetch re-sends both, so whichever answers last leaves both views
     * built from both fresh friend lists.
     */
    private static void refreshAfterFriendChange(MinecraftServer server, ServerPlayer player, UUID target) {
        Runnable pair = () -> {
            if (!player.hasDisconnected()) {
                sendPartyData(player);
            }
            ServerPlayer other = server.getPlayerList().getPlayer(target);
            if (other != null) {
                sendPartyData(other);
            }
        };
        sendFriendsData(player, true, pair);
        ServerPlayer other = server.getPlayerList().getPlayer(target);
        if (other != null) {
            // Their "friends only" invite setting may have just flipped for this pair.
            sendFriendsData(other, true, pair);
        }
    }

    private static String friendName(MinecraftServer server, ServerPlayer player, UUID target) {
        ServerPlayer online = server.getPlayerList().getPlayer(target);
        if (online != null) {
            return online.getGameProfile().getName();
        }
        FriendSnapshot snapshot = MinestarHook.cachedFriends(player.getUUID());
        String name = snapshot == null ? null : snapshot.nicknameOf(target);
        return name != null ? name : "?";
    }

    private static void notifyInvited(ServerPlayer target, Party party, ServerPlayer inviter) {
        Component text = party != null
                ? Component.translatable("message.eden_ld.party.invited",
                        inviter.getGameProfile().getName(), party.title())
                : Component.translatable("message.eden_ld.party.invited_solo",
                        inviter.getGameProfile().getName());
        target.sendSystemMessage(text.copy()
                .withStyle(ChatFormatting.GOLD)
                .append(Component.translatable("message.eden_ld.party.invited_open")
                        .withStyle(ChatFormatting.AQUA, ChatFormatting.UNDERLINE)
                        .withStyle(style -> style.withClickEvent(
                                new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/hub")))));
    }

    /** Red chat line, plus a toast on the hub if it's open (chat is hidden behind it). */
    private static void fail(ServerPlayer player, Component message) {
        player.sendSystemMessage(message.copy().withStyle(ChatFormatting.RED));
        ServerPlayNetworking.send(player, new HubPayloads.HubNotice(message));
    }
}
