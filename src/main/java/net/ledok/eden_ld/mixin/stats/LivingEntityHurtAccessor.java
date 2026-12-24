package net.ledok.eden_ld.mixin.stats;

import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The last hit's damage, which vanilla's invulnerability frames compare against ({@code PlayerStatuses} keeps it). */
@Mixin(LivingEntity.class)
public interface LivingEntityHurtAccessor {

    @Accessor("lastHurt")
    float eden_ld$lastHurt();

    @Accessor("lastHurt")
    void eden_ld$setLastHurt(float lastHurt);
}
