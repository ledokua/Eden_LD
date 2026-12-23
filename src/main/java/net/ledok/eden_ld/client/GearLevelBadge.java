package net.ledok.eden_ld.client;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import net.fabricmc.loader.api.FabricLoader;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.salvage.PowerLevels;
import net.minecraft.core.component.DataComponents;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.Style;
import net.minecraft.network.chat.TextColor;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

/**
 * Report #18 (Kamtoru; LeDok 2026-11-27): loot gear shows its Dungeon Difficulty power level ({@link PowerLevels}, the
 * {@code dd.rsf} in its custom_data) as a small "Lv. N" in the bottom-left corner of its icon, in its gear tier's color:
 * the pack's loot tier tags {@code falleneden:gear/<weapons|armor|jewelry|relics>/tier_0..5} (synced to clients), in the
 * palette of the Eden gear-tier page ({@link #TIER_COLORS}). Gear in no tier tag takes its name's color (a custom
 * name's own, its first visible part's when it has parts, else its rarity's), as the tooltip shows it. Only in
 * container screens (drawn from the slot rendering, {@code ContainerSlotLevelBadgeMixin}); crafted and vanilla items
 * (no level) get none. On by default; Settings → Appearance turns it off. A display preference of this computer, kept
 * in {@code config/eden_ld/client.json}.
 * <p>
 * Per drawn stack: one custom_data lookup (no copy), a cached label and a cached tier per item (the tags are read
 * once per item and again after the client's tags reload, {@link #clearTiers}) — nothing allocated per frame, but for
 * untiered gear whose name has parts: its name is walked up to its first visible part (a few small Optionals).
 */
public final class GearLevelBadge {

    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve(EdenLD.MOD_ID).resolve("client.json");
    private static final String KEY = "gear_level_badge";
    private static final float SCALE = 0.5f;
    /** Over the item (flat items at +150, block models reach about +158), under the count and bar (+200). */
    private static final float Z = 180;
    /**
     * Tier 0–5 colors: the gear-tier page's palette ({@code Loot/tier_page}: --t0 … --t5) mixed 30% toward white, so the
     * small badge stays readable on vanilla's light-gray slots (same hues), drawn with the usual text shadow. Weapons
     * and armor have no tier 4; jewelry and relics stop at 4.
     */
    private static final int[] TIER_COLORS = {0xB8BCC3, 0xB0BFCE, 0x76D4DB, 0xD6AEC9, 0xC2ACF0, 0xF4BE82};
    private static final String[] FAMILIES = {"weapons", "armor", "jewelry", "relics"};
    /** {@code falleneden:gear/<family>/tier_<n>}, by tier then family. */
    private static final java.util.List<java.util.List<net.minecraft.tags.TagKey<net.minecraft.world.item.Item>>> TIER_TAGS =
            tierTags();
    /** Item → its tier (0–5), or {@link #NO_TIER}; filled as items are drawn, emptied when tags reload. */
    private static final it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap<net.minecraft.world.item.Item> TIERS =
            new it.unimi.dsi.fastutil.objects.Reference2IntOpenHashMap<>();
    private static final int NO_TIER = -1;
    private static final int UNKNOWN = Integer.MIN_VALUE;

    static {
        TIERS.defaultReturnValue(UNKNOWN);
    }

    /** The short level word before the number ("Lv.", «Рів.»), in the game's language. */
    private static final String WORD_KEY = "gui.eden_ld.gear_level_badge";
    /** The widest a label may be at {@link #SCALE}: the 16 px slot (in unscaled font pixels). */
    private static final int MAX_WIDTH = (int) (16 / SCALE);
    /** "Lv. N" by level and its draw scale, made once per level (again when the game's language changes). */
    private static final String[] LABELS = new String[1000];
    private static final float[] LABEL_SCALES = new float[1000];
    /** The language the labels were made in. */
    private static String labelsLanguage;

    private static boolean loaded;
    private static boolean enabled = true;

    private GearLevelBadge() {
    }

    /**
     * Draws the badge for {@code stack} in the 16×16 slot at x, y (nothing without a level, or switched off).
     * <p>
     * Keep this name and signature: Economy_LD 1.0.13 calls it by name through reflection (shop and auction, suggestion
     * #75, 2026-12-23), which also works with Eden 1.3.134+. It doesn't flush: callers outside container screens call
     * {@code graphics.flush()}. {@link net.ledok.eden_ld.api.client.EdenGearLevelBadgeApi} wraps it for other mods.
     */
    public static void draw(GuiGraphics graphics, Font font, ItemStack stack, int x, int y) {
        // A stack shows its count in the same corner row: gear doesn't stack, so a stack gets no badge.
        if (stack.isEmpty() || stack.getCount() > 1 || !enabled()) {
            return;
        }
        CustomData data = stack.get(DataComponents.CUSTOM_DATA);
        if (data == null) {
            return;
        }
        @SuppressWarnings("deprecation")
        int level = PowerLevels.of(data.getUnsafe());
        // No level (-1, crafted gear) or level 0: nothing to show.
        if (level <= 0) {
            return;
        }
        String label;
        float scale;
        if (level < LABELS.length) {
            checkLanguage();
            if (LABELS[level] == null) {
                LABELS[level] = label(level);
                LABEL_SCALES[level] = scaleFor(font, LABELS[level]);
            }
            label = LABELS[level];
            scale = LABEL_SCALES[level];
        } else {
            label = label(level);
            scale = scaleFor(font, label);
        }
        // Above the durability bar when it shows, else on the slot's bottom edge (text 8 px tall with its shadow).
        float bottom = y + (stack.isBarVisible() ? 13 : 16);
        graphics.pose().pushPose();
        graphics.pose().translate(x, bottom - 8 * scale, Z);
        graphics.pose().scale(scale, scale, 1);
        // Into the screen's batch without GuiGraphics.drawString's flush: that flush ended the text batch once per
        // gear slot (one extra draw call each; container screens are unmanaged). The next slot's item flush, or this
        // slot's own decorations, ends it instead, so the badges keep their per-slot order and add no draw call. Not
        // collected and drawn after the slot loop: a flush turns the depth test off, so late badges would paint over
        // other slots' counts and the dragged item (features review finding 21).
        font.drawInBatch(label, 0, 0, color(stack), true, graphics.pose().last().pose(), graphics.bufferSource(),
                Font.DisplayMode.NORMAL, 0, 0xF000F0);
        graphics.pose().popPose();
    }

    /** The gear tier's color; without a tier tag, the color its name shows in. */
    private static int color(ItemStack stack) {
        int tier = tier(stack.getItem());
        return tier >= 0 && tier < TIER_COLORS.length ? 0xFF000000 | TIER_COLORS[tier] : nameColor(stack);
    }

    /** The item's tier from the pack's tags, read once per item (until the tags reload). */
    private static int tier(net.minecraft.world.item.Item item) {
        int tier = TIERS.getInt(item);
        if (tier != UNKNOWN) {
            return tier;
        }
        tier = NO_TIER;
        @SuppressWarnings("deprecation")
        net.minecraft.core.Holder<net.minecraft.world.item.Item> holder = item.builtInRegistryHolder();
        find:
        for (int t = 0; t < TIER_TAGS.size(); t++) {
            for (net.minecraft.tags.TagKey<net.minecraft.world.item.Item> tag : TIER_TAGS.get(t)) {
                if (holder.is(tag)) {
                    tier = t;
                    break find;
                }
            }
        }
        TIERS.put(item, tier);
        return tier;
    }

    /** The client's tags were (re)loaded — a join, or the server's /reload: tiers are read again. */
    public static void clearTiers() {
        TIERS.clear();
    }

    private static java.util.List<java.util.List<net.minecraft.tags.TagKey<net.minecraft.world.item.Item>>> tierTags() {
        java.util.List<java.util.List<net.minecraft.tags.TagKey<net.minecraft.world.item.Item>>> tiers = new java.util.ArrayList<>();
        for (int t = 0; t < TIER_COLORS.length; t++) {
            java.util.List<net.minecraft.tags.TagKey<net.minecraft.world.item.Item>> tags = new java.util.ArrayList<>();
            for (String family : FAMILIES) {
                tags.add(net.minecraft.tags.TagKey.create(net.minecraft.core.registries.Registries.ITEM,
                        net.minecraft.resources.ResourceLocation.fromNamespaceAndPath("falleneden", "gear/" + family + "/tier_" + t)));
            }
            tiers.add(java.util.List.copyOf(tags));
        }
        return java.util.List.copyOf(tiers);
    }

    /** The color the item's name shows in: a custom (or item) name's own color, else its rarity's; never too dark. */
    private static int nameColor(ItemStack stack) {
        Component name = stack.get(DataComponents.CUSTOM_NAME);
        if (name == null) {
            name = stack.get(DataComponents.ITEM_NAME);
        }
        TextColor custom = name == null ? null
                : name.getSiblings().isEmpty() ? name.getStyle().getColor() : shownColor(name);
        int color;
        if (custom != null) {
            color = custom.getValue();
        } else {
            Integer rarity = stack.getRarity().color().getColor();
            color = rarity != null ? rarity : 0xFFFFFF;
        }
        int r = (color >> 16) & 0xFF, g = (color >> 8) & 0xFF, b = color & 0xFF;
        // A near-black name color would vanish on the slot: white instead.
        if (r * 299 + g * 587 + b * 114 < 70 * 1000) {
            color = 0xFFFFFF;
        }
        return 0xFF000000 | color;
    }

    /**
     * The color a name with parts shows in: its first visible part's own color (a child's color beats the root's, and
     * vanilla puts the rarity color only on the outside), or null when that part takes the rarity's. The root's color
     * alone missed names like {@code {"text":"","extra":[{"text":"Blade","color":"gold"}]}}, whose tooltip is gold
     * (features review finding 22). Only for untiered gear whose name has parts.
     */
    private static TextColor shownColor(Component name) {
        return name.visit((style, text) -> text.isEmpty() ? Optional.<Optional<TextColor>>empty()
                        : Optional.of(Optional.ofNullable(style.getColor())), Style.EMPTY)
                .flatMap(color -> color).orElse(null);
    }

    /** "Lv. 80"; three digits and more lose the space ("Lv.100") to stay inside the slot. */
    private static String label(int level) {
        String word = net.minecraft.client.resources.language.I18n.get(WORD_KEY);
        return level >= 100 ? word + level : word + " " + level;
    }

    /** {@link #SCALE}, or smaller for a label that would run past the slot (a long word in some language). */
    private static float scaleFor(Font font, String label) {
        int width = font.width(label);
        return width > MAX_WIDTH ? SCALE * MAX_WIDTH / width : SCALE;
    }

    /** The game's language changed: the labels are made again in it. */
    private static void checkLanguage() {
        String language = net.minecraft.client.Minecraft.getInstance().getLanguageManager().getSelected();
        if (!language.equals(labelsLanguage)) {
            labelsLanguage = language;
            java.util.Arrays.fill(LABELS, null);
        }
    }

    public static boolean enabled() {
        load();
        return enabled;
    }

    public static void setEnabled(boolean on) {
        load();
        if (enabled == on) {
            return;
        }
        enabled = on;
        JsonObject json = read();
        json.addProperty(KEY, on);
        try {
            Files.createDirectories(FILE.getParent());
            Files.writeString(FILE, json.toString(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            EdenLD.LOGGER.warn("[Eden] Couldn't save the client settings to {}.", FILE, e);
        }
    }

    private static void load() {
        if (loaded) {
            return;
        }
        loaded = true;
        JsonObject json = read();
        enabled = !json.has(KEY) || json.get(KEY).getAsBoolean();
    }

    /** The file's settings (others kept when one is saved), or none when it's missing or unreadable. */
    private static JsonObject read() {
        if (!Files.isRegularFile(FILE)) {
            return new JsonObject();
        }
        try {
            return JsonParser.parseString(Files.readString(FILE, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (Exception e) {
            EdenLD.LOGGER.warn("[Eden] Couldn't read the client settings from {}; using the defaults.", FILE, e);
            return new JsonObject();
        }
    }
}
