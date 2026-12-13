package com.huanghuang.rsintegration.crafting.tree;

import com.huanghuang.rsintegration.testutil.BootstrapTest;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

/** 同一槽位被拆成多行时，每一行都必须能拿到候选与材料锁键。 */
class JeiSubtreeBuilderMatchTest extends BootstrapTest {

    @Test
    void splitRowsOfTheSameSlotShareTheMatchedPort() {
        List<Ingredient> ingredients = List.of(
                Ingredient.of(Items.STONE, Items.GRANITE, Items.DIORITE),
                Ingredient.of(Items.STICK, Items.BLAZE_ROD));
        boolean[] used = new boolean[ingredients.size()];

        assertEquals(0, JeiSubtreeBuilder.matchPort(ingredients, used, new ItemStack(Items.STONE)));
        used[0] = true;
        assertEquals(0, JeiSubtreeBuilder.matchPort(ingredients, used, new ItemStack(Items.GRANITE)));
        assertEquals(0, JeiSubtreeBuilder.matchPort(ingredients, used, new ItemStack(Items.DIORITE)));
        assertEquals(1, JeiSubtreeBuilder.matchPort(ingredients, used, new ItemStack(Items.STICK)));
    }

    @Test
    void singleCandidateAndUnknownItemsAreNotCarousels() {
        List<Ingredient> ingredients = List.of(Ingredient.of(Items.STICK),
                Ingredient.of(Items.STONE, Items.GRANITE));
        boolean[] used = new boolean[ingredients.size()];

        assertEquals(-1, JeiSubtreeBuilder.matchPort(ingredients, used, new ItemStack(Items.STICK)));
        assertEquals(-1, JeiSubtreeBuilder.matchPort(ingredients, used, new ItemStack(Items.DIAMOND)));
        assertEquals(1, JeiSubtreeBuilder.matchPort(ingredients, used, new ItemStack(Items.GRANITE)));
    }
}
