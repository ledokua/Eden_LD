package net.ledok.eden_ld.minestar;

import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.data.registries.VanillaRegistries;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.alchemy.Potions;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Shop items parse and split as /give does (1.3.174). */
class ShopItemsTest {

    private static HolderLookup.Provider registries;

    @BeforeAll
    static void boot() {
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        registries = VanillaRegistries.createLookup();
    }

    @Test
    void splitsIntoMaxStacks() throws Exception {
        List<ItemStack> lapis = ShopItems.stacks(registries, "minecraft:lapis_lazuli", "", 100);
        assertEquals(2, lapis.size());
        assertEquals(64, lapis.get(0).getCount());
        assertEquals(36, lapis.get(1).getCount());
        assertEquals(Items.LAPIS_LAZULI, lapis.get(0).getItem());
        assertEquals(8, ShopItems.stacks(registries, "ender_pearl", " ", 128).size());
    }

    @Test
    void readsComponentsLikeGive() throws Exception {
        List<ItemStack> potions = ShopItems.stacks(registries, "minecraft:potion",
                "minecraft:potion_contents={potion:\"minecraft:healing\"}", 4);
        assertEquals(4, potions.size());
        for (ItemStack potion : potions) {
            assertEquals(1, potion.getCount());
            assertTrue(potion.get(DataComponents.POTION_CONTENTS).is(Potions.HEALING));
        }
    }

    @Test
    void acceptsDataWithOrWithoutBrackets() throws Exception {
        String bare = "minecraft:potion_contents={potion:\"minecraft:healing\"}";
        for (String data : new String[]{bare, "[" + bare + "]", "  [ " + bare + " ]  "}) {
            List<ItemStack> potions = ShopItems.stacks(registries, "minecraft:potion", data, 1);
            assertEquals(1, potions.size());
            assertTrue(potions.get(0).get(DataComponents.POTION_CONTENTS).is(Potions.HEALING));
        }
        assertEquals("minecraft:potion[" + bare + "]", ShopItems.describe("minecraft:potion", "[" + bare + "]"));
        assertEquals("minecraft:potion[" + bare + "]", ShopItems.describe("minecraft:potion", bare));
        assertEquals(1, ShopItems.stacks(registries, "minecraft:stone", "[]", 1).size());
    }

    @Test
    void refusesBadInput() {
        assertThrows(Exception.class, () -> ShopItems.stacks(registries, "minecraft:no_such_item", "", 1));
        assertThrows(Exception.class, () -> ShopItems.stacks(registries, "minecraft:stone", "not_a_component=1", 1));
        assertThrows(Exception.class, () -> ShopItems.stacks(registries, "minecraft:stone", "", 0));
        assertThrows(Exception.class, () -> ShopItems.stacks(registries, "", "", 1));
        assertThrows(Exception.class, () -> ShopItems.stacks(registries, "minecraft:stone", "]x[", 1));
    }
}
