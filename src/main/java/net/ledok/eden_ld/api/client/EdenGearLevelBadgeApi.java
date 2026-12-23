package net.ledok.eden_ld.api.client;

import net.ledok.eden_ld.client.GearLevelBadge;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.world.item.ItemStack;

/**
 * The gear level badge ("Lv. 80" in the gear tier's color, {@link GearLevelBadge}) for other mods' screens that draw
 * items themselves, such as Economy_LD's shop and auction (player suggestion #75). It is the same badge as in container
 * slots, and it follows the player's Settings → Appearance switch. Client only, render thread; source-stable since
 * 1.3.182.
 * <p>
 * Without a compile dependency, look it up by reflection once:
 * {@code Class.forName("net.ledok.eden_ld.api.client.EdenGearLevelBadgeApi").getMethod("draw", GuiGraphics.class,
 * ItemStack.class, float.class, float.class, float.class)}.
 */
public final class EdenGearLevelBadgeApi {

    private EdenGearLevelBadgeApi() {
    }

    /**
     * Draws the badge over an item icon whose top-left corner is at {@code (x, y)} and that is {@code size} wide (16 for
     * a normal slot; VectorLib's {@code ItemStackNode} size). Call it right after the item is drawn, before its count
     * and durability bar if you draw those. It draws nothing for items without a level, stacks of more than one, or when
     * the player switched the badge off. The badge is flushed at once, so a later layer (a tooltip) covers it.
     */
    public static void draw(GuiGraphics graphics, ItemStack stack, float x, float y, float size) {
        if (stack.isEmpty() || !GearLevelBadge.enabled()) {
            return;
        }
        graphics.pose().pushPose();
        graphics.pose().translate(x, y, 0);
        float scale = size / 16f;
        if (scale != 1) {
            graphics.pose().scale(scale, scale, 1);
        }
        GearLevelBadge.draw(graphics, Minecraft.getInstance().font, stack, 0, 0);
        graphics.pose().popPose();
        graphics.flush();
    }

    /** Whether the player has the badge switched on (Settings → Appearance). */
    public static boolean enabled() {
        return GearLevelBadge.enabled();
    }
}
