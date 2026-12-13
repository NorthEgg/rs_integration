package com.huanghuang.rsintegration.crafting.service;

import com.huanghuang.rsintegration.crafting.MaterialLocks;
import com.huanghuang.rsintegration.crafting.planning.DynamicTargetRecipeProvider;
import com.huanghuang.rsintegration.crafting.planning.model.ImmutableRecipeGraph;
import com.huanghuang.rsintegration.crafting.planning.model.ImmutableRecipeGraph.IngredientRef;
import com.huanghuang.rsintegration.crafting.planning.model.ImmutableRecipeGraph.RecipeNode;
import com.huanghuang.rsintegration.crafting.planning.ImmutableRecipeGraphProjector;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraft.world.item.crafting.Recipe;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** 在主线程用服务端配料校验选择，再把约束写入本次请求的图。 */
public final class LockedRecipeProjection {
    private LockedRecipeProjection() {}

    public static ImmutableRecipeGraph freeze(ServerPlayer player, ImmutableRecipeGraph graph,
                                       ResourceLocation rootId, boolean rootAlreadyLocked,
                                       Map<String, ItemStack> locks) {
        if (locks.isEmpty()) return graph;
        var budget = new DynamicTargetRecipeProvider.CaptureBudget();
        Map<ResourceLocation, Map<Integer, IngredientRef>> predicates = new HashMap<>();
        var narrowed = ImmutableRecipeGraphProjector.captureContextualDependencies(graph, rootId, node -> {
            budget.checkpoint();
            if (rootAlreadyLocked && node.recipeId().equals(rootId)) return null;
            var ports = predicates.computeIfAbsent(node.recipeId(), id -> resolvePorts(player, id, locks));
            return replace(node, ports);
        });
        var variants = new ArrayList<RecipeNode>();
        for (var variant : narrowed.frozenVariants()) {
            budget.checkpoint();
            var ports = predicates.computeIfAbsent(variant.recipeId(), id -> resolvePorts(player, id, locks));
            if (ports.isEmpty()) {
                variants.add(variant);
                continue;
            }
            // 特化候选的精确状态不能用静态声明覆盖。保留仍满足锁的状态。
            var inputs = new ArrayList<>(variant.inputs());
            boolean accepted = true;
            for (var entry : ports.entrySet()) {
                int port = entry.getKey();
                if (port >= inputs.size()) throw new UnsupportedInput();
                var intersection = ImmutableRecipeGraphProjector.narrowFrozenInput(inputs.get(port), entry.getValue());
                if (intersection == null) {
                    accepted = false;
                    break;
                }
                inputs.set(port, intersection);
            }
            if (accepted) variants.add(variant.withOutputAndInputs(variant.output(), inputs));
        }
        return new ImmutableRecipeGraph(narrowed.recipesByOutput(), narrowed.recipesById(),
                narrowed.coProductsByItem(), true, variants);
    }

    private static Map<Integer, IngredientRef> resolvePorts(ServerPlayer player, ResourceLocation id,
                                                            Map<String, ItemStack> locks) {
        if (locks.keySet().stream().noneMatch(key -> key.startsWith(id + "#"))) return Map.of();
        Recipe<?> recipe = CraftRecipeResolver.resolve(player.serverLevel(), id);
        var declared = recipe == null ? null : CraftIngredientPlanMath.extractSingleOperationRecursiveIngredientSpecs(recipe);
        if (declared == null) throw new UnsupportedInput();
        Map<Integer, IngredientRef> ports = new HashMap<>();
        List<Ingredient> ingredients = new ArrayList<>(declared.size());
        for (var spec : declared) ingredients.add(spec == null ? null : spec.ingredient());
        // 与规划入口一致：先按指纹命中，整条配方都未命中时按值唯一回退。
        List<Ingredient> narrowedIngredients = MaterialLocks.narrowIngredients(id, ingredients, locks);
        int port = 0;
        for (int i = 0; i < declared.size(); i++) {
            var spec = declared.get(i);
            if (spec.isEmpty()) continue;
            var locked = narrowedIngredients.get(i);
            if (locked != null && locked != spec.ingredient()) {
                var predicate = ImmutableRecipeGraphProjector.projectMaterialPredicate(locked);
                if (predicate == null) throw new UnsupportedInput();
                ports.put(port, predicate);
            }
            port++;
        }
        return ports;
    }

    private static List<IngredientRef> replace(RecipeNode node, Map<Integer, IngredientRef> ports) {
        if (ports.isEmpty()) return null;
        var inputs = new ArrayList<>(node.inputs());
        ports.forEach((port, predicate) -> {
            if (port >= inputs.size()) throw new UnsupportedInput();
            var frozen = ImmutableRecipeGraphProjector.narrowFrozenInput(inputs.get(port), predicate);
            if (frozen == null) throw new UnsupportedInput();
            inputs.set(port, frozen);
        });
        return List.copyOf(inputs);
    }

    public static final class UnsupportedInput extends IllegalArgumentException {}
}
