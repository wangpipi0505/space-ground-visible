package com.runisys.orbit.spacevisibility.api.ballistic;

import com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraint;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadType;
import com.runisys.orbit.spacevisibility.domain.payload.StandardPayloads;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 轨道可见性搜索请求 DTO。
 *
 * <p>所有字段均为可选，未提供时使用默认值。卫星列表为空时使用内置2星LEO星座。</p>
 */
public final class VisibilityRequest implements com.runisys.orbit.spacevisibility.application.ballistic.BallisticVisibilityInput {

    /** 弹道文件路径，支持CSV和Excel，默认 "trajectory-0.1s-standard.csv" */
    private String ballisticCsvPath = "trajectory-0.1s-standard.csv";

    /** 基准发射UTC时间字符串（yyyy/MM/dd HH:mm:ss 或 yyyy-MM-dd HH:mm:ss），为空则使用弹道文件参考历元 */
    private String baseLaunchUtc;

    /** 多目标弹道输入数组。为空时兼容旧的 ballisticCsvPath/baseLaunchUtc 单目标输入。 */
    private List<BallisticDef> ballistics = new ArrayList<>();

    /** 发射偏移起点（秒），默认 -500 */
    private long startOffsetSec = -500L;

    /** 发射偏移步长（秒），默认 10 */
    private long stepSizeSec = 10L;

    /** 计算次数，默认 101（覆盖 T-500 到 T+500） */
    private long numCalculations = 101L;

    /** 传感器视场全锥角（度），默认 140 */
    private double sensorFovDeg = 140.0;

    /**
     * 载荷分类：对地监视、对空监视、对地跟踪、对空跟踪。
     * 旧版单载荷兼容字段，仅当 satellites[].payloads 为空时生效；
     * 平台内嵌载荷后，每颗卫星可携带多台不同类型载荷，分别计算可见窗口。
     */
    private String payloadType = "对地监视";

    /** 最远探测距离，单位km；小于等于0表示不限制 */
    private double maxDetectRangeKm = 0.0;

    /** 视线方向与太阳方向最小夹角，单位度；默认45，小于该值判为不可见 */
    private double sunExclusionAngleDeg = OrbitCalculator.DEFAULT_SUN_EXCLUSION_ANGLE_DEG;

    /** 目标轨迹可见性采样步长（秒），默认 1；小于等于0时使用算法自动步长 */
    private double targetSampleStepSec = 1.0;

    /** 1 输出窗口内轨迹点明细；0 仅输出窗口摘要。 */
    private int trajectoryPointOutput = 1;

    /** 轨道模型：TWO_BODY / J2_SECULAR / J2_NUMERICAL，默认 J2_NUMERICAL */
    private String orbitModel = "J2_NUMERICAL";

    /** 卫星列表，为空时使用内置2星LEO星座 */
    private List<SatelliteDef> satellites = new ArrayList<>();

    /** 顶层单目标兼容：可选相机角色（FINE_TRACKING / SURVEILLANCE_GUIDANCE）。 */
    private String cameraRole;

    /** 顶层单目标兼容：目标类型（BALLISTIC / HYPERSONIC）；留空表示不启用阶段与海拔过滤。 */
    private String targetType;

    /** 顶层单目标兼容：助推时长（相对发射时刻秒数，非负）。 */
    private Double boostDurationSec;

    /** 顶层单目标兼容：滑翔开始时刻（相对发射时刻秒数，仅高超目标必填）。 */
    private Double glideStartSec;

    /** 顶层单目标兼容：滑翔结束时刻（相对发射时刻秒数，仅高超目标必填）。 */
    private Double glideEndSec;

    /** 顶层单目标兼容：再入开始时刻（相对发射时刻秒数，非负）。 */
    private Double reentryStartSec;

    /** 顶层单目标兼容：最低海拔高度门槛（米，恰好等于门槛时满足高度条件）。 */
    private Double minimumAltitudeM;

    // ========== getter/setter ==========

    public String getBallisticCsvPath() { return ballisticCsvPath; }
    public void setBallisticCsvPath(String v) { this.ballisticCsvPath = v; }

    public String getBaseLaunchUtc() { return baseLaunchUtc; }
    public void setBaseLaunchUtc(String v) { this.baseLaunchUtc = v; }

    public List<BallisticDef> getBallistics() { return ballistics; }
    public void setBallistics(List<BallisticDef> v) { this.ballistics = v == null ? new ArrayList<BallisticDef>() : v; }

    public long getStartOffsetSec() { return startOffsetSec; }
    public void setStartOffsetSec(long v) { this.startOffsetSec = v; }

    public long getStepSizeSec() { return stepSizeSec; }
    public void setStepSizeSec(long v) { this.stepSizeSec = v; }

    public long getNumCalculations() { return numCalculations; }
    public void setNumCalculations(long v) { this.numCalculations = v; }

    public double getSensorFovDeg() { return sensorFovDeg; }
    public void setSensorFovDeg(double v) { this.sensorFovDeg = v; }

    public String getPayloadType() { return payloadType; }
    public void setPayloadType(String v) { this.payloadType = v; }

    public double getMaxDetectRangeKm() { return maxDetectRangeKm; }
    public void setMaxDetectRangeKm(double v) { this.maxDetectRangeKm = v; }

    public double getSunExclusionAngleDeg() { return sunExclusionAngleDeg; }
    public void setSunExclusionAngleDeg(double v) { this.sunExclusionAngleDeg = v; }

    public double getTargetSampleStepSec() { return targetSampleStepSec; }
    public void setTargetSampleStepSec(double v) { this.targetSampleStepSec = v; }

    public int getTrajectoryPointOutput() { return trajectoryPointOutput; }
    public void setTrajectoryPointOutput(int v) { this.trajectoryPointOutput = v; }

    public String getOrbitModel() { return orbitModel; }
    public void setOrbitModel(String v) { this.orbitModel = v; }

    public List<SatelliteDef> getSatellites() { return satellites; }
    public void setSatellites(List<SatelliteDef> v) { this.satellites = v; }

    public String getCameraRole() { return cameraRole; }
    public void setCameraRole(String v) { this.cameraRole = v; }

    public String getTargetType() { return targetType; }
    public void setTargetType(String v) { this.targetType = v; }

    public Double getBoostDurationSec() { return boostDurationSec; }
    public void setBoostDurationSec(Double v) { this.boostDurationSec = v; }

    public Double getGlideStartSec() { return glideStartSec; }
    public void setGlideStartSec(Double v) { this.glideStartSec = v; }

    public Double getGlideEndSec() { return glideEndSec; }
    public void setGlideEndSec(Double v) { this.glideEndSec = v; }

    public Double getReentryStartSec() { return reentryStartSec; }
    public void setReentryStartSec(Double v) { this.reentryStartSec = v; }

    public Double getMinimumAltitudeM() { return minimumAltitudeM; }
    public void setMinimumAltitudeM(Double v) { this.minimumAltitudeM = v; }

    // ========== 内部类 ==========

    /**
     * 单目标文件定义：csvPath为服务端上传路径或原远程地址，不是浏览器本机路径。
     * 发射UTC别名依次取非空baseLaunchUTC、baseLaunchUtc、baselaunchUTC；均缺省时使用文件参考历元。
     * targetId/targetName为字符串身份和名称，不按名称合并不同目标。
     * 可选提供目标类型（BALLISTIC/HYPERSONIC）、各阶段相对发射秒数与最低海拔高度（米）。
     */
    public static final class BallisticDef {
        private String csvPath;
        private String baseLaunchUTC;
        private String baseLaunchUtc;
        private String baselaunchUTC;
        private String targetId;
        private String targetName;
        private String targetType;
        private Double boostDurationSec;
        private Double glideStartSec;
        private Double glideEndSec;
        private Double reentryStartSec;
        private Double minimumAltitudeM;

        public String getCsvPath() { return csvPath; }
        public void setCsvPath(String v) { this.csvPath = v; }

        public String getBaseLaunchUTC() { return baseLaunchUTC; }
        public void setBaseLaunchUTC(String v) { this.baseLaunchUTC = v; }

        public String getBaseLaunchUtc() { return baseLaunchUtc; }
        public void setBaseLaunchUtc(String v) { this.baseLaunchUtc = v; }

        public String getBaselaunchUTC() { return baselaunchUTC; }
        public void setBaselaunchUTC(String v) { this.baselaunchUTC = v; }

        public String getTargetId() { return targetId; }
        public void setTargetId(String v) { this.targetId = v; }

        public String getTargetName() { return targetName; }
        public void setTargetName(String v) { this.targetName = v; }

        public String getTargetType() { return targetType; }
        public void setTargetType(String v) { this.targetType = v; }

        public Double getBoostDurationSec() { return boostDurationSec; }
        public void setBoostDurationSec(Double v) { this.boostDurationSec = v; }

        public Double getGlideStartSec() { return glideStartSec; }
        public void setGlideStartSec(Double v) { this.glideStartSec = v; }

        public Double getGlideEndSec() { return glideEndSec; }
        public void setGlideEndSec(Double v) { this.glideEndSec = v; }

        public Double getReentryStartSec() { return reentryStartSec; }
        public void setReentryStartSec(Double v) { this.reentryStartSec = v; }

        public Double getMinimumAltitudeM() { return minimumAltitudeM; }
        public void setMinimumAltitudeM(Double v) { this.minimumAltitudeM = v; }

        boolean hasPhaseInput() {
            return hasAnyPhaseField(targetType, boostDurationSec, glideStartSec, glideEndSec,
                    reentryStartSec, minimumAltitudeM);
        }

        OrbitCalculator.BallisticTargetInput toInput(int index) {
            String baseUtc = baseLaunchUTC != null && !baseLaunchUTC.trim().isEmpty()
                    ? baseLaunchUTC
                    : (baseLaunchUtc != null && !baseLaunchUtc.trim().isEmpty()
                    ? baseLaunchUtc
                    : baselaunchUTC);
            String label = (targetName != null && !targetName.trim().isEmpty())
                    ? "目标" + targetName.trim() + "："
                    : ((targetId != null && !targetId.trim().isEmpty())
                    ? "目标" + targetId.trim() + "："
                    : "ballistics[" + index + "]：");
            OrbitCalculator.TargetPhaseConfig phaseConfig = buildPhaseConfig(
                    targetType, boostDurationSec, glideStartSec, glideEndSec,
                    reentryStartSec, minimumAltitudeM, label);
            return new OrbitCalculator.BallisticTargetInput(
                    csvPath,
                    baseUtc,
                    targetId,
                    targetName,
                    phaseConfig);
        }
    }

    /**
     * 单颗卫星六根数定义：半长轴米，偏心率无量纲，倾角/RAAN/近地点幅角/平近点角为度。
     * epochUtc按字面UTC解析；为空使用原2026/07/01 10:00:00，无epochSec请求字段。
     * 显式单星平近点角缺省0；空列表默认SAT-A/SAT-B星座与此单星默认不同。
     */
    public static final class SatelliteDef {
        private String satelliteId;
        private String name;
        private double semiMajorAxisM = 7530612.0;
        private double eccentricity = 0.00085;
        private double inclinationDeg = 64.8;
        private double raanDeg = 120.0;
        private double argumentOfPerigeeDeg = 270.0;
        private double meanAnomalyDeg;
        private String epochUtc;
        /** 卫星平台内嵌载荷；为空时使用顶层旧版单载荷参数。 */
        private List<PayloadDef> payloads = new ArrayList<PayloadDef>();

        public String getSatelliteId() { return satelliteId; }
        public void setSatelliteId(String v) { this.satelliteId = v; }

        public String getName() { return name; }
        public void setName(String v) { this.name = v; }

        public double getSemiMajorAxisM() { return semiMajorAxisM; }
        public void setSemiMajorAxisM(double v) { this.semiMajorAxisM = v; }

        public double getEccentricity() { return eccentricity; }
        public void setEccentricity(double v) { this.eccentricity = v; }

        public double getInclinationDeg() { return inclinationDeg; }
        public void setInclinationDeg(double v) { this.inclinationDeg = v; }

        public double getRaanDeg() { return raanDeg; }
        public void setRaanDeg(double v) { this.raanDeg = v; }

        public double getArgumentOfPerigeeDeg() { return argumentOfPerigeeDeg; }
        public void setArgumentOfPerigeeDeg(double v) { this.argumentOfPerigeeDeg = v; }

        public double getMeanAnomalyDeg() { return meanAnomalyDeg; }
        public void setMeanAnomalyDeg(double v) { this.meanAnomalyDeg = v; }

        public String getEpochUtc() { return epochUtc; }
        public void setEpochUtc(String v) { this.epochUtc = v; }

        public List<PayloadDef> getPayloads() { return payloads; }
        public void setPayloads(List<PayloadDef> v) {
            this.payloads = v == null ? new ArrayList<PayloadDef>() : v;
        }

        OrbitCalculator.OrbitElements toOrbitElements(int index) {
            OrbitCalculator.OrbitElements e = new OrbitCalculator.OrbitElements();
            e.satelliteId = (satelliteId != null && !satelliteId.trim().isEmpty())
                    ? satelliteId.trim()
                    : ((name != null && !name.trim().isEmpty()) ? name.trim() : "SAT-" + (index + 1));
            e.name = (name != null && !name.trim().isEmpty()) ? name.trim() : e.satelliteId;
            e.semiMajorAxisM = semiMajorAxisM;
            e.eccentricity = eccentricity;
            e.inclinationDeg = inclinationDeg;
            e.raanDeg = raanDeg;
            e.argumentOfPerigeeDeg = argumentOfPerigeeDeg;
            e.meanAnomalyDeg = meanAnomalyDeg;
            if (epochUtc != null && !epochUtc.trim().isEmpty()) {
                e.epochSec = OrbitCalculator.utcToJ2000Sec(epochUtc.trim());
            } else {
                e.epochSec = OrbitCalculator.getDefaultSatelliteEpochSec();
            }
            for (int payloadIndex = 0; payloadIndex < payloads.size(); payloadIndex++) {
                PayloadDef payload = payloads.get(payloadIndex);
                if (payload == null) {
                    throw new IllegalArgumentException("卫星" + e.satelliteId
                            + "的payloads[" + payloadIndex + "]不能为空。");
                }
                e.payloads.add(payload.toPayloadConfig(e.satelliteId, payloadIndex));
            }
            return e;
        }
    }

    /** 卫星平台内嵌的载荷定义。 */
    public static final class PayloadDef {
        private String payloadId;
        private String payloadName;
        private String payloadType = "对地监视";
        private double maxDetectRangeKm = 0.0;
        private double sunExclusionAngleDeg = OrbitCalculator.DEFAULT_SUN_EXCLUSION_ANGLE_DEG;

        /** 标准最近距离（公里），必填有限且非负。 */
        private Double minDistanceKm;
        public Double getMinDistanceKm() { return minDistanceKm; }
        public void setMinDistanceKm(Double value) { minDistanceKm = value; }

        /** 标准最远距离（公里），必填；0不限，否则须大于最近距离。 */
        private Double maxDistanceKm;
        public Double getMaxDistanceKm() { return maxDistanceKm; }
        public void setMaxDistanceKm(Double value) { maxDistanceKm = value; }

        /** LVLH方位下限（度），与上限同时null表示不限，范围0到360。 */
        private Double azimuthMinDeg;
        public Double getAzimuthMinDeg() { return azimuthMinDeg; }
        public void setAzimuthMinDeg(Double value) { azimuthMinDeg = value; }

        /** LVLH方位上限（度），须严格大于下限。 */
        private Double azimuthMaxDeg;
        public Double getAzimuthMaxDeg() { return azimuthMaxDeg; }
        public void setAzimuthMaxDeg(Double value) { azimuthMaxDeg = value; }

        /** LVLH俯仰下限（度），SPACE最低-90、GROUND最低-91；成对可空。 */
        private Double elevationMinDeg;
        public Double getElevationMinDeg() { return elevationMinDeg; }
        public void setElevationMinDeg(Double value) { elevationMinDeg = value; }

        /** LVLH俯仰上限（度），最大90且严格大于下限。 */
        private Double elevationMaxDeg;
        public Double getElevationMaxDeg() { return elevationMaxDeg; }
        public void setElevationMaxDeg(Double value) { elevationMaxDeg = value; }

        /** 跟踪角速度（度/秒），必填；SPACE的0/-1不限，GROUND的0是真零。 */
        private Double angleRateDegPerSec;
        public Double getAngleRateDegPerSec() { return angleRateDegPerSec; }
        public void setAngleRateDegPerSec(Double value) { angleRateDegPerSec = value; }

        /** 太阳回避半角（度），必填有限0到180；0关闭。 */
        private Double sunAvoidHalfAngleDeg;
        public Double getSunAvoidHalfAngleDeg() { return sunAvoidHalfAngleDeg; }
        public void setSunAvoidHalfAngleDeg(Double value) { sunAvoidHalfAngleDeg = value; }

        /** 启动角速度元数据（度/秒）；null/-1禁用，0/正值仅回显不参与判定。 */
        private Double startupAngleRateDegPerSec;
        public Double getStartupAngleRateDegPerSec() { return startupAngleRateDegPerSec; }
        public void setStartupAngleRateDegPerSec(Double value) { startupAngleRateDegPerSec = value; }

        /** 天底轴视场半角（度），必填有限0<半角≤180；视线与天底方向离轴角不超过该值才可见。 */
        private Double fovHalfAngleDeg;
        public Double getFovHalfAngleDeg() { return fovHalfAngleDeg; }
        public void setFovHalfAngleDeg(Double value) { fovHalfAngleDeg = value; }

        /** 指向约束模式：FOV_CONE（视场锥）或 ATTITUDE_WINDOW（姿态范围），新请求必填。 */
        private String pointingMode;
        public String getPointingMode() { return pointingMode; }
        public void setPointingMode(String value) { pointingMode = value; }

        /** 可选相机细分角色（FINE_TRACKING 精跟 / SURVEILLANCE_GUIDANCE 监视引导）；缺省按监视引导兼容。 */
        private String cameraRole;
        public String getCameraRole() { return cameraRole; }
        public void setCameraRole(String value) { cameraRole = value; }

        public String getPayloadId() { return payloadId; }
        public void setPayloadId(String v) { this.payloadId = v; }

        public String getPayloadName() { return payloadName; }
        public void setPayloadName(String v) { this.payloadName = v; }

        public String getPayloadType() { return payloadType; }
        public void setPayloadType(String v) { this.payloadType = v; }

        public double getMaxDetectRangeKm() { return maxDetectRangeKm; }
        public void setMaxDetectRangeKm(double v) { this.maxDetectRangeKm = v; }

        public double getSunExclusionAngleDeg() { return sunExclusionAngleDeg; }
        public void setSunExclusionAngleDeg(double v) { this.sunExclusionAngleDeg = v; }

        OrbitCalculator.SatellitePayloadConfig toPayloadConfig(String satelliteId, int index) {
            OrbitCalculator.SatellitePayloadConfig payload = new OrbitCalculator.SatellitePayloadConfig();
            payload.payloadId = payloadId == null || payloadId.trim().isEmpty()
                    ? satelliteId + "-PAYLOAD-" + (index + 1)
                    : payloadId.trim();
            payload.payloadName = payloadName == null || payloadName.trim().isEmpty()
                    ? payloadIdOrDefault(payload.payloadId, payloadType)
                    : payloadName.trim();
            OrbitCalculator.CameraRole resolvedRole = OrbitCalculator.CameraRole.fromText(cameraRole);
            if (isStandard()) {
                payload.sensorConfig = OrbitCalculator.SensorVisibilityConfig.standard(
                        toStandardConstraint(), resolvedRole);
            } else {
                payload.sensorConfig = OrbitCalculator.SensorVisibilityConfig.forPayload(
                        payloadType, maxDetectRangeKm, sunExclusionAngleDeg);
                if (resolvedRole != null) {
                    payload.sensorConfig.cameraRole = resolvedRole;
                }
            }
            return payload;
        }

        /** 仅显式SPACE/GROUND进入新协议；旧中文类型与缺省仍走冻结入口。 */
        public boolean isStandard() {
            return payloadType != null && ("SPACE".equalsIgnoreCase(payloadType.trim())
                    || "GROUND".equalsIgnoreCase(payloadType.trim()));
        }

        /** 公里转米只在适配边界进行；共享严格校验也拒绝乘1000后的溢出。 */
        public PayloadConstraint toStandardConstraint() {
            if (!isStandard()) throw new IllegalArgumentException("标准载荷类型仅支持 SPACE 或 GROUND");
            com.runisys.orbit.spacevisibility.domain.payload.PayloadPointingMode mode;
            if (pointingMode == null || pointingMode.trim().isEmpty()) {
                // 旧客户端缺模式时保留原标准语义：方位/俯仰姿态范围；新页面始终显式传模式。
                mode = com.runisys.orbit.spacevisibility.domain.payload.PayloadPointingMode.ATTITUDE_WINDOW;
            } else {
                try {
                    mode = com.runisys.orbit.spacevisibility.domain.payload.PayloadPointingMode.valueOf(
                            pointingMode.trim().toUpperCase(Locale.ROOT));
                } catch (IllegalArgumentException exception) {
                    throw new IllegalArgumentException("指向约束模式仅支持视场锥或姿态范围");
                }
            }
            return StandardPayloads.create(PayloadType.valueOf(payloadType.trim().toUpperCase(Locale.ROOT)),
                    minDistanceKm == null ? null : minDistanceKm * 1000.0,
                    maxDistanceKm == null ? null : maxDistanceKm * 1000.0,
                    azimuthMinDeg, azimuthMaxDeg, elevationMinDeg, elevationMaxDeg,
                    angleRateDegPerSec, sunAvoidHalfAngleDeg, startupAngleRateDegPerSec, fovHalfAngleDeg, mode);
        }

        /** 完整标准配置预览；保留0/-1原标记与null，不泄露内部MAX_VALUE或旧圆锥缺省。 */
        public Map<String, Object> standardConfiguration() {
            PayloadConstraint constraint = toStandardConstraint();
            OrbitCalculator.CameraRole role = OrbitCalculator.CameraRole.fromText(cameraRole);
            Map<String, Object> result = new LinkedHashMap<String, Object>();
            result.put("payloadId", payloadId);
            result.put("payloadName", payloadName);
            result.put("payloadType", constraint.getPayloadType().name());
            if (role != null) {
                result.put("cameraRole", role.name());
            }
            result.put("minDistanceKm", minDistanceKm);
            result.put("maxDistanceKm", maxDistanceKm);
            result.put("azimuthMinDeg", azimuthMinDeg);
            result.put("azimuthMaxDeg", azimuthMaxDeg);
            result.put("elevationMinDeg", elevationMinDeg);
            result.put("elevationMaxDeg", elevationMaxDeg);
            result.put("angleRateDegPerSec", angleRateDegPerSec);
            result.put("sunAvoidHalfAngleDeg", sunAvoidHalfAngleDeg);
            result.put("startupAngleRateDegPerSec", startupAngleRateDegPerSec);
            result.put("fovHalfAngleDeg", fovHalfAngleDeg);
            result.put("pointingMode", pointingMode);
            return result;
        }

        private static String payloadIdOrDefault(String payloadId, String payloadType) {
            return payloadId == null || payloadId.trim().isEmpty()
                    ? (payloadType == null || payloadType.trim().isEmpty() ? "对地监视" : payloadType.trim())
                    : payloadId;
        }
    }

    // ========== 转换方法 ==========

    /** 按原列表顺序转换卫星与载荷，保持身份默认值和 epochUtc 优先逻辑。 */
    public List<OrbitCalculator.OrbitElements> toSatellites() {
        List<OrbitCalculator.OrbitElements> list = new ArrayList<>();
        for (int i = 0; i < satellites.size(); i++) {
            list.add(satellites.get(i).toOrbitElements(i));
        }
        return list;
    }

    /**
     * 按原优先级解析发射时间别名，保留输入路径及目标首次出现顺序。
     * 多目标请求的阶段与最低海拔高度参数只认 {@code ballistics[i]} 内的字段；此时若顶层仍带有单目标兼容的
     * 阶段字段，说明调用方把参数填错了位置，直接以 400 拒绝，避免被静默忽略后得到“未启用阶段约束”的结果。
     */
    public List<OrbitCalculator.BallisticTargetInput> toBallisticInputs() {
        if (!ballistics.isEmpty()
                && hasAnyPhaseField(targetType, boostDurationSec, glideStartSec, glideEndSec,
                reentryStartSec, minimumAltitudeM)) {
            throw new IllegalArgumentException(
                    "多目标请求的阶段与最低海拔高度参数须填写在各 ballistics[i] 内，不支持顶层阶段字段。");
        }
        List<OrbitCalculator.BallisticTargetInput> list = new ArrayList<>();
        for (int i = 0; i < ballistics.size(); i++) {
            list.add(ballistics.get(i).toInput(i));
        }
        return list;
    }

    /** 保持模型缺省与空字符串回退规则，不统一三种原传播模型。 */
    public OrbitCalculator.OrbitModel toOrbitModel() {
        if (orbitModel == null || orbitModel.trim().isEmpty()) {
            return OrbitCalculator.OrbitModel.TWO_BODY;
        }
        return OrbitCalculator.OrbitModel.fromDisplayName(orbitModel.trim());
    }

    /** 转换原载荷物理口径：距离为公里、角度为度，限制规则由原算法处理。 */
    public OrbitCalculator.SensorVisibilityConfig toSensorVisibilityConfig() {
        OrbitCalculator.SensorVisibilityConfig config = OrbitCalculator.SensorVisibilityConfig.forPayload(
                payloadType,
                maxDetectRangeKm,
                sunExclusionAngleDeg);
        OrbitCalculator.CameraRole role = OrbitCalculator.CameraRole.fromText(cameraRole);
        if (role != null) {
            config.cameraRole = role;
        }
        return config;
    }

    /** 转换单目标兼容入口的可选阶段与最低海拔高度约束配置；未提供时返回 null。 */
    @Override
    public OrbitCalculator.TargetPhaseConfig toSingleTargetPhaseConfig() {
        return buildPhaseConfig(targetType, boostDurationSec, glideStartSec, glideEndSec,
                reentryStartSec, minimumAltitudeM, "");
    }

    /** 请求是否包含至少一个目标的阶段与高度约束输入。 */
    public boolean hasPhaseConfiguration() {
        if (ballistics != null && !ballistics.isEmpty()) {
            for (BallisticDef def : ballistics) {
                if (def != null && def.hasPhaseInput()) {
                    return true;
                }
            }
            return false;
        }
        return hasAnyPhaseField(targetType, boostDurationSec, glideStartSec, glideEndSec,
                reentryStartSec, minimumAltitudeM);
    }

    private static boolean hasAnyPhaseField(String targetType, Double boostDurationSec, Double glideStartSec,
                                            Double glideEndSec, Double reentryStartSec, Double minimumAltitudeM) {
        return (targetType != null && !targetType.trim().isEmpty())
                || boostDurationSec != null
                || glideStartSec != null
                || glideEndSec != null
                || reentryStartSec != null
                || minimumAltitudeM != null;
    }

    private static OrbitCalculator.TargetPhaseConfig buildPhaseConfig(String targetType,
                                                                      Double boostDurationSec,
                                                                      Double glideStartSec,
                                                                      Double glideEndSec,
                                                                      Double reentryStartSec,
                                                                      Double minimumAltitudeM,
                                                                      String prefix) {
        if (!hasAnyPhaseField(targetType, boostDurationSec, glideStartSec, glideEndSec,
                reentryStartSec, minimumAltitudeM)) {
            return null;
        }
        if (targetType == null || targetType.trim().isEmpty()) {
            throw new IllegalArgumentException(prefix + "填写阶段参数时必须指定目标类型（BALLISTIC 或 HYPERSONIC）。");
        }
        OrbitCalculator.TargetCategory category;
        try {
            category = OrbitCalculator.TargetCategory.fromText(targetType);
        } catch (IllegalArgumentException ex) {
            throw new IllegalArgumentException(prefix + ex.getMessage());
        }
        return new OrbitCalculator.TargetPhaseConfig(
                category,
                boostDurationSec,
                glideStartSec,
                glideEndSec,
                reentryStartSec,
                minimumAltitudeM,
                prefix);
    }
}
