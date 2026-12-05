package net.ledok.eden_ld.mixin;

import net.minecraft.client.KeyMapping;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** The shortcut bar "presses" another mod's key mapping: one more click for its owner to consume (1.3.147). */
@Mixin(KeyMapping.class)
public interface KeyMappingAccessor {

    @Accessor("clickCount")
    int eden_ld$clickCount();

    @Accessor("clickCount")
    void eden_ld$setClickCount(int count);
}
