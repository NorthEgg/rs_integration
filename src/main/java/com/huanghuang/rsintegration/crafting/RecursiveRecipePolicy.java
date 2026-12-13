package com.huanghuang.rsintegration.crafting;

import com.huanghuang.rsintegration.config.RSIntegrationConfig;
import com.huanghuang.rsintegration.util.ModIds;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.crafting.Recipe;

/** 需要额外运行时资源、当前不能参与递归合成的特殊配方。 */
public final class RecursiveRecipePolicy {
    private RecursiveRecipePolicy() {}

    public static boolean isExcluded(Recipe<?> recipe) {
        if (recipe == null) return false;
        ResourceLocation id = recipe.getId();
        if (id != null && "reliquary".equals(id.getNamespace())
                && id.getPath().startsWith("alkahestry/")) {
            return true;
        }
        // ProjectE 的哲学石转换配方在燃料等级之间双向转换，递归规划会沿着
        // “升级—降级”回路反复折半枚举库存批次，触发复杂度上限；缺少的材料
        // 改用 EMC 材料来源兑换，这里只保留拆块配方。先判断模组是否安装，
        // 未安装时不读取配置，避免可选依赖影响纯测试环境。
        if (id != null && ModIds.PROJECTE.equals(id.getNamespace())
                && MaterialSourceSelection.projecteAvailable()
                && RSIntegrationConfig.PROJECTE_IGNORE_CONVERSION_RECIPES.get()
                && isProjecteConversion(id)) {
            return true;
        }
        // 万能溶剂之经的充能不在普通材料图中；同时覆盖整合包重命名的配方。
        // 按类名判断，避免在未安装 Reliquary 时加载可选模组类型。
        for (Class<?> type = recipe.getClass(); type != null; type = type.getSuperclass()) {
            if (switch (type.getName()) {
                case "reliquary.crafting.AlkahestryCraftingRecipe",
                     "reliquary.crafting.AlkahestryChargingRecipe",
                     "reliquary.crafting.AlkahestryDrainRecipe" -> true;
                default -> false;
            }) return true;
        }
        return false;
    }

    /** ProjectE 的 {@code conversions/} 转换配方；{@code *_deconstruct} 拆块配方仍参与规划。 */
    public static boolean isProjecteConversion(ResourceLocation id) {
        if (id == null) return false;
        String path = id.getPath();
        return path.startsWith("conversions/") && !path.endsWith("_deconstruct");
    }
}
