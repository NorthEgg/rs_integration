package com.huanghuang.rsintegration.mods.projecte;

import com.huanghuang.rsintegration.api.RSICraftingMaterialSources;
import com.huanghuang.rsintegration.api.RSICraftingMaterialSources.Allocation;
import com.huanghuang.rsintegration.api.RSICraftingMaterialSources.Context;
import com.huanghuang.rsintegration.api.RSICraftingMaterialSources.Extraction;
import com.huanghuang.rsintegration.api.RSICraftingMaterialSources.Offer;
import com.huanghuang.rsintegration.api.RSICraftingMaterialSources.Reservation;
import com.huanghuang.rsintegration.api.RSICraftingMaterialSources.Snapshot;
import com.huanghuang.rsintegration.api.RSIPlanExtensions;
import com.huanghuang.rsintegration.core.RsiCore;
import com.huanghuang.rsintegration.util.SupplyDebugLog;
import moze_intel.projecte.api.ItemInfo;
import moze_intel.projecte.api.capabilities.IKnowledgeProvider;
import moze_intel.projecte.api.proxy.IEMCProxy;
import moze_intel.projecte.api.proxy.ITransmutationProxy;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

import javax.annotation.Nullable;
import java.math.BigInteger;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.ToLongFunction;

/**
 * 把 ProjectE 的转化知识注册为递归合成材料源：已学习且带 EMC 价值的物品按折算价格
 * 供应，取料时扣减玩家转化桌网络中的 EMC。
 *
 * <p>规划、预览复验和任务执行都通过 {@link RSICraftingMaterialSources} 回调，
 * 因此不需要在 RSI 的库存或账本中加入任何特殊分支。</p>
 */
public final class ProjectEEmcMaterialSource implements RSICraftingMaterialSources.Source {
    public static final ResourceLocation ID =
            new ResourceLocation("rs_integration", "projecte_emc");
    /** 供料额度池即玩家 EMC；同一玩家的所有已学物品共用该余额。 */
    private static final ResourceLocation EMC_POOL = ID;

    private ProjectEEmcMaterialSource() {}

    /** 由 ProjectE 存在性守卫通过反射调用，避免缺少模组时加载本类。 */
    public static void register() {
        boolean registered = RSICraftingMaterialSources.register(ID,
                RSIPlanExtensions.Source.PROJECTE_EMC, new ProjectEEmcMaterialSource());
        if (registered) {
            RsiCore.LOGGER.info("[RSI-ProjectE] 已将转化知识注册为 EMC 材料源");
        } else {
            RsiCore.LOGGER.warn("[RSI-ProjectE] EMC 材料源 {} 已注册，忽略重复注册", ID);
        }
    }

    @Override
    public Snapshot snapshot(Context context) {
        IKnowledgeProvider knowledge = provider(context.player());
        if (knowledge == null) {
            SupplyDebugLog.log("EMC 快照: 玩家无转化知识提供者");
            return Snapshot.EMPTY;
        }
        BigInteger emc = knowledge.getEmc();
        if (emc.signum() < 0) {
            SupplyDebugLog.log("EMC 快照: 余额为负 {}", emc);
            return Snapshot.EMPTY;
        }
        List<Offer> offers = offersOf(knowledge.getKnowledge(), context.itemTypes(),
                IEMCProxy.INSTANCE::getValue);
        // GUI 每秒刷新都会重新采集快照，按知识规模+余额用慢采样，避免刷屏。
        SupplyDebugLog.logHeartbeat("EMC快照:" + knowledge.getKnowledge().size() + ":" + emc,
                "EMC 快照: 知识{}项 余额={} 产出报价{}项（限请求物品: {}）",
                knowledge.getKnowledge().size(), emc, offers.size(),
                context.itemTypes().isEmpty() ? "全部" : context.itemTypes());
        return offers.isEmpty() ? Snapshot.EMPTY
                : new Snapshot(Map.of(EMC_POOL, emc), offers);
    }

    /** 只暴露已学习且有 EMC 价值的物品；{@code itemTypes} 为空表示全部变体。 */
    static List<Offer> offersOf(Collection<ItemInfo> knowledge, Set<Item> itemTypes,
                                ToLongFunction<ItemInfo> emcValue) {
        List<Offer> offers = new ArrayList<>(knowledge.size());
        for (ItemInfo info : knowledge) {
            // 快照采集在服务端主线程按轮询周期反复执行（计划界面约 2Hz）：
            // 先按物品过滤再 createStack，避免限定请求物品时仍为全部转化知识分配堆。
            if (!itemTypes.isEmpty() && !itemTypes.contains(info.getItem())) continue;
            ItemStack stack = info.createStack();
            if (stack.isEmpty()) continue;
            long value = emcValue.applyAsLong(info);
            if (value <= 0L) continue;
            // 数量上限交给 EMC 余额约束，规划器按余额折算可供应数量。
            offers.add(new Offer(stack, Long.MAX_VALUE, EMC_POOL, BigInteger.valueOf(value)));
        }
        return List.copyOf(offers);
    }

    @Override
    public Optional<Reservation> reserve(Context context, Allocation requested,
                                         List<Allocation> earlier) {
        ServerPlayer player = context.player();
        IKnowledgeProvider knowledge = provider(player);
        if (knowledge == null) return Optional.empty();
        ItemStack template = requested.target();
        ItemInfo info = IEMCProxy.INSTANCE.getPersistentInfo(ItemInfo.fromStack(template));
        if (!knowledge.hasKnowledge(info)) {
            SupplyDebugLog.log("EMC 预留拒绝: {} 未学习（转化知识中不存在）", template.getItem());
            return Optional.empty();
        }
        long value = IEMCProxy.INSTANCE.getValue(info);
        if (value <= 0L) return Optional.empty();
        // 同批次已预留但尚未提交的份额仍会占用余额。
        BigInteger emc = knowledge.getEmc().subtract(pendingCost(earlier));
        boolean affordable = emc.compareTo(costOf(value, requested.count())) >= 0;
        SupplyDebugLog.log("EMC 预留: 请求{}×{} 单价={} 余额(扣除未提交{})={} 可负担={}",
                requested.target().getItem(), requested.count(), value, pendingCost(earlier),
                knowledge.getEmc(), affordable);
        if (!affordable) return Optional.empty();
        return Optional.of(new EmcReservation(player, knowledge, template, info, value,
                requested.count()));
    }

    private static BigInteger pendingCost(List<Allocation> earlier) {
        BigInteger pending = BigInteger.ZERO;
        for (Allocation allocation : earlier) {
            ItemInfo info = IEMCProxy.INSTANCE.getPersistentInfo(
                    ItemInfo.fromStack(allocation.target()));
            long value = IEMCProxy.INSTANCE.getValue(info);
            if (value <= 0L) continue;
            pending = pending.add(costOf(value, allocation.count()));
        }
        return pending;
    }

    private static BigInteger costOf(long unitValue, long count) {
        return BigInteger.valueOf(unitValue).multiply(BigInteger.valueOf(count));
    }

    /** 按堆叠上限拆分实际交付的物品堆。 */
    static List<ItemStack> split(ItemStack template, long count) {
        List<ItemStack> stacks = new ArrayList<>(1);
        int max = Math.max(1, template.getMaxStackSize());
        for (long remaining = count; remaining > 0; ) {
            int part = (int) Math.min(max, remaining);
            stacks.add(template.copyWithCount(part));
            remaining -= part;
        }
        return stacks;
    }

    @Nullable
    private static IKnowledgeProvider provider(ServerPlayer player) {
        return ITransmutationProxy.INSTANCE.getKnowledgeProviderFor(player.getUUID());
    }

    /** 预留只占余额；真正扣减 EMC 发生在提交取料时。 */
    private static final class EmcReservation implements Reservation {
        private final ServerPlayer player;
        private final IKnowledgeProvider knowledge;
        private final ItemStack template;
        private final ItemInfo info;
        private final long unitValue;
        private final long count;
        private boolean committed;

        private EmcReservation(ServerPlayer player, IKnowledgeProvider knowledge, ItemStack template,
                               ItemInfo info, long unitValue, long count) {
            this.player = player;
            this.knowledge = knowledge;
            this.template = template.copyWithCount(1);
            this.info = info;
            this.unitValue = unitValue;
            this.count = count;
        }

        @Override
        public boolean validate() {
            if (committed) return false;
            long value = IEMCProxy.INSTANCE.getValue(info);
            if (value <= 0L || value != unitValue || !knowledge.hasKnowledge(info)) return false;
            return knowledge.getEmc().compareTo(costOf(unitValue, count)) >= 0;
        }

        @Override
        public Extraction commit() {
            if (!validate()) return new Extraction(List.of(), false);
            committed = true;
            BigInteger emc = knowledge.getEmc();
            long affordable = emc.divide(BigInteger.valueOf(unitValue))
                    .min(BigInteger.valueOf(count)).longValue();
            if (affordable <= 0L) {
                SupplyDebugLog.log("EMC 提交失败: {} 需要{}×{} 余额={} 不可负担",
                        template.getItem(), count, unitValue, emc);
                return new Extraction(List.of(), false);
            }
            knowledge.setEmc(emc.subtract(costOf(unitValue, affordable)));
            knowledge.syncEmc(player);
            SupplyDebugLog.log("EMC 提交: {} 实际交付{}（单价{}）余额 {} -> {}",
                    template.getItem(), affordable, unitValue, emc, knowledge.getEmc());
            return new Extraction(split(template, affordable), false);
        }

        @Override
        public void release() {
            // 提交前只记录额度、未扣 EMC；提交后余额已按实际取料扣除，无需返还。
        }
    }
}
