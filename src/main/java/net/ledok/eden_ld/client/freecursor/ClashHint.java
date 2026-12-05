package net.ledok.eden_ld.client.freecursor;

import net.fabricmc.fabric.api.client.command.v2.ClientCommandManager;
import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.HoverEvent;
import net.minecraft.network.chat.MutableComponent;

import java.util.ArrayList;
import java.util.List;

/**
 * Once per install (1.3.147): when the free-cursor key is also bound to an action that a held key opens or changes
 * (Effortless Building's radial menu, Spell Engine's "bypass spell hotbar"), a chat line on joining a world names them,
 * with a [Rebind] that opens vanilla's Controls. Create's alt modifier shares Left Alt on purpose and is no clash. Old
 * installs keep their options.txt, so the pack's new defaults don't reach them; this tells them.
 */
public final class ClashHint {

    /** Mappings that break or get in the way when they share the free-cursor key. */
    private static final List<String> CLASHES = List.of(
            "key.effortlessbuilding.open_radial_menu",
            "keybindings.spell_engine.bypass_spell_hotbar");
    /** The client command the [Rebind] link runs. */
    private static final String COMMAND = "eden_ld_controls";

    private static boolean pending;

    private ClashHint() {
    }

    public static void register() {
        ClientCommandRegistrationCallback.EVENT.register((dispatcher, registryAccess) ->
                dispatcher.register(ClientCommandManager.literal(COMMAND).executes(context -> {
                    Minecraft minecraft = context.getSource().getClient();
                    // After the chat (the link's screen) has closed.
                    minecraft.tell(() -> minecraft.setScreen(new KeyBindsScreen(null, minecraft.options)));
                    return 1;
                })));
        ClientPlayConnectionEvents.JOIN.register((handler, sender, client) -> pending = true);
        ClientTickEvents.END_CLIENT_TICK.register(client -> {
            if (pending && client.player != null && client.level != null) {
                pending = false;
                check(client);
            }
        });
    }

    private static void check(Minecraft minecraft) {
        if (FreeCursorSettings.clashHintShown() || !FreeCursorSettings.enabled() || FreeCursorController.key == null
                || FreeCursorController.key.isUnbound()) {
            return;
        }
        List<Component> names = new ArrayList<>();
        for (String name : CLASHES) {
            KeyMapping other = Shortcuts.mapping(name);
            if (other != null && !other.isUnbound()
                    && KeyBindingHelper.getBoundKeyOf(other).equals(KeyBindingHelper.getBoundKeyOf(FreeCursorController.key))) {
                names.add(Component.translatable(other.getName()).withStyle(ChatFormatting.YELLOW));
            }
        }
        if (names.isEmpty() || minecraft.player == null) {
            return;
        }
        MutableComponent list = Component.empty();
        for (int i = 0; i < names.size(); i++) {
            if (i > 0) {
                list.append(", ");
            }
            list.append(names.get(i));
        }
        MutableComponent rebind = Component.translatable("message.eden_ld.free_cursor.clash.rebind")
                .withStyle(style -> style.withColor(ChatFormatting.AQUA).withUnderlined(true)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/" + COMMAND))
                        .withHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT,
                                Component.translatable("message.eden_ld.free_cursor.clash.rebind.hover"))));
        minecraft.player.displayClientMessage(Component.translatable("message.eden_ld.free_cursor.clash",
                FreeCursorController.key.getTranslatedKeyMessage(), list).append(" ").append(rebind), false);
        FreeCursorSettings.setClashHintShown();
    }
}
