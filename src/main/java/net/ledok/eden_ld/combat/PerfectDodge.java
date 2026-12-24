package net.ledok.eden_ld.combat;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.api.combat.EdenCombatEvents;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Perfect dodges (1.3.186, LeDok 2026-12-23): a hit from an attacker that reaches a player while their roll protects
 * them, in the roll's first {@code eden_ld:perfect_dodge_ticks} ticks (base 6, the same for every dodge type), never
 * past the roll's own protection (8 / 7 / 7 ticks). The tick the roll starts on is tick 1. Damage-over-time ticks and
 * hits without an attacker don't count; each attacker counts once per tick. It gives nothing by itself: it fires
 * {@link EdenCombatEvents#PERFECT_DODGE} and tells the player's client ({@link Hit}). Combat Roll still cancels the hit.
 * The roll start comes from {@link StaminaRolls} (rolls the server refused have 0 protection and never count).
 */
public final class PerfectDodge {

    private record Roll(long startTick, int protectedTicks) {
    }

    /** Server thread only. */
    private static final Map<UUID, Roll> ROLLS = new HashMap<>();
    /** Attackers already counted this tick, per player. */
    private static final Map<UUID, Set<Integer>> COUNTED = new HashMap<>();
    private static long countedTick = -1;

    private PerfectDodge() {
    }

    public static void initialize() {
        PayloadTypeRegistry.playS2C().register(Hit.TYPE, Hit.CODEC);
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> ROLLS.remove(entity.getUUID()));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> ROLLS.remove(handler.getPlayer().getUUID()));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            ROLLS.clear();
            COUNTED.clear();
        });
    }

    /** A roll started on the server with {@code protectedTicks} of protection (0 = refused). */
    static void rolled(ServerPlayer player, int protectedTicks) {
        if (protectedTicks <= 0) {
            ROLLS.remove(player.getUUID());
        } else {
            ROLLS.put(player.getUUID(), new Roll(player.server.getTickCount(), protectedTicks));
        }
    }

    /** The roll tick (1 = the start tick) a hit now would land on, if it is inside the perfect window; else 0. */
    static int windowTick(long startTick, int protectedTicks, double windowTicks, long now) {
        long tick = now - startTick + 1;
        long window = Math.min(protectedTicks, (long) Math.floor(windowTicks));
        return tick >= 1 && tick <= window ? (int) tick : 0;
    }

    /** Before {@code LivingEntity.hurt} on a player (server, {@code PerfectDodgeMixin}). */
    public static void incoming(ServerPlayer player, DamageSource source) {
        Roll roll = ROLLS.get(player.getUUID());
        if (roll == null) {
            return;
        }
        long now = player.server.getTickCount();
        if (now - roll.startTick >= roll.protectedTicks) {
            ROLLS.remove(player.getUUID());
            return;
        }
        Entity attacker = source.getEntity();
        if (attacker == null || attacker == player || player.isCreative() || player.isSpectator()
                || GreyHealth.kind(source) != GreyPool.Kind.HIT) {
            return;
        }
        int tick = windowTick(roll.startTick, roll.protectedTicks, PlayerStats.value(player, PlayerStats.PERFECT_DODGE_TICKS, 6), now);
        if (tick == 0) {
            return;
        }
        if (countedTick != now) {
            COUNTED.clear();
            countedTick = now;
        }
        if (!COUNTED.computeIfAbsent(player.getUUID(), id -> new HashSet<>()).add(attacker.getId())) {
            return;
        }
        try {
            EdenCombatEvents.PERFECT_DODGE.invoker().onPerfectDodge(player, source, tick);
        } catch (RuntimeException e) {
            EdenLD.LOGGER.warn("[Perfect dodge] A listener failed.", e);
        }
        if (ServerPlayNetworking.canSend(player, Hit.TYPE)) {
            ServerPlayNetworking.send(player, new Hit(tick, attacker.getId()));
        }
    }

    /** S2C: the player made a perfect dodge on roll tick {@code tick}, against entity {@code attackerId}. */
    public record Hit(int tick, int attackerId) implements CustomPacketPayload {
        public static final Type<Hit> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, "perfect_dodge"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Hit> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeVarInt(p.tick);
                    buf.writeVarInt(p.attackerId);
                },
                buf -> new Hit(buf.readVarInt(), buf.readVarInt()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }
}
