package net.ledok.eden_ld.combat;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.ledok.eden_ld.command.EdenPermissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

/**
 * {@code /eden damagetrace} (1.3.176, {@link HitTrace}): staff watch hits step by step. Without arguments: yourself
 * (on/off). With entities (players, a target dummy {@code @e[type=dummmmmmy:target_dummy,distance=..8]}, a boss):
 * each one on/off. {@code off}: stop everything you watch. Hits each watched entity takes or deals are traced. From the
 * console, the traces go to the server log.
 */
public final class HitTraceCommand {

    private HitTraceCommand() {
    }

    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("damagetrace").requires(EdenPermissions.require(EdenPermissions.COMMANDS))
                .executes(context -> {
                    ServerPlayer player = context.getSource().getPlayerOrException();
                    boolean on = HitTrace.toggle(player.getUUID(), player.getUUID());
                    context.getSource().sendSuccess(() -> Component.literal(on
                            ? "Damage trace on for you: hover a [Hit] line for its steps; rows go to logs/eden_damage_trace.csv."
                            : "Damage trace off for you."), false);
                    return 1;
                })
                .then(Commands.literal("off").executes(context -> {
                    int count = HitTrace.stop(watcher(context.getSource()));
                    context.getSource().sendSuccess(() -> Component.literal("Damage trace off (" + count + " watched)."),
                            false);
                    return count;
                }))
                .then(Commands.argument("targets", EntityArgument.entities()).executes(context -> {
                    java.util.UUID watcher = watcher(context.getSource());
                    int on = 0;
                    int off = 0;
                    for (Entity entity : EntityArgument.getEntities(context, "targets")) {
                        if (HitTrace.toggle(watcher, entity.getUUID())) {
                            on++;
                        } else {
                            off++;
                        }
                    }
                    int watching = on;
                    int stopped = off;
                    context.getSource().sendSuccess(() -> Component.literal("Damage trace: now watching " + watching
                            + ", stopped " + stopped + "."), false);
                    return watching;
                }));
    }

    /** The player running it, or {@link HitTrace#CONSOLE} for the console (its traces go to the server log). */
    private static java.util.UUID watcher(CommandSourceStack source) {
        ServerPlayer player = source.getPlayer();
        return player == null ? HitTrace.CONSOLE : player.getUUID();
    }
}
