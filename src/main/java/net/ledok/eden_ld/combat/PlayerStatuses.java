package net.ledok.eden_ld.combat;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.config.EdenConfig;
import net.ledok.eden_ld.mixin.stats.LivingEntityHurtAccessor;
import net.ledok.eden_ld.world.Hazards;
import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffect;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import org.jetbrains.annotations.Nullable;

/**
 * Remnant-style statuses for players (1.3.187, {@code hazards.json} {@code statuses}, off until the new season;
 * design: {@code Documents/AI/LD mods/Eden_LD/combat-step1/STATUSES.md}). Fire is Burning, wither is Bleeding, poison is
 * Corroded:
 * <ul>
 *   <li>Eden deals the ticks every {@code interval_ticks} (10) as a share of {@code combat.player_base_health}:
 *       Burning 10%/s, Bleeding 1.11%/s, Corroded 1.67%/s (never the last point). A status another player caused deals
 *       {@code pvp} (0.5) of it. Eden's damage reduction applies, armor doesn't, Fire Protection and Fire Resistance do
 *       (vanilla's path).</li>
 *   <li>Vanilla's own fire, wither and poison ticks on players stop ({@code StatusHurtMixin}, {@code PoisonMobEffectMixin}).</li>
 *   <li>Durations: getting a status again adds its time (times its level), up to {@code max_seconds}, always at level I.
 *       Fire ticks are capped at Burning's {@code max_seconds}; every roll takes {@code burning_roll_seconds} off.</li>
 *   <li>Bleeding halves every heal on the player, grey's recovery too; Corroded adds 10% to the damage they
 *       take. A status given again within 0.25 s of the last time is ignored (Remnant; multi-hit attacks).</li>
 *   <li>Grey Health: burning and bleeding ticks merge (100% grey), corroded ticks are their own 50% pieces.</li>
 *   <li>Other mods' bleed effects become Bleeding ({@code converted_bleed_effects}).</li>
 * </ul>
 * Ticks don't give or use up the player's invulnerability frames (Remnant has none for them). A tick during a Combat Roll's
 * invulnerable ticks is dodged like any damage.
 */
public final class PlayerStatuses {

    /** Server thread: a status tick is being dealt now (hazard scaling and the vanilla-tick stop leave it alone). */
    private static boolean dealing;
    /** Remnant: a status given again within this many ticks of the last time is ignored (0.25 s). */
    static final int REAPPLY_LOCK_TICKS = 5;
    /** Per player: the server tick of the last wither and poison application that counted. */
    private static final java.util.Map<java.util.UUID, long[]> LAST_APPLIED = new java.util.HashMap<>();
    /** Per player: the level of the mob behind their burning, bleeding, corroded (0: none or a player). */
    private static final java.util.Map<java.util.UUID, int[]> CAUSE_LEVEL = new java.util.HashMap<>();
    private static final int BURNING = 0, BLEEDING = 1, CORRODED = 2;
    /** Dungeon Difficulty's level on a scaled mob ({@code EntityDifficultyScalable#getScalingLevel}); null without it. */
    @Nullable
    private static Class<?> scalable;
    @Nullable
    private static java.lang.reflect.Method scalingLevel;

    static {
        try {
            scalable = Class.forName("net.dungeon_difficulty.logic.EntityDifficultyScalable");
            scalingLevel = scalable.getMethod("getScalingLevel");
        } catch (ReflectiveOperationException | LinkageError e) {
            scalable = null;
            scalingLevel = null;
        }
    }

    private PlayerStatuses() {
    }

    public static void initialize() {
        ServerTickEvents.END_SERVER_TICK.register(PlayerStatuses::tick);
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.DISCONNECT.register(
                (handler, server) -> server.execute(() -> {
                    LAST_APPLIED.remove(handler.getPlayer().getUUID());
                    CAUSE_LEVEL.remove(handler.getPlayer().getUUID());
                }));
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.SERVER_STOPPED.register(server -> {
            LAST_APPLIED.clear();
            CAUSE_LEVEL.clear();
        });
    }

    private static EdenConfig.Hazards.Statuses config() {
        return EdenLD.CONFIG.hazards.statuses;
    }

    /** Whether statuses run for {@code entity}: a server player while {@code statuses.enabled}. */
    public static boolean on(LivingEntity entity) {
        EdenConfig.Hazards.Statuses config = config();
        return config != null && config.enabled && entity instanceof ServerPlayer;
    }

    public static boolean dealing() {
        return dealing;
    }

    // ---------------------------------------------------------------- ticks

    private static void tick(MinecraftServer server) {
        EdenConfig.Hazards.Statuses config = config();
        if (config == null || !config.enabled) {
            return;
        }
        int interval = Math.max(1, config.interval_ticks);
        if (server.getTickCount() % interval != 0) {
            return;
        }
        double seconds = interval / 20.0;
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!player.isAlive() || player.isSpectator() || player.isCreative()) {
                continue;
            }
            // The player's own base (1.3.188): the config's, or a value staff set by hand.
            double base = BaseHealth.baseOf(player);
            int[] levels = CAUSE_LEVEL.get(player.getUUID());
            if (player.getRemainingFireTicks() > 0 && !player.fireImmune()) {
                deal(player, player.damageSources().onFire(), DamageTypes.ON_FIRE, config.burning, base, seconds, config,
                        levels == null ? 0 : levels[BURNING]);
            } else if (levels != null) {
                levels[BURNING] = 0;
            }
            if (player.isAlive() && player.hasEffect(MobEffects.WITHER)) {
                deal(player, player.damageSources().wither(), DamageTypes.WITHER, config.bleeding, base, seconds, config,
                        levels == null ? 0 : levels[BLEEDING]);
            } else if (levels != null) {
                levels[BLEEDING] = 0;
            }
            if (player.isAlive() && player.hasEffect(MobEffects.POISON)) {
                DamageSource magic = player.damageSources().magic();
                int level = levels == null ? 0 : levels[CORRODED];
                Hazards.asTick("poison", () -> {
                    deal(player, magic, DamageTypes.MAGIC, config.corroded, base, seconds, config, level);
                    return null;
                });
            } else if (levels != null) {
                levels[CORRODED] = 0;
            }
            if (levels != null && levels[BURNING] == 0 && levels[BLEEDING] == 0 && levels[CORRODED] == 0) {
                CAUSE_LEVEL.remove(player.getUUID());
            }
        }
    }

    private static void deal(ServerPlayer player, DamageSource source, ResourceKey<DamageType> type,
                             EdenConfig.Hazards.Statuses.Status status, double base, double seconds,
                             EdenConfig.Hazards.Statuses config, int causeLevel) {
        boolean pvp = Hazards.statusByPlayer(player, type);
        double damage = tickDamage(status.percent_per_second, base, seconds, pvp ? config.pvp : 1.0)
                * (pvp ? 1.0 : levelFactor(causeLevel, config.level_scaling_per_level, config.level_scaling_max))
                * armorFactor(player.getArmorValue(), config.armor_constant);
        if (!status.lethal) {
            damage = Math.min(damage, Math.max(0, player.getHealth() - 1));
        }
        if (!(damage > 0)) {
            return;
        }
        LivingEntityHurtAccessor frames = (LivingEntityHurtAccessor) player;
        int invulnerable = player.invulnerableTime;
        float lastHurt = frames.eden_ld$lastHurt();
        dealing = true;
        try {
            player.invulnerableTime = 0;
            player.hurt(source, (float) damage);
        } finally {
            dealing = false;
            if (player.isAlive()) {
                player.invulnerableTime = invulnerable;
                frames.eden_ld$setLastHurt(lastHurt);
            }
        }
    }

    /**
     * Remnant's level scaling for a status a mob caused: 1 + {@code perLevel} for every level above 1, at most {@code max}
     * (Remnant: x1.24 at level 5, x1.54 at 10, x2.11 at 20, its top level). 1 for level 0 (unknown) or 1.
     */
    static double levelFactor(int level, double perLevel, double max) {
        if (level <= 1) {
            return 1;
        }
        return Math.max(1, Math.min(Math.max(1, max), 1 + Math.max(0, perLevel) * (level - 1)));
    }

    /** Remnant's armor on status ticks: {@code constant} / (armor + {@code constant}); 1 when the constant is 0 or less. */
    static double armorFactor(double armor, double constant) {
        return constant <= 0 ? 1 : constant / (Math.max(0, armor) + constant);
    }

    /** The Dungeon Difficulty level of the mob behind {@code source} (its owner for projectiles); 0 for none or players. */
    public static int mobLevel(@Nullable net.minecraft.world.entity.Entity source) {
        net.minecraft.world.entity.Entity mob = source instanceof net.minecraft.world.entity.projectile.Projectile projectile
                ? projectile.getOwner() : source;
        if (mob == null || mob instanceof Player || scalable == null || !scalable.isInstance(mob)) {
            return 0;
        }
        try {
            return Math.max(0, (int) scalingLevel.invoke(mob));
        } catch (ReflectiveOperationException | RuntimeException e) {
            return 0;
        }
    }

    /** Remembers the level of the mob that set a player alight (the one hurting them now, within 5 s). */
    public static void litBy(LivingEntity target) {
        if (!on(target)) {
            return;
        }
        LivingEntity hurter = target.getLastHurtByMob();
        if (hurter != null && target.tickCount - target.getLastHurtByMobTimestamp() <= 100) {
            cause(target, BURNING, mobLevel(hurter));
        }
    }

    private static void cause(LivingEntity target, int slot, int level) {
        if (level > 0) {
            int[] levels = CAUSE_LEVEL.computeIfAbsent(target.getUUID(), uuid -> new int[3]);
            levels[slot] = Math.max(levels[slot], level);
        }
    }

    /** One tick's damage: {@code percentPerSecond} of {@code base} for {@code seconds}, times {@code factor}. */
    static double tickDamage(double percentPerSecond, double base, double seconds, double factor) {
        return Math.max(0, percentPerSecond) * base / 100.0 * seconds * factor;
    }

    // ---------------------------------------------------------------- what vanilla does on its own

    /** Vanilla's own fire or wither tick on a player, stopped while statuses run (StatusHurtMixin). */
    public static boolean stopsVanillaTick(LivingEntity target, DamageSource source) {
        return !dealing && on(target) && (source.is(DamageTypes.ON_FIRE) || source.is(DamageTypes.WITHER));
    }

    /** Vanilla's poison tick on a player, stopped while statuses run (PoisonMobEffectMixin). */
    public static boolean stopsPoisonTick(LivingEntity target) {
        return on(target);
    }

    /** Fire ticks a player may get: at most Burning's {@code max_seconds}. */
    public static int fireTicks(LivingEntity target, int ticks) {
        return on(target) ? Math.min(ticks, Math.max(0, config().burning.max_seconds) * 20) : ticks;
    }

    /** A roll the server allowed: burning loses {@code burning_roll_seconds}. */
    public static void rolled(ServerPlayer player) {
        if (on(player) && player.getRemainingFireTicks() > 0) {
            int off = (int) Math.round(Math.max(0, config().burning_roll_seconds) * 20);
            player.setRemainingFireTicks(Math.max(0, player.getRemainingFireTicks() - off));
        }
    }

    /**
     * Every heal on a bleeding player gives {@code bleeding_heal_factor}, grey health's own recovery too (LeDok
     * 2026-12-24: "-50% to all healing"; Remnant leaves passive regen alone).
     */
    public static float heal(LivingEntity target, float amount) {
        if (amount > 0 && on(target) && target.hasEffect(MobEffects.WITHER)) {
            return (float) (amount * Math.max(0, config().bleeding_heal_factor));
        }
        return amount;
    }

    /** Damage a corroded player takes: +{@code corroded_damage_taken}, except the status ticks themselves. */
    public static float taken(LivingEntity target, float amount) {
        if (amount > 0 && !dealing && on(target) && target.hasEffect(MobEffects.POISON)) {
            return (float) (amount * (1 + Math.max(0, config().corroded_damage_taken)));
        }
        return amount;
    }

    /**
     * The effect a player really gets (addEffect): wither and poison add their time (times their level) to what is left,
     * up to the status's {@code max_seconds}, at level I. Anything else, and infinite effects, as given.
     */
    public static MobEffectInstance incoming(LivingEntity target, MobEffectInstance instance,
                                             @Nullable net.minecraft.world.entity.Entity source) {
        if (!on(target) || instance.isInfiniteDuration()) {
            return instance;
        }
        Holder<MobEffect> effect = instance.getEffect();
        EdenConfig.Hazards.Statuses.Status status = effect.value() == MobEffects.WITHER.value() ? config().bleeding
                : effect.value() == MobEffects.POISON.value() ? config().corroded : null;
        if (status == null) {
            return instance;
        }
        MobEffectInstance current = target.getEffect(effect);
        int slot = effect.value() == MobEffects.WITHER.value() ? 0 : 1;
        long now = target.getServer() == null ? 0 : target.getServer().getTickCount();
        long[] last = LAST_APPLIED.computeIfAbsent(target.getUUID(), uuid -> new long[]{Long.MIN_VALUE / 2, Long.MIN_VALUE / 2});
        if (current != null && locked(last[slot], now)) {
            // Within 0.25 s of the last application (a multi-hit attack): ignored, as in Remnant.
            return new MobEffectInstance(effect, current.getDuration(), 0, current.isAmbient(), current.isVisible(),
                    current.showIcon());
        }
        last[slot] = now;
        cause(target, slot == 0 ? BLEEDING : CORRODED, mobLevel(source));
        int left = current == null || current.isInfiniteDuration() ? 0 : current.getDuration();
        int ticks = stackedTicks(left, instance.getDuration(), instance.getAmplifier(), status.max_seconds * 20);
        return new MobEffectInstance(effect, ticks, 0, instance.isAmbient(), instance.isVisible(), instance.showIcon());
    }

    /** Whether an application at {@code now} comes within the 0.25 s lockout after the one at {@code last}. */
    static boolean locked(long last, long now) {
        return now - last < REAPPLY_LOCK_TICKS;
    }

    /** What is left plus the new time times its level, at most {@code maxTicks}. */
    static int stackedTicks(int left, int added, int amplifier, int maxTicks) {
        long total = (long) Math.max(0, left) + (long) Math.max(0, added) * (Math.max(0, amplifier) + 1);
        return (int) Math.min(Math.max(0, maxTicks), total);
    }

    /** Bleeding for another mod's bleed effect on a player, or null when it isn't one or statuses are off. */
    @Nullable
    public static MobEffectInstance convertedBleed(LivingEntity target, MobEffectInstance instance) {
        if (!on(target) || instance.getEffect().value() == MobEffects.WITHER.value()) {
            return null;
        }
        java.util.List<String> classes = config().converted_bleed_effects;
        if (classes == null || classes.isEmpty()) {
            return null;
        }
        for (Class<?> type = instance.getEffect().value().getClass(); type != null && type != Object.class;
             type = type.getSuperclass()) {
            if (classes.contains(type.getName())) {
                int ticks = instance.isInfiniteDuration() ? config().bleeding.max_seconds * 20 : instance.getDuration();
                return new MobEffectInstance(MobEffects.WITHER, ticks, instance.getAmplifier(),
                        instance.isAmbient(), instance.isVisible(), instance.showIcon());
            }
        }
        return null;
    }

    /**
     * Souls Weaponry's blood loss on a player while statuses run: Bleeding for {@code souls_weaponry_bleed_seconds}
     * instead of its burst. Returns whether it was replaced.
     */
    public static boolean soulsWeaponryBurst(LivingEntity target) {
        if (!on(target)) {
            return false;
        }
        target.addEffect(new MobEffectInstance(MobEffects.WITHER, Math.max(1, config().souls_weaponry_bleed_seconds) * 20, 0));
        return true;
    }

    /** For the roll handler: whether this player is a player at all (the event hands out Player). */
    public static void rolled(Player player) {
        if (player instanceof ServerPlayer serverPlayer) {
            rolled(serverPlayer);
        }
    }
}
