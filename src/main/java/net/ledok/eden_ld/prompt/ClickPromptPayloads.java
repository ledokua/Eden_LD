package net.ledok.eden_ld.prompt;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.api.prompt.EdenClickPrompts.Anchor;
import net.ledok.eden_ld.api.prompt.EdenClickPrompts.Prompt;
import net.ledok.eden_ld.api.prompt.EdenClickPrompts.Style;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.ComponentSerialization;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.phys.Vec3;

import java.util.Optional;

/**
 * Click prompts' packets (1.3.148, {@link ClickPrompts}): S2C show (the whole prompt; an id already shown is updated in
 * place), S2C hide (one id, or all), C2S pressed.
 */
public final class ClickPromptPayloads {

    private ClickPromptPayloads() {
    }

    public static void register() {
        PayloadTypeRegistry.playS2C().register(ShowClickPrompt.TYPE, ShowClickPrompt.CODEC);
        PayloadTypeRegistry.playS2C().register(HideClickPrompt.TYPE, HideClickPrompt.CODEC);
        PayloadTypeRegistry.playC2S().register(ClickPromptPressed.TYPE, ClickPromptPressed.CODEC);
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, path);
    }

    private static final StreamCodec<RegistryFriendlyByteBuf, Optional<Component>> OPTIONAL_TEXT =
            ByteBufCodecs.optional(ComponentSerialization.STREAM_CODEC);

    private static final StreamCodec<RegistryFriendlyByteBuf, Anchor> ANCHOR = StreamCodec.of(
            (buf, a) -> {
                buf.writeVarInt(a.kind().ordinal());
                if (a.kind() == Anchor.Kind.WORLD) {
                    Vec3 pos = a.pos();
                    buf.writeDouble(pos.x);
                    buf.writeDouble(pos.y);
                    buf.writeDouble(pos.z);
                    buf.writeDouble(a.maxDistance());
                }
            },
            buf -> {
                Anchor.Kind[] kinds = Anchor.Kind.values();
                int ordinal = buf.readVarInt();
                Anchor.Kind kind = ordinal >= 0 && ordinal < kinds.length ? kinds[ordinal] : Anchor.Kind.HUD_CENTER_LOW;
                if (kind == Anchor.Kind.WORLD) {
                    return Anchor.world(new Vec3(buf.readDouble(), buf.readDouble(), buf.readDouble()), buf.readDouble());
                }
                return Anchor.HUD_CENTER_LOW;
            });

    private static final StreamCodec<RegistryFriendlyByteBuf, Prompt> PROMPT = StreamCodec.of(
            (buf, p) -> {
                ResourceLocation.STREAM_CODEC.encode(buf, p.id());
                ComponentSerialization.STREAM_CODEC.encode(buf, p.title());
                OPTIONAL_TEXT.encode(buf, Optional.ofNullable(p.subtitle()));
                buf.writeVarInt(p.style().ordinal());
                ANCHOR.encode(buf, p.anchor());
                buf.writeBoolean(p.enabled());
                OPTIONAL_TEXT.encode(buf, Optional.ofNullable(p.disabledReason()));
            },
            buf -> {
                ResourceLocation id = ResourceLocation.STREAM_CODEC.decode(buf);
                Component title = ComponentSerialization.STREAM_CODEC.decode(buf);
                Component subtitle = OPTIONAL_TEXT.decode(buf).orElse(null);
                Style[] styles = Style.values();
                int ordinal = buf.readVarInt();
                Style style = ordinal >= 0 && ordinal < styles.length ? styles[ordinal] : Style.NEUTRAL;
                Anchor anchor = ANCHOR.decode(buf);
                boolean enabled = buf.readBoolean();
                Component reason = OPTIONAL_TEXT.decode(buf).orElse(null);
                return new Prompt(id, title, subtitle, style, anchor, enabled, reason);
            });

    /** S2C: show the prompt, or update it in place when its id is shown already. */
    public record ShowClickPrompt(Prompt prompt) implements CustomPacketPayload {
        public static final Type<ShowClickPrompt> TYPE = new Type<>(ClickPromptPayloads.id("click_prompt_show"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ShowClickPrompt> CODEC =
                PROMPT.map(ShowClickPrompt::new, ShowClickPrompt::prompt);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** S2C: take that prompt away; no id = all of them. */
    public record HideClickPrompt(Optional<ResourceLocation> id) implements CustomPacketPayload {
        public static final HideClickPrompt ALL = new HideClickPrompt(Optional.empty());
        public static final Type<HideClickPrompt> TYPE = new Type<>(ClickPromptPayloads.id("click_prompt_hide"));
        public static final StreamCodec<RegistryFriendlyByteBuf, HideClickPrompt> CODEC = StreamCodec.composite(
                ByteBufCodecs.optional(ResourceLocation.STREAM_CODEC), HideClickPrompt::id, HideClickPrompt::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }

    /** C2S: the player pressed that prompt (the server checks it is shown and enabled). */
    public record ClickPromptPressed(ResourceLocation id) implements CustomPacketPayload {
        public static final Type<ClickPromptPressed> TYPE = new Type<>(ClickPromptPayloads.id("click_prompt_pressed"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ClickPromptPressed> CODEC = StreamCodec.composite(
                ResourceLocation.STREAM_CODEC, ClickPromptPressed::id, ClickPromptPressed::new);

        @Override
        public Type<? extends CustomPacketPayload> type() {
            return TYPE;
        }
    }
}
