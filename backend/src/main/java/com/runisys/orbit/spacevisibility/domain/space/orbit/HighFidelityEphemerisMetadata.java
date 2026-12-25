package com.runisys.orbit.spacevisibility.domain.space.orbit;

import java.util.List;

/**
 * 高保真外推档位（M1）的力模型与数据溯源元数据。
 *
 * <p>按方案 B4/数据引入规范：模型档位、引力场阶数、空间天气数据版本与力模型通用默认值
 * 必须记录进结果元数据与算法说明，不能只藏在代码常量里；元数据在档位首次使用时构建一次，
 * 各请求共享只读快照。空间天气新鲜度提示按方案规则给出——预测数据覆盖检查 + 距最近实测
 * 数据超过 {@code #WEATHER_OBSERVATION_STALE_DAYS} 天的提示（预测仍在覆盖期时属精度提示
 * 而非错误）。</p>
 */
public final class HighFidelityEphemerisMetadata {

    /** 引力场标识：模型名 + 内部阶数（方案冻结 21x21）。 */
    private final String gravityFieldId;
    /** 引力场文件名（ICGEM 截断版，入库于 backend/orekit-data/Potential/）。 */
    private final String gravityFileName;
    /** 空间天气文件名（CSSI v1.2，随 orekit-data 数据包入库）。 */
    private final String spaceWeatherFileName;
    /** 空间天气最近实测数据时刻（ISO-8601 UTC）；数据装载失败时为 null。 */
    private final String spaceWeatherLastObservedUtc;
    /** 空间天气最近每日预测数据时刻（ISO-8601 UTC）；数据装载失败时为 null。 */
    private final String spaceWeatherLastDailyPredictedUtc;
    /** 力模型通用默认值说明（质量/迎风面积/Cd/受晒面积/Cr，用户 2026-12-25 决策不暴露配置）。 */
    private final String forceModelDefaults;

    HighFidelityEphemerisMetadata(String gravityFieldId,
                                  String gravityFileName,
                                  String spaceWeatherFileName,
                                  String spaceWeatherLastObservedUtc,
                                  String spaceWeatherLastDailyPredictedUtc,
                                  String forceModelDefaults) {
        this.gravityFieldId = gravityFieldId;
        this.gravityFileName = gravityFileName;
        this.spaceWeatherFileName = spaceWeatherFileName;
        this.spaceWeatherLastObservedUtc = spaceWeatherLastObservedUtc;
        this.spaceWeatherLastDailyPredictedUtc = spaceWeatherLastDailyPredictedUtc;
        this.forceModelDefaults = forceModelDefaults;
    }

    public String getGravityFieldId() {
        return gravityFieldId;
    }

    public String getGravityFileName() {
        return gravityFileName;
    }

    public String getSpaceWeatherFileName() {
        return spaceWeatherFileName;
    }

    public String getSpaceWeatherLastObservedUtc() {
        return spaceWeatherLastObservedUtc;
    }

    public String getSpaceWeatherLastDailyPredictedUtc() {
        return spaceWeatherLastDailyPredictedUtc;
    }

    public String getForceModelDefaults() {
        return forceModelDefaults;
    }

    /**
     * 针对给定计算历元的空间天气新鲜度提示：返回值可为空列表。
     *
     * <p>规则：①计算历元晚于最近每日预测时刻——预测数据未覆盖计算历元（真问题）；
     * ②计算历元晚于最近实测时刻且间隔超过 90 天——该时段通量为预测值（精度提示）；
     * ③计算历元早于最近实测时刻且间隔超过 90 天——数据文件长期未更新（运维提示）。</p>
     *
     * @param epochUtc 计算历元（UTC）
     * @return 提示文案列表；可能为空
     */
    List<String> weatherWarningsFor(java.time.Instant epochUtc) {
        return HighFidelityOrbitStateProvider.weatherWarningsFor(epochUtc, spaceWeatherLastObservedUtc,
                spaceWeatherLastDailyPredictedUtc);
    }

    /** 元数据行摘要，供结果元数据与台账引用；不包含路径，仅标识与版本信息。 */
    List<String> summaryLines() {
        return java.util.Arrays.asList(
                "gravityField=" + gravityFieldId,
                "gravityFile=" + gravityFileName,
                "spaceWeatherFile=" + spaceWeatherFileName,
                "spaceWeatherLastObservedUtc=" + spaceWeatherLastObservedUtc,
                "spaceWeatherLastDailyPredictedUtc=" + spaceWeatherLastDailyPredictedUtc,
                "forceModelDefaults=" + forceModelDefaults);
    }
}
