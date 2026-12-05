package net.ledok.eden_ld.prompt;

import net.fabricmc.fabric.api.entity.event.v1.ServerEntityWorldChangeEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.api.prompt.EdenClickPrompts.Anchor;
import net.ledok.eden_ld.api.prompt.EdenClickPrompts.Prompt;
import net.ledok.eden_ld.prompt.ClickPromptPayloads.ClickPromptPressed;
import net.ledok.eden_ld.prompt.ClickPromptPayloads.HideClickPrompt;
import net.ledok.eden_ld.prompt.ClickPromptPayloads.ShowClickPrompt;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

/**
 * Click prompts on the server (1.3.148; other mods use {@link net.ledok.eden_ld.api.prompt.EdenClickPrompts}). Keeps
 * what each player is shown, checks presses (shown, enabled, rate limit, a WORLD anchor's distance) and hands them to
 * the id namespace's handler. A player's prompts go on logout, dimension change, death and respawn. Server thread.
 */
public final class ClickPrompts {

    /** At most one press per player in this many milliseconds. */
    static final long PRESS_GAP_MS = 500;
    /** Blocks of slack over a WORLD anchor's max distance for a press (the client's position runs a little ahead). */
    private static final double WORLD_SLACK = 2;

    private static final PromptState<ResourceLocation, Prompt> STATE = new PromptState<>(PRESS_GAP_MS);
    private static final Map<String, BiConsumer<ServerPlayer, ResourceLocation>> HANDLERS = new ConcurrentHashMap<>();

    private ClickPrompts() {
    }

    public static void initialize() {
        ClickPromptPayloads.register();
        ServerPlayNetworking.registerGlobalReceiver(ClickPromptPressed.TYPE,
                (payload, context) -> pressed(context.player(), payload.id()));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) ->
                net.ledok.eden_ld.util.OnServerThread.run(server, () -> STATE.forget(handler.getPlayer().getUUID())));
        ServerEntityWorldChangeEvents.AFTER_PLAYER_CHANGE_WORLD.register((player, origin, destination) -> hideAll(player));
        ServerLivingEntityEvents.AFTER_DEATH.register((entity, source) -> {
            if (entity instanceof ServerPlayer player) {
                hideAll(player);
            }
        });
        ServerPlayerEvents.AFTER_RESPAWN.register((oldPlayer, newPlayer, alive) -> hideAll(newPlayer));
        ServerLifecycleEvents.SERVER_STOPPED.register(server -> STATE.reset());
        ClickPromptCommand.initialize();
    }

    public static boolean isSupported(ServerPlayer player) {
        return ServerPlayNetworking.canSend(player, ShowClickPrompt.TYPE);
    }

    public static boolean show(ServerPlayer player, Prompt prompt) {
        if (!isSupported(player)) {
            return false;
        }
        if (STATE.put(player.getUUID(), prompt.id(), prompt) != PromptState.Change.SAME) {
            ServerPlayNetworking.send(player, new ShowClickPrompt(prompt));
        }
        return true;
    }

    public static void hide(ServerPlayer player, ResourceLocation id) {
        if (STATE.remove(player.getUUID(), id) && isSupported(player)) {
            ServerPlayNetworking.send(player, new HideClickPrompt(Optional.of(id)));
        }
    }

    public static void hideAll(ServerPlayer player) {
        if (STATE.clear(player.getUUID()) && isSupported(player)) {
            ServerPlayNetworking.send(player, HideClickPrompt.ALL);
        }
    }

    @Nullable
    public static Prompt shown(ServerPlayer player, ResourceLocation id) {
        return STATE.get(player.getUUID(), id);
    }

    public static void onPressed(String namespace, BiConsumer<ServerPlayer, ResourceLocation> handler) {
        if (HANDLERS.put(namespace, handler) != null) {
            EdenLD.LOGGER.warn("[ClickPrompts] The press handler for '{}' was replaced.", namespace);
        }
    }

    private static void pressed(ServerPlayer player, ResourceLocation id) {
        Prompt prompt = STATE.get(player.getUUID(), id);
        if (prompt == null || !prompt.enabled() || !player.isAlive() || !inReach(player, prompt.anchor())) {
            return;
        }
        if (!STATE.tryPress(player.getUUID(), System.currentTimeMillis())) {
            return;
        }
        BiConsumer<ServerPlayer, ResourceLocation> handler = HANDLERS.get(id.getNamespace());
        if (handler == null) {
            EdenLD.LOGGER.debug("[ClickPrompts] No press handler for {}.", id);
            return;
        }
        try {
            handler.accept(player, id);
        } catch (RuntimeException e) {
            EdenLD.LOGGER.error("[ClickPrompts] The press handler for {} failed.", id, e);
        }
    }

    private static boolean inReach(ServerPlayer player, Anchor anchor) {
        if (anchor.kind() != Anchor.Kind.WORLD || anchor.maxDistance() <= 0 || anchor.pos() == null) {
            return true;
        }
        double reach = anchor.maxDistance() + WORLD_SLACK;
        return player.position().distanceToSqr(anchor.pos()) <= reach * reach;
    }
}
