package net.ledok.eden_ld.mixin;

import net.ledok.eden_ld.hub.title.SavedHealth;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Keeps the health from the save file before the load clamps it to the max health of that moment, and the health
 * right after: title effects ({@code hub.title.Titles}) raising max health go on later, and put the difference back
 * ({@link SavedHealth}).
 */
@Mixin(ServerPlayer.class)
public abstract class ServerPlayerSavedHealthMixin implements SavedHealth {

    @Unique
    private float eden_ld$savedHealth = Float.NaN;
    @Unique
    private float eden_ld$loadedHealth = Float.NaN;

    @Inject(method = "readAdditionalSaveData", at = @At("HEAD"))
    private void eden_ld$keepSavedHealth(CompoundTag tag, CallbackInfo ci) {
        eden_ld$savedHealth = tag.contains("Health", 99) ? tag.getFloat("Health") : Float.NaN;
    }

    @Inject(method = "readAdditionalSaveData", at = @At("TAIL"))
    private void eden_ld$keepLoadedHealth(CompoundTag tag, CallbackInfo ci) {
        eden_ld$loadedHealth = ((ServerPlayer) (Object) this).getHealth();
    }

    @Override
    public float[] eden_ld$takeSavedHealth() {
        if (Float.isNaN(eden_ld$savedHealth) || Float.isNaN(eden_ld$loadedHealth)) {
            return null;
        }
        float[] health = {eden_ld$savedHealth, eden_ld$loadedHealth};
        eden_ld$savedHealth = Float.NaN;
        eden_ld$loadedHealth = Float.NaN;
        return health;
    }
}
