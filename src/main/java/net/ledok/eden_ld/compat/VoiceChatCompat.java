package net.ledok.eden_ld.compat;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.loader.api.FabricLoader;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.hub.moderation.Vanish;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.util.function.BiConsumer;

/**
 * Simple Voice Chat and Eden's vanish (1.3.140 review). Voice chat asks one method whether a player can see another
 * (answered by {@code compat.voicechat.VoiceChatVanishMixin}); a vanish toggle tells it through its own vanish events,
 * the ones it listens to for the "vanish" mod: non-viewers lose the player's voice state (name in its player list and
 * groups), or get it back. Simple Voice Chat isn't on Eden's classpath, so the events are found by name once.
 */
public final class VoiceChatCompat {

    private static final boolean LOADED = FabricLoader.getInstance().isModLoaded("voicechat");
    /** {@code VanishEvents.ON_VANISH} and {@code ON_UNVANISH}; null until looked up or when missing. */
    @Nullable
    private static Event<BiConsumer<ServerPlayer, ServerPlayer>> onVanish, onUnvanish;
    private static boolean looked;

    private VoiceChatCompat() {
    }

    /** The player vanished ({@code vanished}) or showed again: voice chat updates every player who may not see them. */
    public static void visibilityChanged(ServerPlayer player, boolean vanished) {
        if (!LOADED || !lookUp()) {
            return;
        }
        Event<BiConsumer<ServerPlayer, ServerPlayer>> event = vanished ? onVanish : onUnvanish;
        try {
            for (ServerPlayer other : player.server.getPlayerList().getPlayers()) {
                if (other != player && !Vanish.mayView(other)) {
                    event.invoker().accept(player, other);
                }
            }
        } catch (Throwable e) {
            EdenLD.LOGGER.warn("[Voice chat] Couldn't update {}'s voice state after vanish: {}",
                    player.getGameProfile().getName(), e.toString());
        }
    }

    @SuppressWarnings("unchecked")
    private static boolean lookUp() {
        if (!looked) {
            looked = true;
            try {
                Class<?> events = Class.forName("de.maxhenkel.voicechat.events.VanishEvents");
                onVanish = (Event<BiConsumer<ServerPlayer, ServerPlayer>>) events.getField("ON_VANISH").get(null);
                onUnvanish = (Event<BiConsumer<ServerPlayer, ServerPlayer>>) events.getField("ON_UNVANISH").get(null);
            } catch (Throwable e) {
                EdenLD.LOGGER.warn("[Voice chat] Its vanish events weren't found ({}); a vanish toggle won't update "
                        + "voice chat's player list until a relog.", e.toString());
                onVanish = onUnvanish = null;
            }
        }
        return onVanish != null && onUnvanish != null;
    }
}
