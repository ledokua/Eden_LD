package net.ledok.eden_ld.mixin.vanish;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.ledok.eden_ld.hub.moderation.Vanish;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.commands.ListPlayersCommand;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.players.PlayerList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.util.List;
import java.util.function.Function;

/** Vanilla's {@code /list} (names and count) leaves out vanished staff the sender may not see ({@link Vanish}). */
@Mixin(ListPlayersCommand.class)
abstract class VanishListMixin {

    @WrapOperation(method = "format",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/server/players/PlayerList;getPlayers()Ljava/util/List;"))
    private static List<ServerPlayer> eden_ld$withoutVanished(PlayerList list, Operation<List<ServerPlayer>> original,
                                                              CommandSourceStack source,
                                                              Function<ServerPlayer, ?> names) {
        return Vanish.listed(source, original.call(list));
    }
}
