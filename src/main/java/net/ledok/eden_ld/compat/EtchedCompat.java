package net.ledok.eden_ld.compat;

import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.hub.profile.LevelPerks;
import net.ledok.eden_ld.hub.profile.ProfileLevels;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;

import java.util.function.ToIntFunction;

/**
 * Etched (server-audio build, 5.1.0+server-audio.3 and later): the Minestar level perk {@code etched_song_slots}
 * (profile.level_perks) is added to Etched's song slot limit through its {@code SongSlotBonuses} API, by reflection
 * (no compile dependency). Etched asks on every slot check, so the bonus follows the level Eden last saw (profile
 * refresh every profile.refresh_minutes). An older Etched without the API just logs that and gives no bonus.
 */
public final class EtchedCompat {

    private static final ResourceLocation ID = ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, "minestar_level");

    private EtchedCompat() {
    }

    public static void initialize() {
        if (!FabricLoader.getInstance().isModLoaded("etched")) {
            return;
        }
        ToIntFunction<ServerPlayer> bonus = player -> player.getServer() == null ? 0
                : ProfileLevels.perk(player.getServer(), player.getUUID(), LevelPerks.Kind.ETCHED_SONG_SLOTS);
        try {
            Class.forName("gg.moonflower.etched.api.audio.SongSlotBonuses")
                    .getMethod("register", ResourceLocation.class, ToIntFunction.class)
                    .invoke(null, ID, bonus);
            EdenLD.LOGGER.info("[Etched] Song slots follow the Minestar level perk etched_song_slots.");
        } catch (ClassNotFoundException | NoSuchMethodException e) {
            EdenLD.LOGGER.warn("[Etched] This Etched has no SongSlotBonuses API (needs server-audio.3+); no level song slots.");
        } catch (Exception e) {
            EdenLD.LOGGER.error("[Etched] Couldn't register the level song slot bonus.", e);
        }
    }
}
