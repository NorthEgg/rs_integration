package com.huanghuang.rsintegration.crafting.ui;

import com.huanghuang.rsintegration.crafting.plan.RecipeChoice;
import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.huanghuang.rsintegration.crafting.OutputDestination;
import com.huanghuang.rsintegration.crafting.MaterialSourceSelection;
import com.huanghuang.rsintegration.crafting.planning.PlanningPreferences;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

/** 客户端计划界面的输出目的地、配方选择、材料选择和递归禁用偏好。 */
public final class CraftingPlanPreferences {

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int MAX_ENTRIES = 4_096;

    private CraftingPlanPreferences() {}

    public record Snapshot(OutputDestination outputDestination,
                    Map<String, RecipeChoice> recipeChoices,
                    Map<String, ItemStack> ingredientChoices,
                    Set<String> excludedRecipes,
                    MaterialSourceSelection materialSources,
                    boolean budgetEscalation,
                    boolean autoSellLeftovers) {
        public Snapshot {
            materialSources = materialSources == null
                    ? MaterialSourceSelection.defaults() : materialSources;
            outputDestination = outputDestination == null
                    ? OutputDestination.RS_NETWORK : outputDestination;
            recipeChoices = recipeChoices == null
                    ? Map.of() : Map.copyOf(recipeChoices);
            ingredientChoices = immutableItems(ingredientChoices);
            excludedRecipes = excludedRecipes == null
                    ? Set.of() : Set.copyOf(excludedRecipes);
        }

        public Snapshot(OutputDestination outputDestination, Map<String, RecipeChoice> recipeChoices,
                 Map<String, ItemStack> ingredientChoices, Set<String> excludedRecipes) {
            this(outputDestination, recipeChoices, ingredientChoices, excludedRecipes,
                    MaterialSourceSelection.defaults(), true, false);
        }

        public static Snapshot empty() {
            return new Snapshot(OutputDestination.RS_NETWORK, Map.of(), Map.of(), Set.of());
        }

        public PlanningPreferences toPlanningPreferences() {
            Set<ResourceLocation> excluded = new LinkedHashSet<>();
            for (String value : excludedRecipes) {
                ResourceLocation id = ResourceLocation.tryParse(value);
                if (id != null) excluded.add(id);
            }
            return new PlanningPreferences(recipeChoices, ingredientChoices, excluded, materialSources,
                    budgetEscalation, autoSellLeftovers);
        }
    }

    public static synchronized Snapshot load(Path path) {
        if (path == null || !Files.isRegularFile(path)) return Snapshot.empty();
        try (Reader reader = Files.newBufferedReader(path, StandardCharsets.UTF_8)) {
            JsonObject root = GSON.fromJson(reader, JsonObject.class);
            if (root == null) return Snapshot.empty();
            OutputDestination destination = OutputDestination.RS_NETWORK;
            if (root.has("outputDestination")) {
                try {
                    destination = OutputDestination.valueOf(
                            root.get("outputDestination").getAsString());
                } catch (RuntimeException ignored) {
                    destination = OutputDestination.RS_NETWORK;
                }
            }
            return new Snapshot(destination,
                    readRecipeChoices(root.getAsJsonObject("recipeChoices")),
                    readIngredientChoices(root.getAsJsonObject("ingredientChoices")),
                    readStringSet(root.getAsJsonArray("excludedRecipes")),
                    readMaterialSources(root.get("materialSources")),
                    readBudgetEscalation(root),
                    readAutoSellLeftovers(root));
        } catch (Exception ignored) {
            return Snapshot.empty();
        }
    }

    public static synchronized boolean save(Path path, Snapshot snapshot) {
        if (path == null || snapshot == null) return false;
        Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
        try {
            Path parent = path.getParent();
            if (parent != null) Files.createDirectories(parent);
            JsonObject root = new JsonObject();
            root.addProperty("version", 1);
            root.addProperty("outputDestination", snapshot.outputDestination().name());
            JsonObject sources = new JsonObject();
            sources.addProperty("inventory", snapshot.materialSources().inventory());
            sources.addProperty("storageNetwork", snapshot.materialSources().storageNetwork());
            sources.addProperty("backpacks", snapshot.materialSources().backpacks());
            sources.addProperty("projecteEmc", snapshot.materialSources().projecteEmc());
            root.add("materialSources", sources);
            root.add("recipeChoices", writeRecipeChoices(snapshot.recipeChoices()));
            root.add("ingredientChoices", writeIngredientChoices(snapshot.ingredientChoices()));
            root.add("excludedRecipes", writeStringSet(snapshot.excludedRecipes()));
            root.addProperty("budgetEscalation", snapshot.budgetEscalation());
            root.addProperty("autoSellLeftovers", snapshot.autoSellLeftovers());
            try (Writer writer = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
                GSON.toJson(root, writer);
                writer.flush();
            }
            try {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING,
                        StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temporary, path, StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (Exception ignored) {
            return false;
        }
    }

    public static OutputDestination loadOutputDestination(Path path) {
        return load(path).outputDestination();
    }

    /** 读取「自动售出」开关；缺省关闭（有代价操作，任务收尾把中间产物余料卖回换 EMC）。 */
    public static boolean loadAutoSellLeftovers(Path path) {
        return load(path).autoSellLeftovers();
    }

    public static boolean saveAutoSellLeftovers(Path path, boolean enabled) {
        Snapshot current = load(path);
        return save(path, new Snapshot(current.outputDestination(), current.recipeChoices(),
                current.ingredientChoices(), current.excludedRecipes(), current.materialSources(),
                current.budgetEscalation(), enabled));
    }

    public static boolean saveOutputDestination(Path path, OutputDestination destination) {
        Snapshot current = load(path);
        return save(path, new Snapshot(destination, current.recipeChoices(),
                current.ingredientChoices(), current.excludedRecipes(), current.materialSources(),
                current.budgetEscalation(), current.autoSellLeftovers()));
    }

    public static boolean saveRecipeChoice(Path path, String key, @Nullable RecipeChoice choice) {
        if (key == null || key.isBlank()) return false;
        Snapshot current = load(path);
        Map<String, RecipeChoice> choices = new LinkedHashMap<>(current.recipeChoices());
        if (choice == null) choices.remove(key);
        else choices.put(key, choice);
        return save(path, new Snapshot(current.outputDestination(), choices,
                current.ingredientChoices(), current.excludedRecipes(), current.materialSources(),
                current.budgetEscalation(), current.autoSellLeftovers()));
    }

    public static boolean saveRecipeChoice(Path path, String key, @Nullable String recipeId) {
        return saveRecipeChoice(path, key, RecipeChoice.parse(recipeId));
    }

    public static boolean saveIngredientChoice(Path path, String key, @Nullable ItemStack stack) {
        if (key == null || key.isBlank()) return false;
        Snapshot current = load(path);
        Map<String, ItemStack> choices = new LinkedHashMap<>(current.ingredientChoices());
        if (stack == null || stack.isEmpty()) choices.remove(key);
        else choices.put(key, stack.copyWithCount(1));
        return save(path, new Snapshot(current.outputDestination(), current.recipeChoices(),
                choices, current.excludedRecipes(), current.materialSources(),
                current.budgetEscalation(), current.autoSellLeftovers()));
    }

    private static volatile Runnable onExcludedChanged = () -> {};

    public static void setOnExcludedChanged(Runnable listener) {
        onExcludedChanged = listener == null ? () -> {} : listener;
    }

    public static boolean setExcluded(Path path, String recipeId, boolean excluded) {
        if (recipeId == null || recipeId.isBlank()) return false;
        Snapshot current = load(path);
        Set<String> values = new LinkedHashSet<>(current.excludedRecipes());
        if (excluded) values.add(recipeId);
        else values.remove(recipeId);
        boolean saved = save(path, new Snapshot(current.outputDestination(),
                current.recipeChoices(), current.ingredientChoices(), values, current.materialSources(),
                current.budgetEscalation(), current.autoSellLeftovers()));
        if (saved) onExcludedChanged.run();
        return saved;
    }

    public static boolean saveMaterialSources(Path path, MaterialSourceSelection sources) {
        Snapshot current = load(path);
        return save(path, new Snapshot(current.outputDestination(), current.recipeChoices(),
                current.ingredientChoices(), current.excludedRecipes(), sources,
                current.budgetEscalation(), current.autoSellLeftovers()));
    }

    /** 统计当前保存的「仅使用库存」约束数量。 */
    public static int countNoRecipeChoices(Path path) {
        int count = 0;
        for (RecipeChoice choice : load(path).recipeChoices().values()) {
            if (choice == RecipeChoice.NoRecipe.INSTANCE) count++;
        }
        return count;
    }

    /** 清除全部「仅使用库存」约束，返回清除的数量；保存失败返回 -1，无约束返回 0。 */
    public static int clearNoRecipeChoices(Path path) {
        return clearSentinelChoices(path, RecipeChoice.NoRecipe.INSTANCE);
    }

    /** 统计当前保存的「直接兑换」约束数量。 */
    public static int countDirectBuyChoices(Path path) {
        int count = 0;
        for (RecipeChoice choice : load(path).recipeChoices().values()) {
            if (choice == RecipeChoice.DirectBuy.INSTANCE) count++;
        }
        return count;
    }

    /** 清除全部「直接兑换」约束，返回清除的数量；保存失败返回 -1，无约束返回 0。 */
    public static int clearDirectBuyChoices(Path path) {
        return clearSentinelChoices(path, RecipeChoice.DirectBuy.INSTANCE);
    }

    private static int clearSentinelChoices(Path path, RecipeChoice sentinel) {
        Snapshot current = load(path);
        Map<String, RecipeChoice> kept = new LinkedHashMap<>();
        int removed = 0;
        for (Map.Entry<String, RecipeChoice> entry : current.recipeChoices().entrySet()) {
            if (entry.getValue() == sentinel) removed++;
            else kept.put(entry.getKey(), entry.getValue());
        }
        if (removed == 0) return 0;
        boolean saved = save(path, new Snapshot(current.outputDestination(), kept,
                current.ingredientChoices(), current.excludedRecipes(), current.materialSources(),
                current.budgetEscalation(), current.autoSellLeftovers()));
        return saved ? removed : -1;
    }

    private static MaterialSourceSelection readMaterialSources(@Nullable JsonElement value) {
        if (value == null || !value.isJsonObject()) return MaterialSourceSelection.defaults();
        JsonObject sources = value.getAsJsonObject();
        return new MaterialSourceSelection(readSource(sources, "inventory"),
                readSource(sources, "storageNetwork"), readSource(sources, "backpacks"),
                // 安装 ProjectE 时新偏好默认使用 EMC 来源；没有记录的老文件同样按安装情况取值。
                readSource(sources, "projecteEmc", MaterialSourceSelection.projecteAvailable()));
    }

    /** 老偏好文件没有该字段时默认开启：规划撞限自动加大预算重试，无需改配置。 */
    private static boolean readBudgetEscalation(JsonObject root) {
        JsonElement value = root.get("budgetEscalation");
        return value == null || !value.isJsonPrimitive()
                || !value.getAsJsonPrimitive().isBoolean() || value.getAsBoolean();
    }

    /** 老偏好文件没有该字段时默认关闭：自动售出属有代价操作，须玩家显式开启。 */
    private static boolean readAutoSellLeftovers(JsonObject root) {
        JsonElement value = root.get("autoSellLeftovers");
        return value != null && value.isJsonPrimitive()
                && value.getAsJsonPrimitive().isBoolean() && value.getAsBoolean();
    }

    private static boolean readSource(JsonObject sources, String key) {
        return readSource(sources, key, true);
    }

    private static boolean readSource(JsonObject sources, String key, boolean fallback) {
        JsonElement value = sources.get(key);
        return value == null || !value.isJsonPrimitive()
                || !value.getAsJsonPrimitive().isBoolean() ? fallback : value.getAsBoolean();
    }

    private static Map<String, RecipeChoice> readRecipeChoices(@Nullable JsonObject object) {
        if (object == null) return Map.of();
        Map<String, RecipeChoice> result = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
            if (result.size() >= MAX_ENTRIES) break;
            if (!entry.getValue().isJsonPrimitive()
                    || ResourceLocation.tryParse(entry.getKey()) == null) continue;
            RecipeChoice choice = RecipeChoice.parse(entry.getValue().getAsString());
            if (choice != null) result.put(entry.getKey(), choice);
        }
        return result;
    }

    private static Map<String, ItemStack> readIngredientChoices(@Nullable JsonObject object) {
        if (object == null) return Map.of();
        Map<String, ItemStack> result = new LinkedHashMap<>();
        for (Map.Entry<String, JsonElement> entry : object.entrySet()) {
            if (result.size() >= MAX_ENTRIES) break;
            if (!entry.getValue().isJsonObject()) continue;
            ItemStack stack = readIngredientChoice(entry.getValue().getAsJsonObject());
            if (stack != null && !stack.isEmpty()) result.put(entry.getKey(), stack);
        }
        return result;
    }

    @Nullable
    private static ItemStack readIngredientChoice(JsonObject object) {
        JsonElement itemValue = object.get("item");
        if (itemValue == null || !itemValue.isJsonPrimitive()) return null;
        ResourceLocation itemId = ResourceLocation.tryParse(itemValue.getAsString());
        Item item = itemId == null ? null : BuiltInRegistries.ITEM.get(itemId);
        if (item == null) return null;
        ItemStack stack = new ItemStack(item);
        JsonElement nbtValue = object.get("nbt");
        if (nbtValue != null && nbtValue.isJsonPrimitive()) {
            String nbt = nbtValue.getAsString();
            if (!nbt.isBlank()) {
                try {
                    stack.setTag(TagParser.parseTag(nbt));
                } catch (Exception ignored) {
                    return null;
                }
            }
        }
        return stack;
    }

    private static Set<String> readStringSet(@Nullable JsonArray array) {
        if (array == null) return Set.of();
        Set<String> result = new LinkedHashSet<>();
        for (JsonElement element : array) {
            if (result.size() >= MAX_ENTRIES) break;
            if (element.isJsonPrimitive()) result.add(element.getAsString());
        }
        return result;
    }

    private static JsonObject writeRecipeChoices(Map<String, RecipeChoice> values) {
        JsonObject result = new JsonObject();
        values.entrySet().stream().limit(MAX_ENTRIES)
                .forEach(entry -> result.addProperty(
                        entry.getKey(), entry.getValue().serialize()));
        return result;
    }

    private static JsonObject writeIngredientChoices(Map<String, ItemStack> values) {
        JsonObject result = new JsonObject();
        values.entrySet().stream().limit(MAX_ENTRIES).forEach(entry -> {
            ItemStack stack = entry.getValue();
            ResourceLocation itemId = BuiltInRegistries.ITEM.getKey(stack.getItem());
            if (itemId == null) return;
            JsonObject value = new JsonObject();
            value.addProperty("item", itemId.toString());
            value.addProperty("nbt", stack.getTag() == null ? "" : stack.getTag().toString());
            result.add(entry.getKey(), value);
        });
        return result;
    }

    private static JsonArray writeStringSet(Set<String> values) {
        JsonArray result = new JsonArray();
        values.stream().limit(MAX_ENTRIES).forEach(result::add);
        return result;
    }

    private static Map<String, ItemStack> immutableItems(
            @Nullable Map<String, ItemStack> values) {
        if (values == null || values.isEmpty()) return Map.of();
        Map<String, ItemStack> copy = new LinkedHashMap<>();
        values.forEach((key, stack) -> {
            if (key != null && !key.isBlank() && stack != null && !stack.isEmpty()) {
                copy.put(key, stack.copyWithCount(1));
            }
        });
        return Map.copyOf(copy);
    }
}
