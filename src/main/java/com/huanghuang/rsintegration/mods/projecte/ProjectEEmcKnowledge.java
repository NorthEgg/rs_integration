package com.huanghuang.rsintegration.mods.projecte;

import com.huanghuang.rsintegration.core.RsiCore;
import com.huanghuang.rsintegration.crafting.CraftKnowledgeHooks;
import moze_intel.projecte.api.ItemInfo;
import moze_intel.projecte.api.capabilities.IKnowledgeProvider;
import moze_intel.projecte.api.proxy.IEMCProxy;
import moze_intel.projecte.api.proxy.ITransmutationProxy;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;

import java.util.List;

/**
 * 把合成过程中真正产出的、带 EMC 价值的材料自动登记为转化知识。
 *
 * <p>只学习已结算的产物（输入已经消耗），因此不会因为失败的尝试白送知识；
 * 学习之后这些中间材料就能直接在后续计划里用 EMC 兑换。</p>
 */
public final class ProjectEEmcKnowledge implements CraftKnowledgeHooks.Listener {
    private ProjectEEmcKnowledge() {}

    /** 由 ProjectE 存在性守卫通过反射调用，避免缺少模组时加载本类。 */
    public static void register() {
        CraftKnowledgeHooks.register(new ProjectEEmcKnowledge());
    }

    @Override
    public void onCrafted(ServerPlayer player, List<ItemStack> crafted) {
        IKnowledgeProvider knowledge = provider(player);
        if (knowledge == null || knowledge.hasFullKnowledge()) return;
        int learned = 0;
        for (ItemStack stack : crafted) {
            if (stack == null || stack.isEmpty()) continue;
            ItemInfo info = IEMCProxy.INSTANCE.getPersistentInfo(ItemInfo.fromStack(stack));
            // 没有 EMC 价值的物品本来就无法兑换，学习它没有意义。
            if (IEMCProxy.INSTANCE.getValue(info) <= 0L) continue;
            if (knowledge.hasKnowledge(info)) continue;
            if (knowledge.addKnowledge(info)) {
                knowledge.syncKnowledgeChange(player, info, true);
                learned++;
            }
        }
        if (learned > 0) {
            RsiCore.LOGGER.debug("[RSI-ProjectE] 合成过程中自动学习了 {} 种带 EMC 价值的材料", learned);
        }
    }

    private static IKnowledgeProvider provider(ServerPlayer player) {
        return ITransmutationProxy.INSTANCE.getKnowledgeProviderFor(player.getUUID());
    }
}
