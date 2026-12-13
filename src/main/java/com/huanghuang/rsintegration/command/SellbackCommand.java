package com.huanghuang.rsintegration.command;

import com.huanghuang.rsintegration.crafting.CraftChatNotifier;
import com.huanghuang.rsintegration.crafting.CraftLeftoverSellbackQueue;
import com.huanghuang.rsintegration.crafting.service.ProjecteSellbackPacket;
import com.huanghuang.rsintegration.core.RsiCore;
import net.minecraft.commands.Commands;
import net.minecraft.server.level.ServerPlayer;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

import java.util.List;

/**
 * {@code /rsi_sellback}：卖回最近一次任务的余料（任务完成聊天消息里的
 * 「卖回余料」可点击入口即执行本命令）。
 */
@Mod.EventBusSubscriber(modid = RsiCore.MOD_ID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class SellbackCommand {
    private SellbackCommand() {}

    @SubscribeEvent
    public static void register(RegisterCommandsEvent event) {
        event.getDispatcher().register(Commands.literal("rsi_sellback")
                .requires(source -> source.getEntity() instanceof ServerPlayer)
                .executes(context -> {
                    ServerPlayer player = context.getSource().getPlayerOrException();
                    var pending = CraftLeftoverSellbackQueue.take(player.getUUID());
                    if (pending == null) {
                        CraftChatNotifier.sendWarn(player, "rsi.projecte.sellback_pending_empty");
                        return 0;
                    }
                    List<ProjecteSellbackPacket.SellEntry> entries = pending.stacks().stream()
                            .filter(stack -> !stack.isEmpty())
                            .map(stack -> new ProjecteSellbackPacket.SellEntry(
                                    stack.copyWithCount(1), stack.getCount()))
                            .toList();
                    ProjecteSellbackPacket.process(player, pending.requestId(), entries);
                    return 1;
                }));
    }
}
