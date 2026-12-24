package net.ledok.eden_ld.combat;

import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.world.Hazards;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.tags.DamageTypeTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.Attributes;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayDeque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Damage trace (1.3.176, work order A2 step 1): for entities staff watch ({@code /eden damagetrace}), every hit they
 * take or deal is followed through the damage path and reported step by step: arriving amount, Eden's hazard rule,
 * shield, armor, Resistance and enchantments, Eden's damage reduction (with its cap and PvP share), the open-world PvP
 * multiplier, other mods after Eden, invulnerability frames, absorption and health. A chat line per hit (hover for the
 * steps) to each watcher, and a CSV row in {@code logs/eden_damage_trace.csv}. Read-only: it never changes a value.
 * <p>
 * Off (nothing watched), every hook is one map check.
 */
public final class HitTrace {

    /** The watcher id of the server console (and command blocks, RCON): its traces go to the server log. */
    public static final UUID CONSOLE = new UUID(0, 0);
    /** Watched entity → the staff watching it. */
    private static final Map<UUID, Set<UUID>> WATCHED = new ConcurrentHashMap<>();
    private static final ThreadLocal<ArrayDeque<Trace>> STACK = ThreadLocal.withInitial(ArrayDeque::new);
    private static final Path CSV = Path.of("logs", "eden_damage_trace.csv");
    private static final String CSV_HEADER = "time,target,target_type,type,attacker,attacker_type,direct_type,tick,"
            + "dimension,tags,raw,after_hazard,blocked,armor,toughness,armor_bypassed,armor_in,armor_out,resistance_level,"
            + "magic_out,dr_percent,dr_used_percent,dr_exempt,dr_out,pvp_multiplier,pvp_out,after_eden_hooks,"
            + "iframes_in,result,health_before,absorption_before,health_after,absorption_after,taken\n";
    private static final List<String> TAGS = List.of("minecraft:bypasses_armor", "minecraft:bypasses_shield",
            "minecraft:bypasses_effects", "minecraft:bypasses_resistance", "minecraft:bypasses_enchantments",
            "minecraft:bypasses_invulnerability", "minecraft:is_fire", "minecraft:is_projectile",
            "minecraft:is_explosion", "minecraft:is_fall", "spell_power:all", "c:is_magic");

    private HitTrace() {
    }

    // ------------------------------------------------------------------ watching

    /** Starts or stops {@code watcher} watching {@code target}; true when now watching. */
    public static boolean toggle(UUID watcher, UUID target) {
        Set<UUID> set = WATCHED.computeIfAbsent(target, uuid -> ConcurrentHashMap.newKeySet());
        if (set.remove(watcher)) {
            if (set.isEmpty()) {
                WATCHED.remove(target, set);
            }
            return false;
        }
        set.add(watcher);
        return true;
    }

    /** Stops everything {@code watcher} watches; how many entities that was. */
    public static int stop(UUID watcher) {
        int count = 0;
        for (Map.Entry<UUID, Set<UUID>> entry : WATCHED.entrySet()) {
            if (entry.getValue().remove(watcher)) {
                count++;
            }
            if (entry.getValue().isEmpty()) {
                WATCHED.remove(entry.getKey(), entry.getValue());
            }
        }
        return count;
    }

    private static boolean watched(LivingEntity target, DamageSource source) {
        if (WATCHED.isEmpty() || target.level().isClientSide()) {
            return false;
        }
        if (WATCHED.containsKey(target.getUUID())) {
            return true;
        }
        Entity attacker = source.getEntity();
        return attacker != null && WATCHED.containsKey(attacker.getUUID());
    }

    @Nullable
    private static Trace top(Object entity) {
        if (WATCHED.isEmpty()) {
            return null;
        }
        Trace trace = STACK.get().peek();
        return trace != null && trace.target == entity ? trace : null;
    }

    // ------------------------------------------------------------------ recording (from the mixins)

    /** {@code LivingEntity.hurt} HEAD, inside Eden's hazard rule: the amount arriving and after the rule. */
    public static void begin(LivingEntity target, DamageSource source, float raw, float afterHazard) {
        if (!watched(target, source)) {
            return;
        }
        ArrayDeque<Trace> stack = STACK.get();
        if (stack.size() > 16) {
            // A hurt that threw never reached RETURN: start clean.
            stack.clear();
        }
        Trace trace = new Trace(target, source);
        trace.raw = raw;
        trace.afterHazard = afterHazard;
        trace.tick = Hazards.tick();
        trace.healthBefore = target.getHealth();
        trace.absorptionBefore = target.getAbsorptionAmount();
        stack.push(trace);
    }

    public static void blocked(LivingEntity target, boolean blocked) {
        Trace trace = top(target);
        if (trace != null) {
            trace.blocked = blocked;
        }
    }

    public static void iframes(LivingEntity target, float amount) {
        Trace trace = top(target);
        if (trace != null) {
            trace.iframesIn = amount;
        }
    }

    public static void armorIn(LivingEntity target, float amount) {
        Trace trace = top(target);
        if (trace != null) {
            trace.armorIn = amount;
            trace.armor = DamageReduction.armorPoints(target);
            trace.toughness = target.getAttributes().hasAttribute(Attributes.ARMOR_TOUGHNESS)
                    ? target.getAttributeValue(Attributes.ARMOR_TOUGHNESS) : 0;
        }
    }

    public static void armorBypassed(LivingEntity target, boolean bypassed) {
        Trace trace = top(target);
        if (trace != null) {
            trace.armorBypassed = bypassed;
        }
    }

    public static void armorOut(LivingEntity target, float amount) {
        Trace trace = top(target);
        if (trace != null) {
            trace.armorOut = amount;
        }
    }

    public static void magicIn(LivingEntity target, float amount) {
        Trace trace = top(target);
        if (trace != null) {
            trace.magicIn = amount;
            MobEffectInstance resistance = target.getEffect(MobEffects.DAMAGE_RESISTANCE);
            trace.resistanceLevel = resistance == null ? 0 : resistance.getAmplifier() + 1;
        }
    }

    /** Eden's own magic-step hook: vanilla's result, after DR, after the PvP multiplier. */
    public static void eden(LivingEntity target, float vanilla, float afterDr, float afterPvp) {
        Trace trace = top(target);
        if (trace != null) {
            trace.magicOut = vanilla;
            trace.drOut = afterDr;
            trace.pvpOut = afterPvp;
        }
    }

    /** From {@link DamageReduction#apply}: the attribute, what was used after the cap and PvP share, or exempt. */
    static void dr(LivingEntity target, double percent, double used, boolean exempt) {
        Trace trace = top(target);
        if (trace != null) {
            trace.drPercent = percent;
            trace.drUsed = used;
            trace.drExempt = exempt;
        }
    }

    public static void magicFinal(LivingEntity target, float amount) {
        Trace trace = top(target);
        if (trace != null) {
            trace.afterEdenHooks = amount;
        }
    }

    /** {@code LivingEntity.hurt} RETURN: health now, and the report. */
    public static void end(LivingEntity target, boolean result) {
        if (WATCHED.isEmpty()) {
            return;
        }
        ArrayDeque<Trace> stack = STACK.get();
        Trace trace = stack.peek();
        if (trace == null || trace.target != target) {
            return;
        }
        stack.pop();
        trace.result = result;
        trace.healthAfter = target.getHealth();
        trace.absorptionAfter = target.getAbsorptionAmount();
        try {
            report(trace);
        } catch (RuntimeException e) {
            EdenLD.LOGGER.warn("[DamageTrace] Couldn't report a hit.", e);
        }
    }

    // ------------------------------------------------------------------ the report

    private static final class Trace {
        final LivingEntity target;
        final DamageSource source;
        float raw;
        float afterHazard;
        @Nullable String tick;
        @Nullable Boolean blocked;
        float iframesIn = Float.NaN;
        float armorIn = Float.NaN;
        float armorOut = Float.NaN;
        double armor;
        double toughness;
        @Nullable Boolean armorBypassed;
        float magicIn = Float.NaN;
        int resistanceLevel;
        float magicOut = Float.NaN;
        double drPercent = Double.NaN;
        double drUsed = Double.NaN;
        boolean drExempt;
        float drOut = Float.NaN;
        float pvpOut = Float.NaN;
        float afterEdenHooks = Float.NaN;
        boolean result;
        float healthBefore;
        float absorptionBefore;
        float healthAfter;
        float absorptionAfter;

        Trace(LivingEntity target, DamageSource source) {
            this.target = target;
            this.source = source;
        }

        float taken() {
            return healthBefore + absorptionBefore - healthAfter - absorptionAfter;
        }
    }

    private static void report(Trace t) {
        MinecraftServer server = t.target.getServer();
        if (server == null) {
            return;
        }
        Set<UUID> watchers = new java.util.HashSet<>();
        Set<UUID> forTarget = WATCHED.get(t.target.getUUID());
        if (forTarget != null) {
            watchers.addAll(forTarget);
        }
        Entity attacker = t.source.getEntity();
        Set<UUID> forAttacker = attacker == null ? null : WATCHED.get(attacker.getUUID());
        if (forAttacker != null) {
            watchers.addAll(forAttacker);
        }
        String type = typeId(t.source);
        Component line = Component.literal("[Hit] ").withStyle(ChatFormatting.DARK_AQUA)
                .append(Component.literal(num(t.raw) + " → " + num(t.taken())).withStyle(ChatFormatting.WHITE))
                .append(Component.literal(" · " + shortType(type) + " · " + name(attacker) + " → "
                        + t.target.getName().getString() + (t.result ? "" : " (no damage)")).withStyle(ChatFormatting.GRAY))
                .withStyle(style -> style.withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, steps(t, type))));
        for (UUID uuid : watchers) {
            if (CONSOLE.equals(uuid)) {
                EdenLD.LOGGER.info("[DamageTrace] {}\n{}", line.getString(), steps(t, type).getString().trim());
                continue;
            }
            ServerPlayer watcher = server.getPlayerList().getPlayer(uuid);
            if (watcher != null) {
                watcher.sendSystemMessage(line);
            }
        }
        csv(t, type);
    }

    private static Component steps(Trace t, String type) {
        MutableComponent text = Component.empty();
        Entity attacker = t.source.getEntity();
        Entity direct = t.source.getDirectEntity();
        line(text, "Type: " + type, ChatFormatting.YELLOW);
        line(text, "Attacker: " + name(attacker) + (direct != null && direct != attacker ? " · direct: " + typeName(direct) : "")
                + (t.tick != null ? " · tick: " + t.tick : ""), ChatFormatting.GRAY);
        line(text, "Tags: " + String.join(", ", tags(t.source)), ChatFormatting.DARK_GRAY);
        line(text, "1. Arriving " + num(t.raw) + (t.afterHazard != t.raw ? " → Eden hazard rule " + num(t.afterHazard) : ""),
                ChatFormatting.WHITE);
        line(text, "2. Shield: " + (t.blocked == null ? "not checked" : t.blocked ? "BLOCKED" : "not blocked"),
                ChatFormatting.WHITE);
        if (!Float.isNaN(t.iframesIn) && Math.abs(t.iframesIn - t.afterHazard) > 0.001f) {
            line(text, "   Invulnerability frames: only " + num(t.iframesIn) + " over the last hit counts",
                    ChatFormatting.GOLD);
        }
        if (Float.isNaN(t.armorIn)) {
            line(text, "3. Armor: not reached" + (t.result ? "" : " (hit ignored before armor)"), ChatFormatting.WHITE);
        } else {
            String armor = "3. Armor " + num((float) t.armor) + (t.toughness > 0 ? " (toughness " + num((float) t.toughness) + ")" : "");
            // A type that normally skips armor but met it here: a spell (spells_meet_armor) or a hazard rule with
            // "armor": true (falls).
            boolean metArmor = Boolean.FALSE.equals(t.armorBypassed) && t.source.is(DamageTypeTags.BYPASSES_ARMOR);
            String why = !metArmor ? "" : t.source.is(SpellArmor.SPELLS) ? " (spell meets armor)" : " (hazard rule: armor counts)";
            line(text, armor + (Boolean.TRUE.equals(t.armorBypassed) ? ": skipped (bypasses armor) "
                    : why + ": ")
                    + num(t.armorIn) + " → " + num(t.armorOut) + pct(t.armorIn, t.armorOut), ChatFormatting.WHITE);
        }
        if (!Float.isNaN(t.magicIn)) {
            line(text, "4. Resistance " + (t.resistanceLevel > 0 ? "level " + t.resistanceLevel : "none")
                    + " + enchantments: " + num(t.magicIn) + " → " + num(t.magicOut) + pct(t.magicIn, t.magicOut),
                    ChatFormatting.WHITE);
            if (Double.isNaN(t.drPercent)) {
                line(text, "5. Eden DR: none (no attribute or nothing to reduce)", ChatFormatting.WHITE);
            } else if (t.drExempt) {
                line(text, "5. Eden DR " + num((float) t.drPercent) + "%: exempt for this hit", ChatFormatting.WHITE);
            } else {
                line(text, "5. Eden DR " + num((float) t.drPercent) + "% (used " + num((float) t.drUsed) + "% after cap"
                        + " and PvP share; shared limit included): " + num(t.magicOut) + " → " + num(t.drOut), ChatFormatting.WHITE);
            }
            line(text, "6. Open-world PvP: " + (Math.abs(t.pvpOut - t.drOut) > 0.001f
                    ? num(t.drOut) + " → " + num(t.pvpOut) : "no change"), ChatFormatting.WHITE);
            if (!Float.isNaN(t.afterEdenHooks) && !Float.isNaN(t.pvpOut) && Math.abs(t.afterEdenHooks - t.pvpOut) > 0.001f) {
                line(text, "7. Other mods after Eden: " + num(t.pvpOut) + " → " + num(t.afterEdenHooks), ChatFormatting.GOLD);
            }
        }
        if (!Float.isNaN(t.armorOut) && !Float.isNaN(t.magicIn) && Math.abs(t.armorOut - t.magicIn) > 0.001f) {
            line(text, "   Other mods between armor and effects: " + num(t.armorOut) + " → " + num(t.magicIn),
                    ChatFormatting.GOLD);
        }
        line(text, "8. Absorption " + num(t.absorptionBefore) + " → " + num(t.absorptionAfter) + ", health "
                + num(t.healthBefore) + " → " + num(t.healthAfter), ChatFormatting.WHITE);
        text.append(Component.literal("Taken: " + num(t.taken()) + (t.raw > 0 ? " (" + pctOf(t.taken(), t.raw) + " of "
                + num(t.raw) + ")" : "")).withStyle(ChatFormatting.AQUA));
        return text;
    }

    private static void line(MutableComponent text, String line, ChatFormatting color) {
        text.append(Component.literal(line + "\n").withStyle(color));
    }

    private static List<String> tags(DamageSource source) {
        List<String> found = new java.util.ArrayList<>();
        for (String id : TAGS) {
            ResourceLocation location = ResourceLocation.tryParse(id);
            if (location != null && source.is(TagKey.create(Registries.DAMAGE_TYPE, location))) {
                found.add(id.startsWith("minecraft:") ? id.substring(10) : id);
            }
        }
        if (found.isEmpty()) {
            found.add("none of the checked ones");
        }
        return found;
    }

    private static void csv(Trace t, String type) {
        Entity attacker = t.source.getEntity();
        Entity direct = t.source.getDirectEntity();
        String row = String.join(",", java.time.Instant.now().toString(), csvText(t.target.getName().getString()),
                typeName(t.target), type, csvText(name(attacker)), attacker == null ? "" : typeName(attacker),
                direct == null ? "" : typeName(direct), t.tick == null ? "" : t.tick,
                t.target.level().dimension().location().toString(), csvText(String.join(" ", tags(t.source))),
                num(t.raw), num(t.afterHazard), String.valueOf(t.blocked), num((float) t.armor), num((float) t.toughness),
                String.valueOf(t.armorBypassed), num(t.armorIn), num(t.armorOut), String.valueOf(t.resistanceLevel),
                num(t.magicOut), num((float) t.drPercent), num((float) t.drUsed), String.valueOf(t.drExempt), num(t.drOut),
                t.drOut > 0 && !Float.isNaN(t.pvpOut) ? num(t.pvpOut / t.drOut) : "", num(t.pvpOut),
                num(t.afterEdenHooks), num(t.iframesIn), String.valueOf(t.result), num(t.healthBefore),
                num(t.absorptionBefore), num(t.healthAfter), num(t.absorptionAfter), num(t.taken())) + "\n";
        try {
            boolean fresh = !Files.exists(CSV);
            Files.createDirectories(CSV.getParent());
            Files.writeString(CSV, fresh ? CSV_HEADER + row : row, StandardCharsets.UTF_8, StandardOpenOption.CREATE,
                    StandardOpenOption.APPEND);
        } catch (Exception e) {
            EdenLD.LOGGER.warn("[DamageTrace] Couldn't write {}.", CSV, e);
        }
    }

    private static String csvText(String text) {
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }

    private static String typeId(DamageSource source) {
        return source.typeHolder().unwrapKey().map(key -> key.location().toString()).orElse(source.getMsgId());
    }

    private static String shortType(String type) {
        return type.startsWith("minecraft:") ? type.substring(10) : type;
    }

    private static String name(@Nullable Entity entity) {
        return entity == null ? "none" : entity.getName().getString();
    }

    private static String typeName(Entity entity) {
        return net.minecraft.core.registries.BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType()).toString();
    }

    private static String num(float value) {
        if (Float.isNaN(value)) {
            return "";
        }
        return String.format(Locale.ROOT, "%.2f", value);
    }

    private static String pct(float in, float out) {
        return in > 0 ? " (−" + pctOf(in - out, in) + ")" : "";
    }

    private static String pctOf(float part, float whole) {
        return String.format(Locale.ROOT, "%.1f%%", whole == 0 ? 0 : part * 100f / whole);
    }
}
