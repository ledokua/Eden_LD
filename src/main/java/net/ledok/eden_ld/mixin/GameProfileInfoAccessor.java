package net.ledok.eden_ld.mixin;

import com.mojang.authlib.GameProfile;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/**
 * One user cache entry's profile and expiry (the class is package-private). The expiry tells whether
 * {@code GameProfileCache.get(String)} would answer from memory or drop the entry and ask Mojang on the calling thread.
 */
@Mixin(targets = "net.minecraft.server.players.GameProfileCache$GameProfileInfo")
public interface GameProfileInfoAccessor {
    @Accessor("profile")
    GameProfile eden_ld$profile();

    @Accessor("expirationDate")
    java.util.Date eden_ld$expirationDate();
}
