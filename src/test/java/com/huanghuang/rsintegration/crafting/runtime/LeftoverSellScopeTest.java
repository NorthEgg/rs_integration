package com.huanghuang.rsintegration.crafting.runtime;

import com.huanghuang.rsintegration.crafting.graph.CraftNode;
import com.huanghuang.rsintegration.crafting.graph.InputDemand;
import com.huanghuang.rsintegration.crafting.graph.InputPortId;
import com.huanghuang.rsintegration.crafting.graph.NodeId;
import com.huanghuang.rsintegration.crafting.graph.OutputDeclaration;
import com.huanghuang.rsintegration.crafting.graph.OutputPortId;
import com.huanghuang.rsintegration.crafting.consumption.DemandRole;
import com.huanghuang.rsintegration.crafting.model.MaterialKey;
import com.huanghuang.rsintegration.crafting.model.OutputKind;
import com.huanghuang.rsintegration.testutil.BootstrapTest;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LeftoverSellScopeTest extends BootstrapTest {

    private static final ResourceLocation RECIPE =
            new ResourceLocation("minecraft", "crafting");

    private static CraftNode node(int id, List<InputDemand> inputs, List<OutputDeclaration> outputs) {
        NodeId nodeId = new NodeId(id);
        return new CraftNode(nodeId, RECIPE, "generic", new ResourceLocation("minecraft", "crafting"),
                1, List.of(), List.of(), false, null, null, inputs, outputs);
    }

    private static OutputDeclaration primary(int nodeId, int port, ItemStack stack) {
        return OutputDeclaration.item(new OutputPortId(new NodeId(nodeId), port),
                MaterialKey.of(stack), stack.getCount(), OutputKind.PRIMARY);
    }

    @Test
    void nullGraphFallsBackToNonTargetRule() {
        assertNull(LeftoverSellScope.demandedIntermediateItems(null));
        assertNull(LeftoverSellScope.demandedIntermediateItems(List.of()));
        ItemStack stone = new ItemStack(Items.STONE);
        assertTrue(LeftoverSellScope.isAutoSellable(null, new ItemStack(Items.IRON_INGOT), stone));
        assertFalse(LeftoverSellScope.isAutoSellable(null, stone, stone));
    }

    @Test
    void onlyDownstreamConsumedPrimaryOutputsAreIntermediates() {
        // 节点0产出石头（主产物，节点1消费）与圆石（副产物，无人消费）；
        // 节点1产出铁锭（主产物，无人消费）。
        CraftNode producer = node(0, List.of(),
                List.of(primary(0, 0, new ItemStack(Items.STONE)),
                        OutputDeclaration.item(new OutputPortId(new NodeId(0), 1),
                                MaterialKey.of(new ItemStack(Items.COBBLESTONE)), 1,
                                OutputKind.SECONDARY)));
        CraftNode consumer = node(1,
                List.of(new InputDemand(new InputPortId(new NodeId(1), 0),
                        Ingredient.of(Items.STONE), 1, DemandRole.CONSUMED,
                        new ItemStack(Items.STONE))),
                List.of(primary(1, 0, new ItemStack(Items.IRON_INGOT))));

        Set<net.minecraft.world.item.Item> intermediates =
                LeftoverSellScope.demandedIntermediateItems(List.of(producer, consumer));
        assertEquals(Set.of(Items.STONE), intermediates);
        assertTrue(LeftoverSellScope.isAutoSellable(intermediates,
                new ItemStack(Items.IRON_INGOT), new ItemStack(Items.STONE)));
        assertFalse(LeftoverSellScope.isAutoSellable(intermediates,
                new ItemStack(Items.IRON_INGOT), new ItemStack(Items.COBBLESTONE)));
        // 无人消费的主产物也不卖。
        assertFalse(LeftoverSellScope.isAutoSellable(intermediates,
                new ItemStack(Items.IRON_INGOT), new ItemStack(Items.IRON_INGOT)));
        // 空集合表示本任务无可卖中间产物：一律不卖。
        assertFalse(LeftoverSellScope.isAutoSellable(Set.of(),
                new ItemStack(Items.IRON_INGOT), new ItemStack(Items.STONE)));
    }

    @Test
    void graphWithoutAnyPrimaryOutputYieldsEmptySellableSet() {
        CraftNode consumer = node(0,
                List.of(new InputDemand(new InputPortId(new NodeId(0), 0),
                        Ingredient.of(Items.STONE), 1, DemandRole.CONSUMED,
                        new ItemStack(Items.STONE))),
                List.of());
        Set<net.minecraft.world.item.Item> intermediates =
                LeftoverSellScope.demandedIntermediateItems(List.of(consumer));
        assertEquals(Set.of(), intermediates);
    }

    @Test
    void emptyStacksAndTargetsAreNeverSellable() {
        Set<net.minecraft.world.item.Item> intermediates = Set.of(Items.STONE);
        assertFalse(LeftoverSellScope.isAutoSellable(intermediates, null, ItemStack.EMPTY));
        assertFalse(LeftoverSellScope.isAutoSellable(intermediates, null, null));
        // 目标物品（含超产）不属于中间产物口径。
        assertFalse(LeftoverSellScope.isAutoSellable(intermediates,
                new ItemStack(Items.STONE), new ItemStack(Items.STONE, 64)));
    }
}
