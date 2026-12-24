package net.ledok.eden_ld.hub.ally;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.hub.ally.AllyPayloads.Ally;
import net.ledok.eden_ld.hub.ally.AllyPayloads.State;
import net.ledok.eden_ld.hub.moderation.Vanish;
import net.ledok.eden_ld.hub.party.Party;
import net.ledok.eden_ld.hub.party.PartyManager;
import net.ledok.eden_ld.rental.RentalSpellBooks;
import net.minecraft.core.component.DataComponentType;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Sends every player their allies for the ally frames (player suggestion 57): the members of their dungeon, raid or
 * arena run ({@link Runs}, from Arenas_LD), else of their party. Health every {@value #PERIOD} ticks, rounded to half
 * points; spell books every {@value #BOOK_PERIOD}; both only to players whose list changed. A vanished partymate looks
 * offline to those who may not see them, as in the Party tab.
 */
public final class AllySync {

    private static final int PERIOD = 5;
    /** A multiple of {@link #PERIOD}. */
    private static final int BOOK_PERIOD = 40;
    /** The item data that decides a book's picture: Spell Engine's one book item has a model per class. */
    private static final List<ResourceLocation> LOOKS = List.of(
            ResourceLocation.fromNamespaceAndPath("spell_engine", "item_model"),
            ResourceLocation.withDefaultNamespace("custom_model_data"));

    /** One member of a run and how they are; the health of ALIVE and DOWNED ones is read here. */
    public record Member(UUID uuid, String name, State state, int seconds) {
    }

    /** Every player in a run with all of its members (themself included). Asked on the server thread. */
    @FunctionalInterface
    public interface Runs {
        Map<UUID, List<Member>> members(MinecraftServer server);
    }

    private static @Nullable Runs runs;
    /** An Arenas_LD without the calls Eden needs shows its own sidebar for runs and parties: no frames then. */
    private static boolean leftToArenas;

    private static final Map<UUID, Integer> LAST = new HashMap<>();
    private static final Map<UUID, Integer> LAST_BOOKS = new HashMap<>();
    /** The last seen book of everyone who is someone's ally (EMPTY: none); kept while they're downed. */
    private static final Map<UUID, ItemStack> BOOKS = new HashMap<>();
    private static long failureLogged;

    private AllySync() {
    }

    public static void initialize() {
        AllyPayloads.register();
        ServerTickEvents.END_SERVER_TICK.register(AllySync::tick);
        // A fresh client knows nothing, however fast the player came back.
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> server.execute(() -> {
            LAST.remove(handler.getPlayer().getUUID());
            LAST_BOOKS.remove(handler.getPlayer().getUUID());
        }));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            LAST.clear();
            LAST_BOOKS.clear();
            BOOKS.clear();
        });
    }

    /** Sends this player's real allies again at the next pass (after a preview, {@link AllyPreviewCommand}). */
    static void forget(UUID player) {
        LAST.remove(player);
        LAST_BOOKS.remove(player);
    }

    /** Arenas_LD tells who is in a run. */
    public static void runs(Runs source) {
        runs = source;
    }

    public static void leaveToArenas() {
        leftToArenas = true;
    }

    /** Whether this player's client draws Eden's frames (an older pack doesn't): Arenas_LD sends it no sidebar then. */
    public static boolean shownTo(ServerPlayer player) {
        return !leftToArenas && ServerPlayNetworking.canSend(player, AllyPayloads.Health.TYPE);
    }

    /** A failure is logged (one line a minute at most), never thrown: frames are not worth a server crash. */
    private static void tick(MinecraftServer server) {
        if (leftToArenas || server.getTickCount() % PERIOD != 0) {
            return;
        }
        try {
            send(server);
        } catch (RuntimeException e) {
            long now = System.currentTimeMillis();
            if (now - failureLogged >= 60_000) {
                failureLogged = now;
                EdenLD.LOGGER.error("[Allies] Couldn't update the ally frames; it retries.", e);
            }
        }
    }

    private static void send(MinecraftServer server) {
        Map<UUID, List<Member>> inRuns = runs == null ? Map.of() : runs.members(server);
        PartyManager parties = PartyManager.get(server);
        boolean booksToo = server.getTickCount() % BOOK_PERIOD == 0;
        Set<UUID> looked = new HashSet<>();
        for (ServerPlayer viewer : server.getPlayerList().getPlayers()) {
            if (!shownTo(viewer)) {
                continue;
            }
            List<Member> run = inRuns.get(viewer.getUUID());
            List<Ally> allies = run != null ? ofRun(server, viewer, run) : ofParty(server, viewer, parties);
            sendHealth(viewer, allies);
            if (booksToo) {
                sendBooks(server, viewer, allies, looked);
            }
        }
        LAST.keySet().removeIf(uuid -> server.getPlayerList().getPlayer(uuid) == null);
        if (booksToo) {
            LAST_BOOKS.keySet().removeIf(uuid -> server.getPlayerList().getPlayer(uuid) == null);
            BOOKS.keySet().retainAll(looked);
        }
    }

    // ---------------------------------------------------------------- health

    private static List<Ally> ofRun(MinecraftServer server, ServerPlayer viewer, List<Member> run) {
        List<Ally> allies = new ArrayList<>();
        for (Member member : run) {
            if (member.uuid().equals(viewer.getUUID()) || allies.size() >= AllyPayloads.MAX) {
                continue;
            }
            // Vanished staff in a run look offline to those who may not see them, as in the party.
            ServerPlayer online = Vanish.visible(server, viewer, member.uuid());
            if (member.state() == State.OUT || online == null) {
                allies.add(gone(member.uuid(), member.name(), member.state() == State.OUT ? State.OUT : State.OFFLINE));
            } else if (member.state() == State.DOWNED) {
                allies.add(new Ally(member.uuid(), member.name(), 0, half(online.getMaxHealth()), 0, 0, State.DOWNED,
                        member.seconds()));
            } else {
                allies.add(alive(online));
            }
        }
        return allies;
    }

    private static List<Ally> ofParty(MinecraftServer server, ServerPlayer viewer, PartyManager parties) {
        Party party = parties.partyOf(viewer.getUUID());
        if (party == null) {
            return List.of();
        }
        List<Ally> allies = new ArrayList<>();
        for (UUID member : party.memberOrder) {
            if (member.equals(viewer.getUUID()) || allies.size() >= AllyPayloads.MAX) {
                continue;
            }
            ServerPlayer online = Vanish.visible(server, viewer, member);
            allies.add(online != null ? alive(online)
                    : gone(member, party.memberNames.getOrDefault(member, "?"), State.OFFLINE));
        }
        return allies;
    }

    private static Ally alive(ServerPlayer player) {
        return new Ally(player.getUUID(), player.getGameProfile().getName(), half(player.getHealth()),
                half(player.getMaxHealth()), half(player.getAbsorptionAmount()),
                half(net.ledok.eden_ld.api.combat.EdenCombatApi.greyHealth(player)), State.ALIVE, -1);
    }

    private static Ally gone(UUID uuid, String name, State state) {
        return new Ally(uuid, name, 0, 0, 0, 0, state, -1);
    }

    /** To half points, so regeneration doesn't resend every time. */
    private static float half(float value) {
        return Math.round(Math.max(0, value) * 2) / 2f;
    }

    private static void sendHealth(ServerPlayer viewer, List<Ally> allies) {
        if (allies.isEmpty()) {
            if (LAST.remove(viewer.getUUID()) != null) {
                ServerPlayNetworking.send(viewer, new AllyPayloads.Health(List.of()));
            }
            return;
        }
        int hash = allies.hashCode();
        Integer last = LAST.put(viewer.getUUID(), hash);
        if (last == null || last != hash) {
            ServerPlayNetworking.send(viewer, new AllyPayloads.Health(List.copyOf(allies)));
        }
    }

    // ---------------------------------------------------------------- spell books

    /** @param looked whose book was read in this pass (once, however many see them) */
    private static void sendBooks(MinecraftServer server, ServerPlayer viewer, List<Ally> allies, Set<UUID> looked) {
        if (allies.isEmpty()) {
            LAST_BOOKS.remove(viewer.getUUID()); // the frames are gone; the next group starts fresh
            return;
        }
        List<AllyPayloads.Book> books = new ArrayList<>();
        int hash = 1;
        for (Ally ally : allies) {
            if (ally.state() == State.OFFLINE) {
                continue; // no book either way: a vanished ally must look like one who left
            }
            if (looked.add(ally.uuid())) {
                read(server.getPlayerList().getPlayer(ally.uuid()));
            }
            ItemStack book = BOOKS.getOrDefault(ally.uuid(), ItemStack.EMPTY);
            if (!book.isEmpty()) {
                books.add(new AllyPayloads.Book(ally.uuid(), book));
                hash = 31 * (31 * hash + ally.uuid().hashCode()) + ItemStack.hashItemAndComponents(book);
            }
        }
        Integer last = LAST_BOOKS.put(viewer.getUUID(), hash);
        if (last == null || last != hash) {
            ServerPlayNetworking.send(viewer, new AllyPayloads.Books(List.copyOf(books)));
        }
    }

    /** Spectating (downed) players keep the book they had. */
    private static void read(@Nullable ServerPlayer player) {
        if (player == null || player.isSpectator() && BOOKS.containsKey(player.getUUID())) {
            return;
        }
        RentalSpellBooks.Book book = RentalSpellBooks.of(player);
        BOOKS.put(player.getUUID(), book == null ? ItemStack.EMPTY : iconOnly(book.stack()));
    }

    /** A plain item with the book's looks and nothing else: allies don't get its name, spells or other data. */
    static ItemStack iconOnly(ItemStack book) {
        ItemStack icon = new ItemStack(book.getItem());
        for (ResourceLocation id : LOOKS) {
            DataComponentType<?> type = BuiltInRegistries.DATA_COMPONENT_TYPE.get(id);
            if (type != null) {
                copy(type, book, icon);
            }
        }
        return icon;
    }

    private static <T> void copy(DataComponentType<T> type, ItemStack from, ItemStack to) {
        T value = from.get(type);
        if (value != null) {
            to.set(type, value);
        }
    }
}
