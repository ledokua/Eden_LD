package net.ledok.eden_ld.client.clientcheck;

import net.fabricmc.fabric.api.client.networking.v1.ClientConfigurationNetworking;
import net.fabricmc.loader.api.FabricLoader;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.clientcheck.ClientCheck;
import net.minecraft.client.gui.screens.Screen;

import java.nio.file.Files;
import java.nio.file.Path;

/** The game's side of the outdated-pack check (1.3.180): answers with its pack version, shows the screen. */
public final class ClientCheckClient {

    private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve(EdenLD.MOD_ID).resolve("pack_version.txt");

    private ClientCheckClient() {
    }

    public static void register() {
        ClientConfigurationNetworking.registerGlobalReceiver(ClientCheck.Ask.TYPE,
                (payload, context) -> context.responseSender().sendPacket(new ClientCheck.Answer(packVersion())));
    }

    /** {@code config/eden_ld/pack_version.txt} as a number; 0 when it is missing or not a number. */
    public static int packVersion() {
        try {
            return Files.isRegularFile(FILE) ? Integer.parseInt(Files.readString(FILE).trim()) : 0;
        } catch (Exception e) {
            EdenLD.LOGGER.warn("[ClientCheck] Can't read {}: {}", FILE, e.toString());
            return 0;
        }
    }

    /** Eden's screen in place of the plain disconnect screen when the server turned this game away as outdated. */
    public static Screen replace(Screen next) {
        if (next instanceof net.minecraft.client.gui.screens.DisconnectedScreen d
                && ClientCheck.isOutdatedReason(((net.ledok.eden_ld.mixin.DisconnectedScreenAccessor) d).eden_ld$details().reason())) {
            return new OutdatedClientScreen();
        }
        return next;
    }
}
