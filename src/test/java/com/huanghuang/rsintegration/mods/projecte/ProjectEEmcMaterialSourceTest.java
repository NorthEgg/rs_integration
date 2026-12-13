package com.huanghuang.rsintegration.mods.projecte;

import com.huanghuang.rsintegration.api.RSICraftingMaterialSources.Offer;
import com.huanghuang.rsintegration.crafting.MaterialSourceSelection;
import com.huanghuang.rsintegration.crafting.RecursiveRecipePolicy;
import com.huanghuang.rsintegration.testutil.BootstrapTest;
import moze_intel.projecte.api.ItemInfo;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.Test;

import java.math.BigInteger;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProjectEEmcMaterialSourceTest extends BootstrapTest {

    @Test
    void onlyLearnedItemsWithEmcValueBecomeOffers() {
        List<Offer> offers = ProjectEEmcMaterialSource.offersOf(
                List.of(ItemInfo.fromItem(Items.STONE), ItemInfo.fromItem(Items.STICK)),
                Set.of(), info -> info.getItem() == Items.STONE ? 4L : 0L);

        assertEquals(1, offers.size());
        Offer offer = offers.get(0);
        assertEquals(Items.STONE, offer.target().getItem());
        assertEquals(1, offer.target().getCount());
        assertEquals(BigInteger.valueOf(4L), offer.unitCost());
        assertEquals(Long.MAX_VALUE, offer.limit());
    }

    @Test
    void requestedItemTypesFilterTheOfferList() {
        List<Offer> offers = ProjectEEmcMaterialSource.offersOf(
                List.of(ItemInfo.fromItem(Items.STONE), ItemInfo.fromItem(Items.DIRT)),
                Set.of(Items.DIRT), info -> 2L);

        assertEquals(1, offers.size());
        assertEquals(Items.DIRT, offers.get(0).target().getItem());
    }

    @Test
    void extractionSplitsAtStackLimit() {
        List<ItemStack> stacks = ProjectEEmcMaterialSource.split(new ItemStack(Items.DIAMOND), 130L);

        assertEquals(List.of(64, 64, 2), stacks.stream().map(ItemStack::getCount).toList());
        assertTrue(stacks.stream().allMatch(stack -> stack.getItem() == Items.DIAMOND));
    }

    @Test
    void projecteEmcToggleUsesFourthSourceBit() {
        MaterialSourceSelection selection = MaterialSourceSelection.fromMask(8);
        assertTrue(selection.projecteEmc());
        assertEquals(8, selection.mask());
        assertEquals(selection, selection.toggle(MaterialSourceSelection.Source.PROJECTE_EMC)
                .toggle(MaterialSourceSelection.Source.PROJECTE_EMC));
        assertThrows(IllegalArgumentException.class, () -> MaterialSourceSelection.fromMask(16));
    }

    @Test
    void onlyNonDeconstructProjecteConversionsAreIgnored() {
        assertTrue(RecursiveRecipePolicy.isProjecteConversion(
                new ResourceLocation("projecte", "conversions/coal_to_charcoal")));
        assertTrue(RecursiveRecipePolicy.isProjecteConversion(
                new ResourceLocation("projecte", "conversions/gold_ingot_to_diamond")));
        // 拆块配方仍参与递归规划，缺料时优先用方块拆成材料。
        assertFalse(RecursiveRecipePolicy.isProjecteConversion(
                new ResourceLocation("projecte", "conversions/dark_matter_block_deconstruct")));
        assertFalse(RecursiveRecipePolicy.isProjecteConversion(
                new ResourceLocation("projecte", "dark_matter")));
        assertFalse(RecursiveRecipePolicy.isProjecteConversion(null));
    }
}
