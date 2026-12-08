package net.ledok.eden_ld.mixin.ghost;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.server.level.ChunkMap;
import net.minecraft.server.level.PlayerMap;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

/** A level's entity trackers and player map, for {@link net.ledok.eden_ld.world.ghost.GhostPlayers#purge}. */
@Mixin(ChunkMap.class)
public interface ChunkMapGhostAccessor {
    /** Values are {@code ChunkMap.TrackedEntity} (not public): read their entity through {@link TrackedEntityGhostAccessor}. */
    @Accessor("entityMap")
    Int2ObjectMap<Object> eden_ld$entityMap();

    @Accessor("playerMap")
    PlayerMap eden_ld$playerMap();

    @Invoker("removeEntity")
    void eden_ld$removeEntity(Entity entity);
}
