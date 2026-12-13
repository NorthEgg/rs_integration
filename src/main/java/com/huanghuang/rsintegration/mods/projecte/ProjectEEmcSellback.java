package com.huanghuang.rsintegration.mods.projecte;

import com.huanghuang.rsintegration.core.RsiCore;
import com.huanghuang.rsintegration.crafting.CraftLeftoverHooks;
import com.huanghuang.rsintegration.crafting.fluid.token.FluidTokenItem;
import moze_intel.projecte.api.ItemInfo;
import moze_intel.projecte.api.capabilities.IKnowledgeProvider;
import moze_intel.projecte.api.proxy.IEMCProxy;
import moze_intel.projecte.api.proxy.ITransmutationProxy;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.math.BigInteger;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 把已结算的中间产物余料卖回 ProjectE 换 EMC。
 *
 * <p>语义对齐官方转化桌卖出槽（SlotConsume）：先学习转化知识（未学习时），
 * 再按 {@link IEMCProxy#getSellValue(ItemStack)} 卖出价累加 EMC 余额。
 * 没有卖出价值的物品不消费，由主流程照常入库。</p>
 */
public final class ProjectEEmcSellback implements CraftLeftoverHooks.Listener {
    /** 批内余额已变化、待统一刷新的玩家；结算批次收尾（或手动卖回结束）时同步一次。 */
    private static final Set<UUID> PENDING_SYNC = ConcurrentHashMap.newKeySet();

    private ProjectEEmcSellback() {}

    /** 由 ProjectE 存在性守卫通过反射调用，避免缺少模组时加载本类。 */
    public static void register() {
        CraftLeftoverHooks.register(new ProjectEEmcSellback());
    }

    @Override
    public boolean onSettledLeftover(ServerPlayer player, ItemStack stack) {
        // 自动售出按 tick 结算多堆：余额只记账，批末 onSettlementCompleted 统一同步一次。
        return sellStack(player, stack, false) > 0L;
    }

    @Override
    public void onSettlementCompleted(ServerPlayer player) {
        flushBalanceSync(player);
    }

    /** 尝试卖出一堆物品换 EMC，余额立即同步给客户端。 */
    public static long sellStack(ServerPlayer player, ItemStack stack) {
        return sellStack(player, stack, true);
    }

    /** 批量卖回用：只记账不立即同步余额，批末统一 {@link #flushBalanceSync}。 */
    public static long sellDeferred(ServerPlayer player, ItemStack stack) {
        return sellStack(player, stack, false);
    }

    /** 批次收尾：批内余额有变化时向客户端同步一次；无变化或玩家已离线则跳过。 */
    public static void flushBalanceSync(ServerPlayer player) {
        if (player == null || !PENDING_SYNC.remove(player.getUUID())) return;
        IKnowledgeProvider knowledge = ITransmutationProxy.INSTANCE
                .getKnowledgeProviderFor(player.getUUID());
        if (knowledge != null) knowledge.syncEmc(player);
    }

    /**
     * 尝试卖出一堆物品换 EMC。
     *
     * @param syncBalance true 立即同步客户端余额；false 只记账，由批末统一刷新
     * @return 实际获得的 EMC 数量；0 表示放弃（无价值/学习失败等），主流程照常交付
     */
    private static long sellStack(ServerPlayer player, ItemStack stack, boolean syncBalance) {
        if (player == null || stack == null || stack.isEmpty() || FluidTokenItem.isToken(stack)) {
            return 0L;
        }
        long unitSell = IEMCProxy.INSTANCE.getSellValue(stack);
        if (unitSell <= 0L) return 0L;
        IKnowledgeProvider knowledge = ITransmutationProxy.INSTANCE.getKnowledgeProviderFor(player.getUUID());
        if (knowledge == null) return 0L;
        ItemInfo info = IEMCProxy.INSTANCE.getPersistentInfo(ItemInfo.fromStack(stack));
        if (!knowledge.hasFullKnowledge() && !knowledge.hasKnowledge(info)) {
            // 先学习再卖出（官方 SlotConsume 语义）；学习失败说明该物品不可登记，放弃卖出。
            if (!knowledge.addKnowledge(info)) return 0L;
            knowledge.syncKnowledgeChange(player, info, true);
        }
        long total = unitSell * stack.getCount();
        knowledge.setEmc(knowledge.getEmc().add(BigInteger.valueOf(total)));
        if (syncBalance) {
            knowledge.syncEmc(player);
        } else {
            PENDING_SYNC.add(player.getUUID());
        }
        RsiCore.LOGGER.debug("[RSI-ProjectE] 余料卖回: {}×{} 获得 {} EMC（单价 {}）",
                stack.getItem(), stack.getCount(), total, unitSell);
        return total;
    }
}
