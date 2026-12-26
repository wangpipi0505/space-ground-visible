package com.runisys.orbit.spacevisibility.application.space;

import com.runisys.orbit.spacevisibility.application.space.contract.SpaceWindowInput;
import com.runisys.orbit.spacevisibility.application.space.contract.VisibilityCheckRequest.CheckRequest;
import com.runisys.orbit.spacevisibility.application.space.contract.VisibilityCheckRequest.CheckSatellite;
import com.runisys.orbit.spacevisibility.application.space.contract.VisibilityCheckRequest.CheckTarget;
import com.runisys.orbit.spacevisibility.domain.ballistic.visibility.BallisticInstantState;
import com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator;
import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitStateProvider;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraint;
import com.runisys.orbit.spacevisibility.domain.space.geometry.GroundStationCoordinate;
import com.runisys.orbit.spacevisibility.domain.space.geometry.GroundStationGeometry;
import com.runisys.orbit.spacevisibility.domain.space.geometry.TemeEarthFixedFrames;
import com.runisys.orbit.spacevisibility.domain.space.visibility.SingleTimeVisibilityCheck;
import com.runisys.orbit.spacevisibility.domain.space.visibility.SingleTimeVisibilityCheck.Result;
import com.runisys.orbit.spacevisibility.domain.space.visibility.VisibilityCondition;
import com.runisys.orbit.spacevisibility.domain.time.LegacyJ2000Time;
import com.runisys.orbit.spacevisibility.domain.space.orbit.OrekitDataInitializer;
import com.runisys.orbit.spacevisibility.domain.space.orbit.SpaceTimeFrames;
import com.runisys.orbit.spacevisibility.infrastructure.ballistic.files.TrajectoryFileResolver;
import org.hipparchus.geometry.euclidean.threed.Vector3D;
import org.orekit.frames.Frame;
import org.orekit.frames.FramesFactory;
import org.orekit.time.AbsoluteDate;
import org.orekit.time.TimeScale;
import org.orekit.time.TimeScalesFactory;
import org.orekit.utils.PVCoordinates;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 2.5 单时刻可见性验证服务（POST /api/v1/space/visibility-check，改动方案 B1/T36）。
 *
 * <p>职责：把红方卫星（六根数/TLE 显式指定）与蓝方三类目标（卫星、导弹轨迹文件、地面建筑）
 * 解析为同一仿真时刻、同一 TEME 惯性系的位置与显式瞬时速度，然后逐（卫星 × 载荷 × 目标）
 * 委托 {@link SingleTimeVisibilityCheck} 判定。单时刻直查不扫描：每个状态只外推一次。</p>
 *
 * <p>模型显式指定规则（与文档 2.5 注一致、与 {@link SpaceWindowInputResolver} 现状核对后
 * 对齐）：红方卫星缺省 {@code SIX_ELEMENTS}、传 TLE 才用 TLE；蓝方卫星缺省 {@code TLE}、
 * 传六根数才用六根数。轨道校验、标准载荷校验与默认对空载荷均复用既有入口，不另立口径。</p>
 *
 * <p>帧归一口径：观测星与空间目标由空间外推器直接输出 TEME；地面建筑按既有地固链
 * （{@code ecefToTeme} + 地球自转速度，与下传站心几何同一 GMST 常数）转入 TEME；
 * 导弹目标先按弹道域原口径取得 EME2000 状态（{@link BallisticInstantState}，插值、
 * ECEF 重旋转与速度矩阵均复用扫描链同一实现），再经 Orekit 完整 PV 变换
 * {@code SpaceTimeFrames.eme2000ToTeme} 转入 TEME，消除 2026 年约 0.37° 的岁差量级
 * 帧错位后再与观测星联算。</p>
 */
@Component
public class VisibilityCheckService {

    /** 蓝方目标类型：空间目标。 */
    static final String TARGET_TYPE_SATELLITE = "SATELLITE";
    /** 蓝方目标类型：弹道导弹。 */
    static final String TARGET_TYPE_MISSILE = "MISSILE";
    /** 蓝方目标类型：地面建筑。 */
    static final String TARGET_TYPE_GROUND = "GROUND";

    /** 红方卫星缺省外推模型：六根数（与文档 2.5 注一致）。 */
    private static final String PROP_MODE_SIX_ELEMENTS = "SIX_ELEMENTS";
    /** 显式选择 TLE/SGP4 外推的模型标记。 */
    private static final String PROP_MODE_TLE = "TLE";

    private final SpaceWindowInputResolver inputResolver;
    private final OrbitStateProviderFactory orbitFactory;

    public VisibilityCheckService(SpaceWindowInputResolver inputResolver, OrbitStateProviderFactory orbitFactory) {
        this.inputResolver = inputResolver;
        this.orbitFactory = orbitFactory;
    }

    /**
     * 执行单时刻验证。
     *
     * @param request 已由 HTTP 层绑定的请求体
     * @return 按（卫星 × 载荷 × 目标）顺序排列的判定行
     */
    public List<CheckRow> check(CheckRequest request) {
        if (request == null || request.simulationTimeUtc == null) {
            throw new IllegalArgumentException("请填写有效的 UTC 仿真时刻");
        }
        if (request.satellites == null || request.satellites.isEmpty()
                || request.targets == null || request.targets.isEmpty()) {
            throw new IllegalArgumentException("satellites 和 targets 均须至少包含一个对象");
        }
        java.time.Instant instant = request.simulationTimeUtc;
        List<ResolvedSatellite> satellites = resolveSatellites(request.satellites,
                OrbitStateProviderFactory.PROPAGATION_MODE_J2_RK4);
        List<ResolvedTarget> targets = resolveTargets(request.targets);

        // 仿真时刻只算一次：观测星/空间目标逐个外推，导弹/地面目标按各自口径转入 TEME。
        List<CheckRow> rows = new ArrayList<>();
        Map<String, TemeState> satelliteStates = new LinkedHashMap<>();
        for (ResolvedSatellite satellite : satellites) {
            satelliteStates.put(satellite.id, temeState(satellite.provider, instant));
        }
        for (ResolvedTarget target : targets) {
            TemeState targetState = target.stateAt(instant);
            for (ResolvedSatellite satellite : satellites) {
                TemeState observerState = satelliteStates.get(satellite.id);
                for (ResolvedPayload payload : satellite.payloads) {
                    Result result = SingleTimeVisibilityCheck.evaluate(observerState.position,
                            observerState.velocity, targetState.position, targetState.velocity,
                            payload.constraint, instant);
                    rows.add(new CheckRow(satellite, payload, target, result));
                }
            }
        }
        return rows;
    }

    // ========== 红方卫星解析 ==========

    /**
     * 红方卫星解析：身份、外推器与载荷约束；缺省载荷使用标准默认对空配置。
     * 包内可见：2.1 目标可见窗口计算服务（B3/T38）复用同一解析与校验口径，
     * 保证 2.1 与 2.5 的输入模型完全同源，只有可见性放宽、零行为变化。
     */
    List<ResolvedSatellite> resolveSatellites(List<CheckSatellite> items) {
        // 2.5 无档位输入参数（方案 B1 未定义），缺省 J2 RK4
        return resolveSatellites(items, OrbitStateProviderFactory.PROPAGATION_MODE_J2_RK4);
    }

    /**
     * 带外推档位的红方卫星解析（M1）：propagationMode 仅作用于 SIX_ELEMENTS 源
     * （J2_RK4 缺省 / TWO_BODY / HIGH_FIDELITY）；TLE 源恒 SGP4/SDP4，档位参数被忽略。
     */
    List<ResolvedSatellite> resolveSatellites(List<CheckSatellite> items, String propagationMode) {
        String normalizedMode = OrbitStateProviderFactory.normalizePropagationMode(propagationMode);
        Set<String> usedIds = new HashSet<>();
        List<ResolvedSatellite> satellites = new ArrayList<>();
        for (int index = 0; index < items.size(); index++) {
            CheckSatellite item = items.get(index);
            if (item == null) {
                throw new IllegalArgumentException("观测卫星条目不能为空");
            }
            String id = identity(item.satelliteId, "观测卫星须提供 satelliteId", usedIds);
            String name = SpaceWindowInputResolver.name(item.name, null, id);
            OrbitStateProvider provider = orbitProvider(item.propMode, item.elements, item.tle,
                    PROP_MODE_SIX_ELEMENTS, "红方卫星 " + id, normalizedMode);
            satellites.add(new ResolvedSatellite(id, name, provider, resolvePayloads(id, item.payloads)));
        }
        return satellites;
    }

    /** 载荷解析：与既有空间搜索入口同一缺省、命名、去重和校验口径。 */
    private List<ResolvedPayload> resolvePayloads(String satelliteId, List<SpaceWindowInput.Payload> payloads) {
        List<SpaceWindowInput.Payload> entries = payloads == null || payloads.isEmpty()
                ? Collections.singletonList(null) : payloads;
        Set<String> usedPayloadIds = new HashSet<>();
        List<ResolvedPayload> resolved = new ArrayList<>();
        for (int index = 0; index < entries.size(); index++) {
            SpaceWindowInput.Payload payload = entries.get(index);
            // 显式给出的载荷数组里不允许 null 条目；只有"未提供载荷"才走缺省对空配置
            // （与既有空间搜索入口 SpaceWindowInputResolver 同一语义）。
            if (payload == null && payloads != null && !payloads.isEmpty()) {
                throw new IllegalArgumentException("载荷条目不能为空");
            }
            PayloadConstraint constraint = payload == null
                    ? SpaceWindowInputResolver.defaultSpacePayload()
                    : SpaceWindowInputResolver.standardPayload(payload);
            String payloadId = payload == null ? satelliteId + "-SPACE"
                    : SpaceWindowInputResolver.name(payload.payloadId, null,
                            satelliteId + "-PAYLOAD-" + (index + 1));
            if (!usedPayloadIds.add(payloadId)) {
                throw new IllegalArgumentException("同一观测卫星载荷 ID 不能重复");
            }
            // 缺省载荷名与既有空间搜索入口一致：对空/对地按约束类型回填。
            String defaultName = "SPACE".equals(constraint.getPayloadType().name()) ? "对空载荷" : "对地载荷";
            String payloadName = payload == null ? defaultName
                    : SpaceWindowInputResolver.name(payload.payloadName, null, defaultName);
            resolved.add(new ResolvedPayload(payloadId, payloadName, constraint.getPayloadType().name(), constraint));
        }
        return resolved;
    }

    // ========== 蓝方目标解析 ==========

    /**
     * 蓝方目标解析：按 type 分派到卫星/导弹/地面三类状态源。
     * 包内可见：2.1 目标可见窗口计算服务（B3/T38）复用同一解析与校验口径（含导弹轨迹
     * 文件机制与地面经纬高校验），只有可见性放宽、零行为变化；三类目标的状态源
     * {@code stateAt(Instant)} 同时服务单时刻直查与窗口扫描逐时刻取状态。
     */
    List<ResolvedTarget> resolveTargets(List<CheckTarget> items) {
        Set<String> usedIds = new HashSet<>();
        List<ResolvedTarget> targets = new ArrayList<>();
        for (CheckTarget item : items) {
            if (item == null) {
                throw new IllegalArgumentException("蓝方目标条目不能为空");
            }
            String id = identity(item.targetId, "蓝方目标须提供 targetId", usedIds);
            String name = SpaceWindowInputResolver.name(item.name, null, id);
            String type = item.type == null ? "" : item.type.trim().toUpperCase(Locale.ROOT);
            switch (type) {
                case TARGET_TYPE_SATELLITE:
                    targets.add(new SpaceTarget(id, name,
                            orbitProvider(item.propMode, item.elements, item.tle, PROP_MODE_TLE,
                                    "蓝方目标 " + id,
                                    OrbitStateProviderFactory.PROPAGATION_MODE_J2_RK4)));
                    break;
                case TARGET_TYPE_MISSILE:
                    targets.add(new MissileTarget(id, name, missilePoints(id, item.trajectoryPath),
                            launchJ2000Sec(id, item.launchTimeUtc)));
                    break;
                case TARGET_TYPE_GROUND:
                    targets.add(new GroundTarget(id, name, groundCoordinate(id, item)));
                    break;
                default:
                    throw new IllegalArgumentException("蓝方目标类型仅支持 SATELLITE、MISSILE 或 GROUND");
            }
        }
        return targets;
    }

    // ========== 卫星外推器构造 ==========

    /**
     * 按 propMode 构造空间外推器：红方缺省 SIX_ELEMENTS、蓝方缺省 TLE。
     * 六根数与 TLE 校验复用 {@link SpaceWindowInputResolver#inlineOrbit}，
     * TLE 校验位/编号一致性与六根数数值校验与既有搜索入口完全同口径。
     */
    private OrbitStateProvider orbitProvider(String propModeRaw, SpaceWindowInput.Orbit elements,
                                             SpaceWindowInput.Orbit tle, String defaultMode, String label,
                                             String propagationMode) {
        String propMode = propModeRaw == null || propModeRaw.trim().isEmpty()
                ? defaultMode : propModeRaw.trim().toUpperCase(Locale.ROOT);
        if (!PROP_MODE_SIX_ELEMENTS.equals(propMode) && !PROP_MODE_TLE.equals(propMode)) {
            throw new IllegalArgumentException("propMode 仅支持 SIX_ELEMENTS 或 TLE");
        }
        SpaceWindowInput.Orbit orbit = new SpaceWindowInput.Orbit();
        if (PROP_MODE_TLE.equals(propMode)) {
            if (tle == null || tle.line1 == null || tle.line2 == null) {
                throw new IllegalArgumentException(label + "：propMode=TLE 须提供两行根数 tle.line1/line2");
            }
            orbit.modelType = "TLE_SGP4";
            orbit.line1 = tle.line1;
            orbit.line2 = tle.line2;
        } else {
            if (elements == null || elements.semiMajorAxisM == null) {
                throw new IllegalArgumentException(label + "：propMode=SIX_ELEMENTS 须提供六根数 elements 与历元 epochUtc");
            }
            orbit.modelType = "KEPLER_6";
            orbit.semiMajorAxisM = elements.semiMajorAxisM;
            orbit.eccentricity = elements.eccentricity;
            orbit.inclinationDeg = elements.inclinationDeg;
            orbit.raanDeg = elements.raanDeg;
            orbit.argumentOfPerigeeDeg = elements.argumentOfPerigeeDeg;
            orbit.meanAnomalyDeg = elements.meanAnomalyDeg;
            orbit.epochUtc = elements.epochUtc;
        }
        return orbitFactory.fromSatellite(inputResolver.inlineOrbit(orbit), propagationMode);
    }

    // ========== 导弹目标 ==========

    /**
     * 解析导弹轨迹文件：与既有弹道窗口接口同机制（服务器路径或 http(s)/minio 直链）。
     * STK06 缺陷3（2026-12-27）：改走带请求局部时区偏移的 WithReference 入口——旧
     * parseBallisticCsv 兼容入口会副作用改写 OrbitCalculator.referenceEpochSec 全局字段，
     * 与⑥弹道窗口等并发请求互扰；本服务只消费相对时间点列，改用独立历元解析后自身
     * 行为不变，也不再污染全局状态。HTTP 的 UTC 约定偏移恒为 0。
     */
    private List<OrbitCalculator.BallisticPoint> missilePoints(String id, String trajectoryPath) {
        if (trajectoryPath == null || trajectoryPath.trim().isEmpty()) {
            throw new IllegalArgumentException("导弹目标 " + id + "：须提供轨迹文件位置 trajectoryPath");
        }
        try {
            return TrajectoryFileResolver.parseBallisticCsvWithReference(trajectoryPath, 0.0).points;
        } catch (IOException exception) {
            // 轨迹位置是本接口的显式输入参数：读不到文件按参数错误返回 400 并携带原始原因。
            throw new IllegalArgumentException("导弹目标 " + id + "：弹道轨迹文件不可读：" + exception.getMessage(),
                    exception);
        }
    }

    /** 发射时间转旧 J2000 绝对秒（弹道域时间口径，历元 2000-01-01T12:00:00Z UTC 日历）。 */
    private double launchJ2000Sec(String id, java.time.Instant launchTimeUtc) {
        if (launchTimeUtc == null) {
            throw new IllegalArgumentException("导弹目标 " + id + "：须提供发射时间 launchTimeUtc");
        }
        return legacyJ2000Sec(launchTimeUtc);
    }

    /**
     * Instant 按旧弹道日历口径转 J2000 绝对秒：拆出 UTC 日历字段后调用
     * {@link LegacyJ2000Time#utcPartsToJ2000Sec}，与轨迹文件时间列的解析算术完全同源，
     * 保证整秒/毫秒输入与文件 tSec 逐位一致（不做 Instant 历元秒差近似）。
     */
    static double legacyJ2000Sec(java.time.Instant instant) {
        LocalDateTime utc = LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
        double second = utc.getSecond() + utc.getNano() / 1_000_000_000.0;
        return LegacyJ2000Time.utcPartsToJ2000Sec(utc.getYear(), utc.getMonthValue(), utc.getDayOfMonth(),
                utc.getHour(), utc.getMinute(), second, true, 0.0);
    }

    // ========== 地面目标 ==========

    /** 校验并构造地面建筑坐标：经纬高必须为有效数值，纬度限制在 ±90 度。 */
    private GroundStationCoordinate groundCoordinate(String id, CheckTarget item) {
        Double longitude = item.longitudeDeg;
        Double latitude = item.latitudeDeg;
        Double height = item.heightM;
        if (longitude == null || latitude == null || height == null
                || !Double.isFinite(longitude) || !Double.isFinite(latitude) || !Double.isFinite(height)) {
            throw new IllegalArgumentException("地面目标 " + id + "：经度/纬度/高程须为有效数值");
        }
        if (latitude < -90.0 || latitude > 90.0) {
            throw new IllegalArgumentException("地面目标 " + id + "：纬度须在 -90 到 90 度之间");
        }
        return new GroundStationCoordinate(longitude, latitude, height);
    }

    // ========== 单时刻状态 ==========

    /**
     * 空间外推器在仿真时刻的 TEME 状态（位置米、显式瞬时速度米/秒）。
     * 包内可见：2.1 目标可见窗口计算服务（B3/T38）扫描逐时刻取观测星状态复用同一入口。
     */
    static TemeState temeState(OrbitStateProvider provider, java.time.Instant instant) {
        return new TemeState(provider.positionAt(instant), provider.velocityAt(instant));
    }

    // ========== 内部模型 ==========

    /** TEME 惯性系单时刻状态；速度按 A1 速度矩阵提供，可为 null（该样本判不可见）。 */
    static final class TemeState {
        final Vector3 position;
        final Vector3 velocity;

        TemeState(Vector3 position, Vector3 velocity) {
            this.position = position;
            this.velocity = velocity;
        }
    }

    /** 已解析的红方卫星。 */
    static final class ResolvedSatellite {
        final String id;
        final String name;
        final OrbitStateProvider provider;
        final List<ResolvedPayload> payloads;

        ResolvedSatellite(String id, String name, OrbitStateProvider provider, List<ResolvedPayload> payloads) {
            this.id = id;
            this.name = name;
            this.provider = provider;
            this.payloads = payloads;
        }
    }

    /** 已解析的载荷约束（含输出身份）。 */
    static final class ResolvedPayload {
        final String payloadId;
        final String payloadName;
        final String payloadType;
        final PayloadConstraint constraint;

        ResolvedPayload(String payloadId, String payloadName, String payloadType, PayloadConstraint constraint) {
            this.payloadId = payloadId;
            this.payloadName = payloadName;
            this.payloadType = payloadType;
            this.constraint = constraint;
        }
    }

    /**
     * 蓝方目标状态源：单时刻 TEME 状态。包内可见：2.1 目标可见窗口计算服务（B3/T38）
     * 窗口扫描逐时刻调用 {@code stateAt(Instant)} 取目标状态，与单时刻直查同一来源。
     */
    abstract static class ResolvedTarget {
        final String id;
        final String name;
        final String type;

        ResolvedTarget(String id, String name, String type) {
            this.id = id;
            this.name = name;
            this.type = type;
        }

        abstract TemeState stateAt(java.time.Instant instant);
    }

    /** 空间目标：与观测星同源的空间外推器（2.1 窗口扫描同样复用）。 */
    static final class SpaceTarget extends ResolvedTarget {
        private final OrbitStateProvider provider;

        SpaceTarget(String id, String name, OrbitStateProvider provider) {
            super(id, name, TARGET_TYPE_SATELLITE);
            this.provider = provider;
        }

        @Override
        TemeState stateAt(java.time.Instant instant) {
            return temeState(provider, instant);
        }
    }

    /** 弹道导弹目标：轨迹点按发射时间归零后查询单时刻状态，再经 Orekit PV 变换转 TEME。 */
    static final class MissileTarget extends ResolvedTarget {
        private final List<OrbitCalculator.BallisticPoint> points;
        private final double launchJ2000Sec;

        MissileTarget(String id, String name, List<OrbitCalculator.BallisticPoint> points, double launchJ2000Sec) {
            super(id, name, TARGET_TYPE_MISSILE);
            this.points = points;
            this.launchJ2000Sec = launchJ2000Sec;
        }

        @Override
        TemeState stateAt(java.time.Instant instant) {
            BallisticInstantState.MissileState state =
                    BallisticInstantState.stateAt(points, launchJ2000Sec, legacyJ2000Sec(instant));
            if (state == null) {
                throw new IllegalArgumentException("导弹目标 " + id + "：仿真时刻不在弹道轨迹时间覆盖范围内");
            }
            return temeFromEme2000(state, instant);
        }
    }

    /** 地面建筑目标：地固坐标按既有 GMST 链转入 TEME，速度为地球自转携带速度（2.1 窗口扫描同样复用）。 */
    static final class GroundTarget extends ResolvedTarget {
        private final GroundStationCoordinate coordinate;

        GroundTarget(String id, String name, GroundStationCoordinate coordinate) {
            super(id, name, TARGET_TYPE_GROUND);
            this.coordinate = coordinate;
        }

        @Override
        TemeState stateAt(java.time.Instant instant) {
            Vector3 positionTeme = TemeEarthFixedFrames.ecefToTeme(
                    GroundStationGeometry.toEcef(coordinate), instant);
            return new TemeState(positionTeme, TemeEarthFixedFrames.earthFixedPointVelocityTeme(positionTeme));
        }
    }

    /**
     * 弹道 EME2000 状态经 Orekit 完整 PV 变换转 TEME（与空间六根数外推器输出帧链一致）。
     * 速度缺失（单样本轨迹无参考点可差分）时保持 null 传递，判不可见时归因 RATE_LIMIT。
     */
    private static TemeState temeFromEme2000(BallisticInstantState.MissileState state, java.time.Instant instant) {
        OrekitDataInitializer.initialize();
        TimeScale utc = TimeScalesFactory.getUTC();
        AbsoluteDate date = SpaceTimeFrames.utcToAbsoluteDate(instant, utc);
        Frame eme2000 = FramesFactory.getEME2000();
        Frame teme = FramesFactory.getTEME();
        Vector3D position = new Vector3D(state.getPositionEci().getX(), state.getPositionEci().getY(),
                state.getPositionEci().getZ());
        Vector3 velocity = state.getVelocityEci();
        if (velocity == null) {
            // 只做位置旋转；不存在有效速度列或差分参考点，速度按缺失口径传递。
            Vector3D rotated = eme2000.getTransformTo(teme, date).transformPosition(position);
            return new TemeState(new Vector3(rotated.getX(), rotated.getY(), rotated.getZ()), null);
        }
        PVCoordinates transformed = SpaceTimeFrames.eme2000ToTeme(
                new PVCoordinates(position, new Vector3D(velocity.getX(), velocity.getY(), velocity.getZ())),
                date, eme2000, teme);
        return new TemeState(
                new Vector3(transformed.getPosition().getX(), transformed.getPosition().getY(),
                        transformed.getPosition().getZ()),
                new Vector3(transformed.getVelocity().getX(), transformed.getVelocity().getY(),
                        transformed.getVelocity().getZ()));
    }

    // ========== 公共小工具 ==========

    /** 非空且不重复的身份提取；空白或重复都以统一的中文文案拒绝。 */
    private static String identity(String value, String blankMessage, Set<String> used) {
        String trimmed = value == null ? "" : value.trim();
        if (trimmed.isEmpty()) {
            throw new IllegalArgumentException(blankMessage);
        }
        if (!used.add(trimmed)) {
            throw new IllegalArgumentException("同一次请求内身份不得重复：" + trimmed);
        }
        return trimmed;
    }

    /** 单时刻验证输出行：身份字段 + 判定结果。 */
    public static final class CheckRow {
        final ResolvedSatellite satellite;
        final ResolvedPayload payload;
        final ResolvedTarget target;
        final Result result;

        CheckRow(ResolvedSatellite satellite, ResolvedPayload payload, ResolvedTarget target, Result result) {
            this.satellite = satellite;
            this.payload = payload;
            this.target = target;
            this.result = result;
        }

        public String getSatelliteId() { return satellite.id; }
        public String getSatelliteName() { return satellite.name; }
        public String getPayloadId() { return payload.payloadId; }
        public String getPayloadName() { return payload.payloadName; }
        public String getPayloadType() { return payload.payloadType; }
        public String getTargetId() { return target.id; }
        public String getTargetName() { return target.name; }
        public String getTargetType() { return target.type; }
        public Result getResult() { return result; }
    }
}
