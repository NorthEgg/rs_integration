package com.huanghuang.rsintegration.crafting;

import com.huanghuang.rsintegration.testutil.BootstrapTest;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** 材料锁在指纹键失效时应按值唯一回退，避免界面切换材质被静默忽略。 */
class MaterialLocksValueFallbackTest extends BootstrapTest {
    private static final ResourceLocation RECIPE = new ResourceLocation("rs_integration", "test_planks");

    @Test
    void staleFingerprintFallsBackToUniqueValueMatch() {
        Ingredient planks = Ingredient.of(Items.OAK_PLANKS, Items.BIRCH_PLANKS);
        Ingredient stick = Ingredient.of(Items.STICK);
        Map<String, ItemStack> locks = Map.of(RECIPE + "#stale-fingerprint",
                new ItemStack(Items.BIRCH_PLANKS));

        List<Ingredient> narrowed = MaterialLocks.narrowIngredients(RECIPE,
                List.of(planks, stick), locks);

        assertEquals(1, narrowed.get(0).getItems().length);
        assertTrue(narrowed.get(0).test(new ItemStack(Items.BIRCH_PLANKS)));
        assertSame(stick, narrowed.get(1));
    }

    @Test
    void ambiguousValueMatchNarrowsEveryMatchingSlot() {
        Ingredient planks = Ingredient.of(Items.OAK_PLANKS, Items.BIRCH_PLANKS);
        Ingredient anyPlanks = Ingredient.of(Items.OAK_PLANKS, Items.BIRCH_PLANKS);
        Map<String, ItemStack> locks = Map.of(RECIPE + "#stale-fingerprint",
                new ItemStack(Items.BIRCH_PLANKS));

        List<Ingredient> narrowed = MaterialLocks.narrowIngredients(RECIPE,
                List.of(planks, anyPlanks), locks);

        // 用户选择的是“把这个材料整体切成桦木木板”，两个接受该值的槽位都要收窄。
        assertEquals(1, narrowed.get(0).getItems().length);
        assertEquals(1, narrowed.get(1).getItems().length);
        assertTrue(narrowed.get(0).test(new ItemStack(Items.BIRCH_PLANKS)));
        assertTrue(narrowed.get(1).test(new ItemStack(Items.BIRCH_PLANKS)));
    }

    @Test
    void exactFingerprintStillWins() {
        Ingredient planks = Ingredient.of(Items.OAK_PLANKS, Items.BIRCH_PLANKS);
        Map<String, ItemStack> locks = Map.of(MaterialLocks.key(RECIPE, planks),
                new ItemStack(Items.OAK_PLANKS));

        List<Ingredient> narrowed = MaterialLocks.narrowIngredients(RECIPE,
                List.of(planks), locks);

        assertEquals(1, narrowed.get(0).getItems().length);
        assertTrue(narrowed.get(0).test(new ItemStack(Items.OAK_PLANKS)));
    }

    @Test
    void partialFingerprintHitStillNarrowsRemainingSlotsByValue() {
        // 客户端恢复候选与服务端提取配料可能得到不同指纹：同一配料的多个槽位里
        // 只有部分指纹命中时，未命中的槽位也必须按值收窄。否则同一配料族被拆成
        // 「锁定变体 + 自由候选」，规划按库存把多种变体分给其余槽位，
        // 合成树表现为“切换材质后一份需求拆成多个不同变体”。
        Ingredient lockedSlot = Ingredient.of(Items.OAK_PLANKS, Items.BIRCH_PLANKS);
        Ingredient staleSlotA = Ingredient.of(Items.OAK_PLANKS, Items.BIRCH_PLANKS, Items.SPRUCE_PLANKS);
        Ingredient staleSlotB = Ingredient.of(Items.OAK_PLANKS, Items.BIRCH_PLANKS, Items.JUNGLE_PLANKS);
        Map<String, ItemStack> locks = Map.of(MaterialLocks.key(RECIPE, lockedSlot),
                new ItemStack(Items.BIRCH_PLANKS));

        List<Ingredient> narrowed = MaterialLocks.narrowIngredients(RECIPE,
                List.of(lockedSlot, staleSlotA, staleSlotB), locks);

        assertEquals(1, narrowed.get(0).getItems().length);
        assertEquals(1, narrowed.get(1).getItems().length);
        assertEquals(1, narrowed.get(2).getItems().length);
        assertTrue(narrowed.get(0).test(new ItemStack(Items.BIRCH_PLANKS)));
        assertTrue(narrowed.get(1).test(new ItemStack(Items.BIRCH_PLANKS)));
        assertTrue(narrowed.get(2).test(new ItemStack(Items.BIRCH_PLANKS)));
    }

    @Test
    void valueFallbackDoesNotTouchSlotsRejectingTheValue() {
        // 按值回退只作用于接受该材质的槽位，不同配料族不受影响。
        Ingredient planks = Ingredient.of(Items.OAK_PLANKS, Items.BIRCH_PLANKS);
        Ingredient stone = Ingredient.of(Items.STONE, Items.DEEPSLATE);
        Map<String, ItemStack> locks = Map.of(RECIPE + "#stale-fingerprint",
                new ItemStack(Items.BIRCH_PLANKS));

        List<Ingredient> narrowed = MaterialLocks.narrowIngredients(RECIPE,
                List.of(planks, stone), locks);

        assertEquals(1, narrowed.get(0).getItems().length);
        assertTrue(narrowed.get(0).test(new ItemStack(Items.BIRCH_PLANKS)));
        assertSame(stone, narrowed.get(1));
    }

    @Test
    void crossRecipeFingerprintLinksSameIngredientFamily() {
        // 递归链上的同一配料族（如各层级的 forge:stone）共享候选指纹：
        // 在转化桌配方锁定石头后，转化台等上游配方的同指纹配料联动收窄，
        // 避免下游用锁定材质、上游用库存里其他变体的割裂供料。
        Ingredient family = Ingredient.of(Items.STONE, Items.DEEPSLATE);
        Map<String, ItemStack> locks = Map.of(
                MaterialLocks.key(new ResourceLocation("projecte", "transmutation_tablet"), family),
                new ItemStack(Items.STONE));

        List<Ingredient> narrowed = MaterialLocks.narrowIngredients(
                new ResourceLocation("projecte", "transmutation_table"),
                List.of(family), locks);

        assertEquals(1, narrowed.get(0).getItems().length);
        assertTrue(narrowed.get(0).test(new ItemStack(Items.STONE)));
    }

    @Test
    void ambiguousFingerprintLinkIsSkipped() {
        // 同一指纹在不同配方被锁定为不同材质时视为歧义，放弃联动保持原配料。
        Ingredient family = Ingredient.of(Items.STONE, Items.DEEPSLATE);
        Map<String, ItemStack> locks = Map.of(
                MaterialLocks.key(new ResourceLocation("projecte", "transmutation_tablet"), family),
                new ItemStack(Items.STONE),
                MaterialLocks.key(new ResourceLocation("projecte", "other_recipe"), family),
                new ItemStack(Items.DEEPSLATE));

        List<Ingredient> narrowed = MaterialLocks.narrowIngredients(
                new ResourceLocation("projecte", "transmutation_table"),
                List.of(family), locks);

        assertSame(family, narrowed.get(0));
    }

    @Test
    void locksForOtherRecipesAreIgnored() {
        Ingredient planks = Ingredient.of(Items.OAK_PLANKS, Items.BIRCH_PLANKS);
        Map<String, ItemStack> locks = Map.of("minecraft:other#key", new ItemStack(Items.BIRCH_PLANKS));

        assertSame(planks, MaterialLocks.narrowIngredients(RECIPE, List.of(planks), locks).get(0));
    }
}
