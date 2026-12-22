package com.runisys.orbit.spacevisibility.application.space;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraint;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadPointingMode;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadType;
import com.runisys.orbit.spacevisibility.domain.payload.StandardPayloads;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.stereotype.Component;

import static com.runisys.orbit.spacevisibility.domain.payload.StandardPayloads.*;

/**
 * 持久化载荷JSON与有效领域约束的转换工厂，维护SPACE/GROUND独立profile及活动类型。
 * 新保存入口严格校验标准字段；旧JSON缺字段/圆锥兼容由原读取分支处理，不能伪映射为LVLH窗口。
 */
@Component
public class PayloadConstraintFactory {

    /** 领域计算统一使用米；任何进入 {@link PayloadConstraint} 的距离均不得再猜测单位。 */
    public static final String DISTANCE_UNIT_METRES = "M";
    /** 仅用于兼容交付版中未标注单位、但由界面以公里录入的历史标准载荷 JSON。 */
    public static final String DISTANCE_UNIT_KILOMETRES = "KM";
    private static final double METRES_PER_KILOMETRE = 1_000.0;

    private final ObjectMapper objectMapper;

    public PayloadConstraintFactory(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * 解析我方卫星载荷 JSON。新格式的对地、对空载荷均采用 distance、azimuth、elevation、
     * angleRate、sunAvoidHalfAngle、startupAngleRate 和 fovHalfAngleDeg 标准字段；缺少
     * {@code distance} 的历史对地 JSON 才采用天底全锥角兼容规则。
     * 保存校验与可见性计算走本严格入口：标准载荷缺少视场半角将明确报错，须重新保存配置。
     *
     * @param payloadJson 数据库中保存的载荷参数 JSON
     * @return 完成参数校验后的不可变载荷约束
     */
    public PayloadConstraint parse(String payloadJson) {
        PayloadDefinition definition = readDefinition(payloadJson);
        if (definition == null) {
            throw new IllegalArgumentException("我方卫星缺少载荷参数");
        }
        return parseDefinition(definition);
    }

    /**
     * 按调用方指定的类型读取同一颗卫星保存的载荷 profile。
     *
     * <p>业务计算必须显式指定载荷类型：目标观测使用 {@code SPACE}，防止用户保存或查看
     * {@code GROUND} profile 后改变观测结果。{@link #parse(String)} 仅保留给历史兼容接口，
     * 它按 {@code activePayloadType} 读取当前 profile。两个入口均为严格解析，
     * 标准载荷缺少视场半角时报错指引用户重新保存配置。</p>
     *
     * @param payloadJson 数据库中保存的全部载荷 profile
     * @param payloadType 本次计算需要的载荷类型
     * @return 完成单位与范围校验的不可变载荷约束
     */
    public PayloadConstraint parseProfile(String payloadJson, PayloadType payloadType) {
        if (payloadType == null) {
            throw new IllegalArgumentException("载荷类型不能为空");
        }
        PayloadDefinition definition = readProfiles(payloadJson).getDefinition(payloadType);
        if (definition == null) {
            throw new IllegalArgumentException("我方卫星缺少 " + payloadType.name() + " 载荷参数");
        }
        return parseDefinition(definition);
    }

    /**
     * 回显专用宽松解析：与严格解析执行相同的字段单位换算，仅视场半角缺失或无效时不报错
     * （约束内以 180 度占位，不参与回显数值）。供配置回显读取历史标准 profile，
     * 避免用户“先查看旧值再补字段”被必填校验阻断；回显不产生任何计算结果，
     * 缺失的视场半角由前端编辑器显示为空并要求补填后方可保存。
     *
     * @param definition 单个持久化载荷定义
     * @return 完成除视场半角外全部校验的不可变载荷约束
     */
    public PayloadConstraint parseLenient(PayloadDefinition definition) {
        if (definition == null) {
            throw new IllegalArgumentException("我方卫星缺少载荷参数");
        }
        return parseDefinition(definition, false);
    }

    /** 将已定位的单个 profile 转换为标准约束或历史对地锥角兼容约束；默认要求视场半角必填。 */
    private PayloadConstraint parseDefinition(PayloadDefinition definition) {
        return parseDefinition(definition, true);
    }

    /**
     * 将已定位的单个 profile 转换为标准约束或历史对地锥角兼容约束。
     *
     * @param requireFov true 为保存/计算路径，视场半角必填；false 为回显路径，缺失时以 180 度占位
     */
    private PayloadConstraint parseDefinition(PayloadDefinition definition, boolean requireFov) {
        if ("GROUND".equalsIgnoreCase(definition.getPayloadType())) {
            if (definition.getDistance() != null) {
                return parseStandardFormat(PayloadType.GROUND, definition, requireFov);
            }
            return PayloadConstraint.legacyGroundCone(valueOrZero(definition.getSensorFullConeAngleDeg()),
                    valueOrZero(definition.getMaxDetectRangeKm()), valueOrZero(definition.getSunExclusionAngleDeg()));
        }
        if ("SPACE".equalsIgnoreCase(definition.getPayloadType())) {
            return parseStandardFormat(PayloadType.SPACE, definition, requireFov);
        }
        throw new IllegalArgumentException("载荷类型仅支持 GROUND 或 SPACE");
    }

    /**
     * 解析标准载荷定义，距离、方位和俯仰均以 [最小, 最大] 二元数组表示。
     * 图纸中的 {@code angleRate=0/-1} 表示不限制跟踪角速度，
     * {@code startupAngleRate=-1} 表示禁用启动角速度。领域层只接收已归一的有效值，
     * 但持久化定义保留原始标记，以便配置界面与 WinTool 参数逐项一致地回显。
     * 视场半角按 {@code requireFov} 区分严格必填与回显占位。
     */
    private PayloadConstraint parseStandardFormat(PayloadType payloadType, PayloadDefinition definition,
                                                  boolean requireFov) {
        double[] distance = distanceInMetres(definition);
        double angleRate = normalizeAngleRate(payloadType, definition.getAngleRate());
        Double startupAngleRate = normalizeStartupAngleRate(definition.getStartupAngleRate());
        PayloadPointingMode mode = resolvePointingMode(payloadType, definition);
        Double fovHalfAngle = null;
        Double azimuthMin = null, azimuthMax = null, elevationMin = null, elevationMax = null;
        if (mode == PayloadPointingMode.FOV_CONE) {
            // 新模式必须提供视场锥半角；旧标准对地若有圆锥半角则沿用，无该键时给出重新保存指引。
            fovHalfAngle = definition.getFovHalfAngleDeg() == null
                    ? requiredFovForMode() : requireFovHalfAngle(definition.getFovHalfAngleDeg());
        } else {
            // 姿态范围模式只校验并使用方位/俯仰窗口；旧标准中遗留的视场半角不生效。
            double[] azimuth = definition.getAzimuth() == null ? null : requireRange(definition.getAzimuth(), "方位角范围");
            double[] elevation = definition.getElevation() == null ? null : requireRange(definition.getElevation(), "俯仰角范围");
            if (azimuth != null) { azimuthMin = azimuth[0]; azimuthMax = azimuth[1]; }
            if (elevation != null) { elevationMin = elevation[0]; elevationMax = elevation[1]; }
        }
        double sun = valueOrZero(definition.getSunAvoidHalfAngle());
        if (payloadType == PayloadType.GROUND) {
            return PayloadConstraint.ground(distance[0], distance[1], azimuthMin, azimuthMax,
                    elevationMin, elevationMax, angleRate, sun, startupAngleRate, fovHalfAngle, mode);
        }
        return PayloadConstraint.space(distance[0], distance[1], azimuthMin, azimuthMax,
                elevationMin, elevationMax, angleRate, sun, startupAngleRate, fovHalfAngle, mode);
    }

    /** 新保存/请求必须显式给出指向约束模式，历史标准记录缺省时按原口径转换。 */
    private PayloadPointingMode resolvePointingMode(PayloadType payloadType, PayloadDefinition definition) {
        String raw = definition.getPointingMode();
        if (raw == null || raw.trim().isEmpty()) {
            // 改造前的标准 profile 没有模式键，统一沿用其原口径：方位/俯仰姿态范围；旧对地圆锥仍在 legacyGroundCone。
            return PayloadPointingMode.ATTITUDE_WINDOW;
        }
        try {
            return PayloadPointingMode.valueOf(raw.trim().toUpperCase(java.util.Locale.ROOT));
        } catch (IllegalArgumentException exception) {
            throw new IllegalArgumentException("指向约束模式仅支持 FOV_CONE 或 ATTITUDE_WINDOW");
        }
    }

    private Double requiredFovForMode() {
        throw new IllegalArgumentException("视场锥模式缺少视场锥半角，请重新保存配置");
    }

    /**
     * 回显路径的视场半角取值：缺失时以 180 度（全空间）占位，保证约束可构建且视场判定不生效；
     * 已有数值原样返回，其合法性在保存时已校验。
     */
    private double lenientFovHalfAngle(Double fovHalfAngleDeg) {
        return fovHalfAngleDeg == null ? 180.0 : fovHalfAngleDeg;
    }

    /**
     * 保存/计算路径的视场半角校验。历史标准 profile 缺少该键时抛出方案约定的
     * 指引文案（提示重新保存配置），而不是通用的“必须为有效数值”；
     * 已提供数值时交给领域校验（有限且 0 < 半角 ≤ 180）。
     */
    private double requireFovHalfAngleForHistory(Double fovHalfAngleDeg) {
        if (fovHalfAngleDeg == null) {
            throw new IllegalArgumentException("载荷缺少视场半角，请重新保存配置");
        }
        return requireFovHalfAngle(fovHalfAngleDeg);
    }

    /**
     * 读取数据库中保存的载荷定义。空配置返回空值，使调用方可以区分“未配置”和“配置格式错误”。
     *
     * @param payloadJson 数据库中保存的载荷参数 JSON
     * @return 反序列化后的载荷定义；未配置时返回 null
     */
    public PayloadDefinition readDefinition(String payloadJson) {
        return readProfiles(payloadJson).getActiveDefinition();
    }

    /**
     * 读取卫星的全部载荷配置。旧版单一 JSON 会被视为只包含一个活动配置，
     * 因而无需一次性搬空历史数据；新保存格式才使用 {@code payloadProfiles} 容器。
     */
    public PayloadProfiles readProfiles(String payloadJson) {
        if (payloadJson == null || payloadJson.trim().isEmpty()) {
            return PayloadProfiles.empty();
        }
        try {
            JsonNode payloadNode = objectMapper.readTree(payloadJson);
            JsonNode normalizedPayload = payloadNode.isTextual() ? objectMapper.readTree(payloadNode.asText()) : payloadNode;
            JsonNode profilesNode = normalizedPayload.get("payloadProfiles");
            if (profilesNode != null && profilesNode.isObject()) {
                Map<String, PayloadDefinition> profiles = new LinkedHashMap<String, PayloadDefinition>();
                java.util.Iterator<Map.Entry<String, JsonNode>> fields = profilesNode.fields();
                while (fields.hasNext()) {
                    Map.Entry<String, JsonNode> field = fields.next();
                    profiles.put(field.getKey().toUpperCase(), objectMapper.treeToValue(field.getValue(), PayloadDefinition.class));
                }
                String activeType = normalizedPayload.path("activePayloadType").asText(null);
                return new PayloadProfiles(activeType, profiles);
            }
            PayloadDefinition legacyDefinition = objectMapper.treeToValue(normalizedPayload, PayloadDefinition.class);
            if (legacyDefinition.getPayloadType() == null) {
                throw new IllegalArgumentException("载荷 JSON 缺少 payloadType");
            }
            Map<String, PayloadDefinition> profiles = new LinkedHashMap<String, PayloadDefinition>();
            profiles.put(legacyDefinition.getPayloadType().toUpperCase(), legacyDefinition);
            return new PayloadProfiles(legacyDefinition.getPayloadType(), profiles);
        } catch (java.io.IOException exception) {
            throw new IllegalArgumentException("载荷 JSON 格式无效", exception);
        }
    }

    /**
     * 将一次保存的活动载荷合并进全部配置并持久化。切换类型只会替换同类型配置，
     * 已保存的另一类载荷保持不变；{@code PAYLOAD_JSON_} 同时记录当前参与规划的活动类型。
     */
    public String replaceActiveProfile(String existingPayloadJson, PayloadDefinition replacement) {
        PayloadProfiles existing = readProfiles(existingPayloadJson);
        Map<String, PayloadDefinition> profiles = new LinkedHashMap<String, PayloadDefinition>(existing.getProfiles());
        String activeType = replacement.getPayloadType().toUpperCase();
        profiles.put(activeType, replacement);
        try {
            com.fasterxml.jackson.databind.node.ObjectNode root = objectMapper.createObjectNode();
            root.put("activePayloadType", activeType);
            root.set("payloadProfiles", objectMapper.valueToTree(profiles));
            return objectMapper.writeValueAsString(root);
        } catch (java.io.IOException exception) {
            throw new IllegalStateException("载荷参数序列化失败", exception);
        }
    }

    /**
     * 构建对空观测载荷的标准持久化 JSON。目标阳照条件属于单次观测规划参数，因此不写入长期配置。
     *
     * @param minDistanceM 最近探测距离（米）
     * @param maxDistanceM 最远探测距离（米）
     * @param azimuthMinDeg LVLH 方位角下限（度）
     * @param azimuthMaxDeg LVLH 方位角上限（度）
     * @param elevationMinDeg LVLH 俯仰角下限（度）
     * @param elevationMaxDeg LVLH 俯仰角上限（度）
     * @param angleRateDegPerSec 跟踪角速度上限（度/秒）
     * @param sunAvoidHalfAngleDeg 太阳回避半角（度）
     * @param startupAngleRateDegPerSec 启动角速度元数据（度/秒）；当前仅保存和回显，可空表示禁用
     * @param fovHalfAngleDeg 天底轴视场半角（度），必填，0 < 半角 ≤ 180
     * @return 可直接保存到卫星表 PAYLOAD_JSON_ 字段的 JSON
     */
    public String createSpacePayloadJson(Double minDistanceM,
                                         Double maxDistanceM,
                                         Double azimuthMinDeg,
                                         Double azimuthMaxDeg,
                                         Double elevationMinDeg,
                                         Double elevationMaxDeg,
                                         Double angleRateDegPerSec,
                                         Double sunAvoidHalfAngleDeg,
                                         Double startupAngleRateDegPerSec,
                                         Double fovHalfAngleDeg,
                                         PayloadPointingMode pointingMode) {
        return createStandardPayloadJson(PayloadType.SPACE, minDistanceM, maxDistanceM,
                azimuthMinDeg, azimuthMaxDeg, elevationMinDeg, elevationMaxDeg,
                angleRateDegPerSec, sunAvoidHalfAngleDeg, startupAngleRateDegPerSec, fovHalfAngleDeg, pointingMode);
    }

    public String createGroundPayloadJson(Double minDistanceM,
                                          Double maxDistanceM,
                                          Double azimuthMinDeg,
                                          Double azimuthMaxDeg,
                                          Double elevationMinDeg,
                                          Double elevationMaxDeg,
                                          Double angleRateDegPerSec,
                                          Double sunAvoidHalfAngleDeg,
                                          Double startupAngleRateDegPerSec,
                                          Double fovHalfAngleDeg,
                                          PayloadPointingMode pointingMode) {
        return createStandardPayloadJson(PayloadType.GROUND, minDistanceM, maxDistanceM,
                azimuthMinDeg, azimuthMaxDeg, elevationMinDeg, elevationMaxDeg,
                angleRateDegPerSec, sunAvoidHalfAngleDeg, startupAngleRateDegPerSec, fovHalfAngleDeg, pointingMode);
    }

    /** 兼容旧调用：按原标准仅建立方位/俯仰姿态窗口，忽略已废弃的视场半角。 */
    @Deprecated
    public String createSpacePayloadJson(Double minDistanceM, Double maxDistanceM, Double azimuthMinDeg,
            Double azimuthMaxDeg, Double elevationMinDeg, Double elevationMaxDeg, Double angleRateDegPerSec,
            Double sunAvoidHalfAngleDeg, Double startupAngleRateDegPerSec, Double fovHalfAngleDeg) {
        return createSpacePayloadJson(minDistanceM, maxDistanceM, azimuthMinDeg, azimuthMaxDeg, elevationMinDeg,
                elevationMaxDeg, angleRateDegPerSec, sunAvoidHalfAngleDeg, startupAngleRateDegPerSec, null,
                PayloadPointingMode.ATTITUDE_WINDOW);
    }

    @Deprecated
    public String createGroundPayloadJson(Double minDistanceM, Double maxDistanceM, Double azimuthMinDeg,
            Double azimuthMaxDeg, Double elevationMinDeg, Double elevationMaxDeg, Double angleRateDegPerSec,
            Double sunAvoidHalfAngleDeg, Double startupAngleRateDegPerSec, Double fovHalfAngleDeg) {
        return createGroundPayloadJson(minDistanceM, maxDistanceM, azimuthMinDeg, azimuthMaxDeg, elevationMinDeg,
                elevationMaxDeg, angleRateDegPerSec, sunAvoidHalfAngleDeg, startupAngleRateDegPerSec, null,
                PayloadPointingMode.ATTITUDE_WINDOW);
    }

    private String createStandardPayloadJson(PayloadType payloadType,
                                             Double minDistanceM,
                                             Double maxDistanceM,
                                             Double azimuthMinDeg,
                                             Double azimuthMaxDeg,
                                             Double elevationMinDeg,
                                             Double elevationMaxDeg,
                                             Double angleRateDegPerSec,
                                             Double sunAvoidHalfAngleDeg,
                                             Double startupAngleRateDegPerSec,
                                             Double fovHalfAngleDeg,
                                             PayloadPointingMode pointingMode) {
        StandardPayloads.create(payloadType, minDistanceM, maxDistanceM,
                azimuthMinDeg, azimuthMaxDeg, elevationMinDeg, elevationMaxDeg,
                angleRateDegPerSec, sunAvoidHalfAngleDeg, startupAngleRateDegPerSec, fovHalfAngleDeg, pointingMode);
        double minRange = minDistanceM;
        double maxRange = maxDistanceM;
        double[] azimuth = pointingMode == PayloadPointingMode.ATTITUDE_WINDOW && azimuthMinDeg != null
                ? new double[]{azimuthMinDeg, azimuthMaxDeg} : null;
        double[] elevation = pointingMode == PayloadPointingMode.ATTITUDE_WINDOW && elevationMinDeg != null
                ? new double[]{elevationMinDeg, elevationMaxDeg} : null;
        double rawAngleRate = angleRateDegPerSec;
        double sunAvoidHalfAngle = sunAvoidHalfAngleDeg;
        Double rawStartupAngleRate = startupAngleRateDegPerSec;
        Double rawFovHalfAngle = pointingMode == PayloadPointingMode.FOV_CONE ? fovHalfAngleDeg : null;

        PayloadDefinition definition = new PayloadDefinition();
        definition.setPayloadType(payloadType.name());
        definition.setPointingMode(pointingMode.name());
        definition.setDistance(new double[]{minRange, maxRange});
        definition.setDistanceUnit(DISTANCE_UNIT_METRES);
        definition.setAzimuth(azimuth);
        definition.setElevation(elevation);
        definition.setAngleRate(rawAngleRate);
        definition.setSunAvoidHalfAngle(sunAvoidHalfAngle);
        definition.setStartupAngleRate(rawStartupAngleRate);
        definition.setFovHalfAngleDeg(rawFovHalfAngle);
        try {
            return objectMapper.writeValueAsString(definition);
        } catch (java.io.IOException exception) {
            throw new IllegalStateException("载荷参数序列化失败", exception);
        }
    }

    /**
     * 保持旧控制器调用可用的过渡入口。新保存代码必须使用完整的标准对地字段；
     * 这个入口仅表示历史锥角格式，待所有调用方完成迁移后可删除。
     */
    @Deprecated
    public String createGroundPayloadJson(Double sensorFullConeAngleDeg,
                                          Double maxDetectRangeKm,
                                          Double sunExclusionAngleDeg) {
        double fullConeAngle = requireFinite(sensorFullConeAngleDeg, "对地载荷全锥角");
        double maxRangeKm = requireFinite(maxDetectRangeKm, "对地最远探测距离");
        double sunAvoidAngle = requireFinite(sunExclusionAngleDeg, "太阳回避半角");
        PayloadConstraint.legacyGroundCone(fullConeAngle, maxRangeKm, sunAvoidAngle);

        PayloadDefinition definition = new PayloadDefinition();
        definition.setPayloadType("GROUND");
        definition.setSensorFullConeAngleDeg(fullConeAngle);
        definition.setMaxDetectRangeKm(maxRangeKm);
        definition.setSunExclusionAngleDeg(sunAvoidAngle);
        try {
            return objectMapper.writeValueAsString(definition);
        } catch (java.io.IOException exception) {
            throw new IllegalStateException("载荷参数序列化失败", exception);
        }
    }

    /** 校验范围参数必须恰好包含最小、最大两个数值。 */
    private double[] requireRange(double[] range, String parameterName) {
        if (range == null || range.length != 2) {
            throw new IllegalArgumentException(parameterName + "必须为[最小, 最大]二元数组");
        }
        return range;
    }

    /**
     * 将持久化的标准载荷距离范围转换为领域层唯一接受的米。
     *
     * <p>V6 数据迁移会把历史无单位值从公里转换为米并写入 {@code distanceUnit=M}。
     * 此处仍保留无单位即公里的读取兼容，是为了防止应用先于迁移执行、或存在历史备份
     * 恢复后短暂运行时再次把 1,000 km 误判为 1,000 m。显式 {@code KM} 也会被规范化，
     * 但新写入绝不产生该单位。</p>
     */
    private double[] distanceInMetres(PayloadDefinition definition) {
        double[] distance = requireRange(definition.getDistance(), "探测距离范围");
        String unit = definition.getDistanceUnit();
        if (unit == null || unit.trim().isEmpty() || DISTANCE_UNIT_KILOMETRES.equalsIgnoreCase(unit)) {
            return new double[]{distance[0] * METRES_PER_KILOMETRE, distance[1] * METRES_PER_KILOMETRE};
        }
        if (DISTANCE_UNIT_METRES.equalsIgnoreCase(unit)) {
            return distance;
        }
        throw new IllegalArgumentException("标准载荷距离单位仅支持 M 或 KM");
    }

    /**
     * 卫星表 PAYLOAD_JSON_ 字段的载荷定义模型，序列化时仅输出已赋值的标准字段。
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public static class PayloadDefinition {
        private String payloadType;
        private double[] distance;
        private String distanceUnit;
        private double[] azimuth;
        private double[] elevation;
        private Double angleRate;
        private Double sunAvoidHalfAngle;
        private Double startupAngleRate;
        /** 天底轴视场半角（度）；历史 JSON 缺该键时为 null，由严格/宽松解析入口区分处理。 */
        private String pointingMode;
        private Double fovHalfAngleDeg;
        private Double sensorFullConeAngleDeg;
        private Double maxDetectRangeKm;
        private Double sunExclusionAngleDeg;

        public String getPayloadType() { return payloadType; }
        public void setPayloadType(String payloadType) { this.payloadType = payloadType; }
        public double[] getDistance() { return distance; }
        public void setDistance(double[] distance) { this.distance = distance; }
        public String getDistanceUnit() { return distanceUnit; }
        public void setDistanceUnit(String distanceUnit) { this.distanceUnit = distanceUnit; }
        public double[] getAzimuth() { return azimuth; }
        public void setAzimuth(double[] azimuth) { this.azimuth = azimuth; }
        public double[] getElevation() { return elevation; }
        public void setElevation(double[] elevation) { this.elevation = elevation; }
        public Double getAngleRate() { return angleRate; }
        public void setAngleRate(Double angleRate) { this.angleRate = angleRate; }
        public Double getSunAvoidHalfAngle() { return sunAvoidHalfAngle; }
        public void setSunAvoidHalfAngle(Double sunAvoidHalfAngle) { this.sunAvoidHalfAngle = sunAvoidHalfAngle; }
        public Double getStartupAngleRate() { return startupAngleRate; }
        public void setStartupAngleRate(Double startupAngleRate) { this.startupAngleRate = startupAngleRate; }
        public String getPointingMode() { return pointingMode; }
        public void setPointingMode(String pointingMode) { this.pointingMode = pointingMode; }
        public Double getFovHalfAngleDeg() { return fovHalfAngleDeg; }
        public void setFovHalfAngleDeg(Double fovHalfAngleDeg) { this.fovHalfAngleDeg = fovHalfAngleDeg; }
        public Double getSensorFullConeAngleDeg() { return sensorFullConeAngleDeg; }
        public void setSensorFullConeAngleDeg(Double sensorFullConeAngleDeg) { this.sensorFullConeAngleDeg = sensorFullConeAngleDeg; }
        public Double getMaxDetectRangeKm() { return maxDetectRangeKm; }
        public void setMaxDetectRangeKm(Double maxDetectRangeKm) { this.maxDetectRangeKm = maxDetectRangeKm; }
        public Double getSunExclusionAngleDeg() { return sunExclusionAngleDeg; }
        public void setSunExclusionAngleDeg(Double sunExclusionAngleDeg) { this.sunExclusionAngleDeg = sunExclusionAngleDeg; }
    }

    /**
     * 一个卫星全部已保存载荷及当前参与可见性计算的活动类型。
     * 使用不可变副本，防止控制器在读取响应时意外改写持久化配置。
     */
    public static final class PayloadProfiles {
        private final String activePayloadType;
        private final Map<String, PayloadDefinition> profiles;

        private PayloadProfiles(String activePayloadType, Map<String, PayloadDefinition> profiles) {
            this.activePayloadType = activePayloadType == null ? null : activePayloadType.toUpperCase();
            this.profiles = new LinkedHashMap<String, PayloadDefinition>(profiles);
        }

        private static PayloadProfiles empty() {
            return new PayloadProfiles(null, new LinkedHashMap<String, PayloadDefinition>());
        }

        public String getActivePayloadType() { return activePayloadType; }
        public Map<String, PayloadDefinition> getProfiles() { return new LinkedHashMap<String, PayloadDefinition>(profiles); }

        /**
         * 返回指定的已保存 profile，而不受 activePayloadType 影响。
         * 业务调用方可据此绕过 {@code activePayloadType} 显式选择所需 profile，避免配置界面的
         * 当前选中状态影响计算口径。
         */
        public PayloadDefinition getDefinition(PayloadType payloadType) {
            return payloadType == null ? null : profiles.get(payloadType.name());
        }

        /** 活动类型缺失时按首次保存的配置回退，兼容极早期的手工 JSON。 */
        public PayloadDefinition getActiveDefinition() {
            if (activePayloadType != null && profiles.containsKey(activePayloadType)) {
                return profiles.get(activePayloadType);
            }
            return profiles.isEmpty() ? null : profiles.values().iterator().next();
        }
    }
}
