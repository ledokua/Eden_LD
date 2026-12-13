package net.ledok.eden_ld.mixin.compat.combatroll;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.ledok.eden_ld.client.RollPush;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;
import org.spongepowered.asm.mixin.Dynamic;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Remnant-style rolls (1.3.166): Combat Roll's single push ({@code tryRolling}, which its own mixin adds to
 * {@link Minecraft}) is spread over a few ticks by {@link RollPush}. Applied after Combat Roll's mixin (priority);
 * nothing happens without it ({@code require = 0}).
 */
@Mixin(value = Minecraft.class, priority = 1500)
public abstract class RollPushMixin {

    @Dynamic("tryRolling is added by Combat Roll's MinecraftClientMixin")
    @WrapOperation(method = "tryRolling", remap = false, require = 0,
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/player/LocalPlayer;push(DDD)V", remap = true))
    private void eden_ld$spreadRollPush(LocalPlayer player, double x, double y, double z, Operation<Void> original) {
        Vec3 now = RollPush.spread(x, y, z);
        original.call(player, now.x, now.y, now.z);
    }
}
