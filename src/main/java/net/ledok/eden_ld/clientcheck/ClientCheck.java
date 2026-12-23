package net.ledok.eden_ld.clientcheck;

import net.fabricmc.fabric.api.event.Event;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerConfigurationNetworking;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.config.EdenConfig;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.network.ConfigurationTask;
import net.minecraft.server.network.ServerConfigurationPacketListenerImpl;

import java.util.function.Consumer;

/**
 * Turns away games with an outdated modpack (1.3.180), while they connect and before they enter the world.
 * <p>
 * The pack ships {@code config/eden_ld/pack_version.txt} (one number). The server asks for it in the configuration
 * phase and disconnects a game whose number is below {@code client_check.json} {@code min_pack_version} (0 = off).
 * Games without Eden 1.3.180 can't answer and are turned away too. The reason is a translatable text with the
 * server's message as fallback: Eden 1.3.180+ shows its own screen for it ({@code OutdatedClientScreen}), older games
 * show the fallback text on the plain disconnect screen.
 */
public final class ClientCheck {

    /** The translation key Eden's client recognizes as "your pack is outdated". */
    public static final String REASON_KEY = "eden_ld.outdated.reason";

    private static final ConfigurationTask.Type TASK = new ConfigurationTask.Type(EdenLD.MOD_ID + ":client_check");

    /** Our listener phase, ordered before {@link Event#DEFAULT_PHASE} (and so before Fabric's registry sync). */
    private static final ResourceLocation EARLY_PHASE = ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, "client_check");

    private ClientCheck() {
    }

    /** The server's question. */
    public record Ask() implements CustomPacketPayload {
        public static final Type<Ask> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, "pack_version_ask"));
        public static final StreamCodec<FriendlyByteBuf, Ask> CODEC = StreamCodec.unit(new Ask());

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** The game's answer: its pack version (0 when the file is missing or unreadable). */
    public record Answer(int packVersion) implements CustomPacketPayload {
        public static final Type<Answer> TYPE = new Type<>(ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, "pack_version"));
        public static final StreamCodec<FriendlyByteBuf, Answer> CODEC =
                ByteBufCodecs.VAR_INT.<FriendlyByteBuf>cast().map(Answer::new, Answer::packVersion);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    private record AskTask() implements ConfigurationTask {
        @Override
        public void start(Consumer<Packet<?>> send) {
            send.accept(ServerConfigurationNetworking.createS2CPacket(new Ask()));
        }

        @Override
        public Type type() {
            return TASK;
        }
    }

    public static void initialize() {
        PayloadTypeRegistry.configurationS2C().register(Ask.TYPE, Ask.CODEC);
        PayloadTypeRegistry.configurationC2S().register(Answer.TYPE, Answer.CODEC);
        // 1.3.182: /reload reads client_check.json again (min_pack_version back to 0 without a restart).
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents.END_DATA_PACK_RELOAD.register(
                (server, resources, success) -> EdenLD.CONFIG.reloadClientCheck());

        // 1.3.183: in BEFORE_CONFIGURE, in a phase before the default one. Fabric's registry sync adds its task in
        // BEFORE_CONFIGURE (default phase), and an old game that lacks one of our new items (1.3.182 curse_scroll)
        // would get Fabric's "missing registry entries" disconnect before it ever saw this question. Tasks run in the
        // order they're added, so the sync starts only after completeTask(TASK). canSend works here: the sync asks it
        // at the same point.
        ServerConfigurationConnectionEvents.BEFORE_CONFIGURE.addPhaseOrdering(EARLY_PHASE, Event.DEFAULT_PHASE);
        ServerConfigurationConnectionEvents.BEFORE_CONFIGURE.register(EARLY_PHASE, (handler, server) -> {
            int min = settings().min_pack_version;
            if (min <= 0) return;
            if (ServerConfigurationNetworking.canSend(handler, Ask.TYPE)) {
                handler.addTask(new AskTask());
            } else {
                turnAway(handler, -1, min);
            }
        });

        ServerConfigurationNetworking.registerGlobalReceiver(Answer.TYPE, (payload, context) -> {
            ServerConfigurationPacketListenerImpl handler = context.networkHandler();
            int min = settings().min_pack_version;
            if (min > 0 && payload.packVersion() < min) {
                turnAway(handler, payload.packVersion(), min);
            } else {
                handler.completeTask(TASK);
            }
        });
    }

    private static EdenConfig.ClientCheck settings() {
        return EdenLD.CONFIG.client_check;
    }

    /** The disconnect reason: Eden's key, with the server's message for games that don't know it. */
    public static Component reason() {
        return Component.translatableWithFallback(REASON_KEY, settings().message);
    }

    /** Whether a disconnect reason is the outdated-pack one (the client swaps in its own screen). */
    public static boolean isOutdatedReason(Component reason) {
        return reason != null && reason.getContents() instanceof TranslatableContents t && REASON_KEY.equals(t.getKey());
    }

    private static void turnAway(ServerConfigurationPacketListenerImpl handler, int has, int min) {
        String name = handler.getOwner() != null ? handler.getOwner().getName() : "?";
        EdenLD.LOGGER.info("[ClientCheck] {} has pack version {}, the server needs {}: turned away.",
                name, has < 0 ? "none (no Eden 1.3.180+)" : has, min);
        handler.disconnect(reason());
    }
}
