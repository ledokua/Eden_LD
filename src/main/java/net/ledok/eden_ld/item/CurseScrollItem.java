package net.ledok.eden_ld.item;

import net.ledok.eden_ld.EdenLD;
import net.ledok.eden_ld.rental.RentalItems;
import net.ledok.eden_ld.tutorial.Tutorial;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.tags.TagKey;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ClickAction;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.item.enchantment.Enchantment;
import net.minecraft.world.item.enchantment.EnchantmentHelper;
import net.minecraft.world.item.enchantment.ItemEnchantments;
import net.minecraft.world.level.Level;

import java.util.ArrayList;
import java.util.List;

/**
 * Player suggestion #74 (LeDok 2026-12-23): a scroll that takes the curses off one item and nothing else. Every other
 * enchantment stays, and the item can't break or be lost. The curses it removes are the enchantment tag
 * {@code eden_ld:removed_by_curse_scroll}, which holds {@code #minecraft:curse} (LeDok: "Remove all", so other mods'
 * curses count too, Passable Foliage's useful Leaf Walker included; a datapack can change the list). An enchanted book
 * loses them from its stored enchantments.
 * <p>
 * Because some curses are wanted (Leaf Walker), the first click only names what would go ("Removes from X: …, click
 * again"); a second click on the same item within {@link #CONFIRM_TICKS} removes them. Both sides keep this state per
 * player, so the client's prediction matches the server.
 * <p>
 * Two ways to use it, one scroll per item:
 * <ul>
 *   <li>With the scroll on the cursor, right-click the item in any slot. This works on worn armor too, which Curse of
 *   Binding won't let the player take off. The click override runs before the slot's own pickup check.</li>
 *   <li>Hold the scroll in the main hand and the item in the off hand, then use the scroll.</li>
 * </ul>
 * It never touches rented gear ({@link RentalItems}), and it does nothing in the tutorial (its dimension, or while the
 * tutorial holds the player's own items). The client runs the same checks to predict the click, and the server decides.
 * No recipe or loot yet: price and source come later as data (a shop entry, a loot table or a recipe).
 */
public final class CurseScrollItem extends Item {

    /** The curses the scroll removes: {@code #minecraft:curse} by default. */
    public static final TagKey<Enchantment> REMOVED = TagKey.create(Registries.ENCHANTMENT,
            ResourceLocation.fromNamespaceAndPath(EdenLD.MOD_ID, "removed_by_curse_scroll"));

    /** How long a first click waits for the confirming second one: 5 s. */
    static final int CONFIRM_TICKS = 100;

    /** A player's first click: which stack it was on and when. */
    private record Armed(ItemStack target, long tick) {
    }

    /**
     * One map per side: {@code Entity.equals} compares entity ids, and in singleplayer the client's and the server's
     * player share one, so a shared map let each side overwrite the other's first click (found by Prisms_LD 2026-12-24).
     */
    private static final java.util.Map<Player, Armed> ARMED_SERVER =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());
    private static final java.util.Map<Player, Armed> ARMED_CLIENT =
            java.util.Collections.synchronizedMap(new java.util.WeakHashMap<>());

    private static java.util.Map<Player, Armed> armed(Player player) {
        return player.level().isClientSide() ? ARMED_CLIENT : ARMED_SERVER;
    }

    public CurseScrollItem(Properties properties) {
        super(properties);
    }

    /** Right-click with the scroll on the cursor onto an item in a slot (as a bundle takes items). */
    @Override
    public boolean overrideStackedOnOther(ItemStack scroll, Slot slot, ClickAction action, Player player) {
        if (action != ClickAction.SECONDARY) {
            return false;
        }
        ItemStack target = slot.getItem();
        if (!mayCleanse(player, target)) {
            return false;
        }
        if (confirmed(player, target)) {
            cleanse(player, scroll, target);
            slot.setChanged();
        }
        return true;
    }

    /** Scroll in the main hand, the cursed item in the off hand. */
    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack scroll = player.getItemInHand(hand);
        if (hand != InteractionHand.MAIN_HAND) {
            return InteractionResultHolder.pass(scroll);
        }
        ItemStack target = player.getOffhandItem();
        if (!mayCleanse(player, target)) {
            if (!level.isClientSide()) {
                player.displayClientMessage(Component.translatable("item.eden_ld.curse_scroll.nothing"), true);
            }
            return InteractionResultHolder.fail(scroll);
        }
        if (confirmed(player, target)) {
            cleanse(player, scroll, target);
        }
        return InteractionResultHolder.sidedSuccess(scroll, level.isClientSide());
    }

    /** Whether the scroll may work on this item for this player: it has a removable curse and isn't rented or tutorial gear. */
    public static boolean mayCleanse(Player player, ItemStack target) {
        if (target.isEmpty() || target.getItem() instanceof CurseScrollItem || RentalItems.isRental(target)) {
            return false;
        }
        if (Tutorial.isTutorialDimension(player.level().dimension())
                || player instanceof ServerPlayer server && Tutorial.isActive(server)) {
            return false;
        }
        return !removable(target).isEmpty();
    }

    /**
     * True on the second click on the same stack within {@link #CONFIRM_TICKS}; on a first click it remembers the stack
     * and tells the player which curses would go.
     */
    private static boolean confirmed(Player player, ItemStack target) {
        long now = player.level().getGameTime();
        Armed armed = armed(player).get(player);
        if (armed != null && armed.target() == target && now - armed.tick() <= CONFIRM_TICKS) {
            armed(player).remove(player);
            return true;
        }
        armed(player).put(player, new Armed(target, now));
        if (player instanceof ServerPlayer server) {
            server.displayClientMessage(Component.translatable("item.eden_ld.curse_scroll.confirm",
                    target.getHoverName(), names(removable(target))), true);
        }
        return false;
    }

    /** "Curse of Binding, Leaf Walker": the curses' names, joined. */
    private static Component names(List<Holder<Enchantment>> curses) {
        net.minecraft.network.chat.MutableComponent joined = Component.empty();
        for (int i = 0; i < curses.size(); i++) {
            if (i > 0) {
                joined.append(", ");
            }
            joined.append(curses.get(i).value().description());
        }
        return joined;
    }

    /** The item's enchantments (or a book's stored ones) that the scroll takes off. */
    public static List<Holder<Enchantment>> removable(ItemStack stack) {
        List<Holder<Enchantment>> found = new ArrayList<>();
        ItemEnchantments enchantments = EnchantmentHelper.getEnchantmentsForCrafting(stack);
        for (Holder<Enchantment> enchantment : enchantments.keySet()) {
            if (enchantment.is(REMOVED)) {
                found.add(enchantment);
            }
        }
        return found;
    }

    private static void cleanse(Player player, ItemStack scroll, ItemStack target) {
        List<Holder<Enchantment>> removed = removable(target);
        EnchantmentHelper.updateEnchantments(target, mutable -> mutable.removeIf(enchantment -> enchantment.is(REMOVED)));
        scroll.consume(1, player);
        player.playSound(SoundEvents.ENCHANTMENT_TABLE_USE, 1.0f, 1.2f);
        if (player instanceof ServerPlayer server) {
            server.displayClientMessage(Component.translatable("item.eden_ld.curse_scroll.done", target.getHoverName()), true);
            EdenLD.LOGGER.info("[CurseScroll] {} removed {} from {}.", server.getGameProfile().getName(),
                    removed.stream().map(holder -> holder.unwrapKey().map(key -> key.location().toString()).orElse("?")).toList(),
                    target.getItem().builtInRegistryHolder().key().location());
        }
    }

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> lines, TooltipFlag flag) {
        lines.add(Component.translatable("item.eden_ld.curse_scroll.tooltip.1").withStyle(net.minecraft.ChatFormatting.GRAY));
        lines.add(Component.translatable("item.eden_ld.curse_scroll.tooltip.2").withStyle(net.minecraft.ChatFormatting.GRAY));
        lines.add(Component.translatable("item.eden_ld.curse_scroll.tooltip.3").withStyle(net.minecraft.ChatFormatting.DARK_GRAY));
    }
}
