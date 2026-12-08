package net.ledok.eden_ld.mixin.ghost;

import it.unimi.dsi.fastutil.ints.Int2ObjectMap;
import net.minecraft.world.level.entity.EntityLookup;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;
import java.util.UUID;

/** A level's visible-entity index by id and UUID, for {@link net.ledok.eden_ld.world.ghost.GhostPlayers#purge}. */
@Mixin(EntityLookup.class)
public interface EntityLookupGhostAccessor {
    @Accessor("byId")
    Int2ObjectMap<Object> eden_ld$byId();

    @Accessor("byUuid")
    Map<UUID, Object> eden_ld$byUuid();
}
