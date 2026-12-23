package net.ledok.eden_ld.client.ally;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.HudRenderCallback;
import net.ledok.eden_ld.client.EdenParchment;
import net.ledok.eden_ld.hub.ally.AllyPayloads;
import net.ledok.eden_ld.hub.ally.AllyPayloads.Ally;
import net.ledok.vectorlib.client.canvas.VectorCanvas;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * The ally frames in the game: everyone in the player's party or run ({@link AllyPayloads}, drawn by
 * {@link AllyFrames}), where and how large the player wants them ({@link AllyFramesSettings}). Nothing while there are
 * no allies, with F1, or while {@link AllyFramesScreen} shows them itself.
 */
public final class AllyFramesHud {

    private static List<Ally> allies = List.of();
    private static Map<UUID, ItemStack> books = Map.of();
    /** The drawn frames; null: draw them again. */
    private static @Nullable VectorCanvas canvas;
    private static AllyFrameLayout.@Nullable Spot spot;
    /** What {@link #canvas} and {@link #spot} were made for. */
    private static int madeRevision, madeGuiW, madeGuiH, madeAccent;

    private AllyFramesHud() {
    }

    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(AllyPayloads.Health.TYPE, (payload, context) -> {
            allies = payload.allies();
            canvas = null;
        });
        ClientPlayNetworking.registerGlobalReceiver(AllyPayloads.Books.TYPE, (payload, context) -> {
            Map<UUID, ItemStack> now = new HashMap<>();
            payload.books().forEach(book -> now.put(book.uuid(), book.book()));
            books = now;
            canvas = null;
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> client.execute(() -> {
            allies = List.of();
            books = Map.of();
            canvas = null;
        }));
        HudRenderCallback.EVENT.register((graphics, delta) -> render(graphics));
    }

    static List<Ally> allies() {
        return allies;
    }

    static Map<UUID, ItemStack> books() {
        return books;
    }

    private static void render(GuiGraphics graphics) {
        Minecraft minecraft = Minecraft.getInstance();
        if (allies.isEmpty() || minecraft.options.hideGui || !AllyFramesSettings.show()
                || minecraft.screen instanceof AllyFramesScreen) {
            return;
        }
        int guiW = graphics.guiWidth();
        int guiH = graphics.guiHeight();
        if (canvas == null || madeRevision != AllyFramesSettings.revision() || madeGuiW != guiW || madeGuiH != guiH
                || madeAccent != EdenParchment.ACCENT) {
            madeRevision = AllyFramesSettings.revision();
            madeGuiW = guiW;
            madeGuiH = guiH;
            madeAccent = EdenParchment.ACCENT; // the hub theme's
            canvas = VectorCanvas.create(AllyFrameLayout.width(allies.size()), AllyFrameLayout.height(allies.size()));
            canvas.add(AllyFrames.build(allies, books, AllyFramesSettings.percent()));
            spot = place(guiW, guiH, canvas.width(), canvas.height());
        }
        canvas.renderHud(graphics, spot.x(), spot.y(), spot.scale());
    }

    /** Where frames of this many units go with the player's settings. */
    static AllyFrameLayout.Spot place(int guiW, int guiH, float width, float height) {
        return AllyFrameLayout.place(AllyFramesSettings.x(), AllyFramesSettings.y(), AllyFramesSettings.size() / 100f,
                guiW, guiH, width, height);
    }
}
