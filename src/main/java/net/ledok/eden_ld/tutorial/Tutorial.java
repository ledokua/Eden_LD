package net.ledok.eden_ld.tutorial;

import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.ledok.busylib.BusyState;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.config.EdenConfig;
import net.ledok.eden_ld.hub.BusyLocks;
import net.ledok.eden_ld.hub.HubData;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.stats.Stats;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * The tutorial ({@code docs/PLAN-tutorial.md}, config {@code tutorial.json}). A first-time player is put into the
 * tutorial's room: their inventory and trinkets are put aside, they get ADVENTURE mode, their own phase (other
 * tutorial players are out of sight) and the busy reason {@link BusyLocks#TUTORIAL} (no teleports out, guilds, rewards
 * or spending). Dying there is cancelled. The NPCs_LD guide runs the stages and, last, {@code /eden tutorial finish}:
 * everything comes back and they go to the finish spot. While they're in it, the stash and the active state live with
 * the player ({@link #STASH}); the done/skipped history lives in their hub data ({@code tutorial}).
 */
public final class Tutorial {

    public enum State { NONE, ACTIVE, DONE, SKIPPED }

    private static final String TAG = "tutorial";
    private static final boolean TRINKETS = FabricLoader.getInstance().isModLoaded("trinkets");

    /**
     * Review finding 17: the put-aside inventory and trinkets ({@code inventory}, {@code trinkets}, {@code skipping}),
     * present exactly while the player is in the tutorial. It is saved in the player file with the cleared or restored
     * inventory and the phase, so a hard stop rolls all of them back together (in hub.dat, written only at autosave,
     * a stop between the two lost the first-join gifts or gave a stale stash back on top of the inventory).
     */
    private static final AttachmentType<CompoundTag> STASH = AttachmentRegistry.<CompoundTag>builder()
            .persistent(CompoundTag.CODEC)
            .copyOnDeath()
            .buildAndRegister(ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, "tutorial_stash"));

    private Tutorial() {
    }

    public static void initialize() {
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            ServerPlayer player = handler.getPlayer();
            // Decided now: a tick later the play-time stat has started counting.
            boolean firstTime = player.getStats().getValue(Stats.CUSTOM.get(Stats.PLAY_TIME)) == 0;
            // Always a later tick (1.3.154): JOIN fires inside placeNewPlayer, before the player is in their level, and
            // teleporting there left them registered in two levels (ghost players). Not execute (review finding 33).
            net.ledok.eden_ld.util.OnServerThread.later(server, () -> onJoin(player, firstTime));
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> net.ledok.eden_ld.util.OnServerThread.run(server, () -> {
            BusyState.clearBusy(handler.getPlayer().getUUID(), BusyLocks.TUTORIAL);
            TutorialPhases.loggedOut(handler.getPlayer());
        }));
        net.ledok.eden_ld.tutorial.phase.Phases.initialize();
        TutorialLockedBlocks.initialize();
        // No dying in the tutorial: back to its spawn, healed.
        ServerLivingEntityEvents.ALLOW_DEATH.register((entity, source, amount) -> {
            if (entity instanceof ServerPlayer player && isActive(player)) {
                spare(player);
                return false;
            }
            return true;
        });
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, resources, success) -> EdenLD.CONFIG.reloadTutorial());
        // 1.3.179 (LeDok 2026-12-22, option A): a tutorial player outside the tutorial dimension (staff /tp, a portal,
        // a dialog command, a respawn elsewhere) kept their phase there and saw no mobs anywhere. Sent back instead.
        net.fabricmc.fabric.api.entity.event.v1.ServerEntityWorldChangeEvents.AFTER_PLAYER_CHANGE_WORLD.register(
                (player, origin, destination) -> keepInLater(player, "changed dimension"));
        net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents.AFTER_RESPAWN.register(
                (oldPlayer, newPlayer, alive) -> keepInLater(newPlayer, "respawned"));
    }

    /** {@link #keepIn} on a later tick: never teleport from inside another teleport's or respawn's event. */
    private static void keepInLater(ServerPlayer player, String why) {
        if (isActive(player) && !isTutorialDimension(player.level().dimension())) {
            net.ledok.eden_ld.util.OnServerThread.later(player.server, () -> keepIn(player, why));
        }
    }

    /**
     * A player in the tutorial must stay in its dimension: their phase hides every normal mob from them wherever they
     * are. Outside it they go back to the tutorial's spawn, keeping their progress and stash; when the tutorial
     * dimension doesn't exist, the tutorial ends cleanly as skipped (everything back, finish spot). Staff who want a
     * player out use {@code /eden tutorial finish}. True when the player was moved or let out.
     */
    static boolean keepIn(ServerPlayer player, String why) {
        if (player.hasDisconnected() || !player.isAlive() || !isActive(player)
                || isTutorialDimension(player.level().dimension())) {
            return false;
        }
        String name = player.getGameProfile().getName();
        String from = player.level().dimension().location().toString();
        ServerLevel level = level(player.server, EdenLD.CONFIG.tutorial.dimension);
        if (level == null) {
            EdenLD.LOGGER.warn("[Tutorial] {} is in the tutorial but in {} ({}), and the tutorial dimension {} doesn't "
                    + "exist; ending their tutorial as skipped.", name, from, why, EdenLD.CONFIG.tutorial.dimension);
            markSkipped(player);
            finish(player);
        } else {
            EdenLD.LOGGER.warn("[Tutorial] {} is in the tutorial but in {} ({}); sending them back to the tutorial.",
                    name, from, why);
            teleport(player, level, EdenLD.CONFIG.tutorial.spawn, true);
        }
        return true;
    }

    // ---------------------------------------------------------------- state

    public static State state(ServerPlayer player) {
        if (player.hasAttached(STASH)) {
            return State.ACTIVE;
        }
        CompoundTag tag = HubData.get(player.server).peek(player.getUUID()).getCompound(TAG);
        return switch (tag.getString("state")) {
            case "done" -> State.DONE;
            case "skipped" -> State.SKIPPED;
            default -> State.NONE;
        };
    }

    public static boolean isActive(ServerPlayer player) {
        return player.hasAttached(STASH);
    }

    /** The player's tutorial history in hub data (done or skipped; "active" is {@link #STASH}). */
    private static CompoundTag data(ServerPlayer player) {
        CompoundTag hub = HubData.get(player.server).player(player.getUUID());
        if (!hub.contains(TAG, Tag.TAG_COMPOUND)) {
            hub.put(TAG, new CompoundTag());
        }
        return hub.getCompound(TAG);
    }

    private static void onJoin(ServerPlayer player, boolean firstTime) {
        if (player.hasDisconnected()) {
            return;
        }
        State state = state(player);
        boolean phased = net.ledok.eden_ld.tutorial.phase.Phases.of(player) != null;
        if (state == State.ACTIVE) {
            // Busy is kept in memory only; the stash and the phase are saved with the player (review finding 17: both
            // in the player file, so they agree; a stash without its phase gets it back).
            BusyState.setBusy(player, BusyLocks.TUTORIAL);
            if (!phased) {
                TutorialPhases.enter(player);
            }
            // 1.3.179: joined outside the tutorial dimension (it was renamed or missing, or they were moved offline).
            keepIn(player, "joined");
        } else if (phased) {
            // Review finding 17: a phase with no stash (no tutorial to finish): out of the phase and adventure mode, to
            // the finish spot, keeping what they hold.
            EdenLD.LOGGER.warn("[Tutorial] {} joined in a tutorial phase without being in the tutorial; letting them out.",
                    player.getGameProfile().getName());
            TutorialPhases.leave(player);
            leaveAdventure(player);
            // As finish() does, so the realms the tutorial unlocks get unlocked (review of 1.3.133).
            run(player, EdenLD.CONFIG.tutorial.commands_on_finish);
            toFinishSpot(player);
        } else if (state == State.NONE && firstTime && EdenLD.CONFIG.tutorial.enabled) {
            start(player);
        }
        syncClient(player);
    }

    /** Tells the player's client whether they're in the tutorial (it hides the free cursor's shortcut bar there). */
    private static void syncClient(ServerPlayer player) {
        if (!player.hasDisconnected() && net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.canSend(player,
                net.ledok.eden_ld.hub.HubPayloads.TutorialState.TYPE)) {
            net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player,
                    new net.ledok.eden_ld.hub.HubPayloads.TutorialState(isActive(player)));
        }
    }

    // ---------------------------------------------------------------- start and finish

    /** Puts the player into the tutorial (again, for staff); false when its dimension is missing. */
    public static boolean start(ServerPlayer player) {
        EdenConfig.Tutorial config = EdenLD.CONFIG.tutorial;
        ServerLevel level = level(player.server, config.dimension);
        if (level == null) {
            EdenLD.LOGGER.error("[Tutorial] Dimension {} doesn't exist; {} isn't put into the tutorial.",
                    config.dimension, player.getGameProfile().getName());
            return false;
        }
        CompoundTag stash = player.getAttached(STASH);
        if (stash == null) {
            // Put aside what they carry (not again when already in: that would overwrite it with tutorial items).
            stash = new CompoundTag();
            ListTag inventory = new ListTag();
            player.getInventory().save(inventory);
            stash.put("inventory", inventory);
            player.getInventory().clearContent();
            if (TRINKETS) {
                stash.put("trinkets", TutorialTrinkets.takeAll(player));
            }
        }
        stash.remove("skipping");
        player.setAttached(STASH, stash);
        BusyState.setBusy(player, BusyLocks.TUTORIAL);
        TutorialPhases.enter(player);
        player.setGameMode(GameType.ADVENTURE);
        teleport(player, level, config.spawn, true);
        run(player, config.commands_on_start);
        player.inventoryMenu.broadcastChanges();
        syncClient(player);
        EdenLD.LOGGER.info("[Tutorial] {} started the tutorial.", player.getGameProfile().getName());
        return true;
    }

    /**
     * Marks the player as having skipped the tutorial rather than completed it. The guide's skip branch runs it, before
     * or after its {@code /eden tutorial finish}: while they're still in the tutorial it only notes it and
     * {@link #finish} then saves "skipped"; once they're out, "done" becomes "skipped". False when they never started.
     */
    public static boolean markSkipped(ServerPlayer player) {
        CompoundTag stash = player.getAttached(STASH);
        if (stash != null) {
            stash.putBoolean("skipping", true);
            player.setAttached(STASH, stash);
        } else {
            CompoundTag data = data(player);
            switch (data.getString("state")) {
                case "done", "skipped" -> data.putString("state", "skipped");
                default -> {
                    return false;
                }
            }
        }
        EdenLD.LOGGER.info("[Tutorial] {} skipped the tutorial.", player.getGameProfile().getName());
        return true;
    }

    /**
     * Ends the tutorial (finished or skipped): everything back, the finish spot, never again on join. Review finding
     * 18: the stash is given back after the teleport, so anything that overflows lands at the player's feet at the
     * finish spot (out of the phase, where they can see it) rather than in the tutorial room they just left.
     * <p>
     * The stash leaves the attachment first but is given back in a {@code finally} (review of 1.3.133): a step that
     * throws (a phase, a command, the teleport) used to lose the player's whole inventory with the attachment gone.
     * It is given back exactly once, even then; the error still surfaces after.
     */
    public static void finish(ServerPlayer player) {
        EdenConfig.Tutorial config = EdenLD.CONFIG.tutorial;
        CompoundTag stash = player.getAttached(STASH);
        CompoundTag data = data(player);
        boolean skipped = stash != null && stash.getBoolean("skipping") || "skipped".equals(data.getString("state"));
        data.putString("state", skipped ? "skipped" : "done");
        player.removeAttached(STASH);
        try {
            BusyState.clearBusy(player, BusyLocks.TUTORIAL);
            TutorialPhases.leave(player);
            // Review finding 17: out of adventure mode even when there was no stash to give back.
            leaveAdventure(player);
            run(player, config.commands_on_finish);
            toFinishSpot(player);
        } finally {
            if (stash != null) {
                giveBack(player, stash);
            }
            player.inventoryMenu.broadcastChanges();
            syncClient(player);
        }
        EdenLD.LOGGER.info("[Tutorial] {} {} the tutorial.", player.getGameProfile().getName(),
                skipped ? "left (skipped)" : "finished");
    }

    private static void leaveAdventure(ServerPlayer player) {
        if (player.gameMode.getGameModeForPlayer() == GameType.ADVENTURE) {
            player.setGameMode(player.server.getDefaultGameType());
        }
    }

    private static void toFinishSpot(ServerPlayer player) {
        EdenConfig.Tutorial config = EdenLD.CONFIG.tutorial;
        ServerLevel level = level(player.server, config.finish_dimension);
        if (level != null) {
            teleport(player, level, config.finish_spot, true);
        } else {
            EdenLD.LOGGER.error("[Tutorial] Finish dimension {} doesn't exist; {} stays where they are.",
                    config.finish_dimension, player.getGameProfile().getName());
        }
    }

    /**
     * The saved inventory back in its slots, then the saved trinkets, and last whatever they hold now (tutorial
     * leftovers), so when something must overflow it is the leftovers rather than their own things (review finding
     * 18). Overflow drops at their feet: called once they are out of the phase and at the finish spot.
     */
    private static void giveBack(ServerPlayer player, CompoundTag stash) {
        List<ItemStack> holding = new ArrayList<>();
        for (int slot = 0; slot < player.getInventory().getContainerSize(); slot++) {
            ItemStack stack = player.getInventory().getItem(slot);
            if (!stack.isEmpty()) {
                holding.add(stack.copy());
            }
        }
        player.getInventory().load(stash.getList("inventory", Tag.TAG_COMPOUND));
        if (TRINKETS && stash.contains("trinkets", Tag.TAG_LIST)) {
            TutorialTrinkets.giveBack(player, stash.getList("trinkets", Tag.TAG_COMPOUND));
        }
        for (ItemStack stack : holding) {
            if (!player.getInventory().add(stack) && !stack.isEmpty()) {
                player.drop(stack, false);
            }
        }
    }

    /** A death in the tutorial: healed, back at its spawn. */
    private static void spare(ServerPlayer player) {
        player.setHealth(player.getMaxHealth());
        player.removeAllEffects();
        player.clearFire();
        player.setRemainingFireTicks(0);
        player.getFoodData().setFoodLevel(20);
        player.fallDistance = 0;
        ServerLevel level = level(player.server, EdenLD.CONFIG.tutorial.dimension);
        if (level != null) {
            teleport(player, level, EdenLD.CONFIG.tutorial.spawn, false);
        }
    }

    // ---------------------------------------------------------------- helpers

    @Nullable
    private static ServerLevel level(MinecraftServer server, String id) {
        ResourceLocation location = ResourceLocation.tryParse(id);
        return location == null ? null : server.getLevel(ResourceKey.create(Registries.DIMENSION, location));
    }

    /**
     * Whether {@code player} may go into the tutorial dimension (1.3.156, LeDok 2026-12-09): only players in the
     * tutorial (its own start, relog and death teleports set the stash first), ops, staff with
     * {@code eden_ld.tutorial.enter} and spectators. Everyone else (waystones, /tp, portals) is refused with a message.
     */
    public static boolean mayEnter(ServerPlayer player, ResourceKey<Level> target) {
        if (!isTutorialDimension(target) || isTutorialDimension(player.level().dimension())) {
            return true;
        }
        if (allowedIn(player)) {
            return true;
        }
        refuseEntry(player);
        return false;
    }

    /** In the tutorial, an op, a spectator or {@code eden_ld.tutorial.enter}: may go to the tutorial and see its waystones. */
    public static boolean allowedIn(ServerPlayer player) {
        return isActive(player) || player.isSpectator() || player.hasPermissions(2)
                || net.ledok.eden_ld.compat.LuckPermsCompat.hasPermissionOr(player, net.ledok.eden_ld.command.EdenPermissions.TUTORIAL_ENTER, false);
    }

    /** The "only for new players" message and log line. */
    public static void refuseEntry(ServerPlayer player) {
        player.sendSystemMessage(net.ledok.eden_ld.hub.lang.ServerLang.localize(player,
                net.minecraft.network.chat.Component.translatable("message.eden_ld.tutorial.entry_blocked").withStyle(net.minecraft.ChatFormatting.RED)));
        EdenLD.LOGGER.info("[Tutorial] Kept {} out of the tutorial dimension (not in the tutorial).",
                player.getGameProfile().getName());
    }

    /** Whether a dimension is the tutorial's (waystones there stay usable). */
    public static boolean isTutorialDimension(ResourceKey<Level> dimension) {
        return dimension.location().toString().equals(EdenLD.CONFIG.tutorial.dimension);
    }

    /**
     * To "x y z [yaw pitch]" in the level, or to its spawn point when the spot is empty or unreadable; with
     * {@code respawn}, that spot becomes their respawn point too (start: the tutorial; finish: the finish spot).
     */
    private static void teleport(ServerPlayer player, ServerLevel level, String spot, boolean respawn) {
        String[] parts = spot == null ? new String[0] : spot.trim().split("\\s+");
        double x;
        double y;
        double z;
        float yaw;
        float pitch;
        try {
            if (parts.length < 3) {
                throw new NumberFormatException("no spot");
            }
            x = Double.parseDouble(parts[0]);
            y = Double.parseDouble(parts[1]);
            z = Double.parseDouble(parts[2]);
            yaw = parts.length >= 5 ? Float.parseFloat(parts[3]) : player.getYRot();
            pitch = parts.length >= 5 ? Float.parseFloat(parts[4]) : player.getXRot();
        } catch (NumberFormatException e) {
            if (parts.length >= 3) {
                EdenLD.LOGGER.warn("[Tutorial] Can't read the spot \"{}\"; using {}'s spawn point.", spot, level.dimension().location());
            }
            BlockPos pos = level.getSharedSpawnPos();
            x = pos.getX() + 0.5;
            y = pos.getY();
            z = pos.getZ() + 0.5;
            yaw = level.getSharedSpawnAngle();
            pitch = 0;
        }
        player.teleportTo(level, x, y, z, yaw, pitch);
        if (respawn) {
            player.setRespawnPosition(level.dimension(), BlockPos.containing(x, y, z), yaw, true, false);
        }
    }

    private static void run(ServerPlayer player, List<String> commands) {
        MinecraftServer server = player.server;
        String name = player.getGameProfile().getName();
        for (String command : commands) {
            if (command == null || command.isBlank()) {
                continue;
            }
            try {
                server.getCommands().performPrefixedCommand(server.createCommandSourceStack().withSuppressedOutput(),
                        command.replace("{player}", name));
            } catch (Exception e) {
                EdenLD.LOGGER.warn("[Tutorial] Command failed for {}: {}", name, command, e);
            }
        }
    }
}
