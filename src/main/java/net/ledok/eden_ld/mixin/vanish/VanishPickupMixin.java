package net.ledok.eden_ld.mixin.vanish;

import net.ledok.eden_ld.hub.moderation.Vanish;
import net.minecraft.world.entity.ExperienceOrb;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** A vanished player picks up items, XP and arrows only while sneaking ({@link Vanish}). */
@Mixin({ItemEntity.class, ExperienceOrb.class, AbstractArrow.class})
abstract class VanishPickupMixin {

    @Inject(method = "playerTouch", at = @At("HEAD"), cancellable = true)
    private void eden_ld$sneakToPickUp(Player player, CallbackInfo ci) {
        if (!player.level().isClientSide() && Vanish.blocksPickup(player)) {
            ci.cancel();
        }
    }
}
