package com.runisys.orbit.spacevisibility.application.space;

import com.runisys.orbit.spacevisibility.application.space.VisibilityCheckService.MissileTarget;
import com.runisys.orbit.spacevisibility.application.space.VisibilityCheckService.ResolvedPayload;
import com.runisys.orbit.spacevisibility.application.space.VisibilityCheckService.ResolvedSatellite;
import com.runisys.orbit.spacevisibility.application.space.VisibilityCheckService.ResolvedTarget;
import com.runisys.orbit.spacevisibility.application.space.VisibilityCheckService.TemeState;
import com.runisys.orbit.spacevisibility.application.space.contract.VisibilityWindowsRequest.WindowsRequest;
import com.runisys.orbit.spacevisibility.domain.space.orbit.HighFidelityEphemerisMetadata;
import com.runisys.orbit.spacevisibility.domain.space.orbit.HighFidelityOrbitStateProvider;
import com.runisys.orbit.spacevisibility.domain.space.visibility.OrbitPositionCache;
import com.runisys.orbit.spacevisibility.domain.space.visibility.PayloadVisibilityEvaluator;
import com.runisys.orbit.spacevisibility.domain.space.visibility.VisibilitySample;
import com.runisys.orbit.spacevisibility.domain.window.StateInterval;
import com.runisys.orbit.spacevisibility.domain.window.TimeInterval;
import com.runisys.orbit.spacevisibility.domain.window.TimeWindowScanner;
import java.math.BigDecimal;
import java.time.DateTimeException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 2.1 目标可见窗口计算服务（POST /api/v1/space/visibility-windows，改动方案 B3/T38 新增）。
 *
 * <p><b>并列新增、判定链同源</b>（B3 决策记录，2026-12-25 用户确认）：本接口与既有弹道/空间
 * 窗口接口并列存在，既有接口与页面全部保留不动；两者共享同一条计算链——红/蓝方解析复用
 * 2.5 的 {@link VisibilityCheckService}（propMode 显式指定规则、导弹轨迹文件机制、地面经纬高
 * 校验、标准载荷口径完全一致），窗口扫描复用 {@link TimeWindowScanner} 与空间规划的
 * {@link PayloadVisibilityEvaluator} 同一采样判定（地球遮挡 → 距离闭区间 → 太阳回避
 * （观测星本影豁免）→ LVLH 姿态窗口 → 矢量 ω），因此 2.1 与既有空间窗口接口对同一输入
 * （同轨道、同载荷、同时段、同扫描步长）产出完全一致的窗口边界，由 HTTP 同源一致性用例
 * 锁死"并列不分叉"。</p>
 *
 * <p>扫描语义与 {@code VisibilityPlanningService} 的单星—目标组合扫描一致：
 * {@code scanStates} 以"可见且记录双方光照签名"为状态函数，可见弧段按光照状态切换分段
 * （与既有空间规划输出的弧段组织形式相同）；弧段即 2.1 的窗口详情行。时间输入支持
 * "开始时间 + 结束时间/时长"；外推档位缺省 {@code J2_RK4}（B4 元数据口径：旧请求也返回
 * 默认值；二体/高保真档位属独立里程碑 M1，当前未接入，显式传入按参数错误拒绝，
 * 不静默降级到 J2 RK4）。</p>
 *
 * <p>失败语义：输入非法按 400（中文 {@code error} 文案，由全局异常边界转换）；
 * 导弹轨迹覆盖预检在扫描前执行，计算时段超出轨迹覆盖按 400 快速失败。请求内不引入
 * 组合跳过语义——2.1 的输入全部为显式给定，单个目标失效应让调用方修正输入而不是静默缺行。</p>
 */
@Component
public class VisibilityWindowsService {

    /** 外推档位契约（B4 命名规范）：当前唯一实现档位，缺省值；响应元数据原样回显。 */
    static final String PROPAGATION_MODE_J2_RK4 = "J2_RK4";

    /**
     * 单次请求计算时段上限（秒，7 天）：窗口扫描按粗选步长逐样本外推，超长时段（例如
     * durationSec 传入 1e300 这类浮点饱和值会得到一个语法合法但约 292 年后的"结束时刻"）
     * 会把服务拖入事实上的无限计算。上限是本接口的输入校验规则，远大于既有页面与文档
     * 2.1 的日程量级；需要更长时段时调用方应分段请求。
     */
    static final double MAX_SPAN_SEC = 7 * 24 * 3600.0;

    /** 观测星轨道位置缓存容量：与既有规划服务同源配置，窗口扫描跨载荷/目标复用同一时刻位置。 */
    private final int observerOrbitCacheSize;
    /** 扫描最小关注事件时长：与既有规划服务同源配置，保证 2.1 与既有接口的扫描深度一致。 */
    private final double scanMinEventSec;
    /** 2.5/2.1 共用的红蓝方解析器（身份、propMode、导弹、地面、载荷校验同源）。 */
    private final VisibilityCheckService checkService;

    public VisibilityWindowsService(VisibilityCheckService checkService,
                                    @Value("${space.visibility.calculation.observer-orbit-cache-size:10000}")
                                    int observerOrbitCacheSize,
                                    @Value("${space.visibility.scan.visibility-min-event-sec:10}")
                                    double scanMinEventSec) {
        if (observerOrbitCacheSize < 1 || !Double.isFinite(scanMinEventSec) || scanMinEventSec <= 0.0) {
            throw new IllegalArgumentException("可见窗口计算扫描参数无效");
        }
        this.checkService = checkService;
        this.observerOrbitCacheSize = observerOrbitCacheSize;
        this.scanMinEventSec = scanMinEventSec;
    }

    /**
     * 执行窗口计算：解析输入、预检导弹覆盖，并按（卫星 × 目标 × 载荷）逐组合扫描可见弧段。
     *
     * @param request 已由 HTTP 层绑定的请求体
     * @return 逐卫星的行头汇总与窗口详情行（顺序与输入卫星顺序一致）
     */
    public Computation compute(WindowsRequest request) {
        Instant start = resolveStart(request);
        Instant end = resolveEnd(request, start);
        double coarseStepSec = resolveCoarseStep(request);
        double fineStepSec = resolveFineStep(request, coarseStepSec);
        String propagationMode = resolvePropagationMode(request);

        if (request.satellites == null || request.satellites.isEmpty()
                || request.targets == null || request.targets.isEmpty()) {
            throw new IllegalArgumentException("satellites 和 targets 均须至少包含一个对象");
        }
        List<ResolvedSatellite> satellites = checkService.resolveSatellites(request.satellites, propagationMode);
        List<ResolvedTarget> targets = checkService.resolveTargets(request.targets);
        precheckMissileCoverage(targets, start, end);

        List<SatelliteWindows> rows = new ArrayList<>();
        for (ResolvedSatellite satellite : satellites) {
            // 观测星位置缓存跨目标/载荷复用：同一卫星的同一时刻位置在一次请求内只外推一次。
            OrbitPositionCache observerCache = new OrbitPositionCache(observerOrbitCacheSize);
            rows.add(scanSatellite(satellite, targets, observerCache, start, end, coarseStepSec, fineStepSec));
        }
        // M1：高保真档位附带力模型/数据溯源元数据与天气新鲜度提示；其余档位不输出该对象
        PropagationDetails propagationDetails =
                OrbitStateProviderFactory.PROPAGATION_MODE_HIGH_FIDELITY.equals(propagationMode)
                        ? buildPropagationDetails(start) : null;
        return new Computation(propagationMode, propagationDetails, start, end, coarseStepSec, fineStepSec, rows);
    }

    // ========== 输入解析：时间、步长与外推档位 ==========

    /** 开始时刻必填；缺失按参数错误拒绝（文案与既有空间入口风格一致）。 */
    private static Instant resolveStart(WindowsRequest request) {
        if (request == null || request.startTimeUtc == null) {
            throw new IllegalArgumentException("请填写有效的 UTC 开始时间 startTimeUtc");
        }
        return request.startTimeUtc;
    }

    /**
     * 结束时刻按"结束时间/时长"二选一解析：同时提供按歧义拒绝，都不提供按缺参拒绝；
     * 结束必须晚于开始；由时长推出的结束时刻须在 Instant 支持范围内；计算时段长度
     * （两种时间输入路径统一）不得超过 {@link #MAX_SPAN_SEC}，防止浮点饱和或极端输入
     * 把逐样本扫描拖入事实上的无限计算。
     */
    private static Instant resolveEnd(WindowsRequest request, Instant start) {
        boolean hasEnd = request.endTimeUtc != null;
        Double duration = request.durationSec;
        boolean hasDuration = duration != null;
        if (hasEnd && hasDuration) {
            throw new IllegalArgumentException("endTimeUtc 与 durationSec 二选一，不能同时提供");
        }
        if (!hasEnd && !hasDuration) {
            throw new IllegalArgumentException("须提供结束时间 endTimeUtc 或时长 durationSec");
        }
        if (hasEnd) {
            if (!request.endTimeUtc.isAfter(start)) {
                throw new IllegalArgumentException("结束时间须晚于开始时间");
            }
            Instant end = request.endTimeUtc;
            checkSpan(end.getEpochSecond() - start.getEpochSecond()
                    + (end.getNano() - start.getNano()) / 1_000_000_000.0);
            return end;
        }
        if (!Double.isFinite(duration) || duration <= 0.0) {
            throw new IllegalArgumentException("时长 durationSec 须为正数（秒）");
        }
        checkSpan(duration);
        // Math.round 对超出 long 范围的秒数饱和为 Long.MAX_VALUE；上限校验已先行拒绝该量级，
        // 此处剩余的 Instant 域溢出（如开始时刻接近 Instant 边界）转为参数错误。
        try {
            return start.plusNanos(Math.round(duration * 1_000_000_000.0));
        } catch (DateTimeException | ArithmeticException exception) {
            throw new IllegalArgumentException("由时长推算的结束时刻超出支持范围", exception);
        }
    }

    /** 计算时段长度统一上限校验（结束时间与时长两条输入路径共用）。 */
    private static void checkSpan(double spanSec) {
        if (spanSec > MAX_SPAN_SEC) {
            throw new IllegalArgumentException("计算时段长度不得超过 7 天（当前为 " + spanSec + " 秒），"
                    + "更长时段请分段请求");
        }
    }

    /** 粗选步长须为正有限数；缺省 60 秒与既有空间搜索入口一致。 */
    private static double resolveCoarseStep(WindowsRequest request) {
        if (!Double.isFinite(request.coarseStepSec) || request.coarseStepSec <= 0.0) {
            throw new IllegalArgumentException("粗选步长 coarseStepSec 须为正数（秒）");
        }
        return request.coarseStepSec;
    }

    /** 精选步长须为正数且不大于粗选步长；更小的最小关注事件约束由扫描器统一校验。 */
    private static double resolveFineStep(WindowsRequest request, double coarseStepSec) {
        if (!Double.isFinite(request.fineStepSec) || request.fineStepSec <= 0.0) {
            throw new IllegalArgumentException("精选步长 fineStepSec 须为正数（秒）");
        }
        if (request.fineStepSec > coarseStepSec) {
            throw new IllegalArgumentException("精选步长 fineStepSec 不得大于粗选步长 coarseStepSec");
        }
        return request.fineStepSec;
    }

    /**
     * 外推档位解析（B4 元数据口径）：缺省/空白回填 J2_RK4，大小写不敏感；M1 解禁
     * TWO_BODY/HIGH_FIDELITY，未知取值仍显式拒绝，不静默降级。归一化规则单点在工厂。
     */
    private static String resolvePropagationMode(WindowsRequest request) {
        return OrbitStateProviderFactory.normalizePropagationMode(request.propagationMode);
    }

    /** 高保真档位的力模型与数据溯源元数据构建（含针对计算开始时刻的天气新鲜度提示）。 */
    private static PropagationDetails buildPropagationDetails(Instant start) {
        HighFidelityEphemerisMetadata metadata = HighFidelityOrbitStateProvider.metadata();
        List<String> warnings = HighFidelityOrbitStateProvider.weatherWarningsFor(start);
        return new PropagationDetails(metadata.getGravityFieldId(), metadata.getGravityFileName(),
                metadata.getSpaceWeatherFileName(), metadata.getSpaceWeatherLastObservedUtc(),
                metadata.getSpaceWeatherLastDailyPredictedUtc(), metadata.getForceModelDefaults(), warnings);
    }

    /**
     * 导弹轨迹覆盖预检：计算时段两端各查一次状态，任一端超出轨迹覆盖即 400 快速失败。
     * 轨迹按时间排序后覆盖连续，两端可查即全程可查；不预检会让失败出现在扫描中途，
     * 调用方难以定位是哪个目标的时段配置错误。
     */
    private static void precheckMissileCoverage(List<ResolvedTarget> targets, Instant start, Instant end) {
        for (ResolvedTarget target : targets) {
            if (!(target instanceof MissileTarget)) {
                continue;
            }
            for (Instant instant : new Instant[]{start, end}) {
                try {
                    target.stateAt(instant);
                } catch (IllegalArgumentException exception) {
                    throw new IllegalArgumentException("导弹目标 " + target.id
                            + "：计算时段 " + start + " ~ " + end + " 超出弹道轨迹时间覆盖范围", exception);
                }
            }
        }
    }

    // ========== 窗口扫描 ==========

    /**
     * 扫描单颗观测星对全部目标的可见窗口：逐（目标 × 载荷）组合复用空间规划同一采样判定。
     * 状态函数与 {@code VisibilityPlanningService} 的组合扫描一致——"几何可见"时返回双方
     * 光照签名，可见弧段按光照状态切换分段；弧段即窗口详情行，边界与既有空间窗口接口一致。
     */
    private SatelliteWindows scanSatellite(ResolvedSatellite satellite,
                                           List<ResolvedTarget> targets,
                                           OrbitPositionCache observerCache,
                                           Instant start,
                                           Instant end,
                                           double coarseStepSec,
                                           double fineStepSec) {
        List<DetailWindow> windows = new ArrayList<>();
        Set<String> visibleTargetIds = new HashSet<>();
        for (ResolvedTarget target : targets) {
            for (com.runisys.orbit.spacevisibility.application.space.VisibilityCheckService.ResolvedPayload payload
                    : satellite.payloads) {
                appendVisibleWindows(windows, visibleTargetIds, satellite, target, payload,
                        observerCache, start, end, coarseStepSec, fineStepSec);
            }
        }
        BigDecimal total = BigDecimal.ZERO;
        for (DetailWindow window : windows) {
            total = total.add(window.durationSec);
        }
        return new SatelliteWindows(satellite.id, satellite.name, visibleTargetIds.size(), total, windows);
    }

    /**
     * 扫描一个（观测星 × 载荷 × 目标）组合并把可见弧段追加为窗口详情行。
     * 扫描语义与既有空间规划完全同源：同样的状态函数（可见=双方光照签名）、同样的
     * 最小关注事件配置、同样的纳秒网格；区别仅是目标状态可来自导弹轨迹与地面坐标。
     */
    private void appendVisibleWindows(List<DetailWindow> windows,
                                      Set<String> visibleTargetIds,
                                      ResolvedSatellite satellite,
                                      ResolvedTarget target,
                                      ResolvedPayload payload,
                                      OrbitPositionCache observerCache,
                                      Instant start,
                                      Instant end,
                                      double coarseStepSec,
                                      double fineStepSec) {
        List<StateInterval<IlluminationSignature>> intervals = TimeWindowScanner.scanStates(
                start, end, coarseStepSec, fineStepSec, scanMinEventSec, instant -> {
                    TemeState observerState = observerState(satellite, observerCache, instant);
                    TemeState targetState = target.stateAt(instant);
                    VisibilitySample sample = PayloadVisibilityEvaluator.evaluate(
                            observerState.position, observerState.velocity,
                            targetState.position, targetState.velocity, payload.constraint, instant);
                    // 与既有空间规划同一状态口径：几何可见才进入弧段，双方光照签名用于分段。
                    return sample.isGeometryVisible()
                            ? new IlluminationSignature(sample.getObserverIllumination(),
                                    sample.getTargetIllumination())
                            : null;
                });
        for (StateInterval<IlluminationSignature> interval : intervals) {
            TimeInterval timeInterval = interval.getInterval();
            Instant windowStart = atOffset(start, timeInterval.getStartSec());
            Instant windowEnd = atOffset(start, timeInterval.getEndSec());
            windows.add(new DetailWindow(target.id, target.name, target.type,
                    payload.payloadId, payload.payloadName, payload.payloadType, windowStart, windowEnd));
            visibleTargetIds.add(target.id);
        }
    }

    /** 观测星状态：位置走请求级缓存（跨目标/载荷复用），速度直接取显式瞬时速度。 */
    private static TemeState observerState(ResolvedSatellite satellite,
                                           OrbitPositionCache observerCache,
                                           Instant instant) {
        return new TemeState(observerCache.positionAt(satellite.provider, instant),
                satellite.provider.velocityAt(instant));
    }

    /** 以纳秒精度将相对开始时刻的秒偏移恢复为 UTC 时刻（与既有规划输出同一换算）。 */
    private static Instant atOffset(Instant start, double seconds) {
        return start.plusNanos(Math.round(seconds * 1_000_000_000.0));
    }

    /** 窗口时长按 UTC 边界以纳秒精度计时，避免浮点累加误差（与既有搜索结果同一口径）。 */
    private static BigDecimal secondsBetween(Instant start, Instant end) {
        Duration duration = Duration.between(start, end);
        return BigDecimal.valueOf(duration.getSeconds()).add(BigDecimal.valueOf(duration.getNano(), 9));
    }

    // ========== 输出模型 ==========

    /** 高保真档位的力模型与数据溯源元数据（M1，仅 HIGH_FIDELITY 输出）。 */
    public static final class PropagationDetails {
        public final String gravityFieldId;
        public final String gravityFileName;
        public final String spaceWeatherFileName;
        public final String spaceWeatherLastObservedUtc;
        public final String spaceWeatherLastDailyPredictedUtc;
        public final String forceModelDefaults;
        /** 空间天气新鲜度提示；可为空列表。 */
        public final List<String> weatherWarnings;

        PropagationDetails(String gravityFieldId, String gravityFileName, String spaceWeatherFileName,
                           String spaceWeatherLastObservedUtc, String spaceWeatherLastDailyPredictedUtc,
                           String forceModelDefaults, List<String> weatherWarnings) {
            this.gravityFieldId = gravityFieldId;
            this.gravityFileName = gravityFileName;
            this.spaceWeatherFileName = spaceWeatherFileName;
            this.spaceWeatherLastObservedUtc = spaceWeatherLastObservedUtc;
            this.spaceWeatherLastDailyPredictedUtc = spaceWeatherLastDailyPredictedUtc;
            this.forceModelDefaults = forceModelDefaults;
            this.weatherWarnings = weatherWarnings;
        }
    }

    /** 一次窗口计算的完整结果：生效元数据回显 + 逐卫星行头与详情行。 */
    public static final class Computation {
        /** 生效的外推档位（缺省请求也返回 J2_RK4，B4 元数据口径）。 */
        public final String propagationMode;
        /** 高保真档位的力模型/数据溯源元数据；其余档位为 null（不输出）。 */
        public final PropagationDetails propagationDetails;
        /** 计算时段（时长输入时 endTimeUtc 为推算值）。 */
        public final Instant startTimeUtc;
        public final Instant endTimeUtc;
        /** 生效扫描步长回显。 */
        public final double coarseStepSec;
        public final double fineStepSec;
        /** 行头卫星列表，顺序与请求卫星顺序一致；零窗口卫星同样输出（targetCount=0）。 */
        public final List<SatelliteWindows> satellites;

        Computation(String propagationMode, PropagationDetails propagationDetails, Instant startTimeUtc,
                    Instant endTimeUtc, double coarseStepSec, double fineStepSec,
                    List<SatelliteWindows> satellites) {
            this.propagationMode = propagationMode;
            this.propagationDetails = propagationDetails;
            this.startTimeUtc = startTimeUtc;
            this.endTimeUtc = endTimeUtc;
            this.coarseStepSec = coarseStepSec;
            this.fineStepSec = fineStepSec;
            this.satellites = satellites;
        }
    }

    /** 行头卫星：身份、目标数量（产生至少一个可见窗口的蓝方目标数）与观测总时长。 */
    public static final class SatelliteWindows {
        public final String satelliteId;
        public final String satelliteName;
        /** 该卫星产生至少一个可见窗口的蓝方目标数（按 targetId 去重）。 */
        public final int targetCount;
        /** 该卫星全部可见窗口时长之和（秒，纳秒精度）。 */
        public final BigDecimal totalVisibleDurationSec;
        /** 窗口详情行：按（目标输入顺序 × 载荷输入顺序 × 时间先后）排列。 */
        public final List<DetailWindow> windows;

        SatelliteWindows(String satelliteId, String satelliteName, int targetCount,
                         BigDecimal totalVisibleDurationSec, List<DetailWindow> windows) {
            this.satelliteId = satelliteId;
            this.satelliteName = satelliteName;
            this.targetCount = targetCount;
            this.totalVisibleDurationSec = totalVisibleDurationSec;
            this.windows = windows;
        }
    }

    /** 窗口详情行：目标身份 + 载荷类型（对空/对地）+ 起止与时长。 */
    public static final class DetailWindow {
        public final String targetId;
        public final String targetName;
        public final String targetType;
        public final String payloadId;
        public final String payloadName;
        public final String payloadType;
        public final Instant startTimeUtc;
        public final Instant endTimeUtc;
        /** 窗口时长（秒，纳秒精度，恒为正）。 */
        public final BigDecimal durationSec;

        DetailWindow(String targetId, String targetName, String targetType,
                     String payloadId, String payloadName, String payloadType,
                     Instant startTimeUtc, Instant endTimeUtc) {
            this.targetId = targetId;
            this.targetName = targetName;
            this.targetType = targetType;
            this.payloadId = payloadId;
            this.payloadName = payloadName;
            this.payloadType = payloadType;
            this.startTimeUtc = startTimeUtc;
            this.endTimeUtc = endTimeUtc;
            this.durationSec = secondsBetween(startTimeUtc, endTimeUtc);
        }
    }

    /** 扫描状态签名：一段稳定弧段内观测星与目标的光照状态组合（与既有规划一致的分段依据）。 */
    private static final class IlluminationSignature {
        private final com.runisys.orbit.spacevisibility.domain.space.illumination.IlluminationState observerState;
        private final com.runisys.orbit.spacevisibility.domain.space.illumination.IlluminationState targetState;

        IlluminationSignature(com.runisys.orbit.spacevisibility.domain.space.illumination.IlluminationState observerState,
                              com.runisys.orbit.spacevisibility.domain.space.illumination.IlluminationState targetState) {
            this.observerState = observerState;
            this.targetState = targetState;
        }

        @Override
        public boolean equals(Object other) {
            if (this == other) {
                return true;
            }
            if (!(other instanceof IlluminationSignature)) {
                return false;
            }
            IlluminationSignature signature = (IlluminationSignature) other;
            return observerState == signature.observerState && targetState == signature.targetState;
        }

        @Override
        public int hashCode() {
            return 31 * observerState.hashCode() + targetState.hashCode();
        }
    }
}
