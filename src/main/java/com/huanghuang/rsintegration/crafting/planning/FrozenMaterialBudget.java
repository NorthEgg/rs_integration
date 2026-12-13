package com.huanghuang.rsintegration.crafting.planning;

import com.huanghuang.rsintegration.crafting.RegisteredMaterialSources.Budget;
import com.huanghuang.rsintegration.crafting.RegisteredMaterialSources.Share;
import com.huanghuang.rsintegration.crafting.RegisteredMaterialSources.StockSnapshot;
import com.huanghuang.rsintegration.crafting.model.StackKey;
import com.huanghuang.rsintegration.crafting.planning.model.ImmutableRecipeGraph.IngredientRef;
import com.huanghuang.rsintegration.crafting.planning.model.ImmutableRecipeGraph.MaterialRef;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 搜索请求独享的报价索引和预算；报价身份不会进入实物库存。 */
public final class FrozenMaterialBudget {
    private final Budget budget;
    private final Map<ResourceLocation, List<MaterialRef>> byItem = new LinkedHashMap<>();
    private final Map<MaterialRef, StackKey> identities = new LinkedHashMap<>();

    FrozenMaterialBudget(StockSnapshot snapshot, Runnable checkpoint) {
        budget = snapshot.budget();
        for (StackKey key : snapshot.variants()) {
            checkpoint.run();
            ResourceLocation item = BuiltInRegistries.ITEM.getKey(key.item());
            if (item == null) continue;
            MaterialRef material = new MaterialRef(item, key.tag());
            identities.put(material, key);
            byItem.computeIfAbsent(item, ignored -> new ArrayList<>()).add(material);
        }
    }

    List<MaterialRef> matching(IngredientRef demand, List<ResourceLocation> items, Runnable checkpoint) {
        List<MaterialRef> result = new ArrayList<>();
        for (ResourceLocation item : items) {
            for (MaterialRef material : byItem.getOrDefault(item, List.of())) {
                checkpoint.run();
                if (ImmutableRecipeGraphProjector.matchesIngredient(material, demand)) result.add(material);
            }
        }
        return result;
    }

    int mark() {
        return budget.mark();
    }

    void rollback(int mark) {
        budget.rollback(mark);
    }

    List<Share> take(MaterialRef material, long count) {
        StackKey key = identities.get(material);
        return key == null || count == 0L ? List.of() : budget.take(key, count);
    }

    /**
     * 变体单价；身份未命中时按物品 id 聚合同物品变体的最低价——配方图的 MaterialRef
     * 与报价快照的 StackKey 在 NBT/标签表示上可能不同（与 {@link #offersItem} 同源问题），
     * 按身份查会漏判并把已知价格的变体排到最后；完全没有报价时返回 -1。
     */
    long unitCost(MaterialRef material) {
        StackKey key = identities.get(material);
        if (key != null) return budget.unitCost(key);
        long cheapest = -1L;
        for (MaterialRef variant : byItem.getOrDefault(material.itemId(), List.of())) {
            StackKey variantKey = identities.get(variant);
            if (variantKey == null) continue;
            long cost = budget.unitCost(variantKey);
            if (cost >= 0L) cheapest = cheapest < 0L ? cost : Math.min(cheapest, cost);
        }
        return cheapest;
    }

    /**
     * 该物品是否有扩展来源报价（按物品 id 查，不看 NBT/标签表示）。
     * 配方图里的 MaterialRef 与报价快照的 StackKey 表示可能不同，按身份查会漏判。
     */
    boolean offersItem(ResourceLocation item) {
        return byItem.containsKey(item);
    }

    long count(MaterialRef material, long limit) {
        int mark = mark();
        try {
            return take(material, limit).stream().mapToLong(Share::count).sum();
        } finally {
            rollback(mark);
        }
    }
}
