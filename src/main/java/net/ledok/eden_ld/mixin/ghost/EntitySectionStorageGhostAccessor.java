package net.ledok.eden_ld.mixin.ghost;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import net.minecraft.world.level.entity.EntitySection;
import net.minecraft.world.level.entity.EntitySectionStorage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Every entity section of a level, for {@link net.ledok.eden_ld.world.ghost.GhostPlayers#purge}. */
@Mixin(EntitySectionStorage.class)
public interface EntitySectionStorageGhostAccessor {
    @Accessor("sections")
    Long2ObjectMap<? extends EntitySection<?>> eden_ld$sections();
}
