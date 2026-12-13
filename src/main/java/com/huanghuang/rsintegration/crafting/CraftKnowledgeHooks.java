package com.huanghuang.rsintegration.crafting;

import com.huanghuang.rsintegration.core.RsiCore;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 合成推进过程中的产物学习回调。
 *
 * <p>可选模组可以据此把“本轮合成真正产出过的中间材料”登记到自己的知识系统里，
 * 例如 ProjectE 的转化知识。主流程只负责在已结算的产物边界回调，不区分具体模组。</p>
 */
public final class CraftKnowledgeHooks {
    private CraftKnowledgeHooks() {}

    @FunctionalInterface
    public interface Listener {
        /** 在服务端主线程调用；{@code crafted} 为已结算（输入已消耗）的产物副本。 */
        void onCrafted(ServerPlayer player, List<ItemStack> crafted);
    }

    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    public static void register(Listener listener) {
        if (listener != null && !LISTENERS.contains(listener)) LISTENERS.add(listener);
    }

    /** 没有安装需要学习知识的模组时，调用方可以完全跳过产物收集。 */
    public static boolean hasListeners() {
        return !LISTENERS.isEmpty();
    }

    /** 逐个回调已注册监听器；单个模组出错不影响合成流程。 */
    public static void notifyCrafted(ServerPlayer player, List<ItemStack> crafted) {
        if (player == null || crafted.isEmpty() || LISTENERS.isEmpty()) return;
        List<ItemStack> snapshot = crafted.stream().map(ItemStack::copy).toList();
        for (Listener listener : LISTENERS) {
            try {
                listener.onCrafted(player, snapshot);
            } catch (RuntimeException | LinkageError failure) {
                RsiCore.LOGGER.warn("[RSI-Knowledge] 合成产物学习回调失败", failure);
            }
        }
    }
}
