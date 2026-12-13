package com.huanghuang.rsintegration.crafting;

import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 「任务余料待卖回」登记队列。
 *
 * <p>执行启动时登记本单预计余产物（仅当自动售出关闭且有余料买断监听器时），
 * 任务完成时聊天消息据此附加可点击「卖回余料」入口；玩家点击（或执行
 * {@code /rsi_sellback}）后取出并按清单实际提取卖出。</p>
 *
 * <p>放在 crafting 根包而非 service：执行运行时（AsyncCraftChain）要在完成消息
 * 里消费该登记，回指 service 层会触发层边界守卫的类环。</p>
 */
public final class CraftLeftoverSellbackQueue {
    private CraftLeftoverSellbackQueue() {}

    /** 一个待卖回任务：请求 id（对账/日志用）+ 按余料口径的物品堆（含数量）。 */
    public record Pending(long requestId, List<ItemStack> stacks) {}

    private static final Map<UUID, Pending> PENDING = new ConcurrentHashMap<>();

    /** 登记待卖回余料；同玩家以最近一次任务为准，空清单不登记。 */
    public static void offer(UUID playerId, long requestId, List<ItemStack> stacks) {
        if (playerId == null || stacks == null || stacks.isEmpty()) return;
        PENDING.put(playerId, new Pending(requestId, List.copyOf(stacks)));
    }

    /** 取出并清除该玩家的待卖回登记；没有则返回 null。 */
    @Nullable
    public static Pending take(UUID playerId) {
        return playerId == null ? null : PENDING.remove(playerId);
    }
}
