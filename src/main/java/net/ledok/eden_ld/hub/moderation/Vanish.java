package net.ledok.eden_ld.hub.moderation;

import com.mojang.serialization.Codec;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.message.v1.ServerMessageEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.command.EdenPermissions;
import net.ledok.eden_ld.compat.LuckPermsCompat;
import net.minecraft.ChatFormatting;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoRemovePacket;
import net.minecraft.network.protocol.game.ClientboundPlayerInfoUpdatePacket;
import net.minecraft.network.protocol.status.ServerStatus;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Vanish (1.3.140, moderation plan 2a decision 11): {@code /vanish} hides a staff member from every player without
 * {@link EdenPermissions#VANISH}. Those with the node still see them (their tab list name is marked "[vanished]").
 * <p>
 * <b>Stored</b> in the player's own file (a persistent attachment, {@code eden_ld:vanished}): a vanished staff member
 * who logs out comes back vanished, with no join line. No file of Eden's own, no disk access here. Someone who lost the
 * node meanwhile comes back visible (and the flag is dropped).
 * <p>
 * <b>Hidden from others</b> while vanished:
 * <ul>
 *   <li>the entity: {@code VanishServerPlayerMixin} answers "don't broadcast" to vanilla's tracker for every non-viewer,
 *       so they never get the spawn (and a toggle re-runs the tracker for this player: {@code ChunkMap#move});</li>
 *   <li>the tab list: {@code VanishPacketMixin} drops the entry from every player info update a non-viewer gets
 *       (the initial list of players who join later too); a toggle sends remove / add;</li>
 *   <li>join and leave lines: the real ones are suppressed ({@code VanishPlayerListMixin},
 *       {@code VanishLeaveMixin}: viewers get a quiet note instead), a toggle shows a fake leave / join to
 *       non-viewers ({@code ChatChannels} asks {@link #showsJoinLine});</li>
 *   <li>deaths and advancements ({@code ChatChannels}); sounds and level events the player makes
 *       ({@code VanishPlayerListMixin}: those sent "except" them, plus entity sounds of theirs and sounds played for
 *       everyone within {@value #SOUND_RADIUS} blocks of them, such as attack, eating and item break), and their
 *       block cracking ({@code VanishBlockBreakMixin});</li>
 *   <li>vanilla's {@code /list} ({@code VanishListMixin}) and the {@code /report} / {@code /ignore} name
 *       suggestions ({@link #visibleNames});</li>
 *   <li>the server list's player count and sample ({@code VanishStatusMixin});</li>
 *   <li>Eden's own lists: party and guild members (online, dimension, invite candidates), friends' presence and the
 *       server player list, complaint candidates, the Moderation search, chat {@code @mentions}, DMs, Xaero's map
 *       tracking of guild and party members — all through {@link #hiddenFrom} / {@link #visible}.</li>
 * </ul>
 * Mobs don't target them ({@code VanishTargetMixin}), they pick up items, XP and arrows only while sneaking
 * ({@code VanishPickupMixin}), and they don't count for sleeping ({@code VanishSleepMixin}). Eden's chat channels and
 * {@code /me}/{@code /say} refuse them with a hint ({@link #refusesChat}); staff chat ({@code /s}) and DMs work. An
 * action bar reminder shows every {@value #REMINDER_TICKS} ticks.
 * <p>
 * <b>Cost:</b> one set lookup where nobody is vanished (the usual case). Permission answers for viewers are cached per
 * online player and dropped on a LuckPerms change.
 */
public final class Vanish {

    /** Whether the player is vanished; saved in their file. */
    private static final AttachmentType<Boolean> VANISHED = AttachmentRegistry.<Boolean>builder()
            .persistent(Codec.BOOL)
            .copyOnDeath()
            .buildAndRegister(ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, "vanished"));

    /**
     * When this staff member was last seen by everyone (epoch millis; 1.3.140 review): stamped when they vanish and when
     * they leave visible (only players with the node). Friends' "last seen" and the player page show it while they are
     * hidden, so neither turns into "offline" nor "just now". Absent: unknown.
     */
    private static final AttachmentType<Long> LAST_VISIBLE = AttachmentRegistry.<Long>builder()
            .persistent(Codec.LONG)
            .copyOnDeath()
            .buildAndRegister(ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, "last_visible"));

    static final int REMINDER_TICKS = 60;
    /** How near a vanished player a sound played for everyone counts as theirs ({@link #hidesSound}). */
    static final double SOUND_RADIUS = 1.5;

    /** Online vanished players (any thread reads; changed on the server thread). */
    private static final Set<UUID> ONLINE = ConcurrentHashMap.newKeySet();
    /** Whether an online player may see vanished staff (the node), cached until they leave or LuckPerms changes. */
    private static final Map<UUID, Boolean> VIEWERS = new ConcurrentHashMap<>();
    /** Viewers whose {@link #VIEWERS} entry an off-thread {@link #mayView} asked the server thread to fill. */
    private static final Set<UUID> FILLING = ConcurrentHashMap.newKeySet();
    /** While a fake join / leave line for this player goes out ({@link #announce}): who it is. Server thread. */
    @Nullable
    private static UUID announcing;

    private Vanish() {
    }

    public static void initialize() {
        CommandRegistrationCallback.EVENT.register((dispatcher, registry, environment) -> dispatcher.register(
                Commands.literal("vanish").requires(EdenPermissions.require(EdenPermissions.VANISH))
                        .executes(context -> {
                            ServerPlayer player = context.getSource().getPlayerOrException();
                            set(player, !isVanished(player));
                            return 1;
                        })));
        // Fallback for a join that didn't pass the join-line hook (another mod replaced it): the flag still counts.
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> net.ledok.eden_ld.util.OnServerThread.run(
                server, () -> {
                    ServerPlayer player = handler.getPlayer();
                    if (!ONLINE.contains(player.getUUID()) && joinsHidden(player)) {
                        // Too late to keep the join line and the tab entry back; hide what can still be hidden.
                        hideFromOthers(player);
                    }
                }));
        net.ledok.eden_ld.hub.HubServer.onLeft((server, id) -> {
            ONLINE.remove(id);
            VIEWERS.remove(id);
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            ONLINE.clear();
            VIEWERS.clear();
            FILLING.clear();
        });
        ServerLifecycleEvents.SERVER_STARTED.register(started ->
                LuckPermsCompat.onUserDataChange(() -> started.execute(() -> permissionsChanged(started))));
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % REMINDER_TICKS == 0) {
                remind(server);
            }
        });
        // Hits from someone who can't see them (1.3.140 review): an explosion, a splash potion, a mob's or a player's
        // area attack would show where they stand. Damage with no attacker (falling, lava, /kill) still counts.
        net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents.ALLOW_DAMAGE.register((entity, source, amount) ->
                !isVanished(entity) || !hiddenFromAttacker(entity, source.getEntity())
                        && !hiddenFromAttacker(entity, source.getDirectEntity()));
        // /me and /say would show a vanished player: refused like chat.
        ServerMessageEvents.ALLOW_COMMAND_MESSAGE.register((message, source, params) -> {
            ServerPlayer sender = source.getPlayer();
            if (sender != null && refusesChat(sender)) {
                sender.sendSystemMessage(chatRefused());
                return false;
            }
            return true;
        });
    }

    // ---------------------------------------------------------------- state

    /** Whether the entity is a vanished player (server side only). */
    public static boolean isVanished(@Nullable Entity entity) {
        return !ONLINE.isEmpty() && entity instanceof ServerPlayer && ONLINE.contains(entity.getUUID());
    }

    /** Whether the online player is vanished. */
    public static boolean isVanished(UUID player) {
        return !ONLINE.isEmpty() && ONLINE.contains(player);
    }

    /** How many online players are vanished. */
    public static int onlineCount() {
        return ONLINE.size();
    }

    /**
     * Whether a projectile, area hit or attack by {@code attacker} must pass a vanished {@code target} by: the attacker
     * (or the player who owns it: arrow, potion, TNT, pet) is not a player who may see them. Null attacker: false.
     */
    public static boolean hiddenFromAttacker(Entity target, @Nullable Entity attacker) {
        if (attacker == null || attacker == target || !isVanished(target)) {
            return false;
        }
        Entity owner = attacker;
        if (attacker instanceof net.minecraft.world.entity.projectile.Projectile projectile
                && projectile.getOwner() != null) {
            owner = projectile.getOwner();
        } else if (attacker instanceof net.minecraft.world.entity.item.PrimedTnt tnt && tnt.getOwner() != null) {
            owner = tnt.getOwner();
        } else if (attacker instanceof net.minecraft.world.entity.OwnableEntity pet && pet.getOwner() != null) {
            owner = pet.getOwner();
        }
        if (owner == target) {
            return false;
        }
        return !(owner instanceof ServerPlayer player) || hiddenFrom(player, target.getUUID());
    }

    /**
     * Entities a command selector found ({@code VanishSelectorMixin}: {@code @a}, {@code @p}, a player name in any
     * mod's command, such as {@code /duel <name>}) as {@code source} may know them: vanished staff left out for a
     * player without the node, as if they weren't online. The console and command blocks find everyone.
     */
    public static <T extends Entity> List<T> selectable(net.minecraft.commands.CommandSourceStack source, List<T> found) {
        if (ONLINE.isEmpty() || found.isEmpty()) {
            return found;
        }
        ServerPlayer viewer = source.getPlayer();
        if (viewer == null || mayView(viewer)) {
            return found;
        }
        List<T> shown = null;
        for (int i = 0; i < found.size(); i++) {
            T entity = found.get(i);
            if (hides(viewer, entity)) {
                if (shown == null) {
                    shown = new ArrayList<>(found.subList(0, i));
                }
            } else if (shown != null) {
                shown.add(entity);
            }
        }
        return shown == null ? found : shown;
    }

    /**
     * A container opened or closed by a vanished player ({@code VanishContainerMixin}): no opener count, so no lid,
     * sound, barrel "open" state or sculk vibration gives them away.
     */
    public static boolean opensSilently(@Nullable Player player) {
        return isVanished(player);
    }

    /** When the player was last seen by everyone (epoch millis, 0 unknown; {@link #LAST_VISIBLE}). */
    public static long lastVisible(ServerPlayer player) {
        return player.getAttachedOrElse(LAST_VISIBLE, 0L);
    }

    /**
     * Whether the player may see vanished staff ({@link EdenPermissions#VANISH}; cached). Any thread (audit L-10): off
     * the server thread (Simple Voice Chat's network thread, {@code VoiceChatAudioVanishMixin}) only the cache is read;
     * a miss answers "no" (the safe side: a voice packet is dropped) and the server thread fills the cache. Computing
     * there would ask LuckPerms and the op list off-thread, and could put a player who just left back into the cache
     * after {@code onLeft} dropped them, so they'd rejoin with a stale answer.
     */
    public static boolean mayView(ServerPlayer viewer) {
        Boolean cached = VIEWERS.get(viewer.getUUID());
        if (cached != null) {
            return cached;
        }
        MinecraftServer server = viewer.server;
        if (!server.isSameThread()) {
            // One fill per viewer, however many voice packets miss meanwhile.
            if (FILLING.add(viewer.getUUID())) {
                server.execute(() -> {
                    FILLING.remove(viewer.getUUID());
                    if (!viewer.hasDisconnected()) {
                        mayView(viewer);
                    }
                });
            }
            return false;
        }
        boolean may = LuckPermsCompat.hasPermission(viewer, EdenPermissions.VANISH);
        VIEWERS.put(viewer.getUUID(), may);
        return may;
    }

    /**
     * The one question for everything that tells a player who else is online: whether {@code target} is vanished and
     * {@code viewer} may not see that (themselves always see themselves).
     */
    public static boolean hiddenFrom(ServerPlayer viewer, UUID target) {
        return !ONLINE.isEmpty() && ONLINE.contains(target) && !viewer.getUUID().equals(target) && !mayView(viewer);
    }

    /** As {@link #hiddenFrom(ServerPlayer, UUID)} for a viewer known by id (offline viewers see nobody vanished). */
    public static boolean hiddenFrom(MinecraftServer server, UUID viewer, UUID target) {
        if (ONLINE.isEmpty() || !ONLINE.contains(target) || viewer.equals(target)) {
            return false;
        }
        ServerPlayer online = server.getPlayerList().getPlayer(viewer);
        return online == null || !mayView(online);
    }

    /** As {@link #hiddenFrom(ServerPlayer, UUID)} for an entity (non-players are never hidden). */
    public static boolean hides(ServerPlayer viewer, Entity target) {
        return target instanceof ServerPlayer && viewer != target && hiddenFrom(viewer, target.getUUID());
    }

    /**
     * The online player {@code target} as {@code viewer} may know them: null when offline or hidden from the viewer
     * (null viewer: nobody vanished is shown).
     */
    @Nullable
    public static ServerPlayer visible(MinecraftServer server, @Nullable ServerPlayer viewer, UUID target) {
        ServerPlayer online = server.getPlayerList().getPlayer(target);
        if (online == null || !isVanished(target)) {
            return online;
        }
        return viewer != null && !hiddenFrom(viewer, target) ? online : null;
    }

    /**
     * Online player names as {@code source} may know them (command suggestions answered by the server): vanished staff
     * left out for a player without the node; the console and command blocks get every name.
     */
    public static java.util.Collection<String> visibleNames(net.minecraft.commands.CommandSourceStack source) {
        ServerPlayer viewer = source.getPlayer();
        if (ONLINE.isEmpty() || viewer == null || mayView(viewer)) {
            return source.getOnlinePlayerNames();
        }
        List<String> names = new ArrayList<>();
        for (ServerPlayer online : source.getServer().getPlayerList().getPlayers()) {
            if (!hiddenFrom(viewer, online.getUUID())) {
                names.add(online.getGameProfile().getName());
            }
        }
        return names;
    }

    /** Vanilla's {@code /list} players as {@code source} may know them ({@code VanishListMixin}). */
    public static List<ServerPlayer> listed(net.minecraft.commands.CommandSourceStack source, List<ServerPlayer> players) {
        ServerPlayer viewer = source.getPlayer();
        if (ONLINE.isEmpty() || viewer == null || mayView(viewer)) {
            return players;
        }
        List<ServerPlayer> shown = new ArrayList<>(players.size());
        for (ServerPlayer online : players) {
            if (!hiddenFrom(viewer, online.getUUID())) {
                shown.add(online);
            }
        }
        return shown;
    }

    /**
     * Whether the player is vanished or left while vanished (the flag in their file is still set): for lists of players
     * who left recently ({@code ReportsHub}), asked while they disconnect.
     */
    public static boolean wasVanished(ServerPlayer player) {
        return isVanished(player) || player.getAttachedOrElse(VANISHED, false);
    }

    /**
     * Whether a sound sent with no "except" player ({@code PlayerList#broadcast}, {@code
     * VanishPlayerListMixin}) comes from a vanished player {@code viewer} may not see: an entity sound of that player,
     * or a positioned one within {@value #SOUND_RADIUS} blocks of them (attack, eating, item break, armor sounds that
     * vanilla plays for everyone). False at once where nobody is vanished.
     */
    public static boolean hidesSound(ServerPlayer viewer, net.minecraft.network.protocol.Packet<?> packet,
                                     double x, double y, double z) {
        if (ONLINE.isEmpty() || mayView(viewer)) {
            return false;
        }
        if (packet instanceof net.minecraft.network.protocol.game.ClientboundSoundEntityPacket entitySound) {
            Entity source = viewer.serverLevel().getEntity(entitySound.getId());
            if (source != null && hides(viewer, source)) {
                return true;
            }
        } else if (!(packet instanceof net.minecraft.network.protocol.game.ClientboundSoundPacket)) {
            return false;
        }
        return nearVanished(viewer, x, y, z);
    }

    /** Whether a vanished player hidden from {@code viewer} stands within {@value #SOUND_RADIUS} blocks of the spot. */
    private static boolean nearVanished(ServerPlayer viewer, double x, double y, double z) {
        for (UUID id : ONLINE) {
            ServerPlayer vanished = viewer.server.getPlayerList().getPlayer(id);
            if (vanished != null && vanished != viewer && vanished.level() == viewer.level()
                    && vanished.distanceToSqr(x, y, z) <= SOUND_RADIUS * SOUND_RADIUS) {
                return true;
            }
        }
        return false;
    }

    /** Block cracking by {@code breakerId} ({@code VanishBlockBreakMixin}): hidden when the breaker is hidden from them. */
    public static boolean hidesBreaker(ServerPlayer viewer, int breakerId) {
        if (ONLINE.isEmpty() || mayView(viewer)) {
            return false;
        }
        Entity breaker = viewer.serverLevel().getEntity(breakerId);
        return breaker != null && hides(viewer, breaker);
    }

    /** Whether Eden's chat channels refuse the player (vanished: a line would show them). */
    public static boolean refusesChat(ServerPlayer sender) {
        return isVanished(sender);
    }

    /** The hint for chat refused while vanished. */
    public static Component chatRefused() {
        return Component.translatable("message.eden_ld.vanish.chat_refused").withStyle(ChatFormatting.RED);
    }

    /** Whether a vanished player picks up {@code entity}'s item / XP / arrow now: only while sneaking. */
    public static boolean blocksPickup(Player player) {
        return isVanished(player) && !player.isShiftKeyDown();
    }

    // ---------------------------------------------------------------- toggling

    /** Vanishes or shows the player (the command; audited). */
    public static void set(ServerPlayer player, boolean on) {
        set(player, on, "");
    }

    private static void set(ServerPlayer player, boolean on, String detail) {
        if (on == isVanished(player)) {
            return;
        }
        MinecraftServer server = player.server;
        if (player.containerMenu != player.inventoryMenu) {
            // Closed under the old state (audit L-10): a shulker box or chest opened visibly is closed visibly (its
            // opener count drops, the lid shuts), one opened while vanished is closed silently (it was never counted).
            // Closing it after the toggle left a lid stuck open, or a count one short, until the next restart.
            player.closeContainer();
        }
        if (on) {
            // Seen by everyone until now: friends' "last seen" shows this while they are hidden.
            player.setAttached(LAST_VISIBLE, System.currentTimeMillis());
            // The fake leave first, while non-viewers still know them.
            announce(server, player, false);
            ONLINE.add(player.getUUID());
            player.setAttached(VANISHED, true);
            // The tab name gets its mark now, not at the next refresh (only viewers still get the entry).
            net.ledok.eden_ld.chat.TabList.recompute(player);
            hideFromOthers(player);
            player.sendSystemMessage(Component.translatable("message.eden_ld.vanish.on").withStyle(ChatFormatting.AQUA));
        } else {
            ONLINE.remove(player.getUUID());
            player.removeAttached(VANISHED);
            // Before the add packet: it carries the cached tab name, which must lose the "[vanished]" mark first.
            net.ledok.eden_ld.chat.TabList.recompute(player);
            showToOthers(player);
            announce(server, player, true);
            player.sendSystemMessage(Component.translatable("message.eden_ld.vanish.off").withStyle(ChatFormatting.AQUA));
        }
        // Viewers (who keep the entry) get the new name; non-viewers already got it with the add, or get nothing.
        net.ledok.eden_ld.chat.TabList.sendName(server, player);
        noteViewers(server, player, Component.translatable(on ? "message.eden_ld.vanish.note_on"
                : "message.eden_ld.vanish.note_off", player.getGameProfile().getName()));
        StaffAudit.record(player, on ? "vanish.on" : "vanish.off", null, detail);
        EdenLD.LOGGER.info("[Vanish] {} is {}", player.getGameProfile().getName(), on ? "vanished" : "visible again");
        refreshLists(server, player);
    }

    /** Takes the player out of every non-viewer's tab list and sight. */
    private static void hideFromOthers(ServerPlayer player) {
        ClientboundPlayerInfoRemovePacket remove = new ClientboundPlayerInfoRemovePacket(List.of(player.getUUID()));
        for (ServerPlayer other : player.server.getPlayerList().getPlayers()) {
            if (other != player && !mayView(other)) {
                other.connection.send(remove);
            }
        }
        retrack(player);
    }

    /** Puts the player back into every non-viewer's tab list and sight. */
    private static void showToOthers(ServerPlayer player) {
        ClientboundPlayerInfoUpdatePacket add = ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(List.of(player));
        for (ServerPlayer other : player.server.getPlayerList().getPlayers()) {
            if (other != player && !mayView(other)) {
                other.connection.send(add);
            }
        }
        retrack(player);
    }

    /**
     * Vanilla's tracker re-checks this player against everyone in their level ({@code ChunkMap#move}: the same call a
     * movement makes), so non-viewers lose or get the entity now; also the sleep count and the server list.
     */
    private static void retrack(ServerPlayer player) {
        ServerLevel level = player.serverLevel();
        level.getChunkSource().chunkMap.move(player);
        level.updateSleepingPlayerList();
        player.server.invalidateStatus();
    }

    /** Party, guild and friends data (online markers, invite candidates) go out again. */
    private static void refreshLists(MinecraftServer server, ServerPlayer player) {
        // Vanish never starts the party offline grace or moves the lead (1.3.140): this only clears a stale grace.
        net.ledok.eden_ld.hub.party.PartyManager.get(server).vanishChanged(server, player, isVanished(player));
        net.ledok.eden_ld.hub.HubServer.syncParties(server);
        net.ledok.eden_ld.hub.guild.GuildServer.syncAll(server);
        // Name styles leave vanished staff out for non-viewers (1.3.140 review): resent without / with them.
        net.ledok.eden_ld.hub.HubServer.syncNameStyles(server);
        // So is the PvP players payload, and other mods' presence (1.3.140 review).
        net.ledok.eden_ld.combat.PlayerPvp.playersChanged();
        net.ledok.eden_ld.compat.FtbTeamsCompat.presenceChanged(player);
        net.ledok.eden_ld.compat.VoiceChatCompat.visibilityChanged(player, isVanished(player));
    }

    /** A fake leave ({@code join} false) or join line for non-viewers, through Eden's join / leave handling. */
    private static void announce(MinecraftServer server, ServerPlayer player, boolean join) {
        MutableComponent line = join
                ? Component.translatable("multiplayer.player.joined", player.getDisplayName())
                : Component.translatable("multiplayer.player.left", player.getDisplayName());
        announcing = player.getUUID();
        try {
            server.getPlayerList().broadcastSystemMessage(line.withStyle(ChatFormatting.YELLOW), false);
        } finally {
            announcing = null;
        }
    }

    /**
     * Whether {@code viewer} gets the join / leave line about {@code subject} ({@code ChatChannels}): a fake one only
     * non-viewers; a real one of a vanished player only viewers; everything else everyone.
     */
    public static boolean showsJoinLine(ServerPlayer viewer, UUID subject) {
        if (subject.equals(announcing)) {
            return !viewer.getUUID().equals(subject) && !mayView(viewer);
        }
        return !hiddenFrom(viewer, subject);
    }

    private static void noteViewers(MinecraftServer server, ServerPlayer about, Component text) {
        Component line = text.copy().withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC);
        for (ServerPlayer other : server.getPlayerList().getPlayers()) {
            if (other != about && mayView(other)) {
                other.sendSystemMessage(line);
            }
        }
    }

    // ---------------------------------------------------------------- joining and leaving (mixins)

    /** Whether the joining player comes back vanished (flag saved and node still held); drops a stale flag. */
    private static boolean joinsHidden(ServerPlayer player) {
        if (!player.getAttachedOrElse(VANISHED, false)) {
            return false;
        }
        if (!LuckPermsCompat.hasPermission(player, EdenPermissions.VANISH)) {
            player.removeAttached(VANISHED);
            return false;
        }
        ONLINE.add(player.getUUID());
        return true;
    }

    /**
     * Vanilla's join line for {@code player} is about to go out ({@code VanishPlayerListMixin}, before they are in the
     * player list and anyone got their tab entry): true to suppress it, when they come back vanished — viewers get a
     * quiet note instead.
     */
    public static boolean suppressJoinLine(ServerPlayer player) {
        if (!joinsHidden(player)) {
            return false;
        }
        noteViewers(player.server, player, Component.translatable("message.eden_ld.vanish.joined",
                player.getGameProfile().getName()));
        return true;
    }

    /** Vanilla's leave line for {@code player} ({@code VanishLeaveMixin}): true to suppress it (vanished). */
    public static boolean suppressLeaveLine(ServerPlayer player) {
        if (!isVanished(player)) {
            if (mayView(player)) {
                // Leaving visible: "last seen" for a later vanished session (only staff who can vanish).
                player.setAttached(LAST_VISIBLE, System.currentTimeMillis());
            }
            return false;
        }
        noteViewers(player.server, player, Component.translatable("message.eden_ld.vanish.left",
                player.getGameProfile().getName()));
        return true;
    }

    // ---------------------------------------------------------------- packets (mixins)

    /**
     * A player info update as {@code viewer} may get it: the same packet when it holds nobody hidden from them (always
     * where nobody is vanished), null when it holds only hidden players, else a copy without them (rebuilt from the
     * online players it is about).
     */
    @Nullable
    public static ClientboundPlayerInfoUpdatePacket filterInfo(ServerPlayer viewer,
                                                              ClientboundPlayerInfoUpdatePacket packet) {
        if (ONLINE.isEmpty() || mayView(viewer)) {
            return packet;
        }
        boolean any = false;
        for (ClientboundPlayerInfoUpdatePacket.Entry entry : packet.entries()) {
            if (hiddenFrom(viewer, entry.profileId())) {
                any = true;
                break;
            }
        }
        if (!any) {
            return packet;
        }
        List<ServerPlayer> kept = new ArrayList<>();
        for (ClientboundPlayerInfoUpdatePacket.Entry entry : packet.entries()) {
            if (!hiddenFrom(viewer, entry.profileId())) {
                ServerPlayer online = viewer.server.getPlayerList().getPlayer(entry.profileId());
                if (online != null) {
                    kept.add(online);
                }
            }
        }
        return kept.isEmpty() ? null : new ClientboundPlayerInfoUpdatePacket(packet.actions(), kept);
    }

    /** The server list's players without vanished ones (count and sample; {@code VanishStatusMixin}). */
    public static ServerStatus.Players statusPlayers(ServerStatus.Players players) {
        if (ONLINE.isEmpty()) {
            return players;
        }
        List<com.mojang.authlib.GameProfile> sample = new ArrayList<>(players.sample().size());
        for (com.mojang.authlib.GameProfile profile : players.sample()) {
            if (!ONLINE.contains(profile.getId())) {
                sample.add(profile);
            }
        }
        return new ServerStatus.Players(players.max(), Math.max(0, players.online() - ONLINE.size()), sample);
    }

    // ---------------------------------------------------------------- permissions and reminders

    /**
     * A LuckPerms change: viewers who gained or lost the node get vanished players' tab entries added or removed and the
     * tracker re-run for them; a vanished player who lost the node becomes visible.
     */
    private static void permissionsChanged(MinecraftServer server) {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            permissionsChanged(server, player);
        }
    }

    /**
     * An op level change ({@code /op}, {@code /deop}; {@code VanishOpMixin}): the node falls back to op level 2 when
     * LuckPerms doesn't set it, so the cached answer is asked again (1.3.140 review). Server thread.
     */
    public static void opLevelChanged(ServerPlayer player) {
        MinecraftServer server = player.server;
        // Also sent while joining, before they are in the list: nothing cached yet then.
        if (server.getPlayerList().getPlayer(player.getUUID()) != player) {
            return;
        }
        permissionsChanged(server, player);
    }

    private static void permissionsChanged(MinecraftServer server, ServerPlayer player) {
        Boolean before = VIEWERS.remove(player.getUUID());
        boolean now = mayView(player);
        if (ONLINE.contains(player.getUUID()) && !now) {
            // Lost the node while vanished: visible again (audited under their name, marked as such).
            set(player, false, "node removed");
            // No return: they are a non-viewer now too, so other vanished staff leave their tab list and sight
            // below (before was true unless it was never asked).
            if (before == null) {
                before = true;
            }
        }
        if (before == null || before == now || ONLINE.isEmpty()) {
            return;
        }
        List<ServerPlayer> vanished = new ArrayList<>();
        for (UUID id : ONLINE) {
            ServerPlayer online = server.getPlayerList().getPlayer(id);
            if (online != null && online != player) {
                vanished.add(online);
            }
        }
        if (vanished.isEmpty()) {
            return;
        }
        if (now) {
            player.connection.send(ClientboundPlayerInfoUpdatePacket.createPlayerInitializing(vanished));
        } else {
            player.connection.send(new ClientboundPlayerInfoRemovePacket(
                    vanished.stream().map(ServerPlayer::getUUID).toList()));
        }
        // Re-checks every tracked entity against this player, the vanished among them.
        player.serverLevel().getChunkSource().chunkMap.move(player);
    }

    /** The action bar reminder for vanished players (and staff chat's toggle, {@link StaffChat}). */
    private static void remind(MinecraftServer server) {
        if (ONLINE.isEmpty() && !StaffChat.anyToggled()) {
            return;
        }
        // Only those two sets, never every player.
        Set<UUID> ids = new java.util.HashSet<>(ONLINE);
        ids.addAll(StaffChat.toggledIds());
        for (UUID id : ids) {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player == null) {
                continue;
            }
            boolean vanished = ONLINE.contains(id);
            // A toggle whose node is gone is switched off here, with a notice (not left to look active).
            boolean staffChat = StaffChat.toggled(id) && StaffChat.keepsToggle(player);
            MutableComponent bar = Component.empty();
            if (vanished) {
                bar.append(Component.translatable("message.eden_ld.vanish.reminder")
                        .withStyle(ChatFormatting.AQUA, ChatFormatting.BOLD));
            }
            if (staffChat) {
                if (vanished) {
                    bar.append(Component.literal("  ·  ").withStyle(ChatFormatting.GRAY));
                }
                bar.append(Component.translatable("message.eden_ld.staffchat.reminder")
                        .withStyle(ChatFormatting.DARK_AQUA));
            }
            player.sendSystemMessage(bar, true);
        }
    }

    /** The tab list's mark after a vanished player's name (only viewers ever get their entry). */
    @Nullable
    public static Component tabMark(ServerPlayer player) {
        return isVanished(player) ? Component.translatable("gui.eden_ld.tab.vanished")
                .withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC) : null;
    }
}
