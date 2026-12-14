package net.ledok.eden_ld.mixin.compat.ftbteams;

import dev.ftb.mods.ftbteams.api.client.KnownClientPlayer;
import net.ledok.eden_ld.hub.moderation.Vanish;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Pseudo;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * FTB Teams sends every client each known player's online state (at login and logout, and in its full sync) with no
 * visibility hook. A vanished player's entry reads offline for everyone (1.3.140 review; {@link Vanish}); a toggle
 * resends it ({@code FtbTeamsCompat#presenceChanged}). Does nothing without FTB Teams.
 */
@Pseudo
@Mixin(targets = "dev.ftb.mods.ftbteams.data.PlayerTeam", remap = false)
abstract class FtbPresenceVanishMixin {

    @org.spongepowered.asm.mixin.Unique
    private static volatile boolean eden_ld$broken;

    @Inject(method = "createClientPlayer", at = @At("RETURN"), cancellable = true, remap = false, require = 0)
    private void eden_ld$offlineWhileVanished(CallbackInfoReturnable<KnownClientPlayer> cir) {
        if (eden_ld$broken) {
            return;
        }
        KnownClientPlayer known = cir.getReturnValue();
        try {
            if (known != null && known.online() && Vanish.isVanished(known.id())) {
                cir.setReturnValue(new KnownClientPlayer(known.id(), known.name(), false, known.teamId(), known.profile(),
                        known.extraData()));
            }
        } catch (LinkageError e) {
            // Audit L-22: require = 0 only covers the injection point; a changed KnownClientPlayer record would throw
            // here on every sync. Stop trying after the first failure and say so once.
            eden_ld$broken = true;
            net.ledok.eden_ld.EdenLD.LOGGER.warn("[Vanish] FTB Teams' KnownClientPlayer changed; vanished players show as online in FTB Teams.", e);
        }
    }
}
