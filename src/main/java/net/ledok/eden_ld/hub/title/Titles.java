package net.ledok.eden_ld.hub.title;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.compat.LuckPermsCompat;
import net.ledok.eden_ld.hub.HubPayloads;
import net.ledok.eden_ld.hub.HubRateLimit;
import net.ledok.eden_ld.hub.HubServer;
import net.ledok.eden_ld.hub.lang.ServerLang;
import net.ledok.eden_ld.hub.profile.Wardrobe;
import net.ledok.eden_ld.hub.wardrobe.PlayerWardrobe;
import net.ledok.eden_ld.hub.wardrobe.WardrobeFiles;
import net.ledok.eden_ld.hub.wardrobe.WardrobeStore;
import net.ledok.eden_ld.util.OnServerThread;
import net.minecraft.ChatFormatting;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.stream.Stream;


/**
 * Wardrobe titles on the server (Eden 1.3.134, plan 2026-11-27 section 2): the definitions from
 * {@code eden_ld_wardrobe/titles/*.json}, the effects of each player's shown and passive titles as attribute
 * modifiers, giving and taking (online or offline, by uuid or — for a name never seen — remembered by name until that
 * name's next join), the "you received a title" notices, the Wardrobe's title picks, and what the name tag, profile,
 * cards and tab list show.
 * <p>
 * Ownership and picks live in each player's wardrobe file ({@link PlayerWardrobe.Titles}); the rules for picking are
 * {@link TitleSlots}. Files are read on the wardrobe writer thread (so a read sees every write queued before it) and
 * applied on the server thread. Effects are transient modifiers with stable ids
 * ({@code eden_ld:title/<id>/active|passive/<n>}): never saved with the player, so they can't stack or outlive a
 * title, and put back at every join, respawn, change and {@code /reload}. LeDok: they stay on everywhere — rentals,
 * ranked duels and runs included. A wardrobe that can't be saved ({@link WardrobeStore#canSave}) is never given to or
 * changed: the change would be gone at the restart while staff were told it worked. Server thread only, except where
 * said.
 */
public final class Titles {

    /** LuckPerms meta: how many passive slots a player has ({@link TitleSlots#DEFAULT_PASSIVE_SLOTS} without it). */
    public static final String META_PASSIVE_SLOTS = "eden_ld.title_passive_slots";
    /** Grants for names the server has never seen, applied at that name's next join; in {@code grants/}. */
    static final String PENDING_FILE = "pending-by-name.json";
    /** The definitions file the first start writes into the {@code titles/} folder. */
    static final String DEFINITIONS_FILE = "definitions.json";
    /**
     * In {@code titles/}: the default titles were written once. Without it a folder whose files staff deleted on
     * purpose would get the autumn 2026 titles back at the next start.
     */
    static final String DEFAULTS_MARKER = ".defaults-written";
    /** "You received a title" waits this long after the join, so it isn't lost in the join messages. */
    private static final int NOTICE_DELAY_TICKS = 60;
    /** Name styles go out at most this often for title changes (each send is a resend to everyone). */
    private static final int NAMES_SYNC_TICKS = 10;
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().disableHtmlEscaping().create();

    /** One effect, resolved: the attribute and the modifier with its stable id, and the effect as written. */
    private record Resolved(Holder<Attribute> attribute, AttributeModifier modifier, TitleDefinition.Effect effect) {
    }

    /** What a read on the writer thread found: titles (null = keep the ones in use), problems, pending grants. */
    private record Read(@Nullable Map<String, TitleDefinition> titles, List<String> warnings, int files,
                        @Nullable Map<String, LinkedHashSet<String>> pending, boolean pendingUnreadable) {
    }

    /** What a give did. */
    public enum Grant { GIVEN, HAD_IT, UNSAVED }

    /** What a take did. */
    public enum Taken { TAKEN, NOT_OWNED, UNSAVED }

    /** Replaced whole by a load (server thread); volatile, as the tab list name may be asked for from elsewhere. */
    private static volatile Map<String, TitleDefinition> definitions = Map.of();
    private static Map<String, List<Resolved>> activeEffects = Map.of();
    private static Map<String, List<Resolved>> passiveEffects = Map.of();
    private static volatile HubPayloads.TitleDefs payload = new HubPayloads.TitleDefs(List.of());
    /** The tab list's title parts, by title id (English, marked for clients to swap; see {@link #tabTitle}). */
    private static final Map<String, Component> TAB = new java.util.concurrent.ConcurrentHashMap<>();
    /** The modifiers each online player has from titles, so a change removes exactly those. */
    private static final Map<UUID, Map<ResourceLocation, Holder<Attribute>>> APPLIED = new HashMap<>();
    /** Lowercase name → title ids to give at that name's next join. */
    private static final Map<String, LinkedHashSet<String>> PENDING = new LinkedHashMap<>();
    /**
     * {@code pending-by-name.json} couldn't be read from the disk (not a parse error: it may be fine): it is left as
     * it is and never written this session, so the grants in it aren't overwritten by an empty list.
     */
    private static boolean pendingUnreadable;
    /** Players whose "you received" notices are due, and the tick they're due at. */
    private static final Map<UUID, Integer> NOTICES_DUE = new HashMap<>();
    /** The passive slot count each online player's Wardrobe last showed: a Prime change resends it. */
    private static final Map<UUID, Integer> LIMITS = new HashMap<>();
    /** A shown title changed: everyone's name styles go out at the next {@link #NAMES_SYNC_TICKS} mark. */
    private static boolean namesDirty;
    private static int namesSentAt = Integer.MIN_VALUE / 2;

    private Titles() {
    }

    public static void initialize() {
        // Registered after WardrobeStore's, so the folder is known by then.
        ServerLifecycleEvents.SERVER_STARTING.register(server -> load(server, true));
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, resources, success) -> load(server, false));
        // Prime starting or ending changes the passive slot count: effects follow, and the Wardrobe's slot line.
        ServerLifecycleEvents.SERVER_STARTED.register(started -> LuckPermsCompat.onPlayerDataChange(Titles::slotsMayHaveChanged));
        ServerLifecycleEvents.SERVER_STOPPED.register(stopped -> {
            definitions = Map.of();
            activeEffects = Map.of();
            passiveEffects = Map.of();
            payload = new HubPayloads.TitleDefs(List.of());
            TAB.clear();
            APPLIED.clear();
            PENDING.clear();
            pendingUnreadable = false;
            NOTICES_DUE.clear();
            LIMITS.clear();
            namesDirty = false;
            namesSentAt = Integer.MIN_VALUE / 2;
            TitleGrants.reset();
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> server.execute(() -> {
            ServerPlayer player = handler.getPlayer();
            if (!player.hasDisconnected() && ServerPlayNetworking.canSend(player, HubPayloads.TitleDefs.TYPE)) {
                ServerPlayNetworking.send(player, payload);
            }
        }));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> net.ledok.eden_ld.util.OnServerThread.run(
                server, () -> {
                    UUID uuid = handler.getPlayer().getUUID();
                    APPLIED.remove(uuid);
                    NOTICES_DUE.remove(uuid);
                    LIMITS.remove(uuid);
                }));
        ServerPlayerEvents.AFTER_RESPAWN.register(Titles::respawned);
        WardrobeStore.onReady(Titles::ready);
        ServerTickEvents.END_SERVER_TICK.register(Titles::tick);
        ServerPlayNetworking.registerGlobalReceiver(HubPayloads.TitleAction.TYPE,
                (action, context) -> context.server().execute(() -> pick(context.player(), action)));
    }

    // ---------------------------------------------------------------- reading

    /** Reads the definitions (and, at the start, the pending grants) on the writer thread; applies them here. */
    private static void load(MinecraftServer server, boolean atStart) {
        Path folder = WardrobeStore.folder();
        if (folder == null) {
            if (atStart) {
                EdenLD.LOGGER.warn("[Titles] No wardrobe folder this session: no titles.");
            }
            return;
        }
        WardrobeStore.afterWrites(() -> {
            Read read = read(folder, atStart);
            OnServerThread.run(server, () -> loaded(server, read, atStart));
        });
    }

    /** Writer thread. */
    private static Read read(Path folder, boolean atStart) {
        List<String> warnings = new ArrayList<>();
        Path titles = folder.resolve(WardrobeFiles.TITLES);
        if (atStart) {
            writeDefaultsOnce(titles);
        }
        List<Path> files = new ArrayList<>();
        try (Stream<Path> listing = Files.list(titles)) {
            listing.filter(path -> Files.isRegularFile(path)
                            && path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".json")
                            && !path.getFileName().toString().equals(WardrobeFiles.RULES))
                    .forEach(files::add);
        } catch (IOException e) {
            EdenLD.LOGGER.error("[Titles] Can't list {}", titles, e);
            Map<String, LinkedHashSet<String>> pending = new LinkedHashMap<>();
            boolean unreadable = atStart && !readPending(folder, pending);
            return new Read(atStart ? Map.of() : null, warnings, 0, atStart ? pending : null, unreadable);
        }
        // definitions.json first, then the rest by name: a later file wins a repeated id.
        files.sort((a, b) -> {
            boolean aMain = a.getFileName().toString().equals(DEFINITIONS_FILE);
            boolean bMain = b.getFileName().toString().equals(DEFINITIONS_FILE);
            return aMain != bMain ? (aMain ? -1 : 1) : a.getFileName().toString().compareTo(b.getFileName().toString());
        });
        List<Map.Entry<String, TitleDefinitions.Parsed>> parsed = new ArrayList<>();
        boolean failed = false;
        for (Path file : files) {
            try {
                parsed.add(Map.entry(file.getFileName().toString(),
                        TitleDefinitions.parse(WardrobeFiles.readText(file))));
            } catch (IOException | RuntimeException e) {
                failed = true;
                EdenLD.LOGGER.error("[Titles] {} can't be read ({}); {}", file, e.getMessage(),
                        atStart ? "its titles are missing this session until it is fixed and /reload"
                                : "keeping the titles in use. Fix it and /reload.");
            }
        }
        Map<String, TitleDefinition> merged = TitleDefinitions.merge(parsed, warnings);
        Map<String, LinkedHashSet<String>> pending = new LinkedHashMap<>();
        boolean unreadable = atStart && !readPending(folder, pending);
        return new Read(failed && !atStart ? null : merged, warnings, parsed.size(), atStart ? pending : null,
                unreadable);
    }

    /**
     * Writer thread, at the start: the titles LeDok approved for autumn 2026, written into {@code titles/} once per
     * wardrobe folder (the marker remembers it), only when there are no definition files yet. A folder that already
     * has titles just gets the marker, so deleting the files later never brings these back.
     */
    private static void writeDefaultsOnce(Path titles) {
        Path marker = titles.resolve(DEFAULTS_MARKER);
        if (Files.exists(marker)) {
            return;
        }
        try {
            boolean any;
            try (Stream<Path> listing = Files.list(titles)) {
                any = listing.anyMatch(path -> path.getFileName().toString().toLowerCase(Locale.ROOT).endsWith(".json")
                        && !path.getFileName().toString().equals(WardrobeFiles.RULES));
            }
            if (!any) {
                Path defaults = titles.resolve(DEFINITIONS_FILE);
                WardrobeFiles.write(defaults, TitleDefinitions.DEFAULTS);
                EdenLD.LOGGER.info("[Titles] Wrote the default titles to {}", defaults);
            }
            WardrobeFiles.write(marker, "Eden_LD wrote its default titles into this folder once (or found titles here)."
                    + " While this file exists they are never written again.\n");
        } catch (IOException e) {
            EdenLD.LOGGER.error("[Titles] Can't write the default titles into {}", titles, e);
        }
    }

    /**
     * Writer thread: {@code grants/pending-by-name.json} into {@code into}. A file that isn't such JSON is renamed
     * aside and logged (the server starts a new one); one the disk won't give is left alone and false is returned (the
     * server then never writes it this session).
     */
    private static boolean readPending(Path folder, Map<String, LinkedHashSet<String>> into) {
        Path file = folder.resolve(WardrobeFiles.GRANTS).resolve(PENDING_FILE);
        String text;
        try {
            text = WardrobeFiles.readText(file);
        } catch (NoSuchFileException e) {
            return true;
        } catch (IOException e) {
            EdenLD.LOGGER.error("[Titles] {} can't be read from the disk ({}); it is left as it is and not written this "
                    + "session: grants waiting for a name's next join don't apply until the restart.", file, e.toString());
            return false;
        }
        try {
            JsonElement root = JsonParser.parseString(text);
            for (Map.Entry<String, JsonElement> entry : root.getAsJsonObject().entrySet()) {
                LinkedHashSet<String> ids = new LinkedHashSet<>();
                entry.getValue().getAsJsonArray().forEach(id -> ids.add(id.getAsString()));
                if (!ids.isEmpty()) {
                    into.put(entry.getKey().toLowerCase(Locale.ROOT), ids);
                }
            }
        } catch (RuntimeException e) {
            into.clear();
            Path broken = WardrobeFiles.moveBroken(file);
            EdenLD.LOGGER.error("[Titles] {} isn't valid ({}); kept as {}. Grants waiting for a name's next join are "
                    + "lost until it is fixed and renamed back (server stopped).", file, e.getMessage(),
                    broken == null ? "it is" : broken.getFileName());
        }
        return true;
    }

    /** Server thread: the new definitions take over; online players get them and their effects again. */
    private static void loaded(MinecraftServer server, Read read, boolean atStart) {
        read.warnings().forEach(warning -> EdenLD.LOGGER.warn("[Titles] {}", warning));
        if (read.titles() != null) {
            List<String> problems = new ArrayList<>();
            Map<String, List<Resolved>> active = new HashMap<>();
            Map<String, List<Resolved>> passive = new HashMap<>();
            Map<String, TitleDefinition> usable = new LinkedHashMap<>();
            for (TitleDefinition title : read.titles().values()) {
                List<Resolved> activeOnes = resolve(title, "active", title.active(), problems);
                List<Resolved> passiveOnes = resolve(title, "passive", title.passive(), problems);
                active.put(title.id(), activeOnes);
                passive.put(title.id(), passiveOnes);
                // Clients (and the Wardrobe) see only the effects that really apply.
                usable.put(title.id(), new TitleDefinition(title.id(), title.name(), title.description(),
                        title.format(), activeOnes.stream().map(Resolved::effect).toList(),
                        passiveOnes.stream().map(Resolved::effect).toList(), title.sort()));
            }
            problems.forEach(problem -> EdenLD.LOGGER.warn("[Titles] {}", problem));
            definitions = Map.copyOf(usable);
            activeEffects = Map.copyOf(active);
            passiveEffects = Map.copyOf(passive);
            payload = new HubPayloads.TitleDefs(List.copyOf(usable.values()));
            TAB.clear();
            EdenLD.LOGGER.info("[Titles] {} title(s) from {} file(s){}", definitions.size(), read.files(),
                    read.warnings().isEmpty() && problems.isEmpty() ? "" : " (see the warnings above)");
            for (ServerPlayer online : server.getPlayerList().getPlayers()) {
                if (ServerPlayNetworking.canSend(online, HubPayloads.TitleDefs.TYPE)) {
                    ServerPlayNetworking.send(online, payload);
                }
                apply(online);
            }
            namesDirty = true;
        }
        if (atStart) {
            PENDING.clear();
            if (read.pending() != null) {
                PENDING.putAll(read.pending());
            }
            pendingUnreadable = read.pendingUnreadable();
            TitleGrants.apply(server, null);
        }
    }

    /** A title's effects against the attribute registry and the config's allowed list; the rest is logged. */
    private static List<Resolved> resolve(TitleDefinition title, String which, List<TitleDefinition.Effect> effects,
                                          List<String> problems) {
        List<String> allowed = EdenLD.CONFIG.wardrobe.title_attributes;
        List<Resolved> resolved = new ArrayList<>();
        for (int n = 0; n < effects.size(); n++) {
            TitleDefinition.Effect effect = effects.get(n);
            ResourceLocation id = ResourceLocation.tryParse(effect.attribute());
            Holder<Attribute> attribute = id == null ? null
                    : BuiltInRegistries.ATTRIBUTE.getHolder(id).<Holder<Attribute>>map(holder -> holder).orElse(null);
            if (attribute == null) {
                problems.add(title.id() + ": unknown attribute " + effect.attribute() + " (" + which + " effect); left out");
                continue;
            }
            if (!allowed.isEmpty() && !allowed.contains(id.toString())) {
                problems.add(title.id() + ": " + id + " is not in wardrobe.json's title_attributes (" + which
                        + " effect); left out");
                continue;
            }
            // The index in the file, not among the kept ones: an id stays the same when an earlier effect is fixed.
            ResourceLocation modifierId = ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID,
                    "title/" + title.id() + "/" + which + "/" + n);
            resolved.add(new Resolved(attribute, new AttributeModifier(modifierId, effect.amount(), switch (effect.operation()) {
                case ADD_VALUE -> AttributeModifier.Operation.ADD_VALUE;
                case ADD_MULTIPLIED_BASE -> AttributeModifier.Operation.ADD_MULTIPLIED_BASE;
                case ADD_MULTIPLIED_TOTAL -> AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL;
            }), effect));
        }
        return List.copyOf(resolved);
    }

    // ---------------------------------------------------------------- reading the state

    /** The loaded definitions in list order (sort, then id), with only the effects that apply. */
    public static Map<String, TitleDefinition> definitions() {
        return definitions;
    }

    @Nullable
    public static TitleDefinition definition(String id) {
        return definitions.get(id);
    }

    public static boolean defined(String id) {
        return definitions.containsKey(id);
    }

    /** The definitions for a client (join, reload). */
    public static HubPayloads.TitleDefs payload() {
        return payload;
    }

    /** The passive slots this (online) player has: the LuckPerms meta, else the default. */
    public static int slots(ServerPlayer player) {
        return TitleSlots.limit(LuckPermsCompat.metaInt(player, META_PASSIVE_SLOTS));
    }

    /**
     * The title a player shows ("" none): only when their wardrobe is already in memory (online players, or read
     * lately) — never starts a file read, so name styles and the tab list stay cheap.
     */
    public static String shown(MinecraftServer server, UUID player) {
        if (!WardrobeStore.isLoaded(player)) {
            return "";
        }
        return TitleSlots.shown(WardrobeStore.peek(server, player).titles(), Titles::defined);
    }

    /**
     * The player's title for the tab list, after their name; null for none. The tab list name is one component for
     * every viewer, so this is the English text marked with {@link TitleText#TAB_MARKER}: Eden clients draw the title
     * there in their own language (and a client without Eden still reads English). Cached per title until a reload.
     */
    @Nullable
    public static Component tabTitle(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        String id = server == null ? "" : shown(server, player.getUUID());
        if (id.isEmpty()) {
            return null;
        }
        TitleDefinition title = definitions.get(id);
        if (title == null) {
            return null;
        }
        return TAB.computeIfAbsent(id, key -> TitleText.render(title, TitleDefinition.FALLBACK_LANGUAGE)
                .withStyle(style -> style.withInsertion(TitleText.TAB_MARKER + key)));
    }

    /** The Wardrobe's titles block for this player (also remembers the slot count it showed). */
    public static HubPayloads.TitlesView view(ServerPlayer player) {
        MinecraftServer server = player.getServer();
        if (server == null) {
            return HubPayloads.TitlesView.EMPTY;
        }
        PlayerWardrobe.Titles titles = WardrobeStore.peek(server, player.getUUID()).titles();
        String shown = TitleSlots.shown(titles, Titles::defined);
        // Defined ones only: a hand-edited file may hold anything, and ids are bounded on the wire (definition ids are
        // 64 at most). Passive ones as they count.
        List<String> owned = titles.owned().stream().filter(Titles::defined).toList();
        List<String> passive = titles.passive().stream()
                .filter(id -> titles.owned().contains(id) && defined(id) && !id.equals(shown)).toList();
        int limit = slots(player);
        LIMITS.put(player.getUUID(), limit);
        return new HubPayloads.TitlesView(owned, shown, passive, limit);
    }

    // ---------------------------------------------------------------- effects

    /**
     * Puts the player's title effects in place: the shown title's active ones and the first passive titles' (up to
     * their slots), removing any title modifier they shouldn't have. Waits for their wardrobe (the ready listener
     * calls it again then). A change made while playing leaves health alone, as gear does: a lower max health cuts
     * it (vanilla), a higher one leaves room to heal.
     */
    public static void apply(ServerPlayer player) {
        apply(player, false);
    }

    /**
     * {@code fresh}: the first apply on this player object (login, respawn): besides the modifiers this session put
     * on, any {@code eden_ld:title/…} modifier on any attribute that isn't wanted is removed — one another mod saved
     * as permanent (a stash, a rental snapshot) would otherwise stay forever.
     */
    private static void apply(ServerPlayer player, boolean fresh) {
        MinecraftServer server = player.getServer();
        UUID uuid = player.getUUID();
        if (server == null || player.hasDisconnected() || !WardrobeStore.isLoaded(uuid)) {
            return;
        }
        PlayerWardrobe.Titles titles = WardrobeStore.peek(server, uuid).titles();
        Map<ResourceLocation, Resolved> wanted = new LinkedHashMap<>();
        String shown = TitleSlots.shown(titles, Titles::defined);
        if (!shown.isEmpty()) {
            activeEffects.getOrDefault(shown, List.of()).forEach(effect -> wanted.put(effect.modifier().id(), effect));
        }
        for (String id : TitleSlots.effectivePassive(titles, slots(player), Titles::defined)) {
            passiveEffects.getOrDefault(id, List.of()).forEach(effect -> wanted.put(effect.modifier().id(), effect));
        }
        Map<ResourceLocation, Holder<Attribute>> applied = APPLIED.computeIfAbsent(uuid, key -> new HashMap<>());
        if (fresh) {
            purge(player, wanted);
            applied.clear();
        }
        Iterator<Map.Entry<ResourceLocation, Holder<Attribute>>> old = applied.entrySet().iterator();
        while (old.hasNext()) {
            Map.Entry<ResourceLocation, Holder<Attribute>> entry = old.next();
            Resolved keep = wanted.get(entry.getKey());
            if (keep == null || !keep.attribute().equals(entry.getValue())) {
                AttributeInstance instance = player.getAttribute(entry.getValue());
                if (instance != null) {
                    instance.removeModifier(entry.getKey());
                }
                old.remove();
            }
        }
        for (Resolved effect : wanted.values()) {
            AttributeInstance instance = player.getAttribute(effect.attribute());
            if (instance == null) {
                // An attribute players don't have (a mob-only one): nothing to change.
                continue;
            }
            AttributeModifier present = instance.getModifier(effect.modifier().id());
            if (!effect.modifier().equals(present)) {
                instance.removeModifier(effect.modifier().id());
                instance.addTransientModifier(effect.modifier());
            }
            applied.put(effect.modifier().id(), effect.attribute());
        }
    }

    /**
     * Removes every {@code eden_ld:title/…} modifier the player has, on any attribute — permanent ones too (a wanted
     * one comes back as transient right after). Only ones not wanted are logged: those are real leftovers.
     */
    private static void purge(ServerPlayer player, Map<ResourceLocation, Resolved> wanted) {
        BuiltInRegistries.ATTRIBUTE.holders().forEach(holder -> {
            AttributeInstance instance = player.getAttribute(holder);
            if (instance == null) {
                return;
            }
            for (AttributeModifier modifier : List.copyOf(instance.getModifiers())) {
                ResourceLocation id = modifier.id();
                if (!id.getNamespace().equals(EdenLD.MOD_ID) || !id.getPath().startsWith("title/")) {
                    continue;
                }
                instance.removeModifier(id);
                if (!wanted.containsKey(id)) {
                    EdenLD.LOGGER.info("[Titles] Removed a leftover title modifier {} from {} ({})", id,
                            player.getGameProfile().getName(), holder.getRegisteredName());
                }
            }
        });
    }

    /**
     * A respawn (death, or leaving the End) is a new player object with base values only: the effects go back on.
     * Vanilla gave it full health (death) or the old player's health (End), cut to the max health without title
     * modifiers; a title raising max health gets that back: full after a death, the old health after the End.
     */
    private static void respawned(ServerPlayer oldPlayer, ServerPlayer newPlayer, boolean alive) {
        float before = newPlayer.getHealth();
        apply(newPlayer, true);
        float target = alive ? oldPlayer.getHealth() : newPlayer.getMaxHealth();
        float restored = Math.min(target, newPlayer.getMaxHealth());
        if (restored > before && newPlayer.getHealth() < restored) {
            newPlayer.setHealth(restored);
        }
    }

    /**
     * After the login's first apply: the player file's health was cut to the max health without title modifiers at
     * the load; with a title raising max health, the part that was cut goes back (up to the new max). Damage taken
     * since the load stays taken.
     * <p>
     * Absolute, never added on top (features review finding 2): MaxHealthFix sets the saved health back itself at
     * the player's first tick, and this runs before or after that (after when the wardrobe file read lands late).
     * Health above the load's value means something already put it back: nothing to do. Else it goes to the saved
     * health less the damage taken since the load.
     */
    private static void restoreLoginHealth(ServerPlayer player) {
        if (!(player instanceof SavedHealth saved)) {
            return;
        }
        float[] health = saved.eden_ld$takeSavedHealth();
        if (health == null) {
            return;
        }
        float max = player.getMaxHealth();
        float cap = Math.min(health[0], max);
        float now = player.getHealth();
        float target = Math.min(cap - (health[1] - now), max);
        if (player.isAlive() && now <= health[1] && target > now) {
            player.setHealth(target);
        }
    }

    /** LuckPerms changed this player: effects follow their slot count, and an open Wardrobe its new slot line. */
    private static void slotsMayHaveChanged(ServerPlayer player) {
        apply(player);
        Integer shownLimit = LIMITS.get(player.getUUID());
        if (shownLimit != null && shownLimit != slots(player) && !player.hasDisconnected()) {
            Wardrobe.send(player);
        }
    }

    // ---------------------------------------------------------------- joining

    /**
     * The player's wardrobe is in: grants remembered for their name become theirs (only once their wardrobe can be
     * saved), the effects go on, everyone sees their title, and titles given while they were away are announced a
     * moment later.
     */
    private static void ready(ServerPlayer player, PlayerWardrobe wardrobe) {
        MinecraftServer server = player.server;
        UUID uuid = player.getUUID();
        String name = player.getGameProfile().getName();
        String key = name.toLowerCase(Locale.ROOT);
        LinkedHashSet<String> pending = PENDING.get(key);
        if (pending != null) {
            if (!WardrobeStore.canSave(uuid)) {
                EdenLD.LOGGER.warn("[Titles] {} joined, but their wardrobe can't be saved this session: the titles "
                        + "waiting for their name ({}) stay waiting.", name, pending);
            } else {
                WardrobeStore.update(server, uuid, data -> {
                    for (String id : pending) {
                        if (data.titles().setOwned(id, true)) {
                            data.titles().unseen().add(id);
                            EdenLD.LOGGER.info("[Titles] {} joined: gave them {} (granted to their name before)", name,
                                    id);
                        }
                    }
                    return null;
                }, null);
                PENDING.remove(key);
                savePending();
            }
        }
        apply(player, true);
        restoreLoginHealth(player);
        namesDirty = true;
        if (!WardrobeStore.peek(server, uuid).titles().unseen().isEmpty()) {
            NOTICES_DUE.put(uuid, server.getTickCount() + NOTICE_DELAY_TICKS);
        }
    }

    private static void tick(MinecraftServer server) {
        int now = server.getTickCount();
        // Title changes coalesce: one name-style resend for any number of picks within NAMES_SYNC_TICKS.
        if (namesDirty && now - namesSentAt >= NAMES_SYNC_TICKS) {
            namesDirty = false;
            namesSentAt = now;
            HubServer.syncNameStyles(server);
        }
        if (NOTICES_DUE.isEmpty()) {
            return;
        }
        NOTICES_DUE.entrySet().removeIf(entry -> {
            if (entry.getValue() > now) {
                return false;
            }
            ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
            if (player != null) {
                WardrobeStore.update(server, entry.getKey(), data -> {
                    List<String> ids = new ArrayList<>(data.titles().unseen());
                    data.titles().unseen().clear();
                    return ids;
                }, ids -> ids.forEach(id -> notice(player, id)));
            }
            return true;
        });
    }

    /** "You received the title «…»! Pick it in the Wardrobe." in chat, and a toast. */
    private static void notice(ServerPlayer player, String id) {
        TitleDefinition title = definitions.get(id);
        if (title == null || player.hasDisconnected()) {
            return;
        }
        player.sendSystemMessage(Component.translatable("message.eden_ld.title.received",
                TitleText.render(title, ServerLang.locale(player))).withStyle(ChatFormatting.GOLD));
        if (ServerPlayNetworking.canSend(player, HubPayloads.TitleReceived.TYPE)) {
            ServerPlayNetworking.send(player, new HubPayloads.TitleReceived(id));
        }
    }

    // ---------------------------------------------------------------- changes

    /**
     * Gives a title, online or offline (also to a uuid the server has never seen: their wardrobe file is made).
     * Online players hear about it at once, others at their next join. {@code name} (may be null) only fills the file's
     * name for staff when it has none. {@code done} (may be null) gets {@link Grant#UNSAVED} — nothing changed — when
     * the player's wardrobe can't be saved this session.
     */
    public static void give(MinecraftServer server, UUID player, String id, @Nullable String name,
                            @Nullable Consumer<Grant> done) {
        WardrobeStore.update(server, player, data -> {
            if (!WardrobeStore.canSave(player)) {
                return Grant.UNSAVED;
            }
            if (!data.titles().setOwned(id, true)) {
                return Grant.HAD_IT;
            }
            if (name != null && !name.isEmpty() && data.name().isEmpty()) {
                data.setName(name);
            }
            if (server.getPlayerList().getPlayer(player) == null) {
                data.titles().unseen().add(id);
            }
            return Grant.GIVEN;
        }, result -> {
            ServerPlayer online = server.getPlayerList().getPlayer(player);
            if (result == Grant.GIVEN && online != null) {
                notice(online, id);
                Wardrobe.send(online);
            }
            if (result == Grant.UNSAVED) {
                EdenLD.LOGGER.warn("[Titles] Not giving {} to {}: their wardrobe can't be saved this session.", id,
                        name == null || name.isEmpty() ? player : name);
            }
            if (done != null) {
                done.accept(result);
            }
        });
    }

    /** Takes a title away (shown and slot too); online players lose its effects at once. */
    public static void take(MinecraftServer server, UUID player, String id, @Nullable Consumer<Taken> done) {
        WardrobeStore.update(server, player, data -> !WardrobeStore.canSave(player) ? Taken.UNSAVED
                : TitleSlots.take(data.titles(), id) ? Taken.TAKEN : Taken.NOT_OWNED, result -> {
            if (result == Taken.TAKEN) {
                changed(server, player, true);
            }
            if (done != null) {
                done.accept(result);
            }
        });
    }

    /** Shows {@code id} for a player ("" = none), as staff set it; {@code done} gets what happened. */
    public static void setShown(MinecraftServer server, UUID player, String id,
                                @Nullable Consumer<TitleSlots.Result> done) {
        WardrobeStore.update(server, player, data -> !WardrobeStore.canSave(player) ? TitleSlots.Result.UNSAVED
                : TitleSlots.setActive(data.titles(), id, Titles::defined), result -> {
            if (result == TitleSlots.Result.CHANGED) {
                changed(server, player, true);
            }
            if (done != null) {
                done.accept(result);
            }
        });
    }

    /** After a change: effects, everyone's view of their name ({@code shownChanged}, coalesced), their open Wardrobe. */
    private static void changed(MinecraftServer server, UUID player, boolean shownChanged) {
        ServerPlayer online = server.getPlayerList().getPlayer(player);
        if (online == null) {
            return;
        }
        apply(online);
        if (shownChanged) {
            namesDirty = true;
        }
        Wardrobe.send(online);
    }

    /** A pick in the Wardrobe: checked against what they own and their slots, then saved and applied. */
    private static void pick(ServerPlayer player, HubPayloads.TitleAction action) {
        MinecraftServer server = player.getServer();
        if (server == null || !HubRateLimit.TITLE_ACTION.allow(player)) {
            return;
        }
        String id = action.id();
        int limit = slots(player);
        UUID uuid = player.getUUID();
        WardrobeStore.update(server, uuid, data -> !WardrobeStore.canSave(uuid) ? TitleSlots.Result.UNSAVED
                : switch (action.action()) {
            case HubPayloads.TitleAction.SHOW -> TitleSlots.setActive(data.titles(), id, Titles::defined);
            case HubPayloads.TitleAction.PASSIVE_ON -> TitleSlots.setPassive(data.titles(), id, true, limit, Titles::defined);
            case HubPayloads.TitleAction.PASSIVE_OFF -> TitleSlots.setPassive(data.titles(), id, false, limit, Titles::defined);
            default -> TitleSlots.Result.UNCHANGED;
        }, result -> {
            if (player.hasDisconnected()) {
                return;
            }
            switch (result) {
                case CHANGED -> {
                    changed(server, uuid, action.action() == HubPayloads.TitleAction.SHOW);
                    return;
                }
                case NOT_OWNED, UNKNOWN -> refuse(player, Component.translatable("message.eden_ld.title.not_owned"));
                case NO_SLOT -> refuse(player, Component.translatable("message.eden_ld.title.no_slot", limit));
                case IS_ACTIVE -> refuse(player, Component.translatable("message.eden_ld.title.is_active"));
                case UNSAVED -> refuse(player, Component.translatable("message.eden_ld.title.unsaved_self"));
                case UNCHANGED -> {
                }
            }
            Wardrobe.send(player);
        });
    }

    private static void refuse(ServerPlayer player, Component message) {
        if (ServerPlayNetworking.canSend(player, HubPayloads.HubNotice.TYPE)) {
            ServerPlayNetworking.send(player, new HubPayloads.HubNotice(message));
        }
    }

    // ---------------------------------------------------------------- grants by name

    /**
     * Remembers a grant for a name the server has never seen; it becomes theirs at that name's next join. False when
     * it was waiting already; null when the waiting list can't be saved this session (nothing remembered).
     */
    @Nullable
    public static Boolean rememberByName(String name, String id) {
        if (pendingUnreadable || WardrobeStore.folder() == null) {
            return null;
        }
        boolean added = PENDING.computeIfAbsent(name.toLowerCase(Locale.ROOT), key -> new LinkedHashSet<>()).add(id);
        if (added) {
            savePending();
        }
        return added;
    }

    /** Cancels a grant waiting for a name's next join; true when there was one. */
    public static boolean forgetByName(String name, String id) {
        String key = name.toLowerCase(Locale.ROOT);
        LinkedHashSet<String> ids = PENDING.get(key);
        if (ids == null || pendingUnreadable || !ids.remove(id)) {
            return false;
        }
        if (ids.isEmpty()) {
            PENDING.remove(key);
        }
        savePending();
        return true;
    }

    /** Grants waiting for a name, as "name: ids" (for {@code /eden title list}). */
    public static Map<String, List<String>> pendingByName() {
        Map<String, List<String>> copy = new LinkedHashMap<>();
        PENDING.forEach((name, ids) -> copy.put(name, List.copyOf(ids)));
        return copy;
    }

    /**
     * Hands {@code grants/pending-by-name.json} to the wardrobe writer. The server owns this file while it runs: it is
     * read at the start and rewritten whole on every change, so hand edits belong to a stopped server.
     */
    private static void savePending() {
        Path folder = WardrobeStore.folder();
        if (folder == null || pendingUnreadable) {
            return;
        }
        JsonObject root = new JsonObject();
        PENDING.forEach((name, ids) -> {
            JsonArray array = new JsonArray();
            ids.forEach(array::add);
            root.add(name, array);
        });
        WardrobeStore.writeLater(folder.resolve(WardrobeFiles.GRANTS).resolve(PENDING_FILE), GSON.toJson(root));
    }
}
