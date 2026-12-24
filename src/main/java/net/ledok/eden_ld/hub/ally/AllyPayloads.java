package net.ledok.eden_ld.hub.ally;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.ledok.eden_ld.EdenLD;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.UUID;

/**
 * The ally frames' packets, server to client only ({@link AllySync}). Two, because books change rarely and health
 * several times a second. Each always carries the whole list.
 */
public final class AllyPayloads {

    /** Allies per player at most (a full raid group is smaller). */
    public static final int MAX = 16;
    private static final int MAX_NAME = 64;

    public enum State { ALIVE, DOWNED, OUT, OFFLINE }

    private AllyPayloads() {
    }

    static void register() {
        PayloadTypeRegistry.playS2C().register(Health.TYPE, Health.CODEC);
        PayloadTypeRegistry.playS2C().register(Books.TYPE, Books.CODEC);
    }

    private static ResourceLocation id(String path) {
        return ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, path);
    }

    /**
     * One ally.
     *
     * @param grey     their grey health (1.3.187, Grey Health): lost health that can still come back
     * @param seconds for DOWNED: seconds until they're back (-1 unknown)
     */
    public record Ally(UUID uuid, String name, float health, float maxHealth, float absorption, float grey, State state,
                       int seconds) {

        static final StreamCodec<RegistryFriendlyByteBuf, Ally> CODEC = StreamCodec.of(
                (buf, ally) -> {
                    UUIDUtil.STREAM_CODEC.encode(buf, ally.uuid());
                    buf.writeUtf(ally.name(), MAX_NAME);
                    buf.writeFloat(ally.health());
                    buf.writeFloat(ally.maxHealth());
                    buf.writeFloat(ally.absorption());
                    buf.writeFloat(ally.grey());
                    buf.writeEnum(ally.state());
                    buf.writeVarInt(ally.seconds() + 1);
                },
                buf -> new Ally(UUIDUtil.STREAM_CODEC.decode(buf), buf.readUtf(MAX_NAME), buf.readFloat(), buf.readFloat(),
                        buf.readFloat(), buf.readFloat(), buf.readEnum(State.class), buf.readVarInt() - 1));
    }

    /**
     * S2C: the player's allies with their health; an empty list hides the frames. {@code ally_health_v2} since 1.3.187
     * (grey added): a 1.3.186 game doesn't have it, so it shows no Eden frames and Arenas keeps its own sidebar there.
     */
    public record Health(List<Ally> allies) implements CustomPacketPayload {
        public static final Type<Health> TYPE = new Type<>(id("ally_health_v2"));
        static final StreamCodec<RegistryFriendlyByteBuf, Health> CODEC =
                Ally.CODEC.apply(ByteBufCodecs.list(MAX)).map(Health::new, Health::allies);

        @Override
        public Type<Health> type() {
            return TYPE;
        }
    }

    /** One ally's spell book: a bare item with only the data its picture needs (never empty). */
    public record Book(UUID uuid, ItemStack book) {
        static final StreamCodec<RegistryFriendlyByteBuf, Book> CODEC = StreamCodec.composite(
                UUIDUtil.STREAM_CODEC, Book::uuid, ItemStack.STREAM_CODEC, Book::book, Book::new);
    }

    /** S2C: the spell books the player's allies wear; an ally who isn't in it shows none. */
    public record Books(List<Book> books) implements CustomPacketPayload {
        public static final Type<Books> TYPE = new Type<>(id("ally_books"));
        static final StreamCodec<RegistryFriendlyByteBuf, Books> CODEC =
                Book.CODEC.apply(ByteBufCodecs.list(MAX)).map(Books::new, Books::books);

        @Override
        public Type<Books> type() {
            return TYPE;
        }
    }
}
