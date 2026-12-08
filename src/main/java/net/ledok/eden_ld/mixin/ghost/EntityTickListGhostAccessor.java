package net.ledok.eden_ld.mixin.ghost;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityTickList;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The ticking entities by id (read only: removal goes through vanilla's {@code remove}). */
@Mixin(EntityTickList.class)
public interface EntityTickListGhostAccessor {
    @Accessor("active")
    Int2ObjectMap<Entity> eden_ld$active();
}
