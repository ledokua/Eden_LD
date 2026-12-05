package net.ledok.eden_ld.salvage;

import net.minecraft.ChatFormatting;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;

/** Weapon or armor scrap of one tier: what a press leaves of looted gear (tier from its rarity and power level). */
public class ScrapItem extends Item {

    private final int tier;

    public ScrapItem(int tier, Properties properties) {
        super(properties);
        this.tier = tier;
    }

    public int tier() {
        return tier;
    }

    /**
     * Since the 2026-12-05 salvage rework (formula B, in the DataRewriter salvage file) a scrap tier is the average of
     * the item's rarity tier and its power-level band, so the tooltip names the rule, not one band; EMI shows each
     * recipe's own band.
     */
    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag flag) {
        tooltip.add(Component.translatable("item.eden_ld.scrap.tooltip").withStyle(ChatFormatting.GRAY));
    }
}
