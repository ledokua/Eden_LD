package net.ledok.eden_ld.hub.moderation;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.ledok.eden_ld.compat.LuckPermsCompat;
import net.ledok.eden_ld.hub.HubPayloads;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Other mods' sections in the Moderation window (1.3.162), server half: section id → permission node
 * ({@code EdenModerationApi.registerSection}). Which ones a staff member may use goes to their client in
 * {@link HubPayloads.ModSections}, just before the window's {@link HubPayloads.ModInfo}; the client half
 * ({@code api.client.EdenModerationSections}) builds them. A registered node alone opens the window.
 */
public final class ModerationSections {

    private static final Map<String, String> NODES = new LinkedHashMap<>();

    private ModerationSections() {
    }

    public static synchronized void register(String id, String permissionNode) {
        NODES.put(id, permissionNode);
    }

    /** The registered sections {@code player} may use (the node when set, else op level 2), in registration order. */
    public static synchronized List<String> allowed(ServerPlayer player) {
        List<String> ids = new ArrayList<>();
        for (Map.Entry<String, String> entry : NODES.entrySet()) {
            if (LuckPermsCompat.hasPermission(player, entry.getValue())) {
                ids.add(entry.getKey());
            }
        }
        return ids;
    }

    /** Whether {@code player} may use any registered section (opens the window by itself). */
    public static synchronized boolean any(ServerPlayer player) {
        for (String node : NODES.values()) {
            if (LuckPermsCompat.hasPermission(player, node)) {
                return true;
            }
        }
        return false;
    }

    /** Sends the allowed ids, when the client knows the payload (an older client simply never shows them). */
    public static void send(ServerPlayer player) {
        if (ServerPlayNetworking.canSend(player, HubPayloads.ModSections.TYPE)) {
            ServerPlayNetworking.send(player, new HubPayloads.ModSections(allowed(player)));
        }
    }
}
