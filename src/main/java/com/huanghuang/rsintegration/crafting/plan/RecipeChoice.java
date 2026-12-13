package com.huanghuang.rsintegration.crafting.plan;

import net.minecraft.resources.ResourceLocation;

import javax.annotation.Nullable;
import java.util.Objects;

/** 一个输出材料对应的类型化配方选择。 */
public sealed interface RecipeChoice permits RecipeChoice.Normal, RecipeChoice.NoRecipe,
        RecipeChoice.DirectBuy {
    ResourceLocation NO_RECIPE_ID = new ResourceLocation("rs_integration", "no_recipe");
    ResourceLocation DIRECT_BUY_ID = new ResourceLocation("rs_integration", "direct_buy");

    String serialize();

    @Nullable
    static RecipeChoice parse(@Nullable String value) {
        if (value == null || value.isBlank()) return null;
        ResourceLocation id = ResourceLocation.tryParse(value);
        if (id == null) return null;
        if (NO_RECIPE_ID.equals(id)) return NoRecipe.INSTANCE;
        if (DIRECT_BUY_ID.equals(id)) return DirectBuy.INSTANCE;
        return new Normal(id);
    }

    record Normal(ResourceLocation recipeId) implements RecipeChoice {
        public Normal {
            Objects.requireNonNull(recipeId, "recipeId");
            if (NO_RECIPE_ID.equals(recipeId) || DIRECT_BUY_ID.equals(recipeId)) {
                throw new IllegalArgumentException("sentinel choice must use the dedicated instance");
            }
        }

        @Override
        public String serialize() {
            return recipeId.toString();
        }
    }

    enum NoRecipe implements RecipeChoice {
        INSTANCE;

        @Override
        public String serialize() {
            return NO_RECIPE_ID.toString();
        }
    }

    /** 「直接兑换」：跳过该物品的制作路线，直接按扩展来源（EMC）兑换。 */
    enum DirectBuy implements RecipeChoice {
        INSTANCE;

        @Override
        public String serialize() {
            return DIRECT_BUY_ID.toString();
        }
    }
}
