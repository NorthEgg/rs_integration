package com.huanghuang.rsintegration.util;

import com.huanghuang.rsintegration.core.RsiCore;

/**
 * 供给链路调试日志：背包/库存遍历、物品匹配、EMC 计价与库存消耗判定的逐步骤输出。
 * 开发调试工具，默认关闭；用启动参数 {@code -Drsi.debug.supply=true} 开启。
 *
 * <p>搜索回溯路径上的高频探针走 {@link #logSampled}：同一 key 500ms 内只输出一次，
 * 避免单次规划的需求重入把日志刷满（实测 3 秒 6966 行、latest.log 膨胀到 877MB）。
 * key 建议带上需求标识与配料候选，保证不同需求互不采样抑制。</p>
 */
public final class SupplyDebugLog {
    private static final boolean ENABLED =
            Boolean.parseBoolean(System.getProperty("rsi.debug.supply", "false"));
    private static final LogSampler SAMPLER = new LogSampler(500);
    /** GUI 周期刷新（约 2Hz）触发的快照心跳探针用慢窗口：500ms 挡不住 2Hz 刷新，仍会每秒 2 行。 */
    private static final LogSampler SLOW_SAMPLER = new LogSampler(5000);

    private SupplyDebugLog() {}

    public static boolean enabled() {
        return ENABLED;
    }

    public static void log(String format, Object... args) {
        if (ENABLED) RsiCore.LOGGER.info("[RSI-供给调试] " + format, args);
    }

    /** 高频探针：同一 key 500ms 内只输出一次。 */
    public static void logSampled(String key, String format, Object... args) {
        if (ENABLED && SAMPLER.allow(key)) RsiCore.LOGGER.info("[RSI-供给调试] " + format, args);
    }

    /** 慢采样探针：GUI 周期刷新触发的快照心跳，同一 key 5 秒内只输出一次。 */
    public static void logHeartbeat(String key, String format, Object... args) {
        if (ENABLED && SLOW_SAMPLER.allow(key)) RsiCore.LOGGER.info("[RSI-供给调试] " + format, args);
    }
}
