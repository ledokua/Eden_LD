package net.ledok.eden_ld.mixin.ghost;

import net.minecraft.world.level.entity.EntityLookup;
import net.minecraft.world.level.entity.EntitySection;
import net.minecraft.world.level.entity.EntitySectionStorage;
import net.minecraft.world.level.entity.PersistentEntitySectionManager;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;
import org.spongepowered.asm.mixin.gen.Invoker;

import java.util.Set;
import java.util.UUID;

/** A level's entity manager internals, for {@link net.ledok.eden_ld.world.ghost.GhostPlayers#purge}. */
@Mixin(PersistentEntitySectionManager.class)
public interface EntityManagerGhostAccessor {
    @Accessor("knownUuids")
    Set<UUID> eden_ld$knownUuids();

    @Accessor("visibleEntityStorage")
    EntityLookup<?> eden_ld$visibleEntityStorage();

    @Accessor("sectionStorage")
    EntitySectionStorage<?> eden_ld$sectionStorage();

    @Invoker("removeSectionIfEmpty")
    void eden_ld$removeSectionIfEmpty(long key, EntitySection<?> section);
}
