package com.huanghuang.rsintegration.crafting.runtime;

import com.huanghuang.rsintegration.crafting.fluid.token.FluidTokenItem;
import com.huanghuang.rsintegration.crafting.graph.CraftNode;
import com.huanghuang.rsintegration.crafting.graph.InputDemand;
import com.huanghuang.rsintegration.crafting.graph.OutputDeclaration;
import com.huanghuang.rsintegration.crafting.model.OutputKind;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;

import javax.annotation.Nullable;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;

/**
 * 自动卖回（余料换 EMC）的口径判定。
 *
 * <p>只卖「中间产物余料」：执行图中被其他节点作为输入消费的 PRIMARY 产出物品；
 * 目标物品（含其超产）与无人消费的副产物一律不卖。全部为纯逻辑，
 * 不读配置也不查 {@code ModList}，便于单测。</p>
 */
public final class LeftoverSellScope {
    private LeftoverSellScope() {}

    /**
     * 汇总执行图中的中间产物物品集合。
     *
     * @return 被下游节点消费的 PRIMARY 产出物品；{@code graphNodes} 为空时返回
     *         null，调用方回退「非目标物品」口径；图非空但无下游消费时返回空集合
     *         （保守不卖）。
     */
    @Nullable
    public static Set<Item> demandedIntermediateItems(@Nullable Collection<CraftNode> graphNodes) {
        if (graphNodes == null || graphNodes.isEmpty()) return null;
        Set<Item> outputs = new HashSet<>();
        for (CraftNode node : graphNodes) {
            if (node == null) continue;
            for (OutputDeclaration output : node.outputs()) {
                // 容器/转化/催化返还/耐久返还都是借出物的回收，不属于可卖余料。
                if (output.kind() != OutputKind.PRIMARY) continue;
                outputs.add(output.material().item());
            }
        }
        if (outputs.isEmpty()) return Set.of();
        // 本判定在服务端主线程的任务收尾执行一次：逐对「输入配料 × 产出物品」test 是
        // O(输入×产出) 的开销，大图（数千节点）会卡主线程。同一配料实例（同一标签族）
        // 在图中被大量节点复用，探针堆与配料接受集分别缓存后，每个不同配料对每个
        // 产出物品只判一次。
        Map<Item, ItemStack> probes = new HashMap<>();
        Map<Ingredient, Set<Item>> acceptedByIngredient = new IdentityHashMap<>();
        Set<Item> demanded = new HashSet<>();
        for (CraftNode node : graphNodes) {
            if (node == null) continue;
            for (InputDemand input : node.inputs()) {
                Ingredient ingredient = input.ingredient();
                if (ingredient == null || ingredient.isEmpty()) continue;
                Set<Item> accepted = acceptedByIngredient.get(ingredient);
                if (accepted == null) {
                    accepted = new HashSet<>();
                    for (Item item : outputs) {
                        ItemStack probe = probes.computeIfAbsent(item, ItemStack::new);
                        if (ingredient.test(probe)) accepted.add(item);
                    }
                    acceptedByIngredient.put(ingredient, accepted);
                }
                demanded.addAll(accepted);
            }
        }
        return demanded;
    }

    /**
     * 判断一个已结算产物堆是否属于自动卖回口径。
     *
     * @param intermediates 中间产物集合；null 表示回退口径（非目标物品即卖），
     *                      空集合表示本次任务无可卖中间产物
     */
    public static boolean isAutoSellable(@Nullable Set<Item> intermediates,
                                         @Nullable ItemStack targetOutput,
                                         ItemStack stack) {
        if (stack == null || stack.isEmpty() || FluidTokenItem.isToken(stack)) return false;
        if (targetOutput != null && !targetOutput.isEmpty()
                && stack.is(targetOutput.getItem())) return false;
        if (intermediates == null) return true;
        return intermediates.contains(stack.getItem());
    }
}
