package com.huanghuang.rsintegration.crafting.service;

import com.huanghuang.rsintegration.core.RsiCore;
import com.huanghuang.rsintegration.crafting.CraftChatNotifier;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraftforge.common.util.FakePlayer;
import net.minecraftforge.network.NetworkEvent;
import net.minecraftforge.network.NetworkDirection;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * 「一键卖回」请求（C2S）：把计划余料口径内的物品卖回 ProjectE 换 EMC。
 *
 * <p>物品来源是玩家背包 + 当前可用的默认存储端点；服务端只对实际提取到的数量计费，
 * 不足或不可卖的物品原样保留。</p>
 */
public final class ProjecteSellbackPacket {
    /** 单次请求的条目上限（余料托盘一格一条）。 */
    public static final int MAX_ENTRIES = 64;
    /** 单条目数量上限，防御恶意大数。 */
    public static final long MAX_COUNT = 1_000_000_000L;

    public record SellEntry(ItemStack template, long count) {
        public SellEntry {
            template = template == null ? ItemStack.EMPTY : template.copyWithCount(1);
        }
    }

    private final long requestId;
    private final List<SellEntry> entries;

    public ProjecteSellbackPacket(long requestId, List<SellEntry> entries) {
        this.requestId = requestId;
        this.entries = List.copyOf(entries);
    }

    public long requestId() {
        return requestId;
    }

    public List<SellEntry> entries() {
        return entries;
    }

    public void encode(FriendlyByteBuf buf) {
        buf.writeVarLong(requestId);
        buf.writeVarInt(entries.size());
        for (SellEntry entry : entries) {
            buf.writeItem(entry.template());
            buf.writeVarLong(entry.count());
        }
    }

    public static ProjecteSellbackPacket decode(FriendlyByteBuf buf) {
        long requestId = buf.readVarLong();
        if (requestId < 0L) throw new DecoderException("sellback requestId out of range");
        int size = buf.readVarInt();
        if (size < 0 || size > MAX_ENTRIES) {
            throw new DecoderException("sellback entry count out of range: " + size);
        }
        List<SellEntry> entries = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            ItemStack template = buf.readItem();
            long count = buf.readVarLong();
            if (count <= 0L || count > MAX_COUNT || template.isEmpty()) {
                throw new DecoderException("sellback entry out of range");
            }
            entries.add(new SellEntry(template, count));
        }
        return new ProjecteSellbackPacket(requestId, entries);
    }

    public static void handle(ProjecteSellbackPacket packet, Supplier<NetworkEvent.Context> contextSupplier) {
        NetworkEvent.Context context = contextSupplier.get();
        ServerPlayer player = context.getSender();
        if (player == null || player instanceof FakePlayer) {
            context.setPacketHandled(true);
            return;
        }
        if (player.getServer() != null
                && player.getServer().getPlayerList().getPlayer(player.getUUID()) != player) {
            context.setPacketHandled(true);
            return;
        }
        context.enqueueWork(() -> process(player, packet));
        context.setPacketHandled(true);
    }

    /** 数据包入口：按包内条目执行卖回。 */
    static void process(ServerPlayer player, ProjecteSellbackPacket packet) {
        process(player, packet.requestId(), packet.entries());
    }

    /**
     * 服务端卖回处理；{@code /rsi_sellback} 命令（任务完成聊天消息的可点击入口）使用。
     * 先背包后存储提取，只对实际提取到的数量计费，不可卖的物品原路退回。
     */
    public static void process(ServerPlayer player, long requestId, List<SellEntry> entries) {
        if (!com.huanghuang.rsintegration.crafting.MaterialSourceSelection.projecteAvailable()) {
            CraftChatNotifier.sendWarn(player, "rsi.projecte.sellback_unavailable");
            return;
        }
        long totalSold = 0L;
        long totalEmc = 0L;
        for (SellEntry entry : entries) {
            long remaining = Math.min(entry.count(), MAX_COUNT);
            ItemStack template = entry.template();
            while (remaining > 0L) {
                ItemStack batch = takeFromInventory(player, template, remaining);
                if (batch.isEmpty()) {
                    batch = takeFromStorage(player, template, remaining);
                }
                if (batch.isEmpty()) break;
                long gain = sell(player, batch);
                if (gain > 0L) {
                    remaining -= batch.getCount();
                    totalSold += batch.getCount();
                    totalEmc += gain;
                } else {
                    // 不可卖的物品退回背包，避免静默丢失。
                    returnToPlayer(player, batch);
                    break;
                }
            }
        }
        if (totalSold <= 0L) {
            CraftChatNotifier.sendWarn(player, "rsi.projecte.sellback_none");
            return;
        }
        // 批内逐堆记账，结束统一同步一次客户端 EMC 余额。
        flushEmcBalance(player);
        RsiCore.LOGGER.info("[RSI-ProjectE] 一键卖回 request={} 卖出 {} 件获得 {} EMC",
                requestId, totalSold, totalEmc);
        CraftChatNotifier.sendSuccess(player, "rsi.projecte.sellback_done", totalSold, totalEmc);
    }

    private static ItemStack takeFromInventory(ServerPlayer player, ItemStack template, long max) {
        var inventory = player.getInventory();
        for (int i = 0; i < inventory.getContainerSize() && max > 0L; i++) {
            ItemStack slot = inventory.getItem(i);
            // 余料口径只记物品，不做 NBT 精确匹配（卖出价按实际堆计算）。
            if (slot.isEmpty() || !slot.is(template.getItem())) continue;
            int take = (int) Math.min(max, slot.getCount());
            ItemStack part = slot.split(take);
            if (slot.isEmpty()) inventory.setItem(i, ItemStack.EMPTY);
            return part;
        }
        return ItemStack.EMPTY;
    }

    private static ItemStack takeFromStorage(ServerPlayer player, ItemStack template, long max) {
        var endpointOptional = com.huanghuang.rsintegration.crafting.endpoint.resolver.CraftStorageEndpoints
                .resolveDefault(player);
        if (endpointOptional.isEmpty()) return ItemStack.EMPTY;
        var endpoint = endpointOptional.get();
        if (!com.huanghuang.rsintegration.storage.service.StorageRestockSupport
                .canExtract(endpoint, player)) {
            return ItemStack.EMPTY;
        }
        int take = (int) Math.min(max, Integer.MAX_VALUE);
        ItemStack extracted = com.huanghuang.rsintegration.storage.service.StorageRestockSupport
                .extract(endpoint, player, template, take);
        return extracted == null ? ItemStack.EMPTY : extracted;
    }

    private static void returnToPlayer(ServerPlayer player, ItemStack stack) {
        if (stack.isEmpty()) return;
        var rest = player.getInventory().add(stack) ? ItemStack.EMPTY : stack;
        if (!rest.isEmpty()) {
            player.drop(rest, false);
        }
    }

    /** 经反射调用 ProjectE 侧卖出实现，缺少模组/类缺失时静默返回 0。 */
    private static long sell(ServerPlayer player, ItemStack stack) {
        try {
            Class<?> type = Class.forName(
                    "com.huanghuang.rsintegration.mods.projecte.ProjectEEmcSellback");
            // 批量卖回逐堆只记账，process 末尾统一刷新一次余额，避免逐堆网络包。
            Object gain = type.getMethod("sellDeferred", ServerPlayer.class, ItemStack.class)
                    .invoke(null, player, stack);
            return gain instanceof Long value ? value : 0L;
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            RsiCore.LOGGER.warn("[RSI-ProjectE] 卖回处理不可用: {}", unavailable.toString());
            return 0L;
        }
    }

    /** 经反射调用 ProjectE 侧批末余额刷新；模组不可用时静默跳过。 */
    private static void flushEmcBalance(ServerPlayer player) {
        try {
            Class<?> type = Class.forName(
                    "com.huanghuang.rsintegration.mods.projecte.ProjectEEmcSellback");
            type.getMethod("flushBalanceSync", ServerPlayer.class).invoke(null, player);
        } catch (ReflectiveOperationException | RuntimeException | LinkageError unavailable) {
            // 卖出全部失败（如未安装 ProjectE）时无需刷新，静默即可。
        }
    }
}
