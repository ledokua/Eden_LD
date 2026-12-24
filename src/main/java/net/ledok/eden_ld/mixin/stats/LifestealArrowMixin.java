package net.ledok.eden_ld.mixin.stats;

import com.llamalad7.mixinextras.injector.wrapmethod.WrapMethod;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import net.ledok.eden_ld.combat.Lifesteal;
import net.ledok.eden_ld.combat.LifestealArrow;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.phys.EntityHitResult;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;

/** The lifesteal base stamped on an arrow when shot ({@code LifestealShootMixin}) counts when it hits. */
@Mixin(AbstractArrow.class)
abstract class LifestealArrowMixin implements LifestealArrow {

    @Unique
    private double eden_ld$lifestealBase = Double.NaN;

    @Override
    public void eden_ld$setLifestealBase(double base) {
        eden_ld$lifestealBase = base;
    }

    @WrapMethod(method = "onHitEntity")
    private void eden_ld$arrowBase(EntityHitResult hit, Operation<Void> original) {
        if (Double.isNaN(eden_ld$lifestealBase)) {
            original.call(hit);
            return;
        }
        double before = Lifesteal.begin(eden_ld$lifestealBase);
        try {
            original.call(hit);
        } finally {
            Lifesteal.end(before);
        }
    }
}
