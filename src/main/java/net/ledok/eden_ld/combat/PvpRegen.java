package net.ledok.eden_ld.combat;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.config.EdenConfig;
import net.ledok.eden_ld.world.Hazards;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Slower natural regeneration in PvP ({@code combat.json} {@code pvp_regen}, LeDok 2026-11-20): for
 * {@code window_seconds} after a player last took damage from another player ({@link Hazards#fromOtherPlayer}), each
 * heal from a full hunger bar or saturation is {@code natural_regen_multiplier} of vanilla's, while it still costs
 * the full exhaustion (the FoodData mixin shrinks only the heal; FloraFare curve mode is charged for the unshrunk heal). The combat tag's
 * {@code pvp_healing_received} applies on top, as to every heal. In memory, by uuid: a relog keeps the window, a
 * restart clears it.
 * <p>
 * Since 1.3.143 the same heals are also slowed after damage from any source ({@code combat.json} {@code combat_regen},
 * LeDok 2026-12-04: 10 s at x0.1, fall and starvation excepted). While both windows are open the smaller multiplier
 * wins; nothing stacks. Since 1.3.145 combat_regen only slows the heal: its food cost follows the heal actually given
 * (LeDok 2026-12-05, players drained hunger in PvE fights). The full cost stays only while the PvP window is open.
 */
public final class PvpRegen {

    /** When each player last took PvP damage (System.currentTimeMillis). */
    private static final Map<UUID, Long> LAST_HIT = new ConcurrentHashMap<>();
    /** When each player last took damage from any counted source (combat_regen). */
    private static final Map<UUID, Long> LAST_DAMAGE = new ConcurrentHashMap<>();
    /** Above this many entries, a new hit first drops the expired ones. */
    private static final int PRUNE_ABOVE = 256;

    private PvpRegen() {
    }

    public static void initialize() {
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamage, damage, blocked) -> {
            if (!(entity instanceof ServerPlayer victim) || damage <= 0) {
                return;
            }
            if (on(EdenLD.CONFIG.combat.pvp_regen) && Hazards.fromOtherPlayer(victim, source)) {
                hit(LAST_HIT, victim.getUUID(), EdenLD.CONFIG.combat.pvp_regen.window_seconds);
            }
            EdenConfig.Combat.CombatRegen any = EdenLD.CONFIG.combat.combat_regen;
            if (on(any) && !ignored(any, source)) {
                hit(LAST_DAMAGE, victim.getUUID(), any.window_seconds);
            }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            LAST_HIT.clear();
            LAST_DAMAGE.clear();
        });
        EdenConfig.Combat.CombatRegen any = EdenLD.CONFIG.combat.combat_regen;
        if (on(any)) {
            EdenLD.LOGGER.info("[Combat regen] Natural regeneration heals x{} for {} s after any damage (combat.json "
                    + "combat_regen; not after {}).", any.natural_regen_multiplier, any.window_seconds, any.ignore_damage_types);
        } else {
            EdenLD.LOGGER.info("[Combat regen] Off (combat.json combat_regen).");
        }
        EdenConfig.Combat.PvpRegen config = EdenLD.CONFIG.combat.pvp_regen;
        if (on(config)) {
            EdenLD.LOGGER.info("[PvP regen] Natural regeneration ({}) heals x{} for {} s after PvP damage (combat.json "
                            + "pvp_regen; pvp_healing_received x{} applies on top while combat-tagged).",
                    net.fabricmc.loader.api.FabricLoader.getInstance().isModLoaded("florafare")
                            ? "vanilla's and FloraFare's curve" : "vanilla's",
                    config.natural_regen_multiplier, config.window_seconds, EdenLD.CONFIG.combat.pvp_healing_received);
        } else {
            EdenLD.LOGGER.info("[PvP regen] Off (combat.json pvp_regen).");
        }
    }

    private static boolean on(EdenConfig.Combat.PvpRegen config) {
        return config != null && config.enabled && config.window_seconds > 0 && config.natural_regen_multiplier < 1;
    }

    private static boolean on(EdenConfig.Combat.CombatRegen config) {
        return config != null && config.enabled && config.window_seconds > 0 && config.natural_regen_multiplier < 1;
    }

    /** Whether this damage's type is on combat_regen's ignore list (by id, e.g. {@code minecraft:fall}). */
    private static boolean ignored(EdenConfig.Combat.CombatRegen config, net.minecraft.world.damagesource.DamageSource source) {
        if (config.ignore_damage_types == null || config.ignore_damage_types.isEmpty()) {
            return false;
        }
        return source.typeHolder().unwrapKey()
                .map(key -> config.ignore_damage_types.contains(key.location().toString()))
                .orElse(false);
    }

    private static void hit(Map<UUID, Long> map, UUID player, int windowSeconds) {
        long now = System.currentTimeMillis();
        if (map.size() > PRUNE_ABOVE) {
            long window = windowSeconds * 1000L;
            map.values().removeIf(at -> now - at > window);
        }
        map.put(player, now);
    }

    /** The multiplier from one window: 1 when closed (an expired entry is dropped). */
    private static double factor(Map<UUID, Long> map, UUID player, int windowSeconds, double multiplier) {
        Long at = map.get(player);
        if (at == null) {
            return 1;
        }
        if (System.currentTimeMillis() - at > windowSeconds * 1000L) {
            map.remove(player, at);
            return 1;
        }
        return Math.max(0, multiplier);
    }

    /** FloraFare curve mode: the heal its exhaustion cost is computed from, or -1 to leave its own (server thread). */
    private static float curveCostHeal = -1;

    /** Before FloraFare's curve heal: the unshrunk heal to charge for, or -1 when the heal wasn't shrunk. */
    public static void curveCost(float heal) {
        curveCostHeal = heal;
    }

    /** FloraFare's cost input: the heal it measured ({@code healed}), or the unshrunk one set just before. */
    public static float takeCurveCost(float healed) {
        float heal = curveCostHeal;
        curveCostHeal = -1;
        return heal < 0 ? healed : heal;
    }

    /** Whether the last {@link #naturalHeal} was shrunk by the PvP window (food cost stays full), server thread. */
    private static boolean lastFullCost;

    /**
     * Whether the heal just passed through {@link #naturalHeal} should still cost the food of the unshrunk heal: only
     * while the PvP window is open (PvP wins over combat_regen). Under combat_regen alone the cost follows the heal given.
     */
    public static boolean fullCost() {
        return lastFullCost;
    }

    /**
     * A natural regeneration heal of {@code amount} (vanilla's FoodData#tick, or FloraFare's curve heal), shrunk while
     * the player is in the PvP or combat window.
     */
    public static float naturalHeal(Player player, float amount) {
        lastFullCost = false;
        if (player.level().isClientSide()) {
            return amount;
        }
        if (GreyHealth.blocksNaturalRegen(player)) {
            return 0; // 1.3.186: in a fight with mobs, Grey Health replaces natural healing (no food spent on it)
        }
        double pvpFactor = 1;
        EdenConfig.Combat.PvpRegen pvp = EdenLD.CONFIG.combat.pvp_regen;
        if (on(pvp)) {
            pvpFactor = factor(LAST_HIT, player.getUUID(), pvp.window_seconds, pvp.natural_regen_multiplier);
        }
        double factor = pvpFactor;
        EdenConfig.Combat.CombatRegen any = EdenLD.CONFIG.combat.combat_regen;
        if (on(any)) {
            factor = Math.min(factor, factor(LAST_DAMAGE, player.getUUID(), any.window_seconds, any.natural_regen_multiplier));
        }
        lastFullCost = pvpFactor < 1;
        return factor >= 1 ? amount : amount * (float) factor;
    }
}
