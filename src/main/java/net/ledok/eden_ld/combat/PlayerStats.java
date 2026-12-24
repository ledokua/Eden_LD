package net.ledok.eden_ld.combat;

import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.world.Hazards;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.RangedAttribute;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.UseAnim;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

/**
 * The player stats Prisms_LD 0.2.19 gives (work order {@code Design/work-orders/2026-12-24-stats-for-prisms.md}, step 1).
 * Every one is synced, so the client can predict and the stats page can show it.
 * <ul>
 *   <li>{@code melee_damage_reduction} / {@code ranged_damage_reduction}: percent points added to
 *       {@code eden_ld:damage_reduction} against that kind of hit, before the cap ({@link DamageReduction}).</li>
 *   <li>{@code roll_speed}: a roll covers its distance in fewer ticks ({@code RollPush}); its protection stays.</li>
 *   <li>{@code aiming_speed}: multiplies walking speed while drawing a bow or loading a crossbow, never above normal
 *       walking ({@code AimingSpeedMixin}); Spell Engine Expansion_LD does casting with the same attribute.</li>
 *   <li>{@code consumable_speed}: eating and drinking time ÷ value ({@code ConsumableSpeedMixin}).</li>
 *   <li>{@code consumable_duration}: effects from what the player eats or drinks last × value
 *       ({@code ConsumableDurationMixin}).</li>
 * </ul>
 */
public final class PlayerStats {

    public static Holder<Attribute> MELEE_DAMAGE_REDUCTION;
    public static Holder<Attribute> RANGED_DAMAGE_REDUCTION;
    public static Holder<Attribute> ROLL_SPEED;
    public static Holder<Attribute> AIMING_SPEED;
    public static Holder<Attribute> CONSUMABLE_SPEED;
    public static Holder<Attribute> CONSUMABLE_DURATION;
    /** Grey Health: how many hits are remembered (1.3.186, base 2; Priest perks 3, then 4). */
    public static Holder<Attribute> GREY_HITS;
    /** Ticks at the start of a roll in which a hit is a perfect dodge (1.3.186, base 6; Rogue 7, then 8). */
    public static Holder<Attribute> PERFECT_DODGE_TICKS;

    /** Damage types that always count as melee or as ranged (datapacks add boss attacks; Mobs_LD). */
    public static final TagKey<DamageType> MELEE = TagKey.create(Registries.DAMAGE_TYPE,
            ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, "melee"));
    public static final TagKey<DamageType> RANGED = TagKey.create(Registries.DAMAGE_TYPE,
            ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, "ranged"));

    public enum HitKind { MELEE, RANGED, OTHER }

    private PlayerStats() {
    }

    /** From vanilla's {@code Attributes} static init, like {@link DamageReduction#register}. */
    public static void registerAttributes() {
        if (MELEE_DAMAGE_REDUCTION != null) {
            return;
        }
        MELEE_DAMAGE_REDUCTION = attribute("melee_damage_reduction", 0, 0, 100);
        RANGED_DAMAGE_REDUCTION = attribute("ranged_damage_reduction", 0, 0, 100);
        ROLL_SPEED = attribute("roll_speed", 1, 0.1, 10);
        AIMING_SPEED = attribute("aiming_speed", 1, 0, 10);
        CONSUMABLE_SPEED = attribute("consumable_speed", 1, 0.1, 10);
        CONSUMABLE_DURATION = attribute("consumable_duration", 1, 0, 10);
        GREY_HITS = attribute("grey_hits", 2, 0, 10);
        PERFECT_DODGE_TICKS = attribute("perfect_dodge_ticks", 6, 0, 20);
    }

    private static Holder<Attribute> attribute(String name, double base, double min, double max) {
        return Registry.registerForHolder(BuiltInRegistries.ATTRIBUTE, ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, name),
                new RangedAttribute("attribute.name.eden_ld." + name, base, min, max).setSyncable(true));
    }

    /** {@code attribute}'s value on {@code entity}, or {@code fallback} when it doesn't carry it. */
    public static double value(@Nullable LivingEntity entity, @Nullable Holder<Attribute> attribute, double fallback) {
        if (entity == null || attribute == null) {
            return fallback;
        }
        AttributeInstance instance = entity.getAttribute(attribute);
        return instance == null ? fallback : instance.getValue();
    }

    // ---------------------------------------------------------------- melee / ranged

    /**
     * What kind of hit {@code source} on {@code target} is (rules from the Mobs_LD chat, 2026-12-24):
     * <ol>
     *   <li>Effect ticks (burning, poison, bleeding) and hits without an attacker: neither.</li>
     *   <li>Mobs_LD's own mark ({@code net.ledok.mobs_ld.api.HitRange.of}), once a Mobs_LD version has it.</li>
     *   <li>The tags {@code #eden_ld:melee} / {@code #eden_ld:ranged} (by default: sonic boom and indirect magic are
     *       ranged).</li>
     *   <li>Projectiles (by tag or by the direct entity) and spells ({@code spell_power} / {@code spell_engine} damage
     *       types): ranged.</li>
     *   <li>The attacker is the direct entity: melee while the two hitboxes are at most {@code combat.json}
     *       {@code melee_range_blocks} apart, else ranged (a boss's breath, beam or shockwave far away).</li>
     *   <li>Anything else (explosions, falls...): neither.</li>
     * </ol>
     */
    public static HitKind kind(LivingEntity target, DamageSource source) {
        Entity attacker = source.getEntity();
        if (Hazards.tick() != null || attacker == null) {
            return HitKind.OTHER;
        }
        HitKind marked = mobsMark(source);
        if (marked != null) {
            return marked;
        }
        if (source.is(MELEE)) {
            return HitKind.MELEE;
        }
        if (source.is(RANGED) || source.is(DamageTypeTags.IS_PROJECTILE) || source.getDirectEntity() instanceof Projectile) {
            return HitKind.RANGED;
        }
        ResourceKey<DamageType> type = source.typeHolder().unwrapKey().orElse(null);
        if (type != null) {
            String namespace = type.location().getNamespace();
            if (namespace.equals("spell_power") || namespace.equals("spell_engine")) {
                return HitKind.RANGED;
            }
        }
        if (source.getDirectEntity() == attacker) {
            return gap(target.getBoundingBox(), attacker.getBoundingBox()) <= EdenLD.CONFIG.combat.melee_range_blocks
                    ? HitKind.MELEE : HitKind.RANGED;
        }
        return HitKind.OTHER;
    }

    /** Blocks between two boxes (0 when they touch or overlap). */
    static double gap(AABB a, AABB b) {
        double x = Math.max(0, Math.max(a.minX - b.maxX, b.minX - a.maxX));
        double y = Math.max(0, Math.max(a.minY - b.maxY, b.minY - a.maxY));
        double z = Math.max(0, Math.max(a.minZ - b.maxZ, b.minZ - a.maxZ));
        return Math.sqrt(x * x + y * y + z * z);
    }

    private static boolean mobsMarkMissing;
    private static java.lang.reflect.Method mobsMarkOf;

    /**
     * Mobs_LD's mark for its own hits ({@code HitRange.of(DamageSource)}: MELEE, RANGED or null), proposed by the
     * Mobs_LD chat and not built yet; read by reflection so Eden needs no Mobs_LD of a certain version.
     */
    @Nullable
    private static HitKind mobsMark(DamageSource source) {
        if (mobsMarkMissing) {
            return null;
        }
        try {
            if (mobsMarkOf == null) {
                mobsMarkOf = Class.forName("net.ledok.mobs_ld.api.HitRange").getMethod("of", DamageSource.class);
            }
            Object mark = mobsMarkOf.invoke(null, source);
            if (mark == null) {
                return null;
            }
            return switch (mark.toString()) {
                case "MELEE" -> HitKind.MELEE;
                case "RANGED" -> HitKind.RANGED;
                default -> null;
            };
        } catch (ClassNotFoundException | NoSuchMethodException e) {
            mobsMarkMissing = true;
            return null;
        } catch (ReflectiveOperationException | RuntimeException e) {
            mobsMarkMissing = true;
            EdenLD.LOGGER.warn("[Stats] Mobs_LD's HitRange mark failed; melee/ranged goes by distance: {}", e.toString());
            return null;
        }
    }

    /** Percent points of reduction {@code target} has against this kind of hit (0 for other hits). */
    public static double reduction(LivingEntity target, DamageSource source) {
        if (MELEE_DAMAGE_REDUCTION == null) {
            return 0;
        }
        return switch (kind(target, source)) {
            case MELEE -> value(target, MELEE_DAMAGE_REDUCTION, 0);
            case RANGED -> value(target, RANGED_DAMAGE_REDUCTION, 0);
            case OTHER -> 0;
        };
    }

    // ---------------------------------------------------------------- items

    /** Food and drinks: what {@code consumable_speed} and {@code consumable_duration} work on. */
    public static boolean isConsumable(ItemStack stack) {
        UseAnim anim = stack.getUseAnimation();
        return anim == UseAnim.EAT || anim == UseAnim.DRINK;
    }

    /** Bows and crossbows: what {@code aiming_speed} works on while they are used (casting is Spell Engine Expansion's). */
    public static boolean isAiming(ItemStack stack) {
        UseAnim anim = stack.getUseAnimation();
        return anim == UseAnim.BOW || anim == UseAnim.CROSSBOW;
    }

    /** Eating or drinking time of {@code ticks} for {@code entity}: ÷ {@code consumable_speed}, at least 1 tick. */
    public static int consumeTicks(LivingEntity entity, int ticks) {
        double speed = value(entity, CONSUMABLE_SPEED, 1);
        if (ticks <= 0 || !(speed > 0) || speed == 1) {
            return ticks;
        }
        return Math.max(1, (int) Math.round(ticks / speed));
    }

    /** Ticks a roll spreads its push over for {@code player}: the dodge type's ticks ÷ {@code roll_speed}. */
    public static int rollPushTicks(LivingEntity player, int ticks) {
        double speed = value(player, ROLL_SPEED, 1);
        if (!(speed > 0) || speed == 1) {
            return ticks;
        }
        return Math.max(1, (int) Math.round(ticks / speed));
    }
}
