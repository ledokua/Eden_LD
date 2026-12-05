package net.ledok.eden_ld.client.freecursor;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.ledok.eden_ld.client.hub.HubScreen;
import net.ledok.eden_ld.client.hub.HubTab;
import net.ledok.eden_ld.client.hub.ModerationScreen;
import net.ledok.eden_ld.hub.HubPayloads;
import net.ledok.eden_ld.mixin.KeyMappingAccessor;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The shortcut bar's buttons (1.3.147), in bar order. Three kinds:
 * <ul>
 *   <li>{@code hub:<tab>}: opens the hub on that tab ({@link HubScreen#open(String)}); shown where the hub shows the tab
 *       (Moderation for staff, Kits with Kits_LD…).</li>
 *   <li>{@code key:<mapping>}: "presses" another mod's key mapping (one more click for its owner's next tick); shown when
 *       that mapping is registered, bound or not.</li>
 *   <li>{@code command:<command>}: sends the command; shown when its mod is loaded.</li>
 * </ul>
 * The ids are stored in the player's settings: keep them stable.
 */
public final class Shortcuts {

    public enum Kind { HUB, KEY, COMMAND }

    /**
     * One button. {@code target} is the hub tab name, key mapping name or command; {@code fallback} (a command) is used
     * when a key mapping isn't registered; {@code icon} an item id (a missing mod item falls back to {@code iconFallback}).
     */
    public record Shortcut(String id, Kind kind, String target, @Nullable String fallback, @Nullable String fallbackMod,
                           boolean byDefault, String icon, String iconFallback, String labelKey) {

        public Component label() {
            if (kind == Kind.HUB) {
                HubTab tab = hubTab();
                if (tab != null) {
                    return tab.displayName();
                }
            }
            return Component.translatable(labelKey);
        }

        @Nullable
        public HubTab hubTab() {
            if (kind != Kind.HUB) {
                return null;
            }
            try {
                return HubTab.valueOf(target.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                return null;
            }
        }

        public ItemStack iconStack() {
            return stack(icon, iconFallback);
        }

        /** Whether this player can use it here and now (the hub has the tab, the mapping exists, the mod is loaded). */
        public boolean available() {
            return switch (kind) {
                case HUB -> {
                    HubTab tab = hubTab();
                    yield tab != null && edenServer() && HubScreen.tabAvailable(tab);
                }
                case KEY -> mapping(target) != null || fallback != null && fallbackMod != null
                        && FabricLoader.getInstance().isModLoaded(fallbackMod) && hasServer();
                case COMMAND -> fallbackMod != null && FabricLoader.getInstance().isModLoaded(fallbackMod) && hasServer();
            };
        }

        /** Shown on the bar: available, and on in the player's settings. */
        public boolean shown() {
            return FreeCursorSettings.button(id, byDefault) && available();
        }

        public void run() {
            Minecraft minecraft = Minecraft.getInstance();
            switch (kind) {
                case HUB -> {
                    HubTab tab = hubTab();
                    if (tab == HubTab.MODERATION) {
                        ModerationScreen.openFrom(null);
                    } else if (tab != null) {
                        HubScreen.open(target);
                    }
                }
                case KEY -> {
                    KeyMapping mapping = mapping(target);
                    if (mapping != null) {
                        press(mapping);
                    } else if (fallback != null) {
                        command(minecraft, fallback);
                    }
                }
                case COMMAND -> command(minecraft, target);
            }
        }
    }

    private static final List<Shortcut> ALL = List.of(
            // The defaults (LeDok 2026-12-05), in this order.
            hub("activities", true, "minecraft:iron_sword"),
            key("skill_tree", "key.puffish_skills.open", true, "minecraft:experience_bottle", "minecraft:experience_bottle"),
            hub("dailies", true, "minecraft:clock"),
            hub("party", true, "minecraft:player_head"),
            hub("waystones", true, "minecraft:lodestone"),
            // Every other hub tab.
            hub("home", false, "minecraft:oak_door"),
            hub("mail", false, "minecraft:paper"),
            hub("kits", false, "minecraft:chest"),
            hub("friends", false, "minecraft:cake"),
            hub("guild", false, "minecraft:white_banner"),
            hub("profile", false, "minecraft:name_tag"),
            hub("wardrobe", false, "minecraft:leather_chestplate"),
            hub("reports", false, "minecraft:writable_book"),
            hub("settings", false, "minecraft:comparator"),
            hub("moderation", false, "minecraft:spyglass"),
            // Other mods' windows.
            new Shortcut("codex", Kind.KEY, "key.codex_ld.open", "codex", "codex_ld", false,
                    "minecraft:book", "minecraft:book", "gui.eden_ld.shortcuts.codex"),
            key("quests", "key.ftbquests.quests", false, "ftbquests:book", "minecraft:writable_book"),
            key("world_map", "gui.xaero_open_map", false, "minecraft:filled_map", "minecraft:map"),
            key("claims", "gui.xaero_pac_key_open_menu", false, "minecraft:golden_shovel", "minecraft:golden_shovel"),
            key("class", "key.yggdrasil_origins.my_class", false, "minecraft:totem_of_undying", "minecraft:totem_of_undying"),
            key("attributes", "key.kevs_attributes_panel.quick_open", false, "minecraft:iron_chestplate",
                    "minecraft:iron_chestplate"),
            key("duels", "key.duels_ld.open_lobby", false, "minecraft:golden_sword", "minecraft:golden_sword"),
            key("run_details", "key.arenas_ld.run_details", false, "minecraft:recovery_compass", "minecraft:compass"),
            key("death_log", "key.deathshelper_ld.open_log", false, "minecraft:skeleton_skull", "minecraft:skeleton_skull"),
            key("hats", "key.hats.open_menu", false, "minecraft:leather_helmet", "minecraft:leather_helmet"),
            key("voice_chat", "key.voice_chat", false, "minecraft:note_block", "minecraft:note_block"),
            key("voice_chat_settings", "key.voice_chat_settings", false, "minecraft:jukebox", "minecraft:jukebox"),
            key("advancements", "key.advancements", false, "minecraft:knowledge_book", "minecraft:book"));

    private Shortcuts() {
    }

    private static Shortcut hub(String tab, boolean byDefault, String icon) {
        return new Shortcut("hub:" + tab, Kind.HUB, tab, null, null, byDefault, icon, icon,
                "gui.eden_ld.hub.tab." + tab);
    }

    private static Shortcut key(String id, String mapping, boolean byDefault, String icon, String iconFallback) {
        return new Shortcut(id, Kind.KEY, mapping, null, null, byDefault, icon, iconFallback, "gui.eden_ld.shortcuts." + id);
    }

    /** Every shortcut, in bar order. */
    public static List<Shortcut> all() {
        return ALL;
    }

    /** The ones this player can use here (the settings list them). */
    public static List<Shortcut> available() {
        List<Shortcut> list = new ArrayList<>();
        for (Shortcut shortcut : ALL) {
            if (shortcut.available()) {
                list.add(shortcut);
            }
        }
        return list;
    }

    /** The ones on the bar now. */
    public static List<Shortcut> shown() {
        List<Shortcut> list = new ArrayList<>();
        for (Shortcut shortcut : ALL) {
            if (shortcut.shown()) {
                list.add(shortcut);
            }
        }
        return list;
    }

    /** A registered key mapping by its name ({@code key.puffish_skills.open}), or null. */
    @Nullable
    public static KeyMapping mapping(String name) {
        for (KeyMapping mapping : Minecraft.getInstance().options.keyMappings) {
            if (mapping.getName().equals(name)) {
                return mapping;
            }
        }
        return null;
    }

    /**
     * "Presses" a key mapping: one more click waiting, which its owner takes with {@code consumeClick()} on its next tick
     * (the same as vanilla's {@code KeyMapping.click} for the key's own press).
     */
    public static void press(KeyMapping mapping) {
        KeyMappingAccessor accessor = (KeyMappingAccessor) mapping;
        accessor.eden_ld$setClickCount(accessor.eden_ld$clickCount() + 1);
    }

    private static void command(Minecraft minecraft, String command) {
        if (minecraft.player != null) {
            minecraft.player.connection.sendCommand(command);
        }
    }

    /** The server runs Eden (else the hub would wait for its data forever). */
    private static boolean edenServer() {
        return hasServer() && ClientPlayNetworking.canSend(HubPayloads.ProfileRequest.TYPE);
    }

    private static boolean hasServer() {
        return Minecraft.getInstance().getConnection() != null;
    }

    private static ItemStack stack(String id, String fallback) {
        ResourceLocation location = ResourceLocation.tryParse(id);
        if (location != null && BuiltInRegistries.ITEM.containsKey(location)) {
            return new ItemStack(BuiltInRegistries.ITEM.get(location));
        }
        location = ResourceLocation.tryParse(fallback);
        return location != null && BuiltInRegistries.ITEM.containsKey(location)
                ? new ItemStack(BuiltInRegistries.ITEM.get(location)) : new ItemStack(Items.PAPER);
    }
}
