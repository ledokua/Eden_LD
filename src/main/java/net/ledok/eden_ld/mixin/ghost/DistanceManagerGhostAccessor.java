package net.ledok.eden_ld.mixin.ghost;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.objects.ObjectSet;
import net.minecraft.server.level.DistanceManager;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Which chunks hold a player ticket for which players, for {@link net.ledok.eden_ld.world.ghost.GhostPlayers#purge}. */
@Mixin(DistanceManager.class)
public interface DistanceManagerGhostAccessor {
    @Accessor("playersPerChunk")
    Long2ObjectMap<ObjectSet<ServerPlayer>> eden_ld$playersPerChunk();
}
