package net.ledok.eden_ld.prompt;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.api.prompt.EdenClickPrompts;
import net.ledok.eden_ld.api.prompt.EdenClickPrompts.Prompt;
import net.ledok.eden_ld.api.prompt.EdenClickPrompts.Style;
import net.ledok.eden_ld.command.EdenPermissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.HashMap;
import java.util.Iterator;
import java.util.Map;
import java.util.UUID;

/**
 * {@code /eden prompt test|clear} (1.3.148): a test click prompt without Arenas_LD. {@code test} shows a PRIMARY
 * "START" whose subtitle counts down from 5, once a second (updated in place), then turns it on; pressing it sends the
 * presser a chat line and hides it. {@code clear} hides all of one's prompts.
 */
public final class ClickPromptCommand {

    static final ResourceLocation TEST_ID = ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, "prompt_test");
    private static final int COUNTDOWN = 5;

    /** Test prompts counting down: player → seconds left. */
    private static final Map<UUID, Integer> COUNTING = new HashMap<>();
    private static int ticks;

    private ClickPromptCommand() {
    }

    static void initialize() {
        EdenClickPrompts.onPressed(EdenLD.MOD_ID, (player, id) -> {
            if (id.equals(TEST_ID)) {
                COUNTING.remove(player.getUUID());
                EdenClickPrompts.hide(player, id);
                player.sendSystemMessage(Component.translatable("message.eden_ld.prompt.test.pressed"));
            }
        });
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (!COUNTING.isEmpty() && ++ticks % 20 == 0) {
                countDown(server);
            }
        });
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> COUNTING.clear());
    }

    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("prompt").requires(EdenPermissions.require(EdenPermissions.COMMANDS))
                .then(Commands.literal("test").executes(context -> {
                    ServerPlayer player = context.getSource().getPlayerOrException();
                    if (!EdenClickPrompts.show(player, testPrompt(COUNTDOWN))) {
                        context.getSource().sendFailure(Component.translatable("message.eden_ld.prompt.unsupported"));
                        return 0;
                    }
                    COUNTING.put(player.getUUID(), COUNTDOWN);
                    ticks = 0;
                    return 1;
                }))
                .then(Commands.literal("clear").executes(context -> {
                    ServerPlayer player = context.getSource().getPlayerOrException();
                    COUNTING.remove(player.getUUID());
                    EdenClickPrompts.hideAll(player);
                    context.getSource().sendSuccess(() -> Component.translatable("message.eden_ld.prompt.cleared"), false);
                    return 1;
                }));
    }

    private static Prompt testPrompt(int secondsLeft) {
        Prompt prompt = new Prompt(TEST_ID, Component.translatable("hud.eden_ld.prompt.test.title"), null, Style.PRIMARY,
                EdenClickPrompts.Anchor.HUD_CENTER_LOW, true, null);
        if (secondsLeft > 0) {
            return prompt.withSubtitle(Component.translatable("hud.eden_ld.prompt.test.countdown", secondsLeft))
                    .asDisabled(Component.translatable("hud.eden_ld.prompt.test.wait"));
        }
        return prompt.withSubtitle(Component.translatable("hud.eden_ld.prompt.test.ready"));
    }

    private static void countDown(MinecraftServer server) {
        Iterator<Map.Entry<UUID, Integer>> it = COUNTING.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Integer> entry = it.next();
            ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
            // Gone, or cleared (death, dimension change, /eden prompt clear): the test is over.
            if (player == null || !EdenClickPrompts.isShown(player, TEST_ID)) {
                it.remove();
                continue;
            }
            int left = entry.getValue() - 1;
            EdenClickPrompts.show(player, testPrompt(left));
            if (left <= 0) {
                it.remove();
            } else {
                entry.setValue(left);
            }
        }
    }
}
