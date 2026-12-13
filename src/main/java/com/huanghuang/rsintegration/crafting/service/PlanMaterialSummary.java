package com.huanghuang.rsintegration.crafting.service;

import com.huanghuang.rsintegration.crafting.model.StackKey;
import com.huanghuang.rsintegration.crafting.plan.PlanGraphView;
import com.huanghuang.rsintegration.crafting.plan.PlanResponse;
import com.huanghuang.rsintegration.crafting.plan.PlanStep;
import com.huanghuang.rsintegration.util.SupplyDebugLog;
import com.huanghuang.rsintegration.crafting.matcher.IngredientMatcher;
import com.huanghuang.rsintegration.crafting.matcher.MaterialMatcher;
import com.huanghuang.rsintegration.crafting.quantity.SaturatingLongMath;
import com.huanghuang.rsintegration.crafting.model.IngredientKey;
import com.huanghuang.rsintegration.crafting.consumption.DemandRole;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;

import javax.annotation.Nullable;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** 服务端按规划图及库存快照计算材料需求、缺口和余料。 */
public final class PlanMaterialSummary {
    private PlanMaterialSummary() {}

    public static Result summarize(Map<Item, ? extends Number> neededCounts,
                                   Map<Item, Ingredient> itemSources,
                                   Map<Item, ? extends Number> itemAvailable,
                                   Map<StackKey, ? extends Number> stackAvailable,
                                   ItemStack targetOutput,
                                   List<PlanStep> steps,
                                   int repeatCount,
                                   @Nullable PlanGraphView graph,
                                   boolean hasMissing) {
        return summarize(neededCounts, itemSources, itemAvailable, stackAvailable,
                targetOutput, steps, repeatCount, graph, hasMissing, Map.of());
    }

    public static Result summarize(Map<Item, ? extends Number> neededCounts,
                                   Map<Item, Ingredient> itemSources,
                                   Map<Item, ? extends Number> itemAvailable,
                                   Map<StackKey, ? extends Number> stackAvailable,
                                   ItemStack targetOutput,
                                   List<PlanStep> steps,
                                   int repeatCount,
                                   @Nullable PlanGraphView graph,
                                   boolean hasMissing,
                                   Map<IngredientKey, Long> resolverShortages) {
        Map<IngredientKey, Long> traceDemand = graph == null ? traceDemand(steps) : Map.of();
        Map<IngredientKey, PlanResponse.Availability> netMaterials = graph == null
                ? buildTraceNetMaterials(neededCounts, itemSources, itemAvailable, stackAvailable,
                        targetOutput, steps, traceDemand)
                : buildGraphNetMaterials(graph, stackAvailable);
        Map<IngredientKey, Long> leftovers = new LinkedHashMap<>();
        for (Map.Entry<Item, ? extends Number> entry : neededCounts.entrySet()) {
            long count = entry.getValue() == null ? 0L : entry.getValue().longValue();
            if (count >= 0L || entry.getKey() == targetOutput.getItem()) continue;
            leftovers.put(IngredientKey.of(new ItemStack(entry.getKey())),
                    count == Long.MIN_VALUE ? Long.MAX_VALUE : -count);
        }

        Map<IngredientKey, PlanResponse.Availability> displayMaterials = graph == null
                ? buildDisplayMaterials(netMaterials, itemSources, itemAvailable, stackAvailable, traceDemand)
                : new LinkedHashMap<>(netMaterials);
        if (graph == null) {
            resolverShortages.forEach((key, shortage) -> {
                // 规划器缺料键（MaterialRef 代表堆，无 NBT）与展示行键可能差一个
                // NBT tag：严格变体行（traceDemand 的步骤输入堆）与规划器代表堆
                // 各挂一份缺口，同一物品的缺料会拆成两行（实测石头缺 8 与缺 4 并列）。
                // 精确命中优先；同物品恰好一个展示行时并入该行；多行同物品无法
                // 安全归属则保持独立（宁可不合并也不能把别的变体算进来）。
                IngredientKey target = displayMaterials.containsKey(key) ? key
                        : uniqueKeyForItem(displayMaterials, key.item());
                if (target == null) {
                    displayMaterials.put(key, new PlanResponse.Availability(shortage,
                            countOf(stackAvailable, StackKey.of(key.stack(1), true)), shortage));
                    return;
                }
                displayMaterials.compute(target, (ignored, row) -> row == null
                        ? new PlanResponse.Availability(shortage,
                                countOf(stackAvailable, StackKey.of(target.stack(1), true)), shortage)
                        : new PlanResponse.Availability(Math.max(row.needed(), shortage), row.available(),
                                Math.max(row.missingCount(), shortage)));
            });
        }
        if (graph == null && !resolverShortages.isEmpty()) {
            // 规划器缺料已覆盖其需求槽位；neededCounts 的步骤重放在无库存时会把
            // 族标签槽落到代表变体（实测石头族槽位落到 goety:highrock 4，而规划器
            // 缺料按 minecraft:stone 记 8），同一槽位被显示成两行缺料。该行配料
            // 接受缺料代表堆、本身是纯缺料行且数量不超出缺料时，视为同一槽位的
            // 重复记账，移除（只折叠失败计划的缺料行，成功计划的账单不受影响）。
            removeVariantRowsCoveredByShortages(displayMaterials, itemSources, resolverShortages);
        }
        boolean feasible = !hasMissing
                && (graph == null || !graph.hasUnresolvedDemands())
                && displayMaterials.values().stream().allMatch(material -> material.missingCount() == 0);
        if (SupplyDebugLog.enabled()) {
            // 缺料行拆分诊断：输出中间账单各键的 tag 身份与数值，定位同一物品被拆成
            // 多行的具体装配点（gross/net/缺料键哪个带 tag、哪一步没归并）。
            StringBuilder dump = new StringBuilder("账单装配 graph=").append(graph != null);
            dump.append(" traceDemand=").append(keyed(traceDemand));
            dump.append(" net=").append(keyedAvailabilities(netMaterials));
            dump.append(" 缺料=").append(keyed(resolverShortages));
            dump.append(" 展示=").append(keyedAvailabilities(displayMaterials));
            SupplyDebugLog.log("{}", dump);
        }
        return new Result(feasible, displayMaterials, leftovers);
    }

    private static Map<IngredientKey, PlanResponse.Availability> buildNetMaterials(
            Map<Item, ? extends Number> neededCounts,
            Map<Item, Ingredient> itemSources,
            Map<Item, ? extends Number> itemAvailable,
            Map<StackKey, ? extends Number> stackAvailable) {
        Map<IngredientKey, PlanResponse.Availability> materials = new LinkedHashMap<>();
        Set<String> mergedTagKeys = new HashSet<>();
        for (Map.Entry<Item, ? extends Number> entry : neededCounts.entrySet()) {
            long needed = entry.getValue() == null ? 0L : entry.getValue().longValue();
            if (needed <= 0L) continue;
            Item displayItem = entry.getKey();
            Ingredient source = itemSources.get(displayItem);
            if (source != null && source.getItems().length > 1) {
                String tagKey = source.toJson().toString();
                if (!mergedTagKeys.add(tagKey)) continue;
                long netNeeded = 0L;
                long totalHave = 0L;
                for (ItemStack option : source.getItems()) {
                    if (option.isEmpty()) continue;
                    Item optionItem = option.getItem();
                    netNeeded = SaturatingLongMath.signedAdd(netNeeded,
                            countOf(neededCounts, optionItem));
                    totalHave = SaturatingLongMath.add(totalHave,
                            countAvailable(itemAvailable, optionItem));
                }
                materials.put(IngredientKey.of(new ItemStack(displayItem)),
                        new PlanResponse.Availability(Math.max(0, netNeeded), totalHave));
                continue;
            }

            boolean nbtStrict = source != null && IngredientMatcher.requiresNbt(source);
            long have = nbtStrict
                    ? countNbtMatching(source, stackAvailable)
                    : countAvailable(itemAvailable, displayItem);
            ItemStack materialDisplay = new ItemStack(displayItem);
            if (nbtStrict && source.getItems().length > 0) {
                materialDisplay = source.getItems()[0].copyWithCount(1);
            }
            materials.put(IngredientKey.of(materialDisplay),
                    new PlanResponse.Availability(needed, have));
        }
        return materials;
    }

    private static Map<IngredientKey, PlanResponse.Availability> buildTraceNetMaterials(
            Map<Item, ? extends Number> neededCounts,
            Map<Item, Ingredient> itemSources,
            Map<Item, ? extends Number> itemAvailable,
            Map<StackKey, ? extends Number> stackAvailable,
            ItemStack targetOutput,
            List<PlanStep> steps,
            Map<IngredientKey, Long> gross) {
        Map<IngredientKey, PlanResponse.Availability> materials = buildNetMaterials(
                neededCounts, itemSources, itemAvailable, stackAvailable);
        Set<Item> nbtItems = new HashSet<>();
        for (IngredientKey key : gross.keySet()) {
            Ingredient source = itemSources.get(key.item());
            if (key.stack(1).hasTag()
                    && source != null
                    && IngredientMatcher.requiresNbt(source)) {
                nbtItems.add(key.item());
            }
        }
        if (nbtItems.isEmpty()) return materials;

        // 原清单按物品类型合并，同一物品的不同严格 NBT 变体必须分别计数。
        // 普通槽和严格槽混用时仍保留原有的物品类型汇总。
        for (Item item : nbtItems) {
            boolean allTagged = gross.keySet().stream()
                    .filter(key -> key.item() == item)
                    .allMatch(key -> key.stack(1).hasTag());
            if (!allTagged) continue;
            materials.entrySet().removeIf(entry -> entry.getKey().item() == item);
            for (Map.Entry<IngredientKey, Long> entry : gross.entrySet()) {
                IngredientKey key = entry.getKey();
                if (key.item() != item) continue;
                long produced = 0L;
                int terminalStep = terminalStepIndex(targetOutput, steps);
                for (int stepIndex = 0; stepIndex < steps.size(); stepIndex++) {
                    // 终点操作的产出不能冲抵它自己的输入。
                    if (stepIndex == terminalStep) continue;
                    PlanStep step = steps.get(stepIndex);
                    if (IngredientKey.of(step.output()).equals(key)) {
                        produced = SaturatingLongMath.add(
                                produced, step.totalOutputCount());
                    }
                }
                long externalNeeded = Math.max(0L, entry.getValue() - produced);
                if (externalNeeded == 0L) continue;
                ItemStack display = key.stack(1);
                materials.put(key, new PlanResponse.Availability(
                        externalNeeded, countExactStack(display, stackAvailable)));
            }
        }
        return materials;
    }

    /** 同物品在展示行中恰好只有一个键时返回它；多键同物品无法安全归属。 */
    private static IngredientKey uniqueKeyForItem(Map<IngredientKey, PlanResponse.Availability> materials, Item item) {        IngredientKey unique = null;
        for (IngredientKey key : materials.keySet()) {
            if (key.item() != item) continue;
            if (unique != null) return null;
            unique = key;
        }
        return unique;
    }

    /**
     * 折叠被规划器缺料覆盖的变体重放行：行配料接受缺料代表堆、纯缺料（无可用份额）、
     * 数量不超出缺料余额时视为同一槽位的重复记账。任一条件不满足（含动态谓词不可用、
     * 多槽位歧义）都保守保留，宁可不合并也不能隐藏真实需求。
     */
    private static void removeVariantRowsCoveredByShortages(
            Map<IngredientKey, PlanResponse.Availability> displayMaterials,
            Map<Item, Ingredient> itemSources,
            Map<IngredientKey, Long> resolverShortages) {
        for (Map.Entry<IngredientKey, Long> shortage : resolverShortages.entrySet()) {
            ItemStack representative = shortage.getKey().stack(1);
            long remaining = shortage.getValue();
            var iterator = displayMaterials.entrySet().iterator();
            while (iterator.hasNext()) {
                var entry = iterator.next();
                IngredientKey key = entry.getKey();
                if (key.equals(shortage.getKey())) continue;
                PlanResponse.Availability row = entry.getValue();
                long needed = row.needed();
                if (needed <= 0L || needed > remaining || row.available() > 0L
                        || row.missingCount() < needed) continue;
                Ingredient source = itemSources.get(key.item());
                if (source == null) continue;
                try {
                    if (!source.test(representative)) continue;
                } catch (RuntimeException | LinkageError unavailable) {
                    continue;
                }
                iterator.remove();
                remaining -= needed;
            }
        }
    }

    /** 诊断用：键打印为 物品id|tag|数量。 */
    private static String keyed(Map<IngredientKey, Long> map) {
        StringBuilder dump = new StringBuilder("{");
        map.forEach((key, value) -> dump.append(keyLabel(key)).append('=').append(value).append(", "));
        return dump.append('}').toString();
    }

    /** 诊断用：键打印为 物品id|tag|数值。 */
    private static String keyedAvailabilities(Map<IngredientKey, PlanResponse.Availability> map) {
        StringBuilder dump = new StringBuilder("{");
        map.forEach((key, value) -> dump.append(keyLabel(key)).append('=').append(value).append(", "));
        return dump.append('}').toString();
    }

    private static String keyLabel(IngredientKey key) {
        ItemStack stack = key.stack(1);
        String tag = stack.hasTag() ? stack.getTag().toString() : "-";
        return BuiltInRegistries.ITEM.getKey(key.item()) + "|" + tag;
    }

    private static <K> long countOf(Map<K, ? extends Number> counts, K key) {
        Number count = counts.get(key);
        return count == null ? 0L : count.longValue();
    }

    private static long countAvailable(Map<Item, ? extends Number> counts, Item item) {
        return countOf(counts, item);
    }

    /** 每个已知操作只计一次；同一操作的催化剂槽相加，不同操作只需保留峰值。 */
    private static Map<IngredientKey, Long> traceDemand(List<PlanStep> steps) {
        Map<IngredientKey, Long> consumed = new LinkedHashMap<>();
        Map<IngredientKey, Long> peak = new LinkedHashMap<>();
        for (PlanStep step : steps) {
            Map<IngredientKey, Long> reusable = new LinkedHashMap<>();
            if (step.traceInputs() != null) {
                for (var input : step.traceInputs()) {
                    mergeDemand(input.role() == DemandRole.CATALYST ? reusable : consumed,
                            input.material(), input.quantity());
                }
            } else {
                for (int slot = 0; slot < step.inputs().size(); slot++) {
                    mergeDemand(step.inputRole(slot) == DemandRole.CATALYST ? reusable : consumed,
                            step.inputs().get(slot), step.totalInputCount(slot, step.batches()));
                }
            }
            reusable.forEach((key, quantity) -> peak.merge(key, quantity, Math::max));
        }
        peak.forEach((key, quantity) -> consumed.merge(key, quantity, SaturatingLongMath::add));
        return consumed;
    }

    private static int terminalStepIndex(ItemStack targetOutput, List<PlanStep> steps) {
        IngredientKey targetKey = IngredientKey.of(targetOutput);
        for (int i = steps.size() - 1; i >= 0; i--) {
            if (IngredientKey.of(steps.get(i).output()).equals(targetKey)) return i;
        }
        return -1;
    }

    /** 外部材料仅来自图上已分配的初始库存和未分配需求，保留图选定的精确身份。 */
    private static Map<IngredientKey, PlanResponse.Availability> buildGraphNetMaterials(
            PlanGraphView graph,
            Map<StackKey, ? extends Number> stackAvailable) {
        Map<IngredientKey, Long> initial = new LinkedHashMap<>();
        Map<IngredientKey, Long> unresolved = new LinkedHashMap<>();
        graph.visitInitialAllocations((stack, count) -> mergeDemand(initial, stack, count));
        graph.visitUnresolvedDemand((stack, count) -> mergeDemand(unresolved, stack, count));
        Map<IngredientKey, Long> extensionAmounts = graph.extensionAmounts();

        Map<IngredientKey, PlanResponse.Availability> result = new LinkedHashMap<>();
        initial.forEach((key, count) -> {
            long available = SaturatingLongMath.add(countOf(stackAvailable, StackKey.of(key.stack(1), true)),
                    extensionAmounts.getOrDefault(key, 0L));
            result.put(key, new PlanResponse.Availability(count, available));
        });
        for (Map.Entry<IngredientKey, Long> entry : unresolved.entrySet()) {
            IngredientKey key = entry.getKey();
            long quantity = entry.getValue();
            PlanResponse.Availability allocated = result.get(key);
            // 未分配需求不能被同名库存冲销，只能在新规划中重新匹配。
            result.put(key, allocated == null
                    ? new PlanResponse.Availability(quantity,
                            countOf(stackAvailable, StackKey.of(key.stack(1), true)), quantity)
                    : new PlanResponse.Availability(SaturatingLongMath.add(allocated.needed(), quantity),
                            allocated.available(), SaturatingLongMath.add(allocated.missingCount(), quantity)));
        }
        return result;
    }

    private static void mergeDemand(Map<IngredientKey, Long> demand,
                                    ItemStack material, long quantity) {
        if (material == null || material.isEmpty() || quantity <= 0L) return;
        IngredientKey key = IngredientKey.of(material);
        demand.merge(key, quantity, SaturatingLongMath::add);
    }

    private static Map<IngredientKey, PlanResponse.Availability> buildDisplayMaterials(
            Map<IngredientKey, PlanResponse.Availability> netMaterials,
            Map<Item, Ingredient> itemSources,
            Map<Item, ? extends Number> itemAvailable,
            Map<StackKey, ? extends Number> stackAvailable,
            Map<IngredientKey, Long> grossDemand) {

        Map<IngredientKey, PlanResponse.Availability> displayMaterials = new LinkedHashMap<>();
        for (Map.Entry<IngredientKey, Long> entry : grossDemand.entrySet()) {
            IngredientKey key = entry.getKey();
            ItemStack display = key.stack(1);
            Ingredient source = itemSources.get(key.item());
            boolean nbtStrict = source != null && IngredientMatcher.requiresNbt(source);
            long have;
            IngredientKey materialKey = key;
            if (source != null && !nbtStrict) {
                // 普通配方的展示堆可以带标签，但计数仍按任意同种物品合并。
                have = countAvailable(itemAvailable, key.item());
                materialKey = IngredientKey.of(new ItemStack(key.item()));
            } else if (source != null) {
                have = display.hasTag() ? countExactStack(display, stackAvailable)
                        : countNbtMatching(source, stackAvailable);
            } else {
                have = display.hasTag()
                        ? countExactStack(display, stackAvailable)
                        : countAvailable(itemAvailable, key.item());
            }
            PlanResponse.Availability availability =
                    new PlanResponse.Availability(entry.getValue(), have);
            displayMaterials.merge(materialKey, availability, (left, right) ->
                    new PlanResponse.Availability(SaturatingLongMath.add(left.needed(), right.needed()),
                            Math.max(left.available(), right.available())));
        }
        // 树节点保留总需求，缺口则只计算计划产出无法覆盖的需求。
        displayMaterials.replaceAll((key, gross) -> {
            PlanResponse.Availability net = netMaterials.get(key);
            return new PlanResponse.Availability(gross.needed(), gross.available(),
                    net == null ? 0 : net.missingCount());
        });
        for (Map.Entry<IngredientKey, PlanResponse.Availability> entry : netMaterials.entrySet()) {
            displayMaterials.putIfAbsent(entry.getKey(), entry.getValue());
        }
        return displayMaterials;
    }

    private static long countNbtMatching(Ingredient ingredient,
                                         Map<StackKey, ? extends Number> available) {
        long total = 0L;
        for (Map.Entry<StackKey, ? extends Number> entry : available.entrySet()) {
            if (IngredientMatcher.test(ingredient, entry.getKey())) {
                total = SaturatingLongMath.add(total, entry.getValue().longValue());
            }
        }
        return total;
    }

    private static long countExactStack(ItemStack expected,
                                        Map<StackKey, ? extends Number> available) {
        long total = 0L;
        for (Map.Entry<StackKey, ? extends Number> entry : available.entrySet()) {
            if (MaterialMatcher.equivalentRuntimeFragment(entry.getKey().toStack(), expected)) {
                total = SaturatingLongMath.add(total, entry.getValue().longValue());
            }
        }
        return total;
    }

    public record Result(boolean feasible,
                         Map<IngredientKey, PlanResponse.Availability> materials,
                          Map<IngredientKey, Long> leftovers) {
        public Result {
            materials = Collections.unmodifiableMap(new LinkedHashMap<>(materials));
            leftovers = Collections.unmodifiableMap(new LinkedHashMap<>(leftovers));
        }
    }
}
