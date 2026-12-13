package com.huanghuang.rsintegration.crafting;

import com.huanghuang.rsintegration.testutil.BootstrapTest;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CraftLeftoverHooksTest extends BootstrapTest {

    @BeforeEach
    void resetListeners() throws Exception {
        // 监听器表是全局静态的，反射清空以保证各用例互不污染，避免生产 API 为测试开口子。
        var field = CraftLeftoverHooks.class.getDeclaredField("LISTENERS");
        field.setAccessible(true);
        ((java.util.List<?>) field.get(null)).clear();
    }

    @Test
    void notifyWithoutListenersReturnsFalse() {
        ItemStack stack = new ItemStack(Items.STONE);
        assertFalse(CraftLeftoverHooks.notifySettledLeftover(null, stack));
        assertFalse(CraftLeftoverHooks.notifySettledLeftover(null, ItemStack.EMPTY));
    }

    @Test
    void nullPlayerShortCircuitsWithoutInvokingListeners() {
        AtomicInteger invoked = new AtomicInteger();
        CraftLeftoverHooks.register((player, stack) -> {
            invoked.incrementAndGet();
            return true;
        });
        assertFalse(CraftLeftoverHooks.notifySettledLeftover(null, new ItemStack(Items.STONE)));
        assertEquals(0, invoked.get());
    }

    @Test
    void firstConsumingListenerWinsAndSkipsTheRest() {
        ServerPlayer player = org.mockito.Mockito.mock(ServerPlayer.class);
        AtomicInteger secondInvoked = new AtomicInteger();
        CraftLeftoverHooks.register((p, stack) -> true);
        CraftLeftoverHooks.register((p, stack) -> {
            secondInvoked.incrementAndGet();
            return true;
        });
        assertTrue(CraftLeftoverHooks.notifySettledLeftover(player, new ItemStack(Items.STONE)));
        assertEquals(0, secondInvoked.get());
    }

    @Test
    void failingListenerDoesNotBlockTheNextOne() {
        ServerPlayer player = org.mockito.Mockito.mock(ServerPlayer.class);
        AtomicInteger consulted = new AtomicInteger();
        CraftLeftoverHooks.register((p, stack) -> {
            throw new IllegalStateException("boom");
        });
        CraftLeftoverHooks.register((p, stack) -> {
            consulted.incrementAndGet();
            return stack.getItem() == Items.STONE;
        });
        assertTrue(CraftLeftoverHooks.notifySettledLeftover(player, new ItemStack(Items.STONE)));
        assertFalse(CraftLeftoverHooks.notifySettledLeftover(player, new ItemStack(Items.DIRT)));
        assertEquals(2, consulted.get());
    }

    @Test
    void listenersReceiveACopyOfTheStack() {
        ServerPlayer player = org.mockito.Mockito.mock(ServerPlayer.class);
        List<ItemStack> received = new java.util.ArrayList<>();
        CraftLeftoverHooks.register((p, stack) -> {
            received.add(stack);
            stack.setCount(0);
            return true;
        });
        ItemStack original = new ItemStack(Items.STONE, 7);
        assertTrue(CraftLeftoverHooks.notifySettledLeftover(player, original));
        assertEquals(1, received.size());
        assertEquals(7, original.getCount());
    }
}
