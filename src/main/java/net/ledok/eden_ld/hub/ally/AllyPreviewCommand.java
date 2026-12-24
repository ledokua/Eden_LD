package net.ledok.eden_ld.hub.ally;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.ledok.eden_ld.command.EdenPermissions;
import net.ledok.eden_ld.hub.ally.AllyPayloads.Ally;
import net.ledok.eden_ld.hub.ally.AllyPayloads.State;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * {@code /eden allyframes preview|clear} (1.3.183, staff): five made-up allies in the caller's own ally frames, to see
 * and photograph them without a group: one with extra health, one low, one downed, one offline. Hotbar slots 1–4 give
 * the first four their spell books (put different class books there for different bar colors). {@code clear} hides
 * them; the real frames come back with the next change in the party or run.
 */
public final class AllyPreviewCommand {

    /** Same most significant bits as the client's samples: drawn with default skins, no skin lookups. */
    private static final long SAMPLE = 57;

    private AllyPreviewCommand() {
    }

    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("allyframes").requires(EdenPermissions.require(EdenPermissions.COMMANDS))
                .then(Commands.literal("preview").executes(context -> {
                    ServerPlayer player = context.getSource().getPlayerOrException();
                    if (!ServerPlayNetworking.canSend(player, AllyPayloads.Health.TYPE)) {
                        context.getSource().sendFailure(Component.literal("This game has no Eden 1.3.183+ client part."));
                        return 0;
                    }
                    List<Ally> allies = List.of(
                            new Ally(new UUID(SAMPLE, 11), "Rowan", 188, 202, 14, 0, State.ALIVE, -1),
                            new Ally(new UUID(SAMPLE, 12), "Mirabelle", 96, 104, 0, 0, State.ALIVE, -1),
                            new Ally(new UUID(SAMPLE, 13), "Torvik", 61, 240, 0, 52, State.ALIVE, -1),
                            new Ally(new UUID(SAMPLE, 14), "Sage", 0, 98, 0, 0, State.DOWNED, 12),
                            new Ally(new UUID(SAMPLE, 15), "Ilse", 0, 0, 0, 0, State.OFFLINE, -1));
                    List<AllyPayloads.Book> books = new ArrayList<>();
                    for (int slot = 0; slot < 4; slot++) {
                        ItemStack stack = player.getInventory().getItem(slot);
                        if (!stack.isEmpty()) {
                            books.add(new AllyPayloads.Book(allies.get(slot).uuid(), AllySync.iconOnly(stack)));
                        }
                    }
                    ServerPlayNetworking.send(player, new AllyPayloads.Health(allies));
                    ServerPlayNetworking.send(player, new AllyPayloads.Books(books));
                    context.getSource().sendSuccess(() -> Component.literal("Ally frames preview: 5 sample allies, "
                            + books.size() + " books from hotbar slots 1-4. /eden allyframes clear hides them."), false);
                    return 1;
                }))
                .then(Commands.literal("clear").executes(context -> {
                    ServerPlayer player = context.getSource().getPlayerOrException();
                    AllySync.forget(player.getUUID());
                    ServerPlayNetworking.send(player, new AllyPayloads.Health(List.of()));
                    ServerPlayNetworking.send(player, new AllyPayloads.Books(List.of()));
                    context.getSource().sendSuccess(() -> Component.literal("Ally frames preview cleared."), false);
                    return 1;
                }));
    }
}
