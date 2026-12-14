package net.ledok.eden_ld.hub.profile;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.command.EdenPermissions;
import net.ledok.eden_ld.compat.EconomyCompat;
import net.ledok.eden_ld.compat.LuckPermsCompat;
import net.ledok.eden_ld.hub.HubPayloads;
import net.ledok.eden_ld.hub.HubPayloads.LookRule;
import net.ledok.eden_ld.hub.HubServer;
import net.ledok.eden_ld.hub.HubSettings;
import net.ledok.eden_ld.hub.wardrobe.SaleRules;
import net.ledok.eden_ld.hub.wardrobe.WardrobeFiles;
import net.ledok.eden_ld.hub.wardrobe.WardrobeStore;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.io.IOException;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Who may use each profile background and each hub theme, set in the Moderation window's
 * Customization section: open to everyone, or locked — then unlocked for chosen LuckPerms groups,
 * hidden from the picker or shown there, and for sale for LC when it has a price. Unlocks given with
 * {@code /hub background|theme unlock} or bought stay per player (in their wardrobe file). A look with no rule is
 * locked and hidden, except its kind's {@link Kind#openByDefault}. Kept in the wardrobe folder, not the world (1.3.134),
 * one {@code rules.json} per kind ({@code themes/}, {@code backgrounds/}, {@link SaleRules}): read at the start and on
 * /reload, written in the background on every change.
 */
public final class LookRules {

    public enum Kind {
        BACKGROUND(WardrobeFiles.BACKGROUNDS, EdenPermissions.BACKGROUNDS, List.of("eden_ld:twilight", "eden_ld:parchment")),
        THEME(WardrobeFiles.THEMES, EdenPermissions.THEMES, List.of("eden_ld:parchment", "eden_ld:dark"));

        /** Its subfolder of the wardrobe folder. */
        final String folder;
        final String permission;
        /** Open to everyone until a rule says otherwise. */
        public final List<String> openByDefault;

        Kind(String folder, String permission, List<String> openByDefault) {
            this.folder = folder;
            this.permission = permission;
            this.openByDefault = openByDefault;
        }

        public static Kind of(boolean theme) {
            return theme ? THEME : BACKGROUND;
        }
    }

    private static final long MAX_PRICE = 1_000_000_000L;

    /**
     * Purchases whose LC take hasn't answered yet, as "player|kind|id" (review finding 16): a second LookBuy for the
     * same look (two clicks, the Wardrobe and the theme dialog, a modified client) used to charge twice for one
     * unlock. Server thread only; cleared when the server stops.
     */
    private static final java.util.Set<String> BUYING = new java.util.HashSet<>();

    /** Each kind's rules for the running server (server thread; replaced whole by a load). */
    private static final Map<Kind, LookRules> LOADED = new EnumMap<>(Kind.class);
    /**
     * Each kind's staff saves so far: a /reload read started before a save is older than it and is skipped for that
     * kind (it would undo the save). Server thread.
     */
    private static final Map<Kind, Integer> SAVES = new EnumMap<>(Kind.class);
    /**
     * Kinds whose rules.json the disk wouldn't give at the start (an I/O error, not bad JSON): the file may be fine, so
     * staff changes aren't saved over it until a /reload reads it. Server thread.
     */
    private static final java.util.Set<Kind> UNWRITABLE = java.util.EnumSet.noneOf(Kind.class);

    /** A rules file read: {@code rules} null when it couldn't be used; {@code diskError} when the disk failed. */
    private record Read(@org.jetbrains.annotations.Nullable LookRules rules, boolean diskError) {
    }

    private final Kind kind;
    private final Map<String, LookRule> rules = new LinkedHashMap<>();

    private LookRules(Kind kind) {
        this.kind = kind;
    }

    public static LookRules get(MinecraftServer server, Kind kind) {
        return LOADED.computeIfAbsent(kind, LookRules::new);
    }

    public static void initialize() {
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.LookRuleSave.TYPE, (payload, context) -> {
            // Audit M-2: staff saves (checked in save) share the hub-request bucket, saying "slow down" when over it.
            if (net.ledok.eden_ld.hub.HubRateLimit.HUB_REQUEST.allow(context.player())) {
                context.server().execute(() -> save(context.player(), Kind.of(payload.theme()), payload.rule()));
            }
        });
        // Features review finding 11: buys are rate limited (each one is an economy call), shared with gifts.
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.LookBuy.TYPE,
                (payload, context) -> context.server().execute(() -> {
                    if (net.ledok.eden_ld.hub.HubRateLimit.LOOK_ACTION.allow(context.player())) {
                        buy(context.player(), Kind.of(payload.theme()), payload.id());
                    }
                }));
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> {
            BUYING.clear();
            LOADED.clear();
            UNWRITABLE.clear();
        });
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.END_DATA_PACK_RELOAD.register(
                (server, resources, success) -> reload(server));
    }

    /**
     * Reads both kinds' rules at the server start ({@code WardrobeStore} calls it once the folder is ready). A small
     * read on the starting thread, like the config files.
     */
    public static void load(MinecraftServer server) {
        LOADED.clear();
        UNWRITABLE.clear();
        for (Kind kind : Kind.values()) {
            Read read = read(kind, true);
            LOADED.put(kind, read.rules() != null ? read.rules() : new LookRules(kind));
            if (read.diskError()) {
                UNWRITABLE.add(kind);
            }
        }
    }

    /**
     * Hand edits of rules.json apply on /reload. Read on the writer thread, so it sees every save queued before; a kind
     * saved by staff meanwhile keeps the newer rules in memory. Without a wardrobe folder nothing is read (the rules in
     * use stay).
     */
    private static void reload(MinecraftServer server) {
        if (WardrobeStore.folder() == null) {
            return;
        }
        Map<Kind, Integer> savesAtStart = new EnumMap<>(SAVES);
        WardrobeStore.afterWrites(() -> {
            Map<Kind, LookRules> read = new EnumMap<>(Kind.class);
            for (Kind kind : Kind.values()) {
                LookRules rules = read(kind, false).rules();
                if (rules != null) {
                    read.put(kind, rules);
                }
            }
            net.ledok.eden_ld.util.OnServerThread.run(server, () -> {
                read.forEach((kind, rules) -> {
                    if (java.util.Objects.equals(SAVES.get(kind), savesAtStart.get(kind))) {
                        LOADED.put(kind, rules);
                        UNWRITABLE.remove(kind);
                    } else {
                        EdenLD.LOGGER.info("[Wardrobe] Not reloading the {} rules: staff changed them during the reload.",
                                kind.name().toLowerCase(java.util.Locale.ROOT));
                    }
                });
                for (ServerPlayer online : server.getPlayerList().getPlayers()) {
                    HubServer.pushSettings(server, online.getUUID());
                }
            });
        });
    }

    @org.jetbrains.annotations.Nullable
    private static Path file(Kind kind) {
        Path folder = WardrobeStore.folder();
        return folder == null ? null : folder.resolve(kind.folder).resolve(WardrobeFiles.RULES);
    }

    /**
     * A kind's rules from its file: none when it is missing; a bad entry is skipped with a warning. On /reload a file
     * that can't be used gives null rules (the ones in use stay). At the start: bad JSON is renamed aside
     * ({@code .broken-<millis>}) and the kind starts empty; a disk error leaves the file alone, starts empty and marks
     * it {@code diskError} (staff changes aren't saved over it).
     */
    private static Read read(Kind kind, boolean atStart) {
        LookRules rules = new LookRules(kind);
        Path file = file(kind);
        if (file == null) {
            return new Read(rules, false);
        }
        String text;
        try {
            text = WardrobeFiles.readText(file);
        } catch (NoSuchFileException e) {
            return new Read(rules, false);
        } catch (IOException e) {
            EdenLD.LOGGER.error(atStart
                    ? "[Wardrobe] {} can't be read from the disk; it is left as it is. No {} rules this session, and "
                    + "rule changes aren't saved over it, until a /reload reads it."
                    : "[Wardrobe] {} can't be read from the disk; keeping the {} rules in use.", file,
                    kind.name().toLowerCase(java.util.Locale.ROOT), e);
            return new Read(atStart ? rules : null, true);
        }
        try {
            for (SaleRules.Rule rule : SaleRules.parse(text, (id, error) -> EdenLD.LOGGER.warn(
                    "[Wardrobe] Skipping the rule for {} in {}: {}", id, file, error.toString())).values()) {
                rules.rules.put(rule.id(), new LookRule(rule.id(), rule.locked(), rule.groups(), rule.hidden(),
                        Math.min(MAX_PRICE, rule.price())));
            }
            return new Read(rules, false);
        } catch (RuntimeException e) {
            if (!atStart) {
                EdenLD.LOGGER.error("[Wardrobe] {} isn't a rules file; keeping the rules in use. Fix it and /reload.",
                        file, e);
                return new Read(null, false);
            }
            Path broken = WardrobeFiles.moveBroken(file);
            EdenLD.LOGGER.error("[Wardrobe] {} isn't a rules file; kept as {}. No {} rules this session until it is "
                    + "fixed (a change in the Moderation window writes a new file).", file,
                    broken == null ? "it is (renaming failed)" : broken.getFileName(),
                    kind.name().toLowerCase(java.util.Locale.ROOT), e);
            return new Read(rules, false);
        }
    }

    /**
     * Whether staff rule changes of this kind can be saved now: a wardrobe folder, its file not unread, and its writes
     * not failing (features review finding 5: a failing rules file refuses only rule saves of its own kind, never
     * players' buys).
     */
    private static boolean canSave(Kind kind) {
        Path file = file(kind);
        return file != null && !UNWRITABLE.contains(kind) && !WardrobeStore.isWriteFailing(file);
    }

    /** Queues the rules file for the wardrobe writer (built here, on the server thread). */
    private void save() {
        Path file = file(kind);
        if (file == null) {
            return;
        }
        SAVES.merge(kind, 1, Integer::sum);
        WardrobeStore.writeLater(file, SaleRules.toJson(rules.values().stream()
                .map(rule -> new SaleRules.Rule(rule.id(), rule.locked(), rule.groups(), rule.hidden(), rule.price()))
                .toList()));
    }

    /** The rule for a look (the default when none was set). */
    public LookRule rule(String id) {
        LookRule rule = rules.get(id);
        if (rule != null) {
            return rule;
        }
        return new LookRule(id, !kind.openByDefault.contains(id), List.of(), true, 0);
    }

    /** Every look with a rule, and the ones open by default, for the Moderation window. */
    public List<LookRule> all() {
        Map<String, LookRule> all = new LinkedHashMap<>();
        for (String id : kind.openByDefault) {
            all.put(id, rule(id));
        }
        all.putAll(rules);
        return List.copyOf(all.values());
    }

    /** The looks this player may use without a personal unlock: open ones, and those unlocked for their groups. */
    public List<String> openFor(UUID player) {
        List<String> open = new ArrayList<>();
        for (LookRule rule : all()) {
            if (!rule.locked() || rule.groups().stream().anyMatch(group -> LuckPermsCompat.inGroup(player, group))) {
                open.add(rule.id());
            }
        }
        return open;
    }

    /** Locked looks the player sees in the picker (not hidden, not theirs): id and price (0: not for sale). */
    public List<HubPayloads.LookOffer> offersFor(List<String> available) {
        List<HubPayloads.LookOffer> offers = new ArrayList<>();
        for (LookRule rule : rules.values()) {
            if (rule.locked() && !rule.hidden() && !available.contains(rule.id())) {
                offers.add(new HubPayloads.LookOffer(rule.id(), rule.price()));
            }
        }
        return offers;
    }

    private static void save(ServerPlayer admin, Kind kind, LookRule rule) {
        if (!LuckPermsCompat.hasPermission(admin, kind.permission) || rule.id().isBlank() || rule.id().length() > 128) {
            return;
        }
        if (!canSave(kind)) {
            // Refused, not kept in memory: it would be gone at the restart (or written over a file that is fine).
            ServerPlayNetworking.send(admin, new HubPayloads.HubNotice(
                    Component.translatable("message.eden_ld.wardrobe.rules_unsaved")));
            return;
        }
        LookRules rules = get(admin.server, kind);
        List<String> groups = rule.groups().stream().filter(g -> !g.isBlank()).distinct().limit(32).toList();
        rules.rules.put(rule.id(), new LookRule(rule.id(), rule.locked(), groups, rule.hidden(),
                Math.max(0, Math.min(MAX_PRICE, rule.price()))));
        rules.save();
        EdenLD.LOGGER.info("{} set the {} rule of {}: locked {}, groups {}, hidden {}, price {}",
                admin.getGameProfile().getName(), kind.name().toLowerCase(java.util.Locale.ROOT), rule.id(),
                rule.locked(), groups, rule.hidden(), rule.price());
        // A theme opened or closed for everyone: online players' theme pickers follow at once.
        if (kind == Kind.THEME) {
            for (ServerPlayer online : admin.server.getPlayerList().getPlayers()) {
                HubServer.pushSettings(admin.server, online.getUUID());
            }
        }
    }

    /** A buy once the buyer's wardrobe is in memory, so whether it can be saved (and what they own) is known. */
    private static void buy(ServerPlayer player, Kind kind, String id) {
        WardrobeStore.whenLoaded(player.server, player.getUUID(), () -> {
            if (!player.hasDisconnected()) {
                buyLoaded(player, kind, id);
            }
        });
    }

    private static void buyLoaded(ServerPlayer player, Kind kind, String id) {
        if (net.ledok.eden_ld.hub.BusyLocks.refuse(player)) {
            return;
        }
        MinecraftServer server = player.server;
        if (!WardrobeStore.canSave(player.getUUID())) {
            ServerPlayNetworking.send(player, new HubPayloads.HubNotice(
                    Component.translatable("message.eden_ld.wardrobe.unsaved")));
            return;
        }
        LookRule rule = get(server, kind).rule(id);
        List<String> available = kind == Kind.THEME ? HubSettings.availableThemes(server, player.getUUID())
                : HubSettings.availableBackgrounds(server, player.getUUID());
        if (!rule.locked() || rule.hidden() || rule.price() <= 0 || available.contains(id)) {
            return;
        }
        String which = kind == Kind.THEME ? "theme" : "background";
        String pending = player.getUUID() + "|" + kind.name() + "|" + id;
        if (!BUYING.add(pending)) {
            return;
        }
        EconomyCompat.take(player, rule.price(), paid -> {
            BUYING.remove(pending);
            if (!paid) {
                ServerPlayNetworking.send(player, new HubPayloads.HubNotice(
                        Component.translatable("message.eden_ld." + which + ".cant_afford", rule.price())));
                return;
            }
            HubSettings.unlock(server, player.getUUID(), kind == Kind.THEME, id, true,
                    outcome -> bought(player, kind, id, rule, outcome));
        });
    }

    /**
     * After the LC was taken: the look is theirs (worn and shown), or the price goes back when they had it already or
     * their wardrobe can't be saved.
     */
    private static void bought(ServerPlayer player, Kind kind, String id, LookRule rule, HubSettings.Unlock outcome) {
        MinecraftServer server = player.server;
        String which = kind == Kind.THEME ? "theme" : "background";
        if (outcome == HubSettings.Unlock.UNSAVED) {
            EdenLD.LOGGER.warn("{}'s wardrobe can't be saved; refunding {} LC for the {} {}",
                    player.getGameProfile().getName(), rule.price(), which, id);
            EconomyCompat.give(player, rule.price());
            ServerPlayNetworking.send(player, new HubPayloads.HubNotice(
                    Component.translatable("message.eden_ld.wardrobe.unsaved")));
            return;
        }
        if (outcome == HubSettings.Unlock.UNCHANGED) {
            // Already owned by the time the LC was taken (an unlock given meanwhile, or a buy that slipped past
            // the guard): give the price back instead of keeping it for nothing (review finding 16).
            EdenLD.LOGGER.info("{} already owned the {} {}; refunding {} LC", player.getGameProfile().getName(),
                    which, id, rule.price());
            EconomyCompat.give(player, rule.price());
            Wardrobe.send(player);
            return;
        }
        if (kind == Kind.THEME) {
            HubSettings.selectTheme(server, player.getUUID(), id);
            HubServer.pushSettings(server, player.getUUID());
        } else {
            HubSettings.selectBackground(server, player.getUUID(), id);
            ProfileServer.send(player, player.getUUID());
        }
        EdenLD.LOGGER.info("{} bought the {} {} for {} LC", player.getGameProfile().getName(), which, id, rule.price());
        Wardrobe.send(player);
        ServerPlayNetworking.send(player, new HubPayloads.HubNotice(
                Component.translatable("message.eden_ld." + which + ".bought"), true));
    }
}
