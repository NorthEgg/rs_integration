package com.huanghuang.rsintegration.crafting;
import com.huanghuang.rsintegration.crafting.matcher.IngredientMatcher;
import com.huanghuang.rsintegration.core.RsiCore;

import com.huanghuang.rsintegration.crafting.consumption.IngredientSpec;
import com.huanghuang.rsintegration.crafting.recipe.CraftingRecipeSupport;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.crafting.Ingredient;
import net.minecraftforge.registries.ForgeRegistries;

import javax.annotation.Nullable;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Server-authoritative narrowing of a multi-option recipe ingredient. */
public final class MaterialLocks {
    public static final int MAX_LOCKS = 128;
    public static final int MAX_KEY_LENGTH = 160;

    private MaterialLocks() {}

    /**
     * Identifies one logical ingredient inside one recipe. Equal tag predicates in
     * the same recipe intentionally share a key, while child recipes remain scoped.
     */
    public static String key(ResourceLocation recipeId, Ingredient ingredient) {
        return recipeId + "#" + sha256(candidateFingerprint(ingredient));
    }

    public static Map<String, ItemStack> immutableCopy(@Nullable Map<String, ItemStack> locks) {
        if (locks == null || locks.isEmpty()) return Map.of();
        if (locks.size() > MAX_LOCKS) throw new IllegalArgumentException("too many material locks");
        Map<String, ItemStack> copy = new LinkedHashMap<>();
        for (Map.Entry<String, ItemStack> entry : locks.entrySet()) {
            String key = entry.getKey();
            ItemStack stack = entry.getValue();
            if (key == null || key.isEmpty() || key.length() > MAX_KEY_LENGTH
                    || stack == null || stack.isEmpty()) continue;
            copy.put(key, stack.copyWithCount(1));
        }
        return Map.copyOf(copy);
    }

    /**
     * Returns the original ingredient when no lock exists. A lock is accepted only
     * when the server's own candidate list contains the selected item; the canonical
     * server candidate supplies all NBT and the client-provided stack is never used.
     */
    public static Ingredient narrow(ResourceLocation recipeId, Ingredient original,
                                    @Nullable Map<String, ItemStack> locks) {
        if (original == null || original.isEmpty() || locks == null || locks.isEmpty()) {
            return original;
        }
        String recipePrefix = recipeId + "#";
        if (locks.keySet().stream().noneMatch(key -> key.startsWith(recipePrefix))) return original;
        ItemStack requested = locks.get(key(recipeId, original));
        if (requested == null || requested.isEmpty()) {
            // 本配方没有该配料的专属锁：跟随递归链上其他配方锁定的同指纹材质族，
            // 使同一配料族（同一候选列表，如各层级的 forge:stone）保持一致。
            requested = lockByFingerprint(locks, fingerprintHash(original));
        }
        if (requested == null || requested.isEmpty()) return original;
        ItemStack canonical = canonicalCandidate(original, requested);
        if (canonical == null) {
            // 服务端候选列表可能缺少标签成员（动态标签、处理器材料差异），
            // 只要配料本身接受该物品就按它收窄，避免客户端能选、服务端却拒绝。
            if (!IngredientMatcher.test(original, requested)) {
                throw new IllegalArgumentException("invalid material lock for recipe " + recipeId);
            }
            canonical = requested.copyWithCount(1);
        }
        return CraftingRecipeSupport.ingredientOf(canonical, IngredientMatcher.requiresNbt(original));
    }

    /**
     * 按一条配方的完整配料列表应用材料锁。
     *
     * <p>先按“配方 + 候选指纹”精确匹配；未命中的槽位退化为“按值匹配”——把所有
     * 接受目标材质的槽位一并收窄。客户端恢复候选时可能因处理器材料来源、标签顺序
     * 或客户端/服务端配方差异导致部分槽位指纹对不上：若只收窄命中的槽位，同一配料族
     * 会变成「锁定变体 + 自由候选」的混合，规划按库存把多种变体分给其余槽位，
     * 合成树表现为“切换材质后一份需求被拆成多个不同变体”。</p>
     */
    public static List<Ingredient> narrowIngredients(ResourceLocation recipeId,
                                                     List<Ingredient> ingredients,
                                                     @Nullable Map<String, ItemStack> locks) {
        if (ingredients == null || ingredients.isEmpty() || locks == null || locks.isEmpty()) {
            return ingredients;
        }
        String recipePrefix = recipeId + "#";
        boolean hasRecipeLocks = locks.keySet().stream()
                .anyMatch(key -> key != null && key.startsWith(recipePrefix));
        if (!hasRecipeLocks) {
            // 本配方没有专属锁：递归链上其他配方锁定的材质族仍按同指纹联动收窄，
            // 使同一配料族在不同配方层级保持一致；无联动时保持原样（静默，不打 warn）。
            return narrowByLinkedFingerprint(recipeId, ingredients, locks);
        }
        List<Ingredient> narrowed = new ArrayList<>(ingredients.size());
        for (Ingredient ingredient : ingredients) {
            narrowed.add(narrow(recipeId, ingredient, locks));
        }
        // 指纹命中的槽位再按值收窄一遍是幂等的；未命中的槽位由此获得值回退，
        // 保证同一配料族统一到锁定变体。
        List<Ingredient> byValue = narrowByValue(recipeId, narrowed, locks);
        if (byValue == ingredients) {
            // 键与值都没命中时留下线索，避免“选了材质却毫无反应”无从排查。
            RsiCore.LOGGER.warn("[RSI-lock] 材质锁未能应用 recipe={} keys={}", recipeId, locks.keySet());
        }
        return byValue;
    }

    /**
     * 指纹未命中槽位的值回退：把所有接受该值的槽位都收窄。
     *
     * <p>同一配方里可能有多个槽位都接受目标材质（例如两种石头标签），用户选择
     * “把这个材料整体切成石头”时应当全部收窄；若只处理唯一匹配，遇到歧义就会
     * 整体放弃，表现为切换无效、计划把数量拆成多种材质。对指纹已命中的槽位
     * 再收窄一遍结果不变（幂等）。</p>
     */
    private static List<Ingredient> narrowByValue(ResourceLocation recipeId, List<Ingredient> ingredients,
                                                  Map<String, ItemStack> locks) {
        String recipePrefix = recipeId + "#";
        List<Ingredient> result = null;
        for (Map.Entry<String, ItemStack> entry : locks.entrySet()) {
            String key = entry.getKey();
            ItemStack requested = entry.getValue();
            if (key == null || !key.startsWith(recipePrefix)
                    || requested == null || requested.isEmpty()) continue;
            List<Ingredient> current = result == null ? ingredients : result;
            List<Ingredient> copy = null;
            for (int i = 0; i < current.size(); i++) {
                Ingredient ingredient = current.get(i);
                if (ingredient == null || ingredient.isEmpty()) continue;
                ItemStack candidate = canonicalCandidate(ingredient, requested);
                if (candidate == null) {
                    // 服务端候选可能缺少标签成员；只要配料本身接受该物品就按它收窄。
                    if (!IngredientMatcher.test(ingredient, requested)) continue;
                    candidate = requested.copyWithCount(1);
                }
                Ingredient narrowed = CraftingRecipeSupport.ingredientOf(candidate,
                        IngredientMatcher.requiresNbt(ingredient));
                if (narrowed == null || narrowed.isEmpty()) continue;
                if (copy == null) copy = new ArrayList<>(current);
                copy.set(i, narrowed);
            }
            if (copy != null) result = copy;
        }
        return result == null ? ingredients : List.copyOf(result);
    }

    public static List<IngredientSpec> narrowSpecs(ResourceLocation recipeId,
                                                   List<IngredientSpec> specs,
                                                   @Nullable Map<String, ItemStack> locks) {
        if (specs == null || specs.isEmpty() || locks == null || locks.isEmpty()) return specs;
        List<Ingredient> ingredients = specs.stream()
                .map(spec -> spec == null ? null : spec.ingredient()).toList();
        List<Ingredient> narrowed = narrowIngredients(recipeId, ingredients, locks);
        if (narrowed == ingredients) return specs;
        List<IngredientSpec> rebuilt = new ArrayList<>(specs.size());
        boolean changed = false;
        for (int i = 0; i < specs.size(); i++) {
            IngredientSpec spec = specs.get(i);
            Ingredient ingredient = narrowed.get(i);
            if (spec == null || ingredient == spec.ingredient()) {
                rebuilt.add(spec);
                continue;
            }
            changed = true;
            rebuilt.add(new IngredientSpec(ingredient, spec.count(), spec.consumption()));
        }
        return changed ? List.copyOf(rebuilt) : specs;
    }

    public static List<ScaledIngredientSpec> narrowScaledSpecs(
            ResourceLocation recipeId, List<ScaledIngredientSpec> specs,
            @Nullable Map<String, ItemStack> locks) {
        if (specs == null || specs.isEmpty() || locks == null || locks.isEmpty()) return specs;
        List<Ingredient> ingredients = specs.stream()
                .map(spec -> spec == null ? null : spec.ingredient()).toList();
        List<Ingredient> narrowed = narrowIngredients(recipeId, ingredients, locks);
        if (narrowed == ingredients) return specs;
        List<ScaledIngredientSpec> rebuilt = new ArrayList<>(specs.size());
        boolean changed = false;
        for (int i = 0; i < specs.size(); i++) {
            ScaledIngredientSpec spec = specs.get(i);
            Ingredient ingredient = narrowed.get(i);
            if (spec == null || ingredient == spec.ingredient()) {
                rebuilt.add(spec);
                continue;
            }
            changed = true;
            rebuilt.add(new ScaledIngredientSpec(ingredient, spec.count(), spec.consumption()));
        }
        return changed ? List.copyOf(rebuilt) : specs;
    }

    @Nullable
    public static ItemStack canonicalCandidate(Ingredient original, ItemStack requested) {
        boolean strictNbt = IngredientMatcher.requiresNbt(original);
        for (ItemStack candidate : original.getItems()) {
            if (candidate == null || candidate.isEmpty()
                    || candidate.getItem() != requested.getItem()) continue;
            if (strictNbt && !ItemStack.isSameItemSameTags(candidate, requested)) continue;
            ItemStack canonical = candidate.copyWithCount(1);
            if (IngredientMatcher.test(original, canonical)) return canonical;
        }
        return null;
    }

    /** Immutable cache representation independent of mutable ItemStack instances. */
    public static Map<String, String> cacheTokens(@Nullable Map<String, ItemStack> locks) {
        Map<String, ItemStack> safe = immutableCopy(locks);
        if (safe.isEmpty()) return Map.of();
        Map<String, String> tokens = new LinkedHashMap<>();
        safe.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry ->
                tokens.put(entry.getKey(), stackToken(entry.getValue())));
        return Map.copyOf(tokens);
    }

    private static String candidateFingerprint(Ingredient ingredient) {
        List<String> candidates = new ArrayList<>();
        for (ItemStack stack : ingredient.getItems()) {
            if (stack != null && !stack.isEmpty()) candidates.add(stackToken(stack));
        }
        candidates.sort(Comparator.naturalOrder());
        return String.join("\n", candidates);
    }

    /** 配料候选指纹的哈希部分（不含配方 id），同候选列表在任意配方下指纹相同。 */
    private static String fingerprintHash(Ingredient ingredient) {
        return sha256(candidateFingerprint(ingredient));
    }

    /**
     * 跨配方同指纹联动：递归链上任意配方锁定的材质族应用到本配方同指纹配料。
     * 同一指纹存在多个不同锁值视为歧义，放弃联动以免收窄结果不确定。
     */
    @Nullable
    private static ItemStack lockByFingerprint(Map<String, ItemStack> locks, String fingerprintHash) {
        ItemStack match = null;
        for (Map.Entry<String, ItemStack> entry : locks.entrySet()) {
            String key = entry.getKey();
            if (key == null || !key.endsWith("#" + fingerprintHash)) continue;
            ItemStack stack = entry.getValue();
            if (stack == null || stack.isEmpty()) continue;
            if (match != null && !ItemStack.isSameItemSameTags(match, stack)) return null;
            match = stack;
        }
        return match;
    }

    /** 本配方无专属锁时的跨配方同指纹联动：只收窄与已锁配料族指纹一致的槽位。 */
    private static List<Ingredient> narrowByLinkedFingerprint(ResourceLocation recipeId,
                                                              List<Ingredient> ingredients,
                                                              Map<String, ItemStack> locks) {
        List<Ingredient> result = null;
        for (int i = 0; i < ingredients.size(); i++) {
            Ingredient ingredient = ingredients.get(i);
            if (ingredient == null || ingredient.isEmpty()) continue;
            ItemStack linked = lockByFingerprint(locks, fingerprintHash(ingredient));
            if (linked == null) continue;
            ItemStack canonical = canonicalCandidate(ingredient, linked);
            if (canonical == null) {
                // 服务端候选可能缺少标签成员；只要配料本身接受该物品就按它收窄。
                if (!IngredientMatcher.test(ingredient, linked)) continue;
                canonical = linked.copyWithCount(1);
            }
            Ingredient narrowed = CraftingRecipeSupport.ingredientOf(canonical,
                    IngredientMatcher.requiresNbt(ingredient));
            if (narrowed == null || narrowed.isEmpty()) continue;
            if (result == null) result = new ArrayList<>(ingredients);
            result.set(i, narrowed);
        }
        return result == null ? ingredients : List.copyOf(result);
    }

    private static String stackToken(ItemStack stack) {
        ResourceLocation id = ForgeRegistries.ITEMS.getKey(stack.getItem());
        return (id == null ? "minecraft:air" : id.toString())
                + (stack.getTag() == null ? "" : "|" + stack.getTag());
    }

    private static String sha256(String value) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(value.getBytes(StandardCharsets.UTF_8));
            StringBuilder out = new StringBuilder(digest.length * 2);
            char[] hex = "0123456789abcdef".toCharArray();
            for (byte b : digest) {
                out.append(hex[(b >>> 4) & 0x0f]).append(hex[b & 0x0f]);
            }
            return out.toString();
        } catch (NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 unavailable", impossible);
        }
    }
}
