package com.huanghuang.rsintegration.crafting.planning;

import com.huanghuang.rsintegration.crafting.MaterialSourceSelection;
import com.huanghuang.rsintegration.testutil.BootstrapTest;
import io.netty.buffer.Unpooled;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PlanningPreferencesAutoSellTest extends BootstrapTest {

    private static FriendlyByteBuf buffer() {
        return new FriendlyByteBuf(Unpooled.buffer());
    }

    @Test
    void autoSellSurvivesRoundTrip() {
        PlanningPreferences original = PlanningPreferences.empty().withAutoSellLeftovers(true);
        FriendlyByteBuf buf = buffer();
        original.write(buf);
        PlanningPreferences read = PlanningPreferences.read(buf);
        assertTrue(read.autoSellLeftovers());
        assertFalse(read.budgetEscalation());
        assertEquals(MaterialSourceSelection.ALL, read.materialSources());
        assertTrue(read.recipeChoices().isEmpty());
    }

    @Test
    void autoSellCombinesWithEscalationAndSources() {
        MaterialSourceSelection sources = new MaterialSourceSelection(true, false, true, true);
        PlanningPreferences original = new PlanningPreferences(
                java.util.Map.of(), java.util.Map.of(), java.util.Set.of(), sources, true, true);
        FriendlyByteBuf buf = buffer();
        original.write(buf);
        PlanningPreferences read = PlanningPreferences.read(buf);
        assertTrue(read.autoSellLeftovers());
        assertTrue(read.budgetEscalation());
        assertEquals(sources, read.materialSources());
    }

    @Test
    void legacyEscalationStreamReadsWithoutAutoSell() {
        // 旧客户端字节流：-2 哨兵 + 来源掩码，没有扩展标志字节。
        FriendlyByteBuf buf = buffer();
        buf.writeVarInt(-2);
        buf.writeByte(new MaterialSourceSelection(true, true, false, true).mask());
        buf.writeVarInt(0);
        buf.writeVarInt(0);
        buf.writeVarInt(0);
        PlanningPreferences read = PlanningPreferences.read(buf);
        assertTrue(read.budgetEscalation());
        assertFalse(read.autoSellLeftovers());
    }

    @Test
    void legacySourcesOnlyStreamReadsWithoutFlags() {
        FriendlyByteBuf buf = buffer();
        buf.writeVarInt(-1);
        buf.writeByte(MaterialSourceSelection.ALL.mask());
        buf.writeVarInt(0);
        buf.writeVarInt(0);
        buf.writeVarInt(0);
        PlanningPreferences read = PlanningPreferences.read(buf);
        assertFalse(read.budgetEscalation());
        assertFalse(read.autoSellLeftovers());
        assertEquals(MaterialSourceSelection.ALL, read.materialSources());
    }

    @Test
    void autoSellIsRequestPolicyAndNotCountedAsEmpty() {
        PlanningPreferences base = PlanningPreferences.empty();
        PlanningPreferences upgraded = base.withAutoSellLeftovers(true);
        assertTrue(base != upgraded);
        assertFalse(base.autoSellLeftovers());
        assertTrue(upgraded.autoSellLeftovers());
        // 自动售出是请求策略而非偏好内容，与 budgetEscalation 一样不计入空判定，
        // 缺省关闭时不会破坏「缺省偏好共享缓存」语义。
        assertTrue(PlanningPreferences.empty().isEmpty());
        assertTrue(upgraded.isEmpty());
        assertEquals(base, base.withAutoSellLeftovers(false));
    }
}
