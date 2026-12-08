package net.ledok.eden_ld.mixin.ghost;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.entity.EntityTickList;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.List;

/** A level's entity indexes, for {@link net.ledok.eden_ld.world.ghost.GhostPlayers#purge}. */
@Mixin(ServerLevel.class)
public interface ServerLevelGhostAccessor {
    @Accessor("entityManager")
    PersistentEntitySectionManager<Entity> eden_ld$entityManager();

    @Accessor("entityTickList")
    EntityTickList eden_ld$entityTickList();

    @Accessor("players")
    List<ServerPlayer> eden_ld$players();
}
