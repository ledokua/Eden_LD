package net.ledok.eden_ld.combat;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.config.EdenConfig;
import net.minecraft.core.Holder;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attribute;
import net.minecraft.world.entity.ai.attributes.AttributeInstance;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.RangedAttribute;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Stamina for Combat Roll ({@code Balance/COMBAT-REWORK.md} section 6): a roll costs stamina instead of a charge. A player
 * can roll while stamina is above 0. Every roll pauses regen briefly. With {@code stamina_exhaustion_lock} (off since the
 * Prisms stats work) a roll that takes it to 0 also exhausts them (no rolls, no regen) for the exhaustion delay. The server keeps the real value ({@link StaminaRolls} checks each roll) and
 * sends it to the player's client, which predicts between updates so rolls stay instant.
 *
 * <p>The worn armor decides the dodge type: pieces in {@code falleneden:armor_roll/heavy} count 3, {@code /medium} 2,
 * anything else (and an empty slot) 1; 4–6 is fast, 7–9 medium, 10–12 heavy. The type's numbers ({@code combat.json}
 * {@code roll_types}) are added to the four stamina attributes and Combat Roll's distance as modifiers.
 */
public final class Stamina {

    public static Holder<Attribute> MAX_STAMINA;
    public static Holder<Attribute> STAMINA_REGEN;
    public static Holder<Attribute> ROLL_COST;
    public static Holder<Attribute> EXHAUSTION_DELAY;
    /** Multiplies the armor weight that picks the dodge type (1.3.168): ×0 always gives the fast roll. */
    public static Holder<Attribute> ROLL_WEIGHT;

    private static final TagKey<Item> HEAVY = TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath("falleneden", "armor_roll/heavy"));
    private static final TagKey<Item> MEDIUM = TagKey.create(Registries.ITEM, ResourceLocation.fromNamespaceAndPath("falleneden", "armor_roll/medium"));
    private static final ResourceLocation TYPE_MODIFIER = ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, "roll_type");
    private static final EquipmentSlot[] ARMOR = {EquipmentSlot.HEAD, EquipmentSlot.CHEST, EquipmentSlot.LEGS, EquipmentSlot.FEET};
    /** Combat Roll's attributes (their base values: 1 roll, recharge 20). */
    private static final ResourceLocation ROLL_COUNT = ResourceLocation.fromNamespaceAndPath("combat_roll", "count");
    private static final ResourceLocation ROLL_RECHARGE = ResourceLocation.fromNamespaceAndPath("combat_roll", "recharge");
    private static final ResourceLocation ROLL_DISTANCE = ResourceLocation.fromNamespaceAndPath("combat_roll", "distance");

    private static final Map<UUID, State> STATES = new HashMap<>();

    public enum DodgeType { FAST, MEDIUM, HEAVY }

    /** Ticks a roll may come early against the dodge type's gap (the client's tick counter isn't the server's). */
    private static final int GAP_SLACK_TICKS = 2;

    private static final class State {
        double value = -1;
        long exhaustedUntil;
        long regenAfter;
        long lastRoll = Long.MIN_VALUE / 2;
        DodgeType type;
        double sentValue = -2;
        boolean sentExhausted;
        int sinceSync;
    }

    private Stamina() {
    }

    /** From vanilla's {@code Attributes} static init, like {@link DamageReduction#register}. */
    public static void registerAttributes() {
        if (MAX_STAMINA != null) {
            return;
        }
        MAX_STAMINA = attribute("max_stamina", 100, 0, 1000);
        STAMINA_REGEN = attribute("stamina_regen", 30, 0, 1000);
        ROLL_COST = attribute("roll_cost", 25, 1, 1000);
        EXHAUSTION_DELAY = attribute("exhaustion_delay", 2, 0, 60);
        ROLL_WEIGHT = attribute("roll_weight", 1, 0, 10);
    }

    private static Holder<Attribute> attribute(String name, double base, double min, double max) {
        return Registry.registerForHolder(BuiltInRegistries.ATTRIBUTE, ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, name),
                new RangedAttribute("attribute.name.eden_ld." + name, base, min, max).setSyncable(true));
    }

    public static boolean enabled() {
        return EdenLD.CONFIG.combat.stamina_enabled && FabricLoader.getInstance().isModLoaded("combat_roll");
    }

    public static void initialize() {
        PayloadTypeRegistry.playS2C().register(Sync.TYPE, Sync.CODEC);
        PayloadTypeRegistry.playS2C().register(Tuning.TYPE, Tuning.CODEC);
        if (!FabricLoader.getInstance().isModLoaded("combat_roll")) {
            return;
        }
        // The dodge types' gap and push curve go to the client (1.3.166), which rolls on its own: on join and /reload
        // (the reload send is Hazards' listener, after combat.json is read again: audit M-11, see combatReloaded).
        net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents.JOIN.register((handler, sender, server) ->
                net.ledok.eden_ld.util.OnServerThread.later(server, () -> sendTuning(handler.getPlayer())));
        StaminaRolls.register();
        ServerTickEvents.END_SERVER_TICK.register(Stamina::tick);
        // Review finding 60: the respawned player is a new entity whose attributes only copied base values, while the
        // state still remembers the type the dead one had; forget it so the next tick puts the modifiers back.
        net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> {
            State state = STATES.get(newPlayer.getUUID());
            if (state != null) {
                state.type = null;
            }
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                net.ledok.eden_ld.util.OnServerThread.run(server, () -> STATES.remove(handler.player.getUUID())));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> STATES.clear());
    }

    // ---------------------------------------------------------------- numbers

    /** Max stamina, with each extra Combat Roll charge (jewelry, relics) worth one more roll. */
    public static double max(Player player) {
        return player.getAttributeValue(MAX_STAMINA) + Math.max(0, value(player, ROLL_COUNT, 1) - 1) * cost(player);
    }

    /** Regen per second, scaled by Combat Roll's recharge speed (base 20). */
    public static double regen(Player player) {
        return player.getAttributeValue(STAMINA_REGEN) * value(player, ROLL_RECHARGE, 20) / 20.0;
    }

    public static double cost(Player player) {
        return player.getAttributeValue(ROLL_COST);
    }

    /** Ticks a roll to 0 stamina locks rolls and regen; 0 unless {@code stamina_exhaustion_lock} is on. */
    public static int exhaustionTicks(Player player) {
        if (!EdenLD.CONFIG.combat.stamina_exhaustion_lock) {
            return 0;
        }
        return (int) Math.round(player.getAttributeValue(EXHAUSTION_DELAY) * 20);
    }

    private static double value(Player player, ResourceLocation id, double fallback) {
        return BuiltInRegistries.ATTRIBUTE.getHolder(id)
                .map(holder -> player.getAttributes().hasAttribute(holder) ? player.getAttributeValue(holder) : fallback)
                .orElse(fallback);
    }

    public static DodgeType type(Player player) {
        int weight = 0;
        for (EquipmentSlot slot : ARMOR) {
            ItemStack stack = player.getItemBySlot(slot);
            weight += stack.is(HEAVY) ? 3 : stack.is(MEDIUM) ? 2 : 1;
        }
        return typeFor(weight, weightMultiplier(player));
    }

    /** The dodge type for an armor weight (4–12) times {@code eden_ld:roll_weight}: 10+ heavy, 7–9 medium, else fast. */
    public static DodgeType typeFor(int armorWeight, double multiplier) {
        long weight = Math.round(armorWeight * multiplier);
        return weight >= 10 ? DodgeType.HEAVY : weight >= 7 ? DodgeType.MEDIUM : DodgeType.FAST;
    }

    /** The player's {@code eden_ld:roll_weight} (1 without it); synced, so the client picks the same type. */
    private static double weightMultiplier(Player player) {
        if (ROLL_WEIGHT == null) {
            return 1;
        }
        net.minecraft.world.entity.ai.attributes.AttributeInstance instance = player.getAttribute(ROLL_WEIGHT);
        return instance == null ? 1 : instance.getValue();
    }

    public static EdenConfig.Combat.RollType numbers(DodgeType type) {
        EdenConfig.Combat config = EdenLD.CONFIG.combat;
        return switch (type) {
            case FAST -> config.roll_fast;
            case MEDIUM -> config.roll_medium;
            case HEAVY -> config.roll_heavy;
        };
    }

    // ---------------------------------------------------------------- server

    private static void tick(MinecraftServer server) {
        if (!enabled()) {
            return;
        }
        long now = server.getTickCount();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            State state = STATES.computeIfAbsent(player.getUUID(), id -> new State());
            if (state.type == null || now % 10 == 0) {
                applyType(player, state);
            }
            double max = max(player);
            if (state.value < 0) {
                state.value = max;
            }
            if (now >= state.exhaustedUntil && now >= state.regenAfter && state.value < max) {
                state.value = Math.min(max, state.value + regen(player) / 20.0);
            }
            state.value = Math.min(state.value, max);
            sync(player, state, now, false);
        }
    }

    /**
     * Puts the dodge type's modifiers on the player when the type changed, or when the live modifiers no longer match its
     * numbers (review finding 60: a respawned player lost them although the type stayed the same; a combat.json reload
     * changed the numbers).
     */
    private static void applyType(ServerPlayer player, State state) {
        DodgeType type = type(player);
        EdenConfig.Combat.RollType numbers = numbers(type);
        if (type == state.type && applied(player, numbers)) {
            return;
        }
        state.type = type;
        modify(player, ROLL_COST, numbers.cost);
        modify(player, STAMINA_REGEN, numbers.regen);
        modify(player, EXHAUSTION_DELAY, numbers.exhaustion_delay);
        BuiltInRegistries.ATTRIBUTE.getHolder(ROLL_DISTANCE).ifPresent(distance -> modify(player, distance, numbers.distance));
    }

    /** Whether the player's live modifiers are the ones {@code numbers} asks for. */
    private static boolean applied(Player player, EdenConfig.Combat.RollType numbers) {
        return applied(player, ROLL_COST, numbers.cost)
                && applied(player, STAMINA_REGEN, numbers.regen)
                && applied(player, EXHAUSTION_DELAY, numbers.exhaustion_delay)
                && BuiltInRegistries.ATTRIBUTE.getHolder(ROLL_DISTANCE)
                        .map(distance -> applied(player, distance, numbers.distance)).orElse(true);
    }

    private static boolean applied(Player player, Holder<Attribute> attribute, double amount) {
        AttributeInstance instance = player.getAttribute(attribute);
        if (instance == null) {
            return true;
        }
        AttributeModifier modifier = instance.getModifier(TYPE_MODIFIER);
        return amount == 0 ? modifier == null : modifier != null && modifier.amount() == amount;
    }

    private static void modify(Player player, Holder<Attribute> attribute, double amount) {
        AttributeInstance instance = player.getAttribute(attribute);
        if (instance == null) {
            return;
        }
        if (amount == 0) {
            instance.removeModifier(TYPE_MODIFIER);
        } else {
            instance.addOrUpdateTransientModifier(new AttributeModifier(TYPE_MODIFIER, amount, AttributeModifier.Operation.ADD_VALUE));
        }
    }

    /**
     * A roll {@code player} started (Combat Roll's server event): pays its stamina and returns the invulnerability ticks
     * it gets, or 0 when the server's stamina refuses it (exhausted, empty, or too soon after the last one).
     */
    static int roll(ServerPlayer player) {
        long now = player.server.getTickCount();
        State state = STATES.computeIfAbsent(player.getUUID(), id -> new State());
        if (state.type == null) {
            applyType(player, state);
        }
        if (state.value < 0) {
            state.value = max(player);
        }
        EdenConfig.Combat config = EdenLD.CONFIG.combat;
        // Slack for the client's timing: it measures the gap on its own tick counter, so a laggy roll arrives late or
        // bunched; one tick refused rolls the client had already made (audit L-23: two ticks).
        if (state.value <= 0 || now < state.exhaustedUntil
                || now - state.lastRoll < numbers(state.type).gap(config.roll_gap_ticks) - GAP_SLACK_TICKS) {
            sync(player, state, now, true);
            return 0;
        }
        state.value -= cost(player);
        state.lastRoll = now;
        state.regenAfter = now + config.stamina_regen_pause_ticks;
        if (state.value <= 0) {
            state.value = 0;
            state.exhaustedUntil = now + exhaustionTicks(player);
        }
        sync(player, state, now, true);
        return numbers(state.type).invulnerable_ticks;
    }

    /** Sends the player's stamina when it changed: at once for rolls and exhaustion, else every 4 ticks. */
    private static void sync(ServerPlayer player, State state, long now, boolean force) {
        boolean exhausted = now < state.exhaustedUntil;
        state.sinceSync++;
        boolean changed = Math.abs(state.value - state.sentValue) > 0.01 || exhausted != state.sentExhausted;
        if (!force && !(changed && (state.sinceSync >= 4 || exhausted != state.sentExhausted))) {
            return;
        }
        if (!ServerPlayNetworking.canSend(player, Sync.TYPE)) {
            return;
        }
        state.sentValue = state.value;
        state.sentExhausted = exhausted;
        state.sinceSync = 0;
        ServerPlayNetworking.send(player, new Sync((float) state.value, (int) Math.max(0, state.exhaustedUntil - now),
                (int) Math.max(0, state.regenAfter - now)));
    }

    /** S2C: the player's stamina, ticks of exhaustion left and ticks before regen resumes. */
    public record Sync(float value, int exhaustedTicks, int pauseTicks) implements CustomPacketPayload {
        public static final Type<Sync> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, "stamina"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Sync> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeFloat(p.value);
                    buf.writeVarInt(p.exhaustedTicks);
                    buf.writeVarInt(p.pauseTicks);
                },
                buf -> new Sync(buf.readFloat(), buf.readVarInt(), buf.readVarInt()));

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /**
     * {@code combat.json} was read again ({@code /reload}, {@code Hazards}' reload listener): everyone gets the new
     * tuning. Audit M-11: this used to be Stamina's own listener, which Fabric ran before Hazards' (registration order),
     * so clients got the old gap and push values.
     */
    public static void combatReloaded(net.minecraft.server.MinecraftServer server) {
        if (FabricLoader.getInstance().isModLoaded("combat_roll")) {
            server.getPlayerList().getPlayers().forEach(Stamina::sendTuning);
        }
    }

    /** Sends the dodge types' tuning to a client that knows it (1.3.166). */
    public static void sendTuning(ServerPlayer player) {
        if (!net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.canSend(player, Tuning.TYPE)) {
            return;
        }
        EdenConfig.Combat config = EdenLD.CONFIG.combat;
        java.util.List<Tuning.Entry> entries = new java.util.ArrayList<>();
        for (DodgeType type : DodgeType.values()) {
            EdenConfig.Combat.RollType numbers = numbers(type);
            entries.add(new Tuning.Entry(numbers.gap(config.roll_gap_ticks), Math.max(1, numbers.push_ticks),
                    (float) numbers.push_decay));
        }
        net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking.send(player, new Tuning(entries));
    }

    /**
     * The dodge types' gap and push curve as the server has them (1.3.166), in {@link DodgeType} order: the client checks
     * the gap and spreads Combat Roll's push with them. An older server never sends it (one push, the client's gap).
     */
    public record Tuning(java.util.List<Entry> entries) implements CustomPacketPayload {
        public record Entry(int gapTicks, int pushTicks, float pushDecay) {
        }

        /** More than the dodge types will ever be; a longer list is refused. */
        private static final int MAX_ENTRIES = 16;

        public static final Type<Tuning> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, "roll_tuning"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Tuning> CODEC = StreamCodec.of(
                (buf, p) -> {
                    buf.writeVarInt(p.entries.size());
                    for (Entry e : p.entries) {
                        buf.writeVarInt(e.gapTicks);
                        buf.writeVarInt(e.pushTicks);
                        buf.writeFloat(e.pushDecay);
                    }
                },
                buf -> {
                    int count = buf.readVarInt();
                    // Audit L-23: one entry per dodge type; a count off the wire must not size the list unchecked.
                    if (count < 0 || count > MAX_ENTRIES) {
                        throw new io.netty.handler.codec.DecoderException("Bad roll tuning length " + count);
                    }
                    java.util.List<Entry> entries = new java.util.ArrayList<>(count);
                    for (int i = 0; i < count; i++) {
                        entries.add(new Entry(buf.readVarInt(), buf.readVarInt(), buf.readFloat()));
                    }
                    return new Tuning(entries);
                });

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }
}
