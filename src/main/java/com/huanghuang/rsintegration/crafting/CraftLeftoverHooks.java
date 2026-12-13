package com.huanghuang.rsintegration.crafting;

import com.huanghuang.rsintegration.core.RsiCore;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 剩余产物结算边界的可选模组买断回调。
 *
 * <p>合成任务收尾（所有批次完成、产物入库前）把待交付的中间产物余料交给已注册的
 * 可选模组，例如 ProjectE 把它卖回换 EMC。主流程只负责在语义正确的边界回调，
 * 不出现具体模组分支；监听器返回 {@code true} 表示该堆已被消费，主流程跳过交付。</p>
 */
public final class CraftLeftoverHooks {
    private CraftLeftoverHooks() {}

    @FunctionalInterface
    public interface Listener {
        /**
         * 在服务端主线程调用；{@code stack} 为已结算、待交付的余料副本。
         *
         * @return true 表示该堆已被监听器消费（如兑换为 EMC），主流程不再交付实物
         */
        boolean onSettledLeftover(ServerPlayer player, ItemStack stack);

        /**
         * 一轮结算循环结束后的批次收尾（每 tick 至多一次）。逐堆回调里积累了
         * 客户端可见状态（如 EMC 余额）的监听器可在此统一刷新，避免每堆一次
         * 网络包；缺省无操作。
         */
        default void onSettlementCompleted(ServerPlayer player) {}
    }

    private static final List<Listener> LISTENERS = new CopyOnWriteArrayList<>();

    public static void register(Listener listener) {
        if (listener != null && !LISTENERS.contains(listener)) LISTENERS.add(listener);
    }

    /** 没有模组需要买断余料时，调用方可以完全跳过余料判定。 */
    public static boolean hasListeners() {
        return !LISTENERS.isEmpty();
    }

    /**
     * 逐个回调已注册监听器；单个模组出错不影响合成流程。
     * 首个消费该堆（返回 true）的监听器获胜，后续监听器不再询问。
     */
    public static boolean notifySettledLeftover(ServerPlayer player, ItemStack stack) {
        if (player == null || stack.isEmpty() || LISTENERS.isEmpty()) return false;
        ItemStack copy = stack.copy();
        for (Listener listener : LISTENERS) {
            try {
                if (listener.onSettledLeftover(player, copy)) return true;
            } catch (RuntimeException | LinkageError failure) {
                RsiCore.LOGGER.warn("[RSI-Leftover] 剩余产物买断回调失败", failure);
            }
        }
        return false;
    }

    /** 结算批次收尾：逐个通知监听器统一刷新批内积累的客户端状态；逐监听器隔离异常。 */
    public static void notifySettlementCompleted(ServerPlayer player) {
        if (player == null || LISTENERS.isEmpty()) return;
        for (Listener listener : LISTENERS) {
            try {
                listener.onSettlementCompleted(player);
            } catch (RuntimeException | LinkageError failure) {
                RsiCore.LOGGER.warn("[RSI-Leftover] 结算收尾回调失败", failure);
            }
        }
    }
}
