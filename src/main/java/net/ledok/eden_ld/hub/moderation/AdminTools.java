package net.ledok.eden_ld.hub.moderation;

import com.mojang.brigadier.tree.CommandNode;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.api.hub.EdenDailyApi;
import net.ledok.eden_ld.chat.emoji.EmojiRegistry;
import net.ledok.eden_ld.chat.emoji.FavoriteBonus;
import net.ledok.eden_ld.command.CommandDump;
import net.ledok.eden_ld.command.EdenPermissions;
import net.ledok.eden_ld.command.OpOnlyCommands;
import net.ledok.eden_ld.compat.LuckPermsCompat;
import net.ledok.eden_ld.hub.HubPayloads;
import net.ledok.eden_ld.hub.HubServer;
import net.ledok.eden_ld.hub.HubSettings;
import net.ledok.eden_ld.hub.activity.Activities;
import net.ledok.eden_ld.hub.activity.ActivitySource;
import net.ledok.eden_ld.hub.daily.DailyQuests;
import net.ledok.eden_ld.hub.party.Party;
import net.ledok.eden_ld.hub.party.PartyManager;
import net.ledok.eden_ld.hub.profile.ProfileServer;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * The server side of the Moderation window's admin tools — the player page's Unlocks, Dailies,
 * Dungeons and Emojis tabs, and the Activities, Reports, Guilds (one guild's detail: {@link GuildDesk}), Parties
 * and Server sections. Each area is guarded by the node its command uses, and each action calls what the command
 * calls. One request / data / action payload trio serves them all; the data is NBT (components as JSON). The
 * Activities section also polls a light live payload ({@link ActivityAdminData}).
 */
public final class AdminTools {

    public static final String UNLOCKS = "unlocks", DAILIES = "dailies", DUNGEONS = "dungeons", EMOJIS = "emojis",
            GUILDS = "guilds", PARTIES = "parties", SERVER = "server", ACTIVITIES = "activities", WORLD = "world",
            REPORTS = "reports", GUILD = "guild", POLL = "poll";
    /** A staff party disband's reason at most (1.3.140; the Parties section's field has the same cap). */
    public static final int PARTY_REASON_MAX = 120;

    private AdminTools() {
    }

    public static void initialize() {
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.AdminRequest.TYPE,
                (payload, context) -> context.server().execute(() -> send(context.player(), payload.area(), payload.target())));
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.AdminAction.TYPE,
                (payload, context) -> context.server().execute(() -> act(context.player(), payload)));
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.ActivityLiveRequest.TYPE,
                (payload, context) -> context.server().execute(() -> sendLive(context.player(), payload.selected())));
        GuildDesk.initialize();
        PlayerSummary.initialize();
        StaffAudit.initialize();
        StaffLogDesk.initialize();
        ModerationConfig.initialize();
        // 1.3.140: staff chat, on duty, vanish (their attachments register here, before any player file is read).
        StaffChat.initialize();
        StaffDuty.initialize();
        Vanish.initialize();
    }

    private static boolean may(ServerPlayer admin, String node) {
        return LuckPermsCompat.hasPermission(admin, node);
    }

    private static boolean allowed(ServerPlayer admin, String area) {
        return switch (area) {
            case UNLOCKS -> may(admin, EdenPermissions.THEMES) || may(admin, EdenPermissions.BACKGROUNDS);
            case DAILIES -> may(admin, EdenPermissions.DAILIES);
            case DUNGEONS, ACTIVITIES -> may(admin, EdenPermissions.DUNGEONS);
            case EMOJIS -> may(admin, EdenPermissions.EMOJIS);
            case GUILDS, GUILD -> may(admin, EdenPermissions.GUILDS);
            case PARTIES -> may(admin, EdenPermissions.PARTIES);
            case SERVER -> may(admin, EdenPermissions.EMOJIS) || may(admin, EdenPermissions.COMMANDS);
            case WORLD -> may(admin, EdenPermissions.WORLD);
            case REPORTS -> may(admin, EdenPermissions.REPORTS);
            case POLL -> may(admin, EdenPermissions.POLL);
            // The player page's summary and buttons (1.3.138): each button checks its own right too.
            case PlayerSummary.INFO, PlayerSummary.ACTIONS -> PlayerSummary.mayView(admin);
            // The player page's Titles tab and states row (1.3.140): each part checks its own node too.
            // And the read-only Economy tab (1.3.141), which checks Economy_LD's node there.
            case PlayerRows.TITLES, PlayerRows.STATES, PlayerRows.ECONOMY -> PlayerRows.mayView(admin);
            // The Staff log (1.3.139): anyone in the window; StaffLogDesk decides whose entries.
            case StaffLogDesk.AREA -> StaffLogDesk.mayView(admin);
            // Rules, punish presets and reply templates (1.3.139, config/eden_ld/moderation.json).
            case ModerationConfig.AREA -> ModerationConfig.mayView(admin);
            // The punish form with a rule and a report ref, and Change (1.3.139): each checks its BanHammer commands.
            case PunishStaff.AREA -> PunishStaff.mayAct(admin);
            default -> false;
        };
    }

    // ---------------------------------------------------------------- data

    private static void send(ServerPlayer admin, String area, UUID target) {
        if (!allowed(admin, area)) {
            return;
        }
        if (PlayerSummary.INFO.equals(area)) {
            // Gathered off the server thread; PlayerSummary sends the answer itself.
            PlayerSummary.send(admin, target);
            return;
        }
        if (PlayerRows.TITLES.equals(area) || PlayerRows.STATES.equals(area) || PlayerRows.ECONOMY.equals(area)) {
            // Titles wait for an offline player's wardrobe file, Economy for Economy_LD's database; PlayerRows
            // (PlayerEconomy) sends the answer itself.
            PlayerRows.send(admin, area, target);
            return;
        }
        if (StaffLogDesk.AREA.equals(area)) {
            // Filtered (or searched off the server thread) and answered there.
            StaffLogDesk.request(admin);
            return;
        }
        if (ModerationConfig.AREA.equals(area)) {
            // Checked for changes off the server thread when due; ModerationConfig answers.
            ModerationConfig.request(admin);
            return;
        }
        MinecraftServer server = admin.server;
        // An offline target's wardrobe is read from their file first (a moment), after any change queued before.
        if (UNLOCKS.equals(area) && target != null && !net.ledok.eden_ld.hub.wardrobe.WardrobeStore.isLoaded(target)) {
            net.ledok.eden_ld.hub.wardrobe.WardrobeStore.whenLoaded(server, target, () -> {
                if (!admin.hasDisconnected()) {
                    send(admin, area, target);
                }
            });
            return;
        }
        CompoundTag data = switch (area) {
            case UNLOCKS -> unlocks(admin, server, target);
            case DAILIES -> dailies(server, target);
            case DUNGEONS -> dungeons(server, target);
            case EMOJIS -> emojis(server, target);
            case GUILDS -> GuildDesk.list(admin, server);
            case GUILD -> GuildDesk.data(admin, server, target);
            case PARTIES -> parties(admin, server);
            case SERVER -> serverData(admin, server);
            case ACTIVITIES -> activities(admin, server);
            case WORLD -> net.ledok.eden_ld.world.WorldAdmin.data(server);
            case REPORTS -> ReportDesk.data(admin, server);
            case POLL -> net.ledok.eden_ld.hub.poll.Polls.adminData();
            default -> new CompoundTag();
        };
        ServerPlayNetworking.send(admin, new HubPayloads.AdminData(area, target, data));
    }

    private static CompoundTag unlocks(ServerPlayer admin, MinecraftServer server, UUID target) {
        CompoundTag tag = new CompoundTag();
        tag.putBoolean("themes", may(admin, EdenPermissions.THEMES));
        tag.putBoolean("backgrounds", may(admin, EdenPermissions.BACKGROUNDS));
        tag.put("theme_open", strings(HubSettings.availableThemes(server, target)));
        tag.put("theme_unlocked", strings(HubSettings.unlockedThemes(server, target)));
        tag.put("background_open", strings(HubSettings.availableBackgrounds(server, target)));
        tag.put("background_unlocked", strings(HubSettings.unlockedBackgrounds(server, target)));
        return tag;
    }

    private static CompoundTag dailies(MinecraftServer server, UUID target) {
        CompoundTag tag = new CompoundTag();
        DailyQuests.State state = DailyQuests.state(server, target);
        ListTag slots = new ListTag();
        for (DailyQuests.Slot slot : state.slots()) {
            CompoundTag entry = new CompoundTag();
            entry.putString("title", json(server, slot.quest() == null
                    ? Component.literal(slot.questId().toString()) : slot.quest().title()));
            entry.putString("icon", slot.quest() == null ? "minecraft:paper" : slot.quest().icon().toString());
            entry.putInt("progress", slot.progress());
            entry.putInt("count", slot.quest() == null ? 0 : slot.quest().count());
            entry.putBoolean("claimed", slot.claimed());
            slots.add(entry);
        }
        tag.put("slots", slots);
        tag.putInt("free_used", state.freeUsed());
        tag.putInt("paid_used", state.paidUsed());
        tag.putInt("extra", state.extraRerolls());
        tag.putBoolean("bonus_claimed", state.bonusClaimed());
        ServerPlayer online = server.getPlayerList().getPlayer(target);
        tag.putInt("free_left", online == null ? -1 : DailyQuests.freeRerollsLeft(online, state));
        tag.putLong("reset_in", DailyQuests.millisUntilReset());
        return tag;
    }

    /**
     * Every activity (shown or hidden) with its hub settings, for the Activities section; per entry the
     * controller actions its source supports ({@code actions}, an {@code AdminAction} bitmask), and {@code op}
     * so the window hides what only ops may do (renaming, the source's admin screen).
     */
    private static CompoundTag activities(ServerPlayer admin, MinecraftServer server) {
        CompoundTag tag = new CompoundTag();
        tag.putBoolean("op", admin.hasPermissions(2));
        net.ledok.eden_ld.hub.activity.ActivitySettings settings = net.ledok.eden_ld.hub.activity.ActivitySettings.get(server);
        java.util.Map<ResourceLocation, ActivitySource> sources = Activities.sources(server);
        ListTag list = new ListTag();
        for (net.ledok.eden_ld.hub.activity.Activity activity : net.ledok.eden_ld.hub.activity.Activities.all(server)) {
            net.ledok.eden_ld.hub.activity.ActivitySettings.Setting setting = settings.setting(activity.id().toString());
            ActivitySource source = sources.get(activity.id());
            CompoundTag entry = new CompoundTag();
            entry.putString("id", activity.id().toString());
            entry.putInt("type", activity.type().ordinal());
            entry.putString("name", json(server, activity.name()));
            entry.putString("source", source == null ? "" : source.name());
            entry.putBoolean("visible", setting != null && setting.visible());
            entry.putBoolean("closed", setting != null && setting.closed());
            entry.putInt("actions", source == null ? 0 : ActivitySource.AdminAction.mask(source.adminActions()));
            entry.putString("card_art", activity.cardArt() == null ? "" : activity.cardArt().toString());
            entry.putInt("level", Math.max(0, activity.requiredLevel()));
            ListTag difficulties = new ListTag();
            for (net.ledok.eden_ld.hub.activity.Activity.Difficulty difficulty : activity.difficulties()) {
                CompoundTag d = new CompoundTag();
                d.putString("id", difficulty.id());
                d.putInt("level", Math.max(0, difficulty.requiredLevel()));
                difficulties.add(d);
            }
            entry.put("difficulties", difficulties);
            list.add(entry);
        }
        tag.put("activities", list);
        return tag;
    }

    /** The player's activities: level (-1 when offline — Pufferfish needs them online), and per activity its stats. */
    private static CompoundTag dungeons(MinecraftServer server, UUID target) {
        CompoundTag tag = new CompoundTag();
        ServerPlayer online = server.getPlayerList().getPlayer(target);
        boolean gated = net.ledok.eden_ld.hub.activity.ActivityLevels.gated();
        int level = online == null ? -1 : net.ledok.eden_ld.hub.activity.ActivityLevels.level(online);
        tag.putBoolean("gated", gated);
        tag.putInt("level", level);
        ListTag list = new ListTag();
        for (net.ledok.eden_ld.hub.activity.Activity activity : net.ledok.eden_ld.hub.activity.Activities.all(server)) {
            CompoundTag entry = new CompoundTag();
            entry.putString("id", activity.id().toString());
            entry.putString("name", json(server, activity.name()));
            entry.putInt("type", activity.type().ordinal());
            entry.putInt("unlock_level", activity.unlockLevel());
            entry.putInt("clears", net.ledok.eden_ld.hub.activity.ActivityProgress.totalClears(server, target, activity.id()));
            entry.putInt("wave", net.ledok.eden_ld.hub.activity.ActivityProgress.bestWave(server, target, activity.id()));
            ListTag difficulties = new ListTag();
            for (net.ledok.eden_ld.hub.activity.Activity.Difficulty difficulty : activity.difficulties()) {
                CompoundTag d = new CompoundTag();
                d.putString("id", difficulty.id());
                d.putInt("level", difficulty.requiredLevel());
                var stats = net.ledok.eden_ld.hub.activity.ActivityProgress.stats(server, target, activity.id(), difficulty.id());
                d.putInt("clears", stats.clears());
                d.putLong("best", stats.bestMillis());
                difficulties.add(d);
            }
            entry.put("difficulties", difficulties);
            list.add(entry);
        }
        tag.put("dungeons", list);
        return tag;
    }

    private static CompoundTag emojis(MinecraftServer server, UUID target) {
        CompoundTag tag = new CompoundTag();
        ListTag list = new ListTag();
        for (FavoriteBonus.Grant grant : FavoriteBonus.grants(server, target)) {
            CompoundTag entry = new CompoundTag();
            entry.putString("kind", grant.kind().id());
            entry.putInt("amount", grant.amount());
            entry.putLong("expires", grant.expires());
            list.add(entry);
        }
        tag.put("grants", list);
        ServerPlayer online = server.getPlayerList().getPlayer(target);
        tag.putInt("emoji_limit", online == null ? -1 : EmojiRegistry.favoritesLimit(online));
        tag.putInt("sticker_limit", online == null ? -1 : EmojiRegistry.stickersLimit(online));
        return tag;
    }

    private static CompoundTag parties(ServerPlayer admin, MinecraftServer server) {
        CompoundTag tag = new CompoundTag();
        ListTag list = new ListTag();
        List<Party> all = new ArrayList<>(PartyManager.get(server).all());
        all.sort(Comparator.comparing((Party p) -> p.tag, String.CASE_INSENSITIVE_ORDER));
        for (Party party : all) {
            CompoundTag entry = new CompoundTag();
            entry.putString("tag", party.tag);
            entry.putString("name", party.title().getString());
            UUID leader = party.leader();
            entry.putString("leader", leader == null ? "" : party.memberNames.getOrDefault(leader, "?"));
            ListTag members = new ListTag();
            for (UUID uuid : party.memberOrder) {
                CompoundTag member = new CompoundTag();
                // The id opens that player's page from the member list (1.3.140).
                member.putUUID("uuid", uuid);
                member.putString("name", party.memberNames.getOrDefault(uuid, uuid.toString()));
                member.putString("rank", party.members.containsKey(uuid)
                        ? party.members.get(uuid).name().toLowerCase(Locale.ROOT) : "");
                // Vanished staff show offline to staff who may not see them (1.3.140).
                member.putBoolean("online", Vanish.visible(server, admin, uuid) != null);
                members.add(member);
            }
            entry.put("members", members);
            list.add(entry);
        }
        tag.put("parties", list);
        return tag;
    }

    private static CompoundTag serverData(ServerPlayer admin, MinecraftServer server) {
        CompoundTag tag = new CompoundTag();
        tag.putBoolean("emojis", may(admin, EdenPermissions.EMOJIS));
        tag.putBoolean("commands", may(admin, EdenPermissions.COMMANDS));
        tag.put("op_only", strings(EdenLD.CONFIG.commands.op_only));
        List<String> roots = new ArrayList<>();
        for (CommandNode<CommandSourceStack> node : server.getCommands().getDispatcher().getRoot().getChildren()) {
            roots.add(node.getName());
        }
        roots.sort(String.CASE_INSENSITIVE_ORDER);
        tag.put("roots", strings(roots));
        return tag;
    }

    // ---------------------------------------------------------------- actions

    /**
     * Moderation → Unlocks: a theme or background unlocked or locked for the target, refused while their wardrobe can't
     * be saved. The view shown before waited for their wardrobe, so the outcome is known at once; if not (evicted
     * meanwhile) or it is refused, the result is its own notice and this returns null.
     */
    @org.jetbrains.annotations.Nullable
    private static Component unlock(ServerPlayer admin, UUID target, boolean theme, String id, boolean on) {
        MinecraftServer server = admin.server;
        Component[] result = {null};
        boolean[] answered = {false};
        HubSettings.unlock(server, target, theme, id, on, outcome -> {
            Component message;
            if (outcome == HubSettings.Unlock.UNSAVED) {
                message = Component.translatable("message.eden_ld.wardrobe.unsaved_admin", target.toString());
            } else {
                EdenLD.LOGGER.info("{} {} {} {} for {}", admin.getGameProfile().getName(), on ? "unlocked" : "locked",
                        theme ? "theme" : "background", id, target);
                StaffAudit.record(admin, (on ? "unlock." : "lock.") + (theme ? "theme" : "background"), target, id);
                if (theme) {
                    HubServer.pushSettings(server, target);
                } else {
                    ServerPlayer player = server.getPlayerList().getPlayer(target);
                    if (player != null) {
                        ProfileServer.send(player, target);
                    }
                }
                message = Component.translatable(on ? "message.eden_ld.admin.unlocked" : "message.eden_ld.admin.locked");
            }
            // A refusal is always its own (red) notice; the caller's notice is a success one.
            if (answered[0] || outcome == HubSettings.Unlock.UNSAVED) {
                notice(admin, message, outcome != HubSettings.Unlock.UNSAVED);
            } else {
                result[0] = message;
            }
        });
        answered[0] = true;
        return result[0];
    }

    private static void act(ServerPlayer admin, HubPayloads.AdminAction action) {
        String area = action.area();
        if (!allowed(admin, area)) {
            notice(admin, Component.translatable("message.eden_ld.moderation.not_allowed"), false);
            return;
        }
        if (PlayerSummary.ACTIONS.equals(area)) {
            // The player page's buttons (TP, InvView, DeathsHelper): checked, audited and answered there; nothing to resend.
            PlayerSummary.act(admin, action.action(), action.target());
            return;
        }
        if (PlayerRows.TITLES.equals(area) || PlayerRows.STATES.equals(area) || PlayerRows.ECONOMY.equals(area)) {
            // Titles tab and states row (1.3.140): checked, audited, answered and resent there (Economy: no actions).
            PlayerRows.act(admin, area, action.action(), action.target(), action.args());
            return;
        }
        if (StaffLogDesk.AREA.equals(area)) {
            // A Staff log query (filters, page): read-only, answered there.
            StaffLogDesk.act(admin, action.action(), action.args());
            return;
        }
        if (PunishStaff.AREA.equals(area)) {
            // Punish (with a rule and a report) and Change: checked, audited and answered there.
            PunishStaff.adminAct(admin, action.action(), action.target(), action.args());
            return;
        }
        MinecraftServer server = admin.server;
        UUID target = action.target();
        CompoundTag args = action.args();
        String name = admin.getGameProfile().getName();
        Component done = switch (area + "/" + action.action()) {
            case "unlocks/theme" -> {
                if (!may(admin, EdenPermissions.THEMES)) {
                    yield null;
                }
                boolean on = args.getBoolean("on");
                yield unlock(admin, target, true, args.getString("id"), on);
            }
            case "unlocks/background" -> {
                if (!may(admin, EdenPermissions.BACKGROUNDS)) {
                    yield null;
                }
                boolean on = args.getBoolean("on");
                yield unlock(admin, target, false, args.getString("id"), on);
            }
            case "dailies/rerolls" -> {
                int amount = Math.max(1, Math.min(100, args.getInt("amount")));
                EdenDailyApi.grantExtraRerolls(server, target, amount);
                EdenLD.LOGGER.info("{} gave {} extra rerolls to {}", name, amount, target);
                StaffAudit.record(admin, "dailies.rerolls", target, "+" + amount);
                yield Component.translatable("message.eden_ld.admin.rerolls", amount);
            }
            case "dailies/reset" -> {
                DailyQuests.resetToday(server, target);
                ServerPlayer player = server.getPlayerList().getPlayer(target);
                if (player != null) {
                    HubServer.pushDailies(player);
                }
                EdenLD.LOGGER.info("{} reset today's dailies of {}", name, target);
                StaffAudit.record(admin, "dailies.reset", target, "");
                yield Component.translatable("message.eden_ld.admin.dailies_reset");
            }
            case "dungeons/complete" -> {
                ResourceLocation id = ResourceLocation.tryParse(args.getString("id"));
                if (id == null || net.ledok.eden_ld.hub.activity.Activities.get(server, id) == null) {
                    yield null;
                }
                String difficulty = args.getString("difficulty");
                net.ledok.eden_ld.hub.activity.ActivityServer.credit(server, id, difficulty.isBlank() ? null : difficulty,
                        true, Math.max(0, args.getLong("seconds")) * 1000L, 0, List.of(target));
                EdenLD.LOGGER.info("{} recorded a clear of {} {} for {}", name, id, difficulty, target);
                StaffAudit.record(admin, "activity.complete", target, id + " " + difficulty);
                yield Component.translatable("message.eden_ld.admin.dungeon_complete");
            }
            case "activities/save" -> {
                ResourceLocation id = ResourceLocation.tryParse(args.getString("id"));
                if (id == null || net.ledok.eden_ld.hub.activity.Activities.get(server, id) == null) {
                    yield null;
                }
                int max = net.ledok.eden_ld.hub.activity.ActivitySettings.MAX_LEVEL;
                java.util.Map<String, Integer> levels = new java.util.HashMap<>();
                CompoundTag stored = args.getCompound("levels");
                for (String difficulty : stored.getAllKeys()) {
                    levels.put(difficulty, Math.max(0, Math.min(max, stored.getInt(difficulty))));
                }
                String art = args.getString("card_art").trim();
                if (!art.isEmpty() && ResourceLocation.tryParse(art) == null) {
                    art = "";
                }
                net.ledok.eden_ld.hub.activity.ActivitySettings.get(server).put(id.toString(),
                        new net.ledok.eden_ld.hub.activity.ActivitySettings.Setting(args.getBoolean("visible"), art,
                                Math.max(0, Math.min(max, args.getInt("level"))), levels, args.getBoolean("closed")));
                net.ledok.eden_ld.hub.activity.Activities.changed();
                server.getPlayerList().getPlayers().forEach(net.ledok.eden_ld.hub.activity.ActivityServer::send);
                EdenLD.LOGGER.info("{} set up activity {} (shown: {}, closed: {})", name, id, args.getBoolean("visible"),
                        args.getBoolean("closed"));
                StaffAudit.record(admin, "activity.save", null, id + " shown " + args.getBoolean("visible") + ", closed "
                        + args.getBoolean("closed"));
                yield Component.translatable("message.eden_ld.admin.activity_saved");
            }
            case "activities/teleport", "activities/rename", "activities/admin", "activities/force_end",
                 "activities/forget", "activities/reset_cooldown", "activities/run_details" ->
                    activityAction(admin, action.action(), args);
            case "reports/view", "reports/handle", "reports/reopen", "reports/note", "reports/save", "reports/editor" ->
                    ReportDesk.act(admin, action.action(), args);
            case "dungeons/reset" -> {
                ResourceLocation id = args.getString("id").isBlank() ? null : ResourceLocation.tryParse(args.getString("id"));
                net.ledok.eden_ld.hub.activity.ActivityProgress.reset(server, target, id);
                EdenLD.LOGGER.info("{} reset activity stats ({}) of {}", name, id == null ? "all" : id, target);
                StaffAudit.record(admin, "activity.reset", target, id == null ? "all" : id.toString());
                yield Component.translatable("message.eden_ld.admin.dungeon_reset");
            }
            case "emojis/add" -> {
                FavoriteBonus.Kind kind = FavoriteBonus.Kind.of(args.getString("kind"));
                int amount = Math.max(-1000, Math.min(1000, args.getInt("amount")));
                String duration = args.getString("duration").trim();
                long ms = duration.isEmpty() ? 0 : FavoriteBonus.parseDuration(duration);
                if (kind == null || amount == 0 || ms < 0) {
                    notice(admin, Component.translatable("message.eden_ld.moderation.bad_duration"), false);
                    yield null;
                }
                FavoriteBonus.grant(server, target, kind, amount, ms);
                EmojiRegistry.limitsChanged(server, target);
                EdenLD.LOGGER.info("{} gave {} {} bonus slots ({}) to {}", name, amount, kind.id(), duration, target);
                StaffAudit.record(admin, "emojis.bonus", target, amount + " " + kind.id() + (duration.isEmpty() ? "" : " for " + duration));
                yield Component.translatable("message.eden_ld.admin.bonus_added");
            }
            case "emojis/clear" -> {
                FavoriteBonus.Kind kind = FavoriteBonus.Kind.of(args.getString("kind"));
                int removed = FavoriteBonus.clear(server, target, kind);
                EmojiRegistry.limitsChanged(server, target);
                // Logged like "emojis/add" (it wasn't: a cleared grant left no trace).
                EdenLD.LOGGER.info("{} cleared {} bonus slot grants ({}) of {}", name, removed,
                        kind == null ? "all" : kind.id(), target);
                StaffAudit.record(admin, "emojis.clear", target, removed + " grant(s) of " + (kind == null ? "all" : kind.id()));
                yield Component.translatable("message.eden_ld.admin.bonus_cleared");
            }
            // With a reason since 1.3.21 (refused without one).
            case "guilds/disband" -> GuildDesk.disband(admin, args);
            case "parties/disband" -> {
                PartyManager manager = PartyManager.get(server);
                Party party = manager.byTag(args.getString("tag"));
                if (party == null) {
                    yield null;
                }
                // With a reason since 1.3.140 (refused without one): the members read it, the audit keeps it.
                String reason = args.getString("reason").strip();
                if (reason.isEmpty() || reason.length() > PARTY_REASON_MAX) {
                    notice(admin, Component.translatable(reason.isEmpty() ? "message.eden_ld.admin.party_reason_missing"
                            : "message.eden_ld.admin.party_reason_too_long", PARTY_REASON_MAX), false);
                    yield null;
                }
                List<UUID> members = List.copyOf(party.members.keySet());
                Component title = party.title();
                // Quiet: the members get the staff line with the reason below, not also the generic one.
                manager.forceDisband(server, party, false);
                HubServer.syncParties(server);
                for (UUID member : members) {
                    ServerPlayer online = server.getPlayerList().getPlayer(member);
                    if (online != null) {
                        online.sendSystemMessage(Component.translatable("message.eden_ld.party.disbanded_by_staff",
                                title, reason).withStyle(net.minecraft.ChatFormatting.GOLD));
                    }
                }
                EdenLD.LOGGER.info("{} disbanded the party {}: {}", name, party.tag, reason);
                StaffAudit.record(admin, "party.disband", null, party.tag + " (" + members.size() + " members): " + reason);
                yield Component.translatable("message.eden_ld.admin.disbanded", party.tag);
            }
            case "server/emoji_reload" -> {
                if (!may(admin, EdenPermissions.EMOJIS)) {
                    yield null;
                }
                EmojiRegistry.reload(server);
                StaffAudit.record(admin, "server.emoji_reload", null, "");
                yield Component.translatable("message.eden_ld.admin.emojis_reloading");
            }
            case "server/dump" -> {
                if (!may(admin, EdenPermissions.COMMANDS)) {
                    yield null;
                }
                try {
                    int[] counts = CommandDump.write(server);
                    yield Component.translatable("message.eden_ld.admin.dumped", counts[0], counts[1]);
                } catch (IOException e) {
                    EdenLD.LOGGER.error("Command dump failed", e);
                    notice(admin, Component.translatable("message.eden_ld.admin.failed"), false);
                    yield null;
                }
            }
            case "server/op_only" -> {
                if (!may(admin, EdenPermissions.COMMANDS)) {
                    yield null;
                }
                List<String> names = new ArrayList<>();
                ListTag list = args.getList("names", Tag.TAG_STRING);
                for (int i = 0; i < list.size() && names.size() < 200; i++) {
                    String command = list.getString(i).trim();
                    if (command.startsWith("/")) {
                        command = command.substring(1);
                    }
                    if (!command.isEmpty() && !names.contains(command)) {
                        names.add(command);
                    }
                }
                // Audit L-6: the saved list drops Eden's own roots, blank or over-long names and anything past 200.
                List<String> saved = OpOnlyCommands.set(server, names);
                EdenLD.LOGGER.info("{} set the op-only commands: {}", name, saved);
                StaffAudit.record(admin, "server.op_only", null, String.join(" ", saved));
                yield Component.translatable("message.eden_ld.admin.op_only_saved", saved.size());
            }
            default -> switch (area) {
                case WORLD -> net.ledok.eden_ld.world.WorldAdmin.act(admin, action.action(), args);
                case GUILD -> GuildDesk.act(admin, action.action(), target, args);
                // Every Reports action goes to the desk (1.3.83's "save" and "editor" were missing from the list above).
                case REPORTS -> ReportDesk.act(admin, action.action(), args);
                case POLL -> net.ledok.eden_ld.hub.poll.Polls.act(admin, action.action(), args);
                default -> {
                    // A button whose action isn't wired here (a client newer than the server, or a missed case).
                    EdenLD.LOGGER.warn("[Moderation] {} sent an unknown action {}/{}; nothing done.", name, area, action.action());
                    yield null;
                }
            };
        };
        if (done != null) {
            // World settings report only what failed; the window shows a change by itself.
            notice(admin, done, !area.equals(WORLD));
        }
        if (area.equals(ACTIVITIES)) {
            // Teleport and the admin screen take the admin away; an ended run shows in the live data.
            switch (action.action()) {
                case "teleport", "admin", "run_details" -> {
                }
                case "force_end", "reset_cooldown" -> sendLive(admin, args.getString("id"));
                default -> send(admin, area, target);
            }
            return;
        }
        if (area.equals(GUILD) && !action.action().equals("view")) {
            // A rename or a kick changes the list's row too; XP, LC or quests don't, and then nothing more is sent.
            CompoundTag list = GuildDesk.listIfChanged(admin, server);
            if (list != null) {
                ServerPlayNetworking.send(admin, new HubPayloads.AdminData(GUILDS, net.minecraft.Util.NIL_UUID, list));
            }
        }
        send(admin, area, target);
    }

    // ---------------------------------------------------------------- activities

    /** The selected activity's live status and history, and every row's markers (the section polls this). */
    private static void sendLive(ServerPlayer admin, String selected) {
        if (!allowed(admin, ACTIVITIES) || !ServerPlayNetworking.canSend(admin, HubPayloads.ActivityLive.TYPE)) {
            return;
        }
        ServerPlayNetworking.send(admin, new HubPayloads.ActivityLive(ActivityAdminData.live(admin.server, admin, selected)));
    }

    /**
     * A controller action, through the activity's source (Arenas_LD): teleport, rename and the source's
     * admin screen (both op only — sources accept op edits only), end a run or all, forget a lost one.
     * Null when refused (the refusal is already shown).
     */
    private static Component activityAction(ServerPlayer admin, String action, CompoundTag args) {
        MinecraftServer server = admin.server;
        String name = admin.getGameProfile().getName();
        ResourceLocation id = ResourceLocation.tryParse(args.getString("id"));
        ActivitySource source = id == null ? null : Activities.sourceFor(server, id);
        if (source == null) {
            notice(admin, Component.translatable("message.eden_ld.activities.unknown"), false);
            return null;
        }
        ActivitySource.AdminAction needed = switch (action) {
            case "teleport" -> ActivitySource.AdminAction.TELEPORT;
            case "rename" -> ActivitySource.AdminAction.RENAME;
            case "admin" -> ActivitySource.AdminAction.OPEN_ADMIN;
            case "force_end" -> ActivitySource.AdminAction.FORCE_END;
            case "reset_cooldown" -> ActivitySource.AdminAction.RESET_COOLDOWN;
            case "run_details" -> ActivitySource.AdminAction.RUN_DETAILS;
            default -> ActivitySource.AdminAction.FORGET;
        };
        if (!source.adminActions().contains(needed)) {
            EdenLD.LOGGER.info("[Moderation] {} asked {} for activity {}, which its source ({}) doesn't support.",
                    name, action, id, source.name());
            notice(admin, ActivitySource.unsupported(), false);
            return null;
        }
        if ((needed == ActivitySource.AdminAction.RENAME || needed == ActivitySource.AdminAction.OPEN_ADMIN)
                && !admin.hasPermissions(2)) {
            notice(admin, Component.translatable("message.eden_ld.admin.op_only"), false);
            return null;
        }
        Component refused;
        Component done;
        switch (needed) {
            case TELEPORT -> {
                refused = source.teleport(admin, id);
                // The window closes on Teleport: a refusal goes to chat as well.
                if (refused != null) {
                    admin.sendSystemMessage(refused.copy().withStyle(net.minecraft.ChatFormatting.RED));
                } else {
                    EdenLD.LOGGER.info("{} teleported to activity {}", name, id);
                    StaffAudit.record(admin, "tp.activity", null, id.toString());
                }
                done = null;
            }
            case RENAME -> {
                String newName = args.getString("name").strip();
                if (newName.isEmpty() || newName.length() > 48) {
                    notice(admin, Component.translatable("message.eden_ld.admin.activity_bad_name"), false);
                    return null;
                }
                refused = source.rename(admin, id, newName);
                if (refused == null) {
                    Activities.changed();
                    server.getPlayerList().getPlayers().forEach(net.ledok.eden_ld.hub.activity.ActivityServer::send);
                    EdenLD.LOGGER.info("{} renamed activity {} to \"{}\"", name, id, newName);
                    StaffAudit.record(admin, "activity.rename", null, id + " -> " + newName);
                }
                done = Component.translatable("message.eden_ld.admin.activity_renamed", newName);
            }
            case OPEN_ADMIN -> {
                refused = source.openAdmin(admin, id);
                if (refused == null) {
                    EdenLD.LOGGER.info("{} opened the admin screen of activity {}", name, id);
                    StaffAudit.record(admin, "activity.admin", null, id.toString());
                }
                done = null;
            }
            case FORCE_END -> {
                // No "instance" = every run; one that doesn't parse is refused, never widened to every run.
                ActivitySource.InstanceRef instance = null;
                if (args.contains("instance")) {
                    instance = args.contains("instance", Tag.TAG_COMPOUND) ? instance(args.getCompound("instance")) : null;
                    if (instance == null) {
                        notice(admin, Component.translatable("message.eden_ld.admin.activity_bad_instance"), false);
                        return null;
                    }
                }
                refused = source.forceEnd(server, id, instance);
                if (refused == null) {
                    EdenLD.LOGGER.info("{} ended {} of activity {}", name,
                            instance == null ? "every run" : "the run at " + instance.dimension() + " "
                                    + instance.pos().toShortString(), id);
                    StaffAudit.record(admin, "activity.force_end", null, id + (instance == null ? " every run"
                            : " " + instance.dimension() + " " + instance.pos().toShortString()));
                }
                done = Component.translatable(instance == null ? "message.eden_ld.admin.activity_ended_all"
                        : "message.eden_ld.admin.activity_ended");
            }
            case RESET_COOLDOWN -> {
                // No "instance" = every instance; one that doesn't parse is refused, never widened to all.
                ActivitySource.InstanceRef instance = null;
                if (args.contains("instance")) {
                    instance = args.contains("instance", Tag.TAG_COMPOUND) ? instance(args.getCompound("instance")) : null;
                    if (instance == null) {
                        notice(admin, Component.translatable("message.eden_ld.admin.activity_bad_instance"), false);
                        return null;
                    }
                }
                EdenLD.LOGGER.info("[Moderation] {} asks to reset the cooldown of {} of activity {}", name,
                        instance == null ? "every instance" : instance.dimension() + " " + instance.pos().toShortString(), id);
                refused = source.resetCooldowns(server, id, instance, name);
                if (refused != null) {
                    EdenLD.LOGGER.info("[Moderation] Cooldown reset refused: {}", refused.getString());
                } else {
                    EdenLD.LOGGER.info("{} reset the cooldown of {} of activity {}", name,
                            instance == null ? "every instance" : "the instance at " + instance.dimension() + " "
                                    + instance.pos().toShortString(), id);
                    StaffAudit.record(admin, "activity.reset_cooldown", null, id + (instance == null ? " every instance"
                            : " " + instance.dimension() + " " + instance.pos().toShortString()));
                }
                done = Component.translatable(instance == null ? "message.eden_ld.admin.activity_cooldowns_reset_all"
                        : "message.eden_ld.admin.activity_cooldown_reset");
            }
            case RUN_DETAILS -> {
                ActivitySource.InstanceRef instance = args.contains("instance", Tag.TAG_COMPOUND)
                        ? instance(args.getCompound("instance")) : null;
                if (instance == null) {
                    notice(admin, Component.translatable("message.eden_ld.admin.activity_bad_instance"), false);
                    return null;
                }
                refused = source.openRunDetails(admin, id, instance);
                done = null;
            }
            default -> {
                refused = source.forget(server, id);
                if (refused == null) {
                    Activities.changed();
                    server.getPlayerList().getPlayers().forEach(net.ledok.eden_ld.hub.activity.ActivityServer::send);
                    EdenLD.LOGGER.info("{} forgot activity {}", name, id);
                    StaffAudit.record(admin, "activity.forget", null, id.toString());
                }
                done = Component.translatable("message.eden_ld.admin.activity_forgotten", id.toString());
            }
        }
        if (refused != null) {
            notice(admin, refused, false);
            return null;
        }
        return done;
    }

    /** {@code {dim, x, y, z}} → an instance; null when any part is missing or unreadable. */
    @org.jetbrains.annotations.Nullable
    private static ActivitySource.InstanceRef instance(CompoundTag tag) {
        if (!tag.contains("dim", Tag.TAG_STRING) || !tag.contains("x", Tag.TAG_INT)
                || !tag.contains("y", Tag.TAG_INT) || !tag.contains("z", Tag.TAG_INT)) {
            return null;
        }
        ResourceLocation dimension = ResourceLocation.tryParse(tag.getString("dim"));
        return dimension == null ? null : new ActivitySource.InstanceRef(dimension,
                new net.minecraft.core.BlockPos(tag.getInt("x"), tag.getInt("y"), tag.getInt("z")));
    }

    // ---------------------------------------------------------------- helpers

    private static ListTag strings(List<String> values) {
        ListTag list = new ListTag();
        values.forEach(v -> list.add(StringTag.valueOf(v)));
        return list;
    }

    private static String json(MinecraftServer server, Component component) {
        return Component.Serializer.toJson(component, server.registryAccess());
    }

    static void notice(ServerPlayer player, Component message, boolean ok) {
        ServerPlayNetworking.send(player, new HubPayloads.ModNotice(message, ok));
    }
}
