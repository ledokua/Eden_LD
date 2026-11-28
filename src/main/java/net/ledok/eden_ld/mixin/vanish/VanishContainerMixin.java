package net.ledok.eden_ld.mixin.vanish;

import net.ledok.eden_ld.hub.moderation.Vanish;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.ContainerOpenersCounter;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * Chests, trapped chests, barrels and ender chests opened by a vanished player stay shut for everyone: no opener count,
 * so no lid, sound, barrel "open" state or sculk vibration (1.3.140 review; {@link Vanish#opensSilently}). The periodic
 * recount leaves them out as well. A close that would take the count below zero (opened vanished, closed visible) is
 * skipped too.
 */
@Mixin(ContainerOpenersCounter.class)
abstract class VanishContainerMixin {

    @Shadow
    private int openCount;

    @Inject(method = "incrementOpeners", at = @At("HEAD"), cancellable = true)
    private void eden_ld$silentOpen(Player player, Level level, BlockPos pos, BlockState state, CallbackInfo ci) {
        if (Vanish.opensSilently(player)) {
            ci.cancel();
        }
    }

    @Inject(method = "decrementOpeners", at = @At("HEAD"), cancellable = true)
    private void eden_ld$silentClose(Player player, Level level, BlockPos pos, BlockState state, CallbackInfo ci) {
        if (openCount <= 0 || Vanish.opensSilently(player)) {
            ci.cancel();
        }
    }

    @Inject(method = "getPlayersWithContainerOpen", at = @At("RETURN"), cancellable = true)
    private void eden_ld$withoutVanished(Level level, BlockPos pos, CallbackInfoReturnable<List<Player>> cir) {
        List<Player> players = cir.getReturnValue();
        if (Vanish.onlineCount() > 0 && players.stream().anyMatch(Vanish::opensSilently)) {
            cir.setReturnValue(players.stream().filter(player -> !Vanish.opensSilently(player)).toList());
        }
    }
}
