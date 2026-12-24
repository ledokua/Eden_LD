package net.ledok.eden_ld.combat;

import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.core.Holder;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CrossbowItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import org.jetbrains.annotations.Nullable;

/**
 * One lifesteal and an exact reflect (Prisms stats, step 3; rules from Remnant 2, LeDok 2026-12-24).
 * <p>
 * <b>Lifesteal.</b> Share in % = {@code mrpg_lib:lifesteal_modifier} + {@code mrpg_lib:spell_vampire} − 200, fractions
 * count. Heal = base × share / 100, for every target of every hit, cloud pulse, channel pulse and damage-over-time tick
 * that lands; no cooldown and no cap. Not from shield-blocked hits, reflected damage, armor stands or yourself. Healing
 * goes through {@code heal}, so the PvP halving applies (this listener runs after {@code CombatTag}'s).
 * <p>
 * Base: the weapon's own damage without gear, skill, effect, crit and item-level bonuses (the item's default attribute
 * modifiers, not the stack's: Dungeon Difficulty merges its level bonus into the stack's modifiers), times the strength
 * of the hit:
 * <ul>
 *   <li>swing: (1 + the weapon's attack damage) × vanilla's charge factor (0.2 + 0.8 × charge²) × Better Combat's combo
 *       ({@code bettercombat:temp_attack});</li>
 *   <li>arrow: the bow's or crossbow's {@code ranged_weapon:damage} (6 / 7 without one) × the draw (shot speed / 3, a
 *       crossbow always 1), stamped on the arrow when shot;</li>
 *   <li>spell: the held weapon's flat power of the spell's school × the impact's coefficient × channel, distance and
 *       charge; physical schools use the swing or arrow base instead;</li>
 *   <li>anything else (damage-over-time ticks, other mods' abilities): the damage before armor, at most the held weapon's
 *       larger base.</li>
 * </ul>
 * <b>mrpg_lib off.</b> Players carry a hidden ×0 modifier ({@link #MRPG_OFF}) on the three mrpg_lib attributes, so its
 * own lifesteal, spell vampire and reflect see 100 and do nothing. Eden reads the values without it, and
 * {@code AttributePacketMixin} leaves it out of what clients get, so stat panels show the real values.
 * <p>
 * <b>Reflect.</b> {@code mrpg_lib:damage_reflect_modifier} − 100 in %, fractions count: that share of a direct hit
 * (before armor) goes back to the attacker as thorns damage, like mrpg_lib did.
 */
public final class Lifesteal {

    public static final ResourceLocation MRPG_OFF = ResourceLocation.fromNamespaceAndPath("eden_ld", "mrpg_lifesteal_off");

    private static final ResourceLocation LIFESTEAL = ResourceLocation.parse("mrpg_lib:lifesteal_modifier");
    private static final ResourceLocation SPELL_VAMPIRE = ResourceLocation.parse("mrpg_lib:spell_vampire");
    private static final ResourceLocation REFLECT = ResourceLocation.parse("mrpg_lib:damage_reflect_modifier");
    private static final ResourceLocation RANGED_DAMAGE = ResourceLocation.parse("ranged_weapon:damage");
    private static final ResourceLocation COMBO = ResourceLocation.parse("bettercombat:temp_attack");

    /** Base of the swing, arrow or spell hit that is landing now; NaN outside one. */
    private static final ThreadLocal<double[]> CURRENT = ThreadLocal.withInitial(() -> new double[]{Double.NaN});
    private static final ThreadLocal<Boolean> REFLECTING = ThreadLocal.withInitial(() -> false);

    private Lifesteal() {
    }

    public static void initialize() {
        ServerLivingEntityEvents.AFTER_DAMAGE.register((entity, source, baseDamage, damage, blocked) -> {
            if (blocked || !(baseDamage > 0)) {
                return;
            }
            lifesteal(entity, source, baseDamage);
            reflect(entity, source, baseDamage);
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> mrpgOff(handler.player));
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> mrpgOff(newPlayer));
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % 20 == 0) {
                for (ServerPlayer player : server.getPlayerList().getPlayers()) {
                    mrpgOff(player);
                }
            }
        });
    }

    // --- the current hit ---------------------------------------------------------------------------------------

    /** Sets the lifesteal base of what is dealt until {@link #end}; returns the one before, for {@code end}. */
    public static double begin(double base) {
        double[] current = CURRENT.get();
        double before = current[0];
        current[0] = base;
        return before;
    }

    public static void end(double before) {
        CURRENT.get()[0] = before;
    }

    // --- lifesteal ---------------------------------------------------------------------------------------------

    private static void lifesteal(LivingEntity target, DamageSource source, float baseDamage) {
        if (!(source.getEntity() instanceof Player player) || player == target || player.level().isClientSide()
                || target instanceof ArmorStand || source.is(DamageTypes.THORNS) || !player.isAlive()) {
            return;
        }
        double share = share(player);
        if (!(share > 0)) {
            return;
        }
        double base = CURRENT.get()[0];
        if (Double.isNaN(base)) {
            base = Math.min(baseDamage, Math.max(swingBase(player, player.getMainHandItem(), 1.0),
                    spellBase(player.getMainHandItem())));
        }
        float heal = (float) (base * share / 100.0);
        if (heal > 0 && player.getHealth() < player.getMaxHealth()) {
            player.heal(heal);
        }
    }

    /** Lifesteal share in %, fractions included. */
    public static double share(LivingEntity entity) {
        return real(entity, LIFESTEAL, 100) + real(entity, SPELL_VAMPIRE, 100) - 200;
    }

    /** Reflect share in %, fractions included. */
    public static double reflectShare(LivingEntity entity) {
        return real(entity, REFLECT, 100) - 100;
    }

    // --- bases -------------------------------------------------------------------------------------------------

    /** Swing base: (1 + the weapon's own attack damage) × {@code strength}. */
    public static double swingBase(Player player, ItemStack weapon, double strength) {
        double base = player.getAttributes().hasAttribute(Attributes.ATTACK_DAMAGE)
                ? player.getAttributeBaseValue(Attributes.ATTACK_DAMAGE) : 1.0;
        return (base + own(weapon, Attributes.ATTACK_DAMAGE)) * strength;
    }

    /** Strength of a swing: vanilla's charge factor × Better Combat's combo; {@code charge} from 0 to 1. */
    public static double swingStrength(Player player, float charge) {
        double strength = 0.2 + 0.8 * charge * charge;
        AttributeInstance damage = player.getAttribute(Attributes.ATTACK_DAMAGE);
        AttributeModifier combo = damage == null ? null : damage.getModifier(COMBO);
        if (combo != null && combo.operation() == AttributeModifier.Operation.ADD_MULTIPLIED_BASE) {
            strength *= Math.max(0, 1 + combo.amount());
        }
        return strength;
    }

    /** Arrow base: the weapon's own ranged damage × the draw (shot speed / 3, crossbows 1). */
    public static double arrowBase(ItemStack weapon, float velocity) {
        boolean crossbow = weapon.getItem() instanceof CrossbowItem;
        Holder<Attribute> ranged = holder(RANGED_DAMAGE);
        double damage = ranged == null ? 0 : own(weapon, ranged);
        if (!(damage > 0)) {
            damage = crossbow ? 7 : 6;
        }
        double draw = crossbow ? 1 : Math.max(0, Math.min(1, velocity / 3.0));
        return damage * draw;
    }

    /** The held weapon's own flat power of {@code school} (0 without one). */
    public static double spellBase(ItemStack weapon, @Nullable Holder<Attribute> school) {
        return school == null ? 0 : own(weapon, school);
    }

    /** The held weapon's largest flat spell power of any school. */
    private static double spellBase(ItemStack weapon) {
        ItemAttributeModifiers modifiers = defaults(weapon);
        double best = 0;
        for (ItemAttributeModifiers.Entry entry : modifiers.modifiers()) {
            if (hand(entry.slot()) && entry.modifier().operation() == AttributeModifier.Operation.ADD_VALUE
                    && entry.attribute().unwrapKey().map(k -> k.location().getNamespace().equals("spell_power"))
                    .orElse(false)) {
                best = Math.max(best, entry.modifier().amount());
            }
        }
        return best;
    }

    /** Sum of the item's default ADD_VALUE modifiers of {@code attribute} for the hand. */
    private static double own(ItemStack weapon, Holder<Attribute> attribute) {
        double sum = 0;
        for (ItemAttributeModifiers.Entry entry : defaults(weapon).modifiers()) {
            if (hand(entry.slot()) && entry.attribute().equals(attribute)
                    && entry.modifier().operation() == AttributeModifier.Operation.ADD_VALUE) {
                sum += entry.modifier().amount();
            }
        }
        return sum;
    }

    /** The item's own modifiers, as registered: without what Dungeon Difficulty, gems or commands put on the stack. */
    private static ItemAttributeModifiers defaults(ItemStack weapon) {
        if (weapon.isEmpty()) {
            return ItemAttributeModifiers.EMPTY;
        }
        ItemAttributeModifiers modifiers = weapon.getPrototype().get(DataComponents.ATTRIBUTE_MODIFIERS);
        return modifiers == null ? ItemAttributeModifiers.EMPTY : modifiers;
    }

    private static boolean hand(EquipmentSlotGroup slot) {
        return slot == EquipmentSlotGroup.MAINHAND || slot == EquipmentSlotGroup.HAND || slot == EquipmentSlotGroup.ANY;
    }

    // --- reflect -----------------------------------------------------------------------------------------------

    private static void reflect(LivingEntity victim, DamageSource source, float baseDamage) {
        if (REFLECTING.get() || source.is(DamageTypes.THORNS) || source.is(DamageTypeTags.BYPASSES_INVULNERABILITY)
                || !source.isDirect() || !(source.getEntity() instanceof LivingEntity attacker) || attacker == victim
                || victim.level().isClientSide()) {
            return;
        }
        double share = reflectShare(victim);
        if (!(share > 0)) {
            return;
        }
        float amount = (float) (baseDamage * share / 100.0);
        if (!(amount > 0)) {
            return;
        }
        REFLECTING.set(true);
        try {
            attacker.invulnerableTime = 0;
            attacker.hurt(victim.damageSources().thorns(victim), amount);
        } finally {
            REFLECTING.set(false);
        }
    }

    // --- mrpg_lib off ------------------------------------------------------------------------------------------

    private static void mrpgOff(ServerPlayer player) {
        for (ResourceLocation id : new ResourceLocation[]{LIFESTEAL, SPELL_VAMPIRE, REFLECT}) {
            Holder<Attribute> attribute = holder(id);
            AttributeInstance instance = attribute == null ? null : player.getAttribute(attribute);
            if (instance != null && !instance.hasModifier(MRPG_OFF)) {
                instance.addTransientModifier(new AttributeModifier(MRPG_OFF, -1,
                        AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL));
            }
        }
    }

    /** The attribute's value without {@link #MRPG_OFF}; {@code fallback} without the attribute. */
    static double real(LivingEntity entity, ResourceLocation id, double fallback) {
        Holder<Attribute> attribute = holder(id);
        AttributeInstance instance = attribute == null ? null : entity.getAttribute(attribute);
        if (instance == null) {
            return fallback;
        }
        if (!instance.hasModifier(MRPG_OFF)) {
            return instance.getValue();
        }
        double base = instance.getBaseValue();
        double multipliedBase = 0, total = 1;
        for (AttributeModifier modifier : instance.getModifiers()) {
            switch (modifier.operation()) {
                case ADD_VALUE -> base += modifier.amount();
                case ADD_MULTIPLIED_BASE -> multipliedBase += modifier.amount();
                case ADD_MULTIPLIED_TOTAL -> {
                    if (!modifier.id().equals(MRPG_OFF)) {
                        total *= 1 + modifier.amount();
                    }
                }
            }
        }
        double value = base * (1 + multipliedBase) * total;
        return attribute.value().sanitizeValue(value);
    }

    private static @Nullable Holder<Attribute> holder(ResourceLocation id) {
        return BuiltInRegistries.ATTRIBUTE.getHolder(id).orElse(null);
    }
}
