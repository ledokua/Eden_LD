package net.ledok.eden_ld.mixin.ghost;

import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The entity a {@code ChunkMap.TrackedEntity} tracks. */
@Mixin(targets = "net.minecraft.server.level.ChunkMap$TrackedEntity")
public interface TrackedEntityGhostAccessor {
    @Accessor("entity")
    Entity eden_ld$entity();
}
