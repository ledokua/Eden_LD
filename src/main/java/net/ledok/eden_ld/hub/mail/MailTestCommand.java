package net.ledok.eden_ld.hub.mail;

import com.mojang.brigadier.builder.LiteralArgumentBuilder;
import net.ledok.eden_ld.api.hub.EdenMailApi;
import net.ledok.eden_ld.command.EdenPermissions;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.arguments.EntityArgument;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;

/**
 * {@code /eden mail reward-test <player>} (1.3.165): a reward mail through {@link EdenMailApi} with a copy of the
 * command's player's held item (when any) and 10 LC, to check the API on a server without its callers.
 */
public final class MailTestCommand {

    private MailTestCommand() {
    }

    public static LiteralArgumentBuilder<CommandSourceStack> node() {
        return Commands.literal("mail").requires(EdenPermissions.require(EdenPermissions.COMMANDS))
                .then(Commands.literal("reward-test").then(Commands.argument("player", EntityArgument.player())
                        .executes(context -> {
                            ServerPlayer target = EntityArgument.getPlayer(context, "player");
                            CommandSourceStack source = context.getSource();
                            if (!EdenMailApi.available()) {
                                source.sendFailure(Component.translatable("message.eden_ld.mail.reward_test.off"));
                                return 0;
                            }
                            ServerPlayer self = source.getPlayer();
                            var items = self == null || self.getMainHandItem().isEmpty() ? List.<net.minecraft.world.item.ItemStack>of()
                                    : List.of(self.getMainHandItem().copy());
                            EdenMailApi.sendReward(new EdenMailApi.Reward(target.getUUID(), source.getTextName(),
                                    "mail.eden_ld.reward_test.title", "mail.eden_ld.reward_test.body",
                                    List.of(source.getTextName()), items, 10, 0, "eden_ld:reward-test"))
                                    .thenAccept(id -> source.getServer().execute(() -> source.sendSuccess(() ->
                                            Component.translatable("message.eden_ld.mail.reward_test.sent",
                                                    target.getDisplayName(), id), true)));
                            return 1;
                        })));
    }
}
