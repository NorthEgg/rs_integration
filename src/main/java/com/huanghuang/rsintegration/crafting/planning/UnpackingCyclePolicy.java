package com.huanghuang.rsintegration.crafting.planning;

import com.huanghuang.rsintegration.crafting.consumption.DemandRole;
import com.huanghuang.rsintegration.crafting.planning.model.ImmutableRecipeGraph.IngredientRef;
import com.huanghuang.rsintegration.crafting.planning.model.ImmutableRecipeGraph.MaterialRef;
import com.huanghuang.rsintegration.crafting.planning.model.ImmutableRecipeGraph.RecipeNode;
import com.huanghuang.rsintegration.util.SupplyDebugLog;

import javax.annotation.Nullable;
import java.util.List;
import java.util.function.Function;
import java.util.function.ToLongFunction;

/**
 * 拆块候选是否应在展开前丢弃（零收益拆合回路的「开始循环前终止」）。
 *
 * <p>主搜索（SearchFrame）、失败预览树（PartialPlanBuilder）与确定性聚合
 * 规划器（DeterministicRecipePlanner）三条路径共用本判定，通过
 * packerLookup / packedStock / budget 注入各自的候选查询、方块库存与
 * 扩展来源报价，保证所有产出的计划对绕圈的取舍一致。</p>
 *
 * <p>独立成类而非放在 {@code PureRecipePlanner}：确定性聚合路径需要复用判定，
 * 反向引用主搜索类会形成类级强连通环（层边界守卫测试要求 0 class SCC）。</p>
 */
final class UnpackingCyclePolicy {
    private UnpackingCyclePolicy() {}

    /** 拆块候选是否应在展开前丢弃；详见类注释。 */
    static boolean dropZeroGainUnpacking(RecipeNode candidate, MaterialRef wanted,
            Function<MaterialRef, List<RecipeNode>> packerLookup,
            ToLongFunction<IngredientRef> packedStock,
            @Nullable FrozenMaterialBudget budget) {
        if (candidate.inputs().size() != 1 || candidate.outputCount() <= 1L) return false;
        IngredientRef input = candidate.inputs().get(0);
        if (input == null || input.role() == DemandRole.CATALYST || input.count() <= 0L
                || candidate.outputCount() < input.count()) return false;
        if (SupplyDebugLog.enabled()) {
            SupplyDebugLog.logSampled("拆块入口[" + wanted.itemId() + "] " + candidate.recipeId(),
                    "拆块入口 wanted={} recipe={} 单输入={} 产出={} 备选={}",
                    wanted, candidate.recipeId(), input.count(), candidate.outputCount(), input.alternatives().size());
        }
        // 只处理单物品的拆块槽位；标签槽位可能另有来源，保持原样。
        if (input.alternatives().size() != 1) {
            if (SupplyDebugLog.enabled()) {
                SupplyDebugLog.logSampled("拆块保留[" + wanted.itemId() + "] " + candidate.recipeId(),
                        "拆块候选保留 wanted={} recipe={}（标签槽 备选={}）",
                        wanted, candidate.recipeId(), input.alternatives().size());
            }
            return false;
        }
        MaterialRef packed = input.alternatives().get(0);
        List<RecipeNode> packers = packerLookup.apply(packed);
        if (packers.isEmpty()) {
            if (SupplyDebugLog.enabled()) {
                SupplyDebugLog.logSampled("拆块保留[" + wanted.itemId() + "] " + candidate.recipeId(),
                        "拆块候选保留 wanted={} recipe={}（方块无压块配方）",
                        wanted, candidate.recipeId());
            }
            return false;
        }
        long cycleConsumption = -1L;
        for (RecipeNode packer : packers) {
            // 压块配方多为 3x3/2x2 pattern：每个格子是独立的单件输入端口，
            // 一批压块的真实消耗是全部自输入格之和。只取第一格会把 9:1 压块
            // 误判成 1:1，让 1:9 拆块全部落进「净放大保留」静默出口
            // （钻石/永恒燃料/暗物质/prefab 压缩石链实测全部因此绕圈）。
            long consumed = 0L;
            boolean selfInput = false;
            for (IngredientRef packerInput : packer.inputs()) {
                if (packerInput.role() == DemandRole.CATALYST) continue;
                if (SelfAmplifyingRecipePolicy.isSelfInput(packerInput, wanted)) {
                    consumed = consumed > Long.MAX_VALUE - packerInput.count()
                            ? Long.MAX_VALUE : consumed + packerInput.count();
                    selfInput = true;
                    continue;
                }
                // 标签槽位包含本材料时压块仍可能用本材料成环（prefab 压缩石：
                // 15 变体石头标签含 minecraft:stone，整槽判定会漏成「均非自输入」）；
                // 但同槽存在更便宜的兄弟变体时规划器会改用兄弟压块，
                // 「买便宜变体→压块→拆块」是合法跨变体放大，必须保留拆块。
                // 只有本材料就是该槽位可购买变体中报价最低的才构成零收益回路。
                if (budget != null && acceptsMaterial(packerInput, wanted)
                        && wantedIsCheapestQuotedVariant(packerInput, wanted, budget)) {
                    consumed = consumed > Long.MAX_VALUE - packerInput.count()
                            ? Long.MAX_VALUE : consumed + packerInput.count();
                    selfInput = true;
                }
            }
            // 只统计自输入压块配方（用本材料压块）；方块另有独立来源配方时，
            // 该配方只影响方块真被需求时的供料路线，不构成保留零收益拆块的理由
            // （此前「任何压块配方缺自输入槽就整体保留」在模组包里几乎必然被
            // 兼容配方命中，导致拆合绕圈照旧出现）。
            if (!selfInput) continue;
            cycleConsumption = cycleConsumption < 0L ? consumed : Math.min(cycleConsumption, consumed);
        }
        // 没有任何自输入压块配方时，「内容物→压块→拆块」回路不成立，保留拆块。
        if (cycleConsumption < 0L) {
            if (SupplyDebugLog.enabled()) {
                SupplyDebugLog.logSampled("拆块保留[" + wanted.itemId() + "] " + candidate.recipeId(),
                        "拆块候选保留 wanted={} recipe={}（压块配方均非自输入）",
                        wanted, candidate.recipeId());
            }
            return false;
        }
        // 一次拆块换回的整料多于压一块的消耗才是真净放大，保留（合法种子放大）；
        // 等价时「买内容物→压块→拆块」是纯回路，继续按报价判定取舍。
        if (candidate.outputCount() > cycleConsumption) {
            if (SupplyDebugLog.enabled()) {
                SupplyDebugLog.logSampled("拆块保留[" + wanted.itemId() + "] " + candidate.recipeId(),
                        "拆块候选保留 wanted={} recipe={}（净放大 产出={} 压块耗={}）",
                        wanted, candidate.recipeId(), candidate.outputCount(), cycleConsumption);
            }
            return false;
        }
        // 报价按物品 id 索引，不能用 MaterialRef 身份判断（NBT/标签表示可能不同，
        // 否则会把能买的方块当成买不到，进而在树上表现为缺料与子分支消失）。
        if (budget == null) {
            if (SupplyDebugLog.enabled()) {
                SupplyDebugLog.logSampled("拆块保留[" + wanted.itemId() + "] " + candidate.recipeId(),
                        "拆块候选保留 wanted={} recipe={}（本次规划无扩展报价路径）",
                        wanted, candidate.recipeId());
            }
            return false;
        }
        if (!budget.offersItem(packed.itemId())) {
            boolean drop = packedStock.applyAsLong(input) == 0L;
            if (SupplyDebugLog.enabled()) {
                SupplyDebugLog.logSampled("拆块判定[" + wanted.itemId() + "] " + candidate.recipeId(),
                        "拆块判定 wanted={} recipe={} 块无报价 块库存={} 丢弃={}",
                        wanted, candidate.recipeId(), packedStock.applyAsLong(input), drop);
            }
            return drop;
        }
        // 方块有报价：只有买方块（本次拆块消耗 input.count 个）折算后比直接买
        // outputCount 个内容物更便宜时拆块才有收益。等价或更贵时「买内容物→压块→
        // 拆块」是纯绕圈（制作优先策略下每次都会组装出这种零收益计划），同样丢弃
        // 拆块候选，让需求直接走报价。
        long packedCost = budget.unitCost(packed);
        long itemCost = budget.unitCost(candidate.output());
        if (itemCost <= 0L || packedCost <= 0L) {
            if (SupplyDebugLog.enabled()) {
                SupplyDebugLog.logSampled("拆块保留[" + wanted.itemId() + "] " + candidate.recipeId(),
                        "拆块候选保留 wanted={} recipe={}（报价缺单价 块价={} 物价={}）",
                        wanted, candidate.recipeId(), packedCost, itemCost);
            }
            return false;
        }
        long packedTotal = packedCost > Long.MAX_VALUE / input.count()
                ? Long.MAX_VALUE : packedCost * input.count();
        long itemTotal = itemCost > Long.MAX_VALUE / candidate.outputCount()
                ? Long.MAX_VALUE : itemCost * candidate.outputCount();
        if (packedTotal < itemTotal) {
            if (SupplyDebugLog.enabled()) {
                SupplyDebugLog.logSampled("拆块保留[" + wanted.itemId() + "] " + candidate.recipeId(),
                        "拆块候选保留 wanted={} recipe={}（买块更便宜 块总价={} 物总价={}）",
                        wanted, candidate.recipeId(), packedTotal, itemTotal);
            }
            return false;
        }
        boolean drop = packedStock.applyAsLong(input) == 0L;
        if (SupplyDebugLog.enabled()) {
            SupplyDebugLog.logSampled("拆块判定[" + wanted.itemId() + "] " + candidate.recipeId(),
                    "拆块判定 wanted={} recipe={} 等价更贵 块价={} 物总价={} 块库存={} 丢弃={}",
                    wanted, candidate.recipeId(), packedTotal, itemTotal, packedStock.applyAsLong(input), drop);
        }
        return drop;
    }

    /** 压块槽位的候选是否包含本材料（按资源 id，与报价 offersItem 同口径）。 */
    private static boolean acceptsMaterial(IngredientRef input, MaterialRef wanted) {
        for (MaterialRef alternative : input.alternatives()) {
            if (alternative.kind() == wanted.kind()
                    && alternative.resourceId().equals(wanted.resourceId())) return true;
        }
        return false;
    }

    /**
     * 本材料是否为该槽位候选中报价最低的可购买变体；规划器按报价从低到高选变体压块，
     * 本材料不是最低价时回路会改用更便宜的兄弟变体（合法放大），不构成零收益成环。
     * 缺报价（unitCost &lt;= 0）视为不可购买，不参与比较。
     */
    private static boolean wantedIsCheapestQuotedVariant(IngredientRef input, MaterialRef wanted,
            FrozenMaterialBudget budget) {
        long wantedCost = budget.unitCost(wanted);
        if (wantedCost <= 0L) return false;
        for (MaterialRef alternative : input.alternatives()) {
            if (alternative.kind() == wanted.kind()
                    && alternative.resourceId().equals(wanted.resourceId())) continue;
            long cost = budget.unitCost(alternative);
            if (cost > 0L && cost < wantedCost) return false;
        }
        return true;
    }
}
