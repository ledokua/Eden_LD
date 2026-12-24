package net.ledok.eden_ld.combat;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.config.EdenConfig;
import net.ledok.eden_ld.world.Hazards;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Grey Health (1.3.186; LeDok 2026-12-23/24, Remnant 2's rules, {@code Design/grey-health.md}): in a fight with mobs
 * ({@link InFight}), part of the health each hit takes turns grey and slowly comes back. The rules are in
 * {@link GreyPool}; this class feeds it:
 * <ul>
 *   <li>{@code Player.actuallyHurt} ({@code GreyHurtMixin}) reports the health a hit really took (absorption and
 *       armor already out). Damage from other players makes no grey; damage outside a fight makes none.</li>
 *   <li>Damage-over-time ticks: Eden's hazard ticks ("poison" splits, the rest merge), Mobs_LD's
 *       {@code OverTime.is} (merge), and the config's damage-type lists.</li>
 *   <li>{@code LivingEntity.heal} ({@code GreyHealMixin}) reports the health a heal really gave: grey is used up
 *       first, oldest hit first. Grey recovery itself heals through {@code Player.heal}.</li>
 *   <li>Natural healing (vanilla food, FloraFare's curve) is 0 in a fight ({@link PvpRegen#naturalHeal}).</li>
 *   <li>Grey never exceeds missing health; death and respawn clear it.</li>
 * </ul>
 */
public final class GreyHealth {

    /** Server thread only. */
    private static final Map<UUID, GreyPool> POOLS = new HashMap<>();
    @Nullable
    private static MethodHandle overTime;

    private GreyHealth() {
    }

    public static void initialize() {
        overTime = findOverTime();
        ServerTickEvents.END_SERVER_TICK.register(GreyHealth::tick);
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof ServerPlayer player) {
                POOLS.remove(player.getUUID());
            }
        });
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> POOLS.remove(newPlayer.getUUID()));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> POOLS.remove(handler.getPlayer().getUUID()));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> POOLS.clear());
        EdenConfig.Combat.GreyHealthConfig config = config();
        if (config.enabled) {
            EdenLD.LOGGER.info("[Grey health] On: {}% of each hit in a fight, {} hits (eden_ld:grey_hits), back at {}% of max "
                            + "health/s from {} s after the last damage{}.", config.share * 100, PlayerStats.GREY_HITS.value().getDefaultValue(),
                    config.regen_percent_per_second, config.delay_seconds, overTime != null ? ", Mobs_LD ticks known" : "");
        } else {
            EdenLD.LOGGER.info("[Grey health] Off (combat.json grey_health).");
        }
    }

    @Nullable
    private static MethodHandle findOverTime() {
        try {
            Class<?> type = Class.forName("net.ledok.mobs_ld.api.OverTime");
            return MethodHandles.publicLookup().findStatic(type, "is", MethodType.methodType(boolean.class, DamageSource.class));
        } catch (ReflectiveOperationException | LinkageError e) {
            return null;
        }
    }

    private static EdenConfig.Combat.GreyHealthConfig config() {
        return EdenLD.CONFIG.combat.grey_health;
    }

    public static boolean enabled() {
        EdenConfig.Combat.GreyHealthConfig config = config();
        return config != null && config.enabled;
    }

    /** Whether natural healing (food, FloraFare) is off for {@code player} now: Grey Health replaces it in a fight. */
    public static boolean blocksNaturalRegen(Player player) {
        return enabled() && !config().natural_regen_in_fight && !player.level().isClientSide() && InFight.inFight(player);
    }

    /** The player's grey health: the server's pool, or on the client the local player's synced value. */
    public static float grey(Player player) {
        if (player.level().isClientSide()) {
            return player.isLocalPlayer() ? InFight.clientGrey() : 0;
        }
        GreyPool pool = POOLS.get(player.getUUID());
        return pool == null ? 0 : pool.total();
    }

    /** {@code Player.actuallyHurt} took {@code lost} health from {@code player} (server). */
    public static void hurt(ServerPlayer player, DamageSource source, float lost) {
        InFight.hurtBy(player, source);
        if (!enabled() || player.isDeadOrDying() || Hazards.fromOtherPlayer(player, source)) {
            return;
        }
        GreyPool.Kind kind = kind(source);
        GreyPool pool = POOLS.get(player.getUUID());
        if (!InFight.inFight(player)) {
            if (pool != null) {
                pool.cap(room(player));
            }
            return;
        }
        if (pool == null) {
            pool = new GreyPool();
            POOLS.put(player.getUUID(), pool);
        }
        EdenConfig.Combat.GreyHealthConfig config = config();
        pool.damage(lost, player.server.getTickCount(), kind, capacity(player), config.share, Math.max(1, config.merge_ticks));
        pool.cap(room(player));
    }

    /** {@code LivingEntity.heal} gave {@code player} {@code healed} health (server): grey goes first. */
    public static void healed(ServerPlayer player, float healed) {
        GreyPool pool = POOLS.get(player.getUUID());
        if (pool != null && healed > 0) {
            pool.heal(healed); // an empty pool is dropped by the tick (this runs inside it for grey recovery)
        }
    }

    /** Base health changed: grey keeps its share. */
    static void scale(ServerPlayer player, double factor) {
        GreyPool pool = POOLS.get(player.getUUID());
        if (pool != null) {
            pool.scale(factor);
        }
    }

    /** How {@code source} counts: a blow, or one of the two kinds of damage-over-time tick. */
    static GreyPool.Kind kind(DamageSource source) {
        String hazard = Hazards.tick();
        if (hazard != null) {
            return "poison".equals(hazard) ? GreyPool.Kind.SPLITTING_TICK : GreyPool.Kind.MERGING_TICK;
        }
        if (overTime != null) {
            try {
                if ((boolean) overTime.invoke(source)) {
                    return GreyPool.Kind.MERGING_TICK;
                }
            } catch (Throwable e) {
                EdenLD.LOGGER.warn("[Grey health] Mobs_LD's OverTime.is failed; asking it no more.", e);
                overTime = null;
            }
        }
        String type = source.typeHolder().unwrapKey().map(key -> key.location().toString()).orElse("");
        EdenConfig.Combat.GreyHealthConfig config = config();
        if (config.merging_tick_damage_types.contains(type)) {
            return GreyPool.Kind.MERGING_TICK;
        }
        if (config.splitting_tick_damage_types.contains(type) && (!"minecraft:magic".equals(type) || source.getEntity() == null)) {
            return GreyPool.Kind.SPLITTING_TICK;
        }
        return GreyPool.Kind.HIT;
    }

    private static int capacity(Player player) {
        return (int) Math.round(PlayerStats.value(player, PlayerStats.GREY_HITS, 2));
    }

    private static float room(Player player) {
        return Math.max(0, player.getMaxHealth() - player.getHealth());
    }

    private static void tick(MinecraftServer server) {
        if (POOLS.isEmpty()) {
            return;
        }
        long now = server.getTickCount();
        EdenConfig.Combat.GreyHealthConfig config = config();
        int delay = Math.max(0, config.delay_seconds) * 20;
        var it = POOLS.entrySet().iterator();
        while (it.hasNext()) {
            var entry = it.next();
            ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
            GreyPool pool = entry.getValue();
            if (player == null || !player.isAlive() || !enabled()) {
                it.remove();
                continue;
            }
            pool.trim(capacity(player));
            pool.cap(room(player));
            float heal = pool.regen(now, delay, (float) (player.getMaxHealth() * config.regen_percent_per_second / 100.0));
            if (heal > 0) {
                player.heal(heal); // GreyHealMixin takes what it really gave off the pool
            }
            if (pool.isEmpty()) {
                it.remove();
            }
        }
    }
}
