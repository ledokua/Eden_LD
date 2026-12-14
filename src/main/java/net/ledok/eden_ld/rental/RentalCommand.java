package net.ledok.eden_ld.rental;

import com.mojang.brigadier.arguments.IntegerArgumentType;
import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.api.rental.EdenRentalApi;
import net.ledok.eden_ld.command.EdenPermissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.commands.arguments.ResourceLocationArgument;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

/**
 * {@code /eden rental}: a player's rental session (status), ending it by hand (a stuck session), and starting one with
 * a kit (to test loadouts); {@code ban-test} opens the picker's ban step (1.3.159); {@code own-copy} lends the player copies of
 * their own gear (1.3.164).
 */
public final class RentalCommand {

    private RentalCommand() {
    }

    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("rental").requires(EdenPermissions.require(EdenPermissions.COMMANDS))
                .then(Commands.literal("status").then(Commands.argument("player", EntityArgument.player())
                        .executes(context -> {
                            ServerPlayer player = EntityArgument.getPlayer(context, "player");
                            CompoundTag record = RentalStash.record(player);
                            if (record == null) {
                                context.getSource().sendSuccess(() -> Component.translatable(
                                        "message.eden_ld.rental.none", player.getDisplayName()), false);
                                return 0;
                            }
                            String kit = record.getString("kit");
                            long minutes = (System.currentTimeMillis() - record.getLong("started")) / 60_000L;
                            context.getSource().sendSuccess(() -> Component.translatable("message.eden_ld.rental.status",
                                    player.getDisplayName(), record.getString("session"), kit.isEmpty() ? "-" : kit,
                                    minutes, record.getList("inventory", Tag.TAG_COMPOUND).size(),
                                    RentalStash.isRenting(player) ? "" : " (!)"), false);
                            return 1;
                        })))
                .then(Commands.literal("end").then(Commands.argument("player", EntityArgument.player())
                        .executes(context -> {
                            ServerPlayer player = EntityArgument.getPlayer(context, "player");
                            // Review finding 5: on a dead player, end gives everything back at the respawn.
                            boolean dead = !player.isAlive() && RentalStash.record(player) != null;
                            boolean ended = RentalStash.end(player);
                            if (ended) {
                                // Audit L-7: as the Moderation page's end button.
                                net.ledok.eden_ld.hub.moderation.StaffAudit.record(context.getSource(), "rental.end",
                                        player.getUUID(), "/eden rental end");
                            }
                            context.getSource().sendSuccess(() -> Component.translatable(!ended
                                    ? "message.eden_ld.rental.none" : dead
                                    ? "message.eden_ld.rental.ended_on_respawn" : "message.eden_ld.rental.ended",
                                    player.getDisplayName()), true);
                            return ended ? 1 : 0;
                        })))
                .then(Commands.literal("begin").then(Commands.argument("player", EntityArgument.player())
                        .then(Commands.argument("kit", ResourceLocationArgument.id()).executes(context -> {
                            ServerPlayer player = EntityArgument.getPlayer(context, "player");
                            var kit = ResourceLocationArgument.getId(context, "kit");
                            boolean begun = RentalStash.begin(player, "test-" + context.getSource().getTextName(), kit);
                            if (!begun) {
                                context.getSource().sendFailure(Component.translatable("message.eden_ld.rental.not_begun",
                                        player.getDisplayName(), kit.toString()));
                                return 0;
                            }
                            // Audit L-7: hands out a kit's items (taken back at the end, but real while it runs).
                            net.ledok.eden_ld.hub.moderation.StaffAudit.record(context.getSource(), "rental.begin",
                                    player.getUUID(), kit.toString());
                            context.getSource().sendSuccess(() -> Component.translatable("message.eden_ld.rental.begun",
                                    player.getDisplayName(), kit.toString()), true);
                            return 1;
                        }))))
                // 1.3.164: own gear as copies (Duels tournaments); /eden rental end gives the originals back.
                .then(Commands.literal("own-copy").then(Commands.argument("player", EntityArgument.player())
                        .executes(context -> {
                            ServerPlayer player = EntityArgument.getPlayer(context, "player");
                            boolean begun = RentalStash.beginOwnCopy(player,
                                    "test-copy-" + context.getSource().getTextName(), true);
                            if (!begun) {
                                context.getSource().sendFailure(Component.translatable(
                                        "message.eden_ld.rental.not_begun", player.getDisplayName(), "own-copy"));
                                return 0;
                            }
                            net.ledok.eden_ld.hub.moderation.StaffAudit.record(context.getSource(), "rental.own_copy",
                                    player.getUUID(), "/eden rental own-copy");
                            context.getSource().sendSuccess(() -> Component.translatable("message.eden_ld.rental.begun",
                                    player.getDisplayName(), "own-copy"), true);
                            return 1;
                        })))
                // 1.3.159: the picker's ban step, to see it (the result goes to the log and the command's source).
                .then(Commands.literal("ban-test").then(Commands.argument("player", EntityArgument.player())
                        .then(Commands.argument("level", IntegerArgumentType.integer(0))
                                .then(Commands.argument("bans", IntegerArgumentType.integer(0, RentalBans.MAX_BANS))
                                        .executes(context -> banTest(context, 0))
                                        .then(Commands.argument("seconds", IntegerArgumentType.integer(0, 600))
                                                .executes(context -> banTest(context,
                                                        IntegerArgumentType.getInteger(context, "seconds"))))))));
    }

    private static int banTest(CommandContext<CommandSourceStack> context, int seconds) throws CommandSyntaxException {
        ServerPlayer player = EntityArgument.getPlayer(context, "player");
        int level = IntegerArgumentType.getInteger(context, "level");
        int bans = IntegerArgumentType.getInteger(context, "bans");
        CommandSourceStack source = context.getSource();
        boolean opened = EdenRentalApi.openBanPicker(player, new EdenRentalApi.BanRequest(level,
                Component.translatable("gui.eden_ld.rental_picker.ban_test_title"), null, bans, null, seconds * 1000L,
                banned -> {
                    EdenLD.LOGGER.info("[Rental] Ban test: {} banned {}", player.getScoreboardName(), banned);
                    source.sendSuccess(() -> Component.translatable("message.eden_ld.rental.ban_test.result",
                            player.getDisplayName(), banned.isEmpty() ? "-" : String.join(", ", banned)), false);
                },
                () -> {
                    EdenLD.LOGGER.info("[Rental] Ban test: {} closed the ban step", player.getScoreboardName());
                    source.sendSuccess(() -> Component.translatable("message.eden_ld.rental.ban_test.closed",
                            player.getDisplayName()), false);
                }));
        if (!opened) {
            source.sendFailure(Component.translatable("message.eden_ld.rental.ban_test.not_opened", player.getDisplayName()));
            return 0;
        }
        source.sendSuccess(() -> Component.translatable("message.eden_ld.rental.ban_test.opened", player.getDisplayName(),
                bans), false);
        return 1;
    }
}
