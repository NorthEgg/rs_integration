package com.huanghuang.rsintegration.crafting;

import com.huanghuang.rsintegration.config.RSIntegrationConfig;
import com.huanghuang.rsintegration.util.ModIds;
import net.minecraftforge.fml.ModList;

/** 原材料来源偏好；作用域仅覆盖一次同步规划或合成推进，退出后恢复。 */
public record MaterialSourceSelection(boolean inventory, boolean storageNetwork, boolean backpacks,
                                      boolean projecteEmc) {
    public static final MaterialSourceSelection ALL = new MaterialSourceSelection(true, true, true, false);
    private static final ThreadLocal<MaterialSourceSelection> CURRENT = new ThreadLocal<>();

    public MaterialSourceSelection(boolean inventory, boolean storageNetwork, boolean backpacks) {
        this(inventory, storageNetwork, backpacks, false);
    }

    public enum Source { INVENTORY, STORAGE_NETWORK, BACKPACKS, PROJECTE_EMC }

    /** ProjectE 存在且兼容开关打开时，EMC 材料来源才可用（界面上也只在此时显示该行）。 */
    public static boolean projecteAvailable() {
        ModList mods = ModList.get();
        // 纯测试环境没有 FML 启动器，ModList 为空时按“未安装”处理。
        return mods != null && mods.isLoaded(ModIds.PROJECTE)
                && RSIntegrationConfig.ENABLE_PROJECTE.get();
    }

    /** 新玩家或没有记录时的默认偏好：安装 ProjectE 时默认使用 EMC 来源。 */
    public static MaterialSourceSelection defaults() {
        return projecteAvailable() ? new MaterialSourceSelection(true, true, true, true) : ALL;
    }

    public boolean includes(Source source) {
        return switch (source) {
            case INVENTORY -> inventory;
            case STORAGE_NETWORK -> storageNetwork;
            case BACKPACKS -> backpacks;
            case PROJECTE_EMC -> projecteEmc;
        };
    }

    public MaterialSourceSelection toggle(Source source) {
        return new MaterialSourceSelection(source == Source.INVENTORY ? !inventory : inventory,
                source == Source.STORAGE_NETWORK ? !storageNetwork : storageNetwork,
                source == Source.BACKPACKS ? !backpacks : backpacks,
                source == Source.PROJECTE_EMC ? !projecteEmc : projecteEmc);
    }

    public int mask() {
        return (inventory ? 1 : 0) | (storageNetwork ? 2 : 0) | (backpacks ? 4 : 0)
                | (projecteEmc ? 8 : 0);
    }

    public static MaterialSourceSelection fromMask(int mask) {
        if ((mask & ~15) != 0) throw new IllegalArgumentException("invalid material sources");
        return new MaterialSourceSelection((mask & 1) != 0, (mask & 2) != 0, (mask & 4) != 0,
                (mask & 8) != 0);
    }

    public static MaterialSourceSelection current() {
        MaterialSourceSelection selection = CURRENT.get();
        return selection == null ? ALL : selection;
    }

    /** 是否处于 {@link #enter()} 作用域内。缺省值 {@link #ALL} 不含扩展来源，不是所有来源的超集。 */
    public static boolean scoped() {
        return CURRENT.get() != null;
    }

    /**
     * 请求偏好与外层作用域的合成结果：有作用域时视为外层编排收窄请求，取交集；
     * 无作用域时请求偏好即权威，直接采用。无作用域时对请求取 ALL 交集会把
     * EMC 等扩展来源剥掉，导致计划阶段用扩展来源补的料在复验/执行阶段全部判缺。
     */
    public static MaterialSourceSelection effective(MaterialSourceSelection request) {
        MaterialSourceSelection scoped = CURRENT.get();
        return scoped == null ? request
                : fromMask(scoped.mask() & request.mask());
    }

    public Scope enter() {
        MaterialSourceSelection previous = CURRENT.get();
        CURRENT.set(this);
        return () -> {
            if (previous == null) CURRENT.remove(); else CURRENT.set(previous);
        };
    }

    public interface Scope extends AutoCloseable {
        @Override void close();
    }
}
