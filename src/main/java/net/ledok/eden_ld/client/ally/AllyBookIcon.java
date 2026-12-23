package net.ledok.eden_ld.client.ally;

import com.mojang.blaze3d.platform.NativeImage;
import net.ledok.vectorlib.client.canvas.CanvasNode;
import net.ledok.vectorlib.client.canvas.ImageNode;
import net.ledok.vectorlib.client.canvas.ItemStackNode;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Map;

/**
 * A spell book's icon and class color for an ally frame. Flat icons (every book in the pack) are drawn as a
 * plain picture: cheaper than an item, it fades with a downed ally, and nothing drawn later ends up behind it. The
 * icon's texture is read once per kind of book, for its color.
 *
 * @param texture null: not a flat icon, drawn as an item
 */
record AllyBookIcon(@Nullable ResourceLocation texture, int width, int height, int color) {
    /** The bar of an ally without a book. */
    static final int NO_CLASS = 0xFF96342C;

    private static final Map<ResourceLocation, AllyBookIcon> KNOWN = new HashMap<>();

    static AllyBookIcon of(ItemStack book) {
        Minecraft mc = Minecraft.getInstance();
        BakedModel model = mc.getItemRenderer().getModel(book, mc.level, null, 0);
        boolean flat = !model.isGui3d() && !model.isCustomRenderer();
        ResourceLocation sprite = model.getParticleIcon().contents().name();
        AllyBookIcon icon = KNOWN.computeIfAbsent(sprite, AllyBookIcon::read);
        return flat || icon.texture == null ? icon : new AllyBookIcon(null, 0, 0, icon.color);
    }

    private static AllyBookIcon read(ResourceLocation sprite) {
        ResourceLocation file = sprite.withPath(path -> "textures/" + path + ".png");
        try (InputStream in = Minecraft.getInstance().getResourceManager().open(file);
             NativeImage image = NativeImage.read(in)) {
            int side = Math.min(image.getWidth(), image.getHeight()); // an animated icon: its first frame
            int[] pixels = new int[side * side];
            for (int i = 0; i < pixels.length; i++) {
                int abgr = image.getPixelRGBA(i % side, i / side);
                pixels[i] = abgr & 0xFF00FF00 | (abgr & 0xFF) << 16 | abgr >> 16 & 0xFF;
            }
            return new AllyBookIcon(file, image.getWidth(), image.getHeight(),
                AllyFrameLayout.classColor(pixels, NO_CLASS));
        } catch (IOException e) {
            return new AllyBookIcon(null, 0, 0, NO_CLASS);
        }
    }

    CanvasNode node(ItemStack book, float x, float y) {
        if (texture == null) {
            return ItemStackNode.of(book, x, y).decorations(false).stackTooltip(false);
        }
        int side = Math.min(width, height);
        return ImageNode.of(texture, x, y, 16, 16, width, height).region(0, 0, side, side);
    }
}
