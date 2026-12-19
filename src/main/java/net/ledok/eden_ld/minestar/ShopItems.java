package net.ledok.eden_ld.minestar;

import com.mojang.brigadier.StringReader;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.minecraft.commands.arguments.item.ItemInput;
import net.minecraft.commands.arguments.item.ItemParser;
import net.minecraft.core.HolderLookup;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/**
 * A shop product's item as {@code /give} reads it (1.3.174): {@code item} plus {@code [data]}, where {@code data} is
 * the text inside the brackets of the give syntax (e.g. {@code yggdrasil_origins:skin_grant="random_piece"}), split
 * into stacks of the item's max size. Kept apart from {@link ShopClaim} so it can be tested without Minestar.
 */
final class ShopItems {

    private ShopItems() {
    }

    /** The stacks for {@code count} of the item; throws when the id is unknown, the data doesn't parse or count < 1. */
    static List<ItemStack> stacks(HolderLookup.Provider registries, String item, String data, int count)
            throws CommandSyntaxException {
        String id = item == null ? "" : item.trim();
        String components = data == null ? "" : data.trim();
        if (id.isEmpty() || count < 1) {
            throw new IllegalArgumentException("empty item id or count " + count);
        }
        String input = components.isEmpty() ? id : id + "[" + components + "]";
        StringReader reader = new StringReader(input);
        ItemParser.ItemResult result = new ItemParser(registries).parse(reader);
        if (reader.canRead()) {
            throw new IllegalArgumentException("unexpected text after the item: " + reader.getRemaining());
        }
        ItemStack one = new ItemInput(result.item(), result.components()).createItemStack(1, false);
        int max = Math.max(1, one.getMaxStackSize());
        List<ItemStack> stacks = new ArrayList<>();
        for (int left = count; left > 0; left -= max) {
            stacks.add(one.copyWithCount(Math.min(left, max)));
        }
        return stacks;
    }

    /** The {@code /give}-style text of the item, for logs. */
    static String describe(String item, String data) {
        String components = data == null ? "" : data.trim();
        return components.isEmpty() ? String.valueOf(item) : item + "[" + components + "]";
    }
}
