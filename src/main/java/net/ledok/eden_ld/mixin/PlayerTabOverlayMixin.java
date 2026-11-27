package net.ledok.eden_ld.mixin;

import net.ledok.eden_ld.client.chat.ClientTabList;
import net.minecraft.client.gui.components.PlayerTabOverlay;
import net.minecraft.client.multiplayer.PlayerInfo;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Comparator;

/**
 * Tab list sorted by rank first (1.21.1 has no server-side order); see {@link ClientTabList}. Names with a title
 * (1.3.134) get it in this viewer's language: the server's shared name carries it in English, marked.
 */
@Mixin(PlayerTabOverlay.class)
public abstract class PlayerTabOverlayMixin {

    @ModifyArg(method = "getPlayerInfos", at = @At(value = "INVOKE",
            target = "Ljava/util/stream/Stream;sorted(Ljava/util/Comparator;)Ljava/util/stream/Stream;"))
    private Comparator<PlayerInfo> eden_ld$byRank(Comparator<PlayerInfo> vanilla) {
        return ClientTabList.comparator(vanilla);
    }

    @Inject(method = "getNameForDisplay", at = @At("RETURN"), cancellable = true)
    private void eden_ld$localTitle(PlayerInfo info, CallbackInfoReturnable<Component> cir) {
        Component name = cir.getReturnValue();
        Component local = net.ledok.eden_ld.client.hub.ClientTitles.localizeTab(name);
        if (local != name) {
            cir.setReturnValue(local);
        }
    }
}
