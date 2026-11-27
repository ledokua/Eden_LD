package net.ledok.eden_ld.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.ledok.eden_ld.client.GearLevelBadge;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * Report #18: loot gear in a container screen's slots (the inventory, chests, any container) shows its Dungeon
 * Difficulty power level as a small "Lv. N" in the icon's bottom-left corner ({@link GearLevelBadge}). Drawn right
 * before the slot's own decorations (count, durability bar), so it sits over the item and under them. The hotbar HUD
 * and EMI draw their items elsewhere and get no badge.
 */
@Mixin(AbstractContainerScreen.class)
public abstract class ContainerSlotLevelBadgeMixin {

    @WrapOperation(method = "renderSlot", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphics;renderItemDecorations(Lnet/minecraft/client/gui/Font;Lnet/minecraft/world/item/ItemStack;IILjava/lang/String;)V"))
    private void eden_ld$levelBadge(GuiGraphics graphics, Font font, ItemStack stack, int x, int y, String text,
                                    Operation<Void> original) {
        GearLevelBadge.draw(graphics, font, stack, x, y);
        original.call(graphics, font, stack, x, y, text);
    }
}
