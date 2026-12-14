package net.ledok.eden_ld.world.ghost;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.mojang.brigadier.suggestion.SuggestionProvider;
import net.fabricmc.fabric.api.entity.FakePlayer;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.command.EdenPermissions;
import net.ledok.eden_ld.mixin.ghost.ChunkMapGhostAccessor;
import net.ledok.eden_ld.mixin.ghost.DistanceManagerGhostAccessor;
import net.ledok.eden_ld.mixin.ghost.EntityTickListGhostAccessor;
import net.ledok.eden_ld.mixin.ghost.ServerLevelGhostAccessor;
import net.ledok.eden_ld.mixin.ghost.TrackedEntityGhostAccessor;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.commands.arguments.DimensionArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.portal.DimensionTransition;
import net.minecraft.world.phys.Vec3;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Stream;

/**
 * {@code /eden debug ghost …} (1.3.155, node {@code eden_ld.admin.commands}): reproduces the ghost-player bug on purpose
 * and shows where a player is registered, to test {@link GhostPlayers}.
 * <ul>
 *   <li>{@code ghost <player> <dimension>}: leaves a ghost of the player in that dimension, the way 1.3.133's tutorial
 *       did (teleport into it, vanilla-style add back into the home level, leave it again); the player ends where it
 *       was. Entering that dimension next shows the bug (guard off) or the purge (guard on).</li>
 *   <li>{@code ghost status <player>}: every level's indexes holding that player.</li>
 *   <li>{@code ghost fake add <name> [<dimension>] | remove <name> | respawn <name>}: test players without a client
 *       (a Fabric FakePlayer added to a level like a joining player; remove = vanilla logout, respawn = vanilla
 *       respawn). Fakes are found by name with {@code @e[type=player,name=…]}.</li>
 * </ul>
 */
public final class GhostDebugCommand {

    private GhostDebugCommand() {
    }

    /** Test players of {@code ghost fake}, by name (a respawn replaces the object). */
    private static final Map<String, ServerPlayer> FAKES = new LinkedHashMap<>();

    static {
        // Audit L-22: the fake players belong to the stopped server (and hold its levels); singleplayer reuses the JVM.
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(server -> FAKES.clear());
    }

    private static final SuggestionProvider<CommandSourceStack> TARGETS = (context, builder) ->
            SharedSuggestionProvider.suggest(Stream.concat(
                    Stream.of(context.getSource().getServer().getPlayerList().getPlayerNamesArray()),
                    FAKES.keySet().stream()), builder);

    private static final SuggestionProvider<CommandSourceStack> FAKE_NAMES = (context, builder) ->
            SharedSuggestionProvider.suggest(FAKES.keySet(), builder);

    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("debug").requires(EdenPermissions.require(EdenPermissions.COMMANDS))
                .then(Commands.literal("ghost")
                        .then(Commands.literal("status")
                                .then(Commands.argument("player", StringArgumentType.word()).suggests(TARGETS)
                                        .executes(context -> status(context.getSource(), target(context)))))
                        .then(Commands.literal("fake")
                                .then(Commands.literal("add")
                                        .then(Commands.argument("name", StringArgumentType.word())
                                                .executes(context -> fakeAdd(context.getSource(),
                                                        StringArgumentType.getString(context, "name"),
                                                        context.getSource().getLevel()))
                                                .then(Commands.argument("dimension", DimensionArgument.dimension())
                                                        .executes(context -> fakeAdd(context.getSource(),
                                                                StringArgumentType.getString(context, "name"),
                                                                DimensionArgument.getDimension(context, "dimension"))))))
                                .then(Commands.literal("remove")
                                        .then(Commands.argument("name", StringArgumentType.word()).suggests(FAKE_NAMES)
                                                .executes(context -> fakeRemove(context.getSource(),
                                                        StringArgumentType.getString(context, "name")))))
                                .then(Commands.literal("respawn")
                                        .then(Commands.argument("name", StringArgumentType.word()).suggests(FAKE_NAMES)
                                                .executes(context -> fakeRespawn(context.getSource(),
                                                        StringArgumentType.getString(context, "name"))))))
                        .then(Commands.argument("player", StringArgumentType.word()).suggests(TARGETS)
                                .then(Commands.argument("dimension", DimensionArgument.dimension())
                                        .executes(context -> leaveGhost(context.getSource(), target(context),
                                                DimensionArgument.getDimension(context, "dimension"))))));
    }

    private static ServerPlayer target(CommandContext<CommandSourceStack> context) throws CommandSyntaxException {
        String name = StringArgumentType.getString(context, "player");
        ServerPlayer player = context.getSource().getServer().getPlayerList().getPlayerByName(name);
        if (player == null) {
            player = FAKES.get(name);
        }
        if (player == null) {
            throw net.minecraft.commands.arguments.EntityArgument.NO_PLAYERS_FOUND.create();
        }
        return player;
    }

    /** What 1.3.133's tutorial join did, compressed into one call: leaves {@code player} registered in {@code ghostLevel}. */
    private static int leaveGhost(CommandSourceStack source, ServerPlayer player, ServerLevel ghostLevel) {
        ServerLevel home = player.serverLevel();
        if (home == ghostLevel) {
            source.sendFailure(Component.literal("Pick a dimension other than the one " + player.getScoreboardName()
                    + " is in (" + GhostPlayers.dim(home) + ")."));
            return 0;
        }
        Vec3 pos = player.position();
        float yRot = player.getYRot();
        float xRot = player.getXRot();
        EdenLD.LOGGER.warn("[Ghost] Debug: leaving a ghost of {} in {} (home {}).", player.getScoreboardName(),
                GhostPlayers.dim(ghostLevel), GhostPlayers.dim(home));
        GhostPlayers.suppress(true);
        try {
            // 1. The teleport inside the JOIN event: into the other level (vanilla, cleans home).
            player.changeDimension(new DimensionTransition(ghostLevel, pos, Vec3.ZERO, yRot, xRot,
                    DimensionTransition.DO_NOTHING));
            // 2. Vanilla's placeNewPlayer then still added the player to its login level: registered in both, its
            //    entity callback now points at home.
            home.addNewPlayer(player);
            // 3. Leaving the other level: the removal goes through the callback, so only home is cleaned (and the
            //    player re-added there); the other level keeps the ghost.
            player.changeDimension(new DimensionTransition(home, pos, Vec3.ZERO, yRot, xRot,
                    DimensionTransition.DO_NOTHING));
        } finally {
            GhostPlayers.suppress(false);
        }
        boolean ghost = ghostLevel.getEntity(player.getUUID()) == player;
        source.sendSuccess(() -> Component.literal((ghost ? "Left a ghost of " : "No ghost left for ")
                + player.getScoreboardName() + " in " + GhostPlayers.dim(ghostLevel) + "; the player is in "
                + GhostPlayers.dim(player.level()) + ". Entering that dimension now shows the bug or the guard."), true);
        return ghost ? 1 : 0;
    }

    private static int status(CommandSourceStack source, ServerPlayer player) {
        List<String> lines = new ArrayList<>();
        lines.add(player.getScoreboardName() + " (" + player.getClass().getSimpleName() + ", id " + player.getId()
                + "): level " + GhostPlayers.dim(player.level()) + ", removed " + player.getRemovalReason()
                + ", in player list " + (source.getServer().getPlayerList().getPlayer(player.getUUID()) == player));
        int ghosts = 0;
        for (ServerLevel level : source.getServer().getAllLevels()) {
            List<String> held = held(level, player);
            if (held.isEmpty()) {
                continue;
            }
            boolean own = level == player.level();
            if (!own) {
                ghosts++;
            }
            lines.add("  " + GhostPlayers.dim(level) + (own ? " [own]" : " [GHOST]") + ": " + String.join(", ", held));
        }
        Entity elsewhere = null;
        for (ServerLevel level : source.getServer().getAllLevels()) {
            Entity found = level.getEntity(player.getUUID());
            if (found != null && found != player) {
                elsewhere = found;
                lines.add("  " + GhostPlayers.dim(level) + ": another object with this UUID (id " + found.getId()
                        + ", removed " + found.getRemovalReason() + ")");
            }
        }
        for (String line : lines) {
            EdenLD.LOGGER.info("[Ghost] Status: {}", line);
            source.sendSuccess(() -> Component.literal(line), false);
        }
        return ghosts + (elsewhere != null ? 1 : 0);
    }

    /** The indexes of {@code level} holding this exact object. */
    static List<String> held(ServerLevel level, ServerPlayer player) {
        List<String> held = new ArrayList<>();
        if (level.getEntity(player.getUUID()) == player) {
            held.add("entity lookup");
        }
        if (((EntityTickListGhostAccessor) ((ServerLevelGhostAccessor) level).eden_ld$entityTickList())
                .eden_ld$active().get(player.getId()) == player) {
            held.add("tick list");
        }
        if (((ServerLevelGhostAccessor) level).eden_ld$players().stream().anyMatch(p -> p == player)) {
            held.add("players list");
        }
        ChunkMap chunkMap = level.getChunkSource().chunkMap;
        Object tracked = ((ChunkMapGhostAccessor) chunkMap).eden_ld$entityMap().get(player.getId());
        if (tracked != null && ((TrackedEntityGhostAccessor) tracked).eden_ld$entity() == player) {
            held.add("entity tracker");
        }
        if (((ChunkMapGhostAccessor) chunkMap).eden_ld$playerMap().getAllPlayers().contains(player)) {
            held.add("player map");
        }
        long tickets = ((DistanceManagerGhostAccessor) chunkMap.getDistanceManager()).eden_ld$playersPerChunk()
                .values().stream().filter(set -> set.contains(player)).count();
        if (tickets > 0) {
            held.add(tickets + " player ticket chunk(s)");
        }
        return held;
    }

    private static int fakeAdd(CommandSourceStack source, String name, ServerLevel level) {
        if (FAKES.containsKey(name) || source.getServer().getPlayerList().getPlayerByName(name) != null) {
            source.sendFailure(Component.literal(name + " already exists."));
            return 0;
        }
        FakePlayer fake = FakePlayer.get(level, new GameProfile(UUID.randomUUID(), name));
        Vec3 pos = source.getLevel() == level ? source.getPosition()
                : Vec3.atBottomCenterOf(level.getSharedSpawnPos());
        fake.moveTo(pos.x, pos.y, pos.z, 0, 0);
        level.addNewPlayer(fake);
        FAKES.put(name, fake);
        source.sendSuccess(() -> Component.literal("Added test player " + name + " (id " + fake.getId() + ") to "
                + GhostPlayers.dim(level) + "."), true);
        return 1;
    }

    private static int fakeRemove(CommandSourceStack source, String name) {
        ServerPlayer fake = FAKES.remove(name);
        if (fake == null) {
            source.sendFailure(Component.literal("No test player " + name + "."));
            return 0;
        }
        source.getServer().getPlayerList().remove(fake); // vanilla logout (the TAIL leak check runs)
        source.sendSuccess(() -> Component.literal("Removed test player " + name + " (vanilla logout)."), true);
        return 1;
    }

    private static int fakeRespawn(CommandSourceStack source, String name) {
        ServerPlayer fake = FAKES.get(name);
        if (fake == null) {
            source.sendFailure(Component.literal("No test player " + name + "."));
            return 0;
        }
        ServerPlayer respawned = source.getServer().getPlayerList().respawn(fake, false, Entity.RemovalReason.KILLED);
        respawned.connection.player = respawned;
        FAKES.put(name, respawned);
        source.sendSuccess(() -> Component.literal("Respawned test player " + name + " in "
                + GhostPlayers.dim(respawned.level()) + " (id " + respawned.getId() + ")."), true);
        return 1;
    }
}
