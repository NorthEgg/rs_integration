package com.huanghuang.rsintegration.mods.projecte;

import com.huanghuang.rsintegration.api.IntegrationResourceKey;
import com.huanghuang.rsintegration.api.RSIPlanExtensions;
import moze_intel.projecte.api.proxy.IEMCProxy;
import net.minecraft.client.resources.language.I18n;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.api.distmarker.OnlyIn;

import java.math.BigInteger;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;

/**
 * 在计划界面上显示 ProjectE EMC 的兑换明细：总共需要多少 EMC、每种材料各兑换多少件。
 *
 * <p>只读取计划已经确认的来源分配，不重新计算库存，因此与规划结果始终一致。</p>
 */
@OnlyIn(Dist.CLIENT)
public final class ProjectEEmcPlanDecoration implements RSIPlanExtensions.Provider {
    private ProjectEEmcPlanDecoration() {}

    /** 由 ProjectE 存在性守卫通过反射调用，避免缺少模组时加载本类。 */
    public static void register() {
        RSIPlanExtensions.register(ProjectEEmcMaterialSource.ID, new ProjectEEmcPlanDecoration());
    }

    @Override
    public void onPlan(RSIPlanExtensions.Context context, Consumer<RSIPlanExtensions.Decoration> publish) {
        if (!context.enabledSources().contains(RSIPlanExtensions.Source.PROJECTE_EMC)) return;
        Map<IntegrationResourceKey, Long> allocated = new LinkedHashMap<>();
        for (RSIPlanExtensions.SourceAllocation allocation : context.sourceAllocations()) {
            if (!ProjectEEmcMaterialSource.ID.equals(allocation.sourceId()) || allocation.count() <= 0L) continue;
            allocated.merge(allocation.key(), allocation.count(), Long::sum);
        }
        if (allocated.isEmpty()) return;

        BigInteger total = BigInteger.ZERO;
        long pieces = 0L;
        Map<IntegrationResourceKey, RSIPlanExtensions.MaterialNote> notes = new LinkedHashMap<>();
        for (Map.Entry<IntegrationResourceKey, Long> entry : allocated.entrySet()) {
            ItemStack stack = toStack(entry.getKey());
            long unit = stack.isEmpty() ? 0L : IEMCProxy.INSTANCE.getValue(stack);
            if (unit <= 0L) continue;
            BigInteger cost = BigInteger.valueOf(unit).multiply(BigInteger.valueOf(entry.getValue()));
            total = total.add(cost);
            pieces += entry.getValue();
            notes.put(entry.getKey(), new RSIPlanExtensions.MaterialNote(
                    // 兑换件数已在行右上角徽标展示，备注改为该物品购买花费的全部 EMC。
                    I18n.get("rsi.plan.projecte.material_note", count(cost)),
                    List.of(I18n.get("rsi.plan.projecte.material_tooltip",
                            count(unit), count(cost)))));
        }
        if (total.signum() <= 0) return;
        RSIPlanExtensions.Decoration decoration = new RSIPlanExtensions.Decoration(
                List.of(I18n.get("rsi.plan.projecte.emc_summary", count(pieces), count(total))),
                notes);
        publish.accept(decoration);
    }

    /** 分配记录只带资源标识；物品标识可以还原成用于查询 EMC 价值的物品堆。 */
    private static ItemStack toStack(IntegrationResourceKey key) {
        if (key.kind() != IntegrationResourceKey.ResourceKind.ITEM) return ItemStack.EMPTY;
        Item item = BuiltInRegistries.ITEM.get(key.id());
        if (item == null || item == Items.AIR) return ItemStack.EMPTY;
        ItemStack stack = new ItemStack(item);
        CompoundTag identity = key.identity();
        if (!identity.isEmpty()) stack.setTag(identity);
        return stack;
    }

    private static String count(long value) {
        return String.format(Locale.ROOT, "%,d", value);
    }

    private static String count(BigInteger value) {
        return String.format(Locale.ROOT, "%,d", value);
    }
}
