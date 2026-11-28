package net.ledok.eden_ld.mixin.vanish;

import net.ledok.eden_ld.hub.moderation.Vanish;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.arguments.selector.EntitySelector;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/**
 * A player's command selector (a name, {@code @a}, {@code @p}, ... in any mod's command, such as {@code /duel <name>}
 * or {@code /msg} from a client without Eden) doesn't find vanished staff they may not see: "No player was found"
 * (1.3.140 review; {@link Vanish#selectable}). The single-target lookups go through these two.
 */
@Mixin(EntitySelector.class)
abstract class VanishSelectorMixin {

    @Inject(method = "findPlayers", at = @At("RETURN"), cancellable = true)
    private void eden_ld$playersWithoutVanished(CommandSourceStack source,
                                                CallbackInfoReturnable<List<ServerPlayer>> cir) {
        List<ServerPlayer> found = cir.getReturnValue();
        List<ServerPlayer> shown = Vanish.selectable(source, found);
        if (shown != found) {
            cir.setReturnValue(shown);
        }
    }

    @Inject(method = "findEntities", at = @At("RETURN"), cancellable = true)
    private void eden_ld$entitiesWithoutVanished(CommandSourceStack source,
                                                 CallbackInfoReturnable<List<? extends Entity>> cir) {
        @SuppressWarnings("unchecked")
        List<Entity> found = (List<Entity>) cir.getReturnValue();
        List<Entity> shown = Vanish.selectable(source, found);
        if (shown != found) {
            cir.setReturnValue(shown);
        }
    }
}
