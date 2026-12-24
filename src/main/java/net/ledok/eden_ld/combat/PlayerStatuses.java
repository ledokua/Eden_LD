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
 *   <li>Bleeding halves heals on the player; Corroded adds 10% to the damage they take.</li>
 *   <li>Grey Health: burning and bleeding ticks merge (100% grey), corroded ticks are their own 50% pieces.</li>
 *   <li>Other mods' bleed effects become Bleeding ({@code converted_bleed_effects}).</li>
 * </ul>
 * Ticks don't give or use up the player's invulnerability frames (Remnant has none for them). A tick during a Combat Roll's
 * invulnerable ticks is dodged like any damage.
 */
public final class PlayerStatuses {

    /** Server thread: a status tick is being dealt now (hazard scaling and the vanilla-tick stop leave it alone). */
    private static boolean dealing;

    private PlayerStatuses() {
    }

    public static void initialize() {
        ServerTickEvents.END_SERVER_TICK.register(PlayerStatuses::tick);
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
        double base = BaseHealth.base();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!player.isAlive() || player.isSpectator() || player.isCreative()) {
                continue;
            }
            if (player.getRemainingFireTicks() > 0 && !player.fireImmune()) {
                deal(player, player.damageSources().onFire(), DamageTypes.ON_FIRE, config.burning, base, seconds, config);
            }
            if (player.isAlive() && player.hasEffect(MobEffects.WITHER)) {
                deal(player, player.damageSources().wither(), DamageTypes.WITHER, config.bleeding, base, seconds, config);
            }
            if (player.isAlive() && player.hasEffect(MobEffects.POISON)) {
                DamageSource magic = player.damageSources().magic();
                Hazards.asTick("poison", () -> {
                    deal(player, magic, DamageTypes.MAGIC, config.corroded, base, seconds, config);
                    return null;
                });
            }
        }
    }

    private static void deal(ServerPlayer player, DamageSource source, ResourceKey<DamageType> type,
                             EdenConfig.Hazards.Statuses.Status status, double base, double seconds,
                             EdenConfig.Hazards.Statuses config) {
        double damage = tickDamage(status.percent_per_second, base, seconds,
                Hazards.statusByPlayer(player, type) ? config.pvp : 1.0);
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

    /** Heals on a bleeding player give {@code bleeding_heal_factor}. */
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
    public static MobEffectInstance incoming(LivingEntity target, MobEffectInstance instance) {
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
        int left = current == null || current.isInfiniteDuration() ? 0 : current.getDuration();
        int ticks = stackedTicks(left, instance.getDuration(), instance.getAmplifier(), status.max_seconds * 20);
        return new MobEffectInstance(effect, ticks, 0, instance.isAmbient(), instance.isVisible(), instance.showIcon());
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
