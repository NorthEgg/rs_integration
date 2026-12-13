package com.huanghuang.rsintegration.crafting.plan;

import com.huanghuang.rsintegration.crafting.graph.AllocationId;
import com.huanghuang.rsintegration.crafting.graph.CraftPlanGraph;
import com.huanghuang.rsintegration.crafting.graph.CraftPlanValidator;
import com.huanghuang.rsintegration.crafting.graph.CraftNode;
import com.huanghuang.rsintegration.crafting.graph.InputDemand;
import com.huanghuang.rsintegration.crafting.graph.InputPortId;
import com.huanghuang.rsintegration.crafting.graph.MaterialAllocation;
import com.huanghuang.rsintegration.crafting.graph.MaterialSource;
import com.huanghuang.rsintegration.crafting.model.MaterialKey;
import com.huanghuang.rsintegration.crafting.graph.NodeId;
import com.huanghuang.rsintegration.crafting.graph.RootAllocation;
import com.huanghuang.rsintegration.crafting.graph.RootDemand;
import com.huanghuang.rsintegration.crafting.graph.UnresolvedDemand;
import com.huanghuang.rsintegration.crafting.consumption.DemandRole;
import com.huanghuang.rsintegration.crafting.model.IngredientKey;
import com.huanghuang.rsintegration.crafting.service.PlanGraphProjection;
import com.huanghuang.rsintegration.crafting.service.PlanMaterialSummary;
import com.huanghuang.rsintegration.testutil.BootstrapTest;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.crafting.Ingredient;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 材质锁/扩展来源把标签配料落到具体变体后，账单必须按实际供料变体归属：
 * 未分配余量与根展示不能再用需求侧代表堆，否则 available 漏掉 EMC 供给、
 * missing 虚高，同一份需求被拆成两个键（用户实报：缺少材料仍显示高岭石、
 * 纯 EMC 供给的行被误归入消耗现有库存）。
 */
class PlanGraphSupplyIdentityTest extends BootstrapTest {
    private static final ResourceLocation EMC =
            new ResourceLocation("projecte", "emc");
    private static final ResourceLocation STEP_RECIPE =
            new ResourceLocation("test", "use_stone");

    /** 需求侧代表堆（如高岭石）。 */
    private static ItemStack representative() {
        return new ItemStack(Items.DIAMOND);
    }

    /** 实际供料变体（如经 EMC 兑换的石头）。 */
    private static ItemStack variant() {
        return new ItemStack(Items.EMERALD);
    }

    @Test
    void unresolvedRemainderFollowsAllocatedVariantInBill() {
        ItemStack rep = representative();
        ItemStack supplied = variant();
        CraftPlanGraph graph = partiallySuppliedNodeGraph(5, 3, rep, supplied);
        CraftPlanValidator.validate(graph);

        PlanGraphView view = PlanGraphProjection.from(graph);
        // 同一端口的部分供给 + 未分配余量统一为供料变体，账单才能与 extensionAmounts 同键。
        assertEquals(Items.EMERALD, view.unresolved().get(0).display().getItem());

        PlanMaterialSummary.Result bill = PlanMaterialSummary.summarize(
                Map.of(), Map.of(), Map.of(), Map.of(),
                new ItemStack(Items.DIAMOND_BLOCK), List.of(), 1, view, false);
        assertEquals(Set.of(IngredientKey.of(supplied)), bill.materials().keySet());
        assertEquals(new PlanResponse.Availability(5, 3, 2),
                bill.materials().get(IngredientKey.of(supplied)));
    }

    @Test
    void partiallyAllocatedRootDisplaysSupplyVariant() {
        ItemStack rep = representative();
        ItemStack supplied = variant();
        MaterialKey material = MaterialKey.of(supplied);
        var root = new RootDemand(Ingredient.of(Items.DIAMOND, Items.EMERALD), 5, 2, rep,
                List.of(new RootAllocation(new MaterialSource.InitialPool(material, EMC), material, 3)));
        CraftPlanGraph graph = new CraftPlanGraph(CraftPlanGraph.CURRENT_VERSION, List.of(),
                List.of(), List.of(root), List.of(), List.of());
        CraftPlanValidator.validate(graph);

        PlanGraphView view = PlanGraphProjection.from(graph);
        assertEquals(Items.EMERALD, view.roots().get(0).display().getItem());

        PlanMaterialSummary.Result bill = PlanMaterialSummary.summarize(
                Map.of(), Map.of(), Map.of(), Map.of(),
                new ItemStack(Items.DIAMOND_BLOCK), List.of(), 1, view, false);
        assertEquals(Set.of(IngredientKey.of(supplied)), bill.materials().keySet());
        assertEquals(new PlanResponse.Availability(5, 3, 2),
                bill.materials().get(IngredientKey.of(supplied)));
    }

    @Test
    void extensionOnlySupplyStaysOnQuotedVariantWithoutPhysicalStock() {
        ItemStack supplied = variant();
        MaterialKey material = MaterialKey.of(supplied);
        NodeId node = new NodeId(0);
        InputPortId port = new InputPortId(node, 0);
        MaterialAllocation allocation = new MaterialAllocation(new AllocationId(0), port,
                new MaterialSource.InitialPool(material, EMC), material, 4);
        CraftNode step = new CraftNode(node, STEP_RECIPE, "generic", null, 1,
                List.of(), List.of(), false, null, null,
                List.of(new InputDemand(port, Ingredient.of(Items.DIAMOND, Items.EMERALD),
                        4, DemandRole.CONSUMED, supplied)), List.of());
        CraftPlanGraph graph = new CraftPlanGraph(CraftPlanGraph.CURRENT_VERSION, List.of(step),
                List.of(allocation), List.of(), List.of(), List.of(node));
        CraftPlanValidator.validate(graph);

        PlanGraphView view = PlanGraphProjection.from(graph);
        assertEquals(Map.of(IngredientKey.of(supplied), 4L), view.extensionAmounts());

        PlanMaterialSummary.Result bill = PlanMaterialSummary.summarize(
                Map.of(), Map.of(), Map.of(), Map.of(),
                new ItemStack(Items.DIAMOND_BLOCK), List.of(), 1, view, false);
        assertEquals(new PlanResponse.Availability(4, 4, 0),
                bill.materials().get(IngredientKey.of(supplied)));
        assertTrue(bill.feasible());
    }

    /** 一个节点端口：需求 5 份，实际按供料变体分配 3 份（EMC），其余 2 份以需求代表堆记为未分配。 */
    private static CraftPlanGraph partiallySuppliedNodeGraph(int quantity, int suppliedCount,
                                                             ItemStack rep, ItemStack supplied) {
        MaterialKey material = MaterialKey.of(supplied);
        NodeId node = new NodeId(0);
        InputPortId port = new InputPortId(node, 0);
        MaterialAllocation allocation = new MaterialAllocation(new AllocationId(0), port,
                new MaterialSource.InitialPool(material, EMC), material, suppliedCount);
        CraftNode step = new CraftNode(node, STEP_RECIPE, "generic", null, 1,
                List.of(), List.of(), false, null, null,
                List.of(new InputDemand(port, Ingredient.of(Items.DIAMOND, Items.EMERALD),
                        quantity, DemandRole.CONSUMED, supplied)), List.of());
        UnresolvedDemand unresolved = new UnresolvedDemand(port,
                Ingredient.of(Items.DIAMOND, Items.EMERALD), quantity - suppliedCount, rep);
        return new CraftPlanGraph(CraftPlanGraph.CURRENT_VERSION, List.of(step),
                List.of(allocation), List.of(), List.of(unresolved), List.of(node));
    }
}
