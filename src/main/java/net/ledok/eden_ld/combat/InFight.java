package net.ledok.eden_ld.combat;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.compat.CombatTeamsCompat;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * "In a fight" with mobs (1.3.186, combat work order step 1A), separate from the PvP {@link CombatTag}. A player's fight
 * starts or goes on when they hurt a hostile mob, a mob hurts them, or Mobs_LD says a mob is fighting them
 * ({@code net.ledok.mobs_ld.api.MobFight#involves}, asked about once a second for every player, so healers and players
 * on a resting boss's list count too). It ends {@code fight_window_seconds} (8) after the last of these, and at death.
 * Mobs are entities on no player's side ({@link CombatTeamsCompat#sideOf}); hits between players start nothing.
 * <p>
 * The client hears its own state and grey health ({@link Sync}) when they change. In memory only.
 */
public final class InFight {

    /** Server tick each player's fight was last kept going. Server thread only. */
    private static final Map<UUID, Long> LAST = new HashMap<>();
    /** What each player's client was last told. */
    private static final Map<UUID, Sent> SENT = new HashMap<>();
    @Nullable
    private static MethodHandle mobFight;
    private static long now;

    /** The local player's state (client side, from {@link Sync}). */
    private static volatile boolean clientInFight;
    private static volatile float clientGrey;

    private record Sent(boolean fight, float grey, long tick) {
    }

    private InFight() {
    }

    public static void initialize() {
        PayloadTypeRegistry.playS2C().register(Sync.TYPE, Sync.CODEC);
        mobFight = findMobFight();
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamage, damage, blocked) -> {
            if (damage <= 0 || entity instanceof Player || !isMob(entity)) {
                return;
            }
            Entity attacker = source.getEntity();
            if (attacker == null || entity.getServer() == null) {
                return;
            }
            UUID side = CombatTeamsCompat.sideOf(attacker);
            ServerPlayer player = side == null ? null : entity.getServer().getPlayerList().getPlayer(side);
            if (player != null && (entity instanceof Enemy || entity instanceof Mob mob && mob.getTarget() != null)) {
                keep(player);
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(InFight::tick);
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof ServerPlayer player) {
                LAST.remove(player.getUUID());
            }
        });
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            if (!alive) {
                LAST.remove(newPlayer.getUUID());
            }
            SENT.remove(newPlayer.getUUID());
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> {
            LAST.remove(handler.getPlayer().getUUID());
            SENT.remove(handler.getPlayer().getUUID());
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            LAST.clear();
            SENT.clear();
        });
        EdenLD.LOGGER.info("[Fight] PvE fight state on: {} s after the last hit{}.", EdenLD.CONFIG.combat.fight_window_seconds,
                mobFight != null ? " or Mobs_LD's MobFight" : " (no Mobs_LD MobFight: hits only)");
    }

    /** Mobs_LD's {@code MobFight.involves(ServerPlayer)}, by reflection; null without it. */
    @Nullable
    private static MethodHandle findMobFight() {
        try {
            Class<?> type = Class.forName("net.ledok.mobs_ld.api.MobFight");
            return MethodHandles.publicLookup().findStatic(type, "involves", MethodType.methodType(boolean.class, ServerPlayer.class));
        } catch (ReflectiveOperationException | LinkageError e) {
            return null;
        }
    }

    /** A mob: a living entity on no player's side (not a player, pet or summon). */
    static boolean isMob(Entity entity) {
        return entity instanceof LivingEntity && !(entity instanceof Player) && CombatTeamsCompat.sideOf(entity) == null;
    }

    /** A hit on {@code player} (server, before Grey Health counts it): a mob's hit keeps the fight going. */
    static void hurtBy(ServerPlayer player, DamageSource source) {
        Entity attacker = source.getEntity();
        if (attacker != null && attacker != player && isMob(attacker)) {
            keep(player);
        }
    }

    private static void keep(ServerPlayer player) {
        LAST.put(player.getUUID(), player.server.getTickCount() * 1L);
    }

    private static void tick(MinecraftServer server) {
        now = server.getTickCount();
        int window = Math.max(0, EdenLD.CONFIG.combat.fight_window_seconds) * 20;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            // Mobs_LD's check once a second per player, spread over the second.
            if (mobFight != null && (now + (id.hashCode() & 0xFFFF)) % 20 == 0 && involved(player)) {
                LAST.put(id, now);
            }
            Long last = LAST.get(id);
            if (last != null && now - last >= window) {
                LAST.remove(id);
            }
            sync(player);
        }
    }

    private static boolean involved(ServerPlayer player) {
        try {
            return (boolean) mobFight.invoke(player);
        } catch (Throwable e) {
            EdenLD.LOGGER.warn("[Fight] Mobs_LD's MobFight.involves failed; asking it no more.", e);
            mobFight = null;
            return false;
        }
    }

    /** Sends the player's fight state at once when it changes, and grey health at most every 4 ticks (at once to 0). */
    private static void sync(ServerPlayer player) {
        boolean fight = LAST.containsKey(player.getUUID());
        float grey = GreyHealth.grey(player);
        Sent sent = SENT.get(player.getUUID());
        if (sent != null && sent.fight == fight && Math.abs(sent.grey - grey) < 0.01f) {
            return;
        }
        if (sent != null && sent.fight == fight && grey > 0 && now - sent.tick < 4) {
            return;
        }
        if (!ServerPlayNetworking.canSend(player, Sync.TYPE)) {
            return;
        }
        SENT.put(player.getUUID(), new Sent(fight, grey, now));
        ServerPlayNetworking.send(player, new Sync(fight, grey));
    }

    /** Whether {@code player} is in a fight; on the client, for the local player only. */
    public static boolean inFight(Player player) {
        if (player.level().isClientSide()) {
            return player.isLocalPlayer() && clientInFight;
        }
        return LAST.containsKey(player.getUUID());
    }

    /** The local player's grey health from the server (client side). */
    public static float clientGrey() {
        return clientGrey;
    }

    /** Client side: the server's update ({@code ClientFight}). */
    public static void clientUpdate(boolean fight, float grey) {
        clientInFight = fight;
        clientGrey = grey;
    }

    /** S2C: the player's fight state and grey health. */
    public record Sync(boolean fight, float grey) implements CustomPacketPayload {
        public static final Type<Sync> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, "fight"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Sync> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeBoolean(p.fight);
                    buf.writeFloat(p.grey);
                },
                buf -> new Sync(buf.readBoolean(), buf.readFloat()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }
}
