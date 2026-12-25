package com.runisys.orbit.spacevisibility.api.space;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 2.5 单时刻可见性验证接口 HTTP 层用例（改动方案 B1/T36 冻结契约）。
 *
 * <p>覆盖四组断言：成功样例（三类蓝方目标混合、六条件名逐项命中、几何量口径）、400 错误
 * 矩阵（契约内全部错误文案）、红/蓝方 propMode 显式指定与缺省规则、以及输出合同（角度
 * 6 位小数、距离双精度米、条件名集）。几何控制方式：红方六根数取历元=仿真时刻、圆轨道
 * 零角距，使卫星在仿真时刻位于 TEME X 轴附近（0.4° 级 EME2000→TEME 帧差不影响近/远侧
 * 判定）；地面目标经度按测试侧复算的 GMST 公式放置到星下点附近（近侧）与对侧（远侧），
 * 该 GMST 公式与 TemeEarthFixedFrames 使用的是同一条公开标准 IAU 公式，仅用于测试侧
 * 计算目标摆放经度，不复制生产实现。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
class VisibilityCheckControllerHttpTest {

    private static final String URL = "/api/v1/space/visibility-check";
    /** 参考弹道轨迹（与弹道窗口 HTTP 用例同一份有来源参考数据，不与生产运行产物混淆）。 */
    private static final String TRAJECTORY_CSV =
            Paths.get("../test-data/reference/ballistic/trajectory-0.1s-standard.csv")
                    .toAbsolutePath().normalize().toString();
    /** 参考轨迹首点（参考历元）即发射时刻；文件覆盖 07:57:00.000 ～ 08:11:15.800。 */
    private static final String LAUNCH_TIME = "2026-07-01T07:57:00Z";
    /** 仿真时刻取轨迹原生采样点（tSec=97.0）并作为红方卫星历元，使几何可解析控制。 */
    private static final String SIM_TIME = "2026-07-01T07:58:37Z";
    /** 已有空间 TLE 用例在用的有效两行根数（蓝方卫星 TLE 默认路径）。 */
    private static final String BLUE_TLE_LINE1 = "1 25544U 98067A   24100.51782528  .00014321  00000+0  25813-3 0  9997";
    private static final String BLUE_TLE_LINE2 = "2 25544  51.6396  46.5178 0004400  75.0248  50.3079 15.50175300448688";
    /** B1/T36 冻结条件名集。 */
    private static final Set<String> CONDITION_NAMES = new HashSet<String>();

    static {
        for (String name : new String[]{"EARTH_BLOCK", "DISTANCE", "SUN_AVOIDANCE",
                "AZIMUTH_WINDOW", "ELEVATION_WINDOW", "RATE_LIMIT"}) {
            CONDITION_NAMES.add(name);
        }
    }

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper mapper;

    // ========== 成功样例：三类目标混合 + 六条件名 + 输出合同 ==========

    /**
     * 成功样例：一颗红方卫星（六根数、propMode 缺省=SIX_ELEMENTS）、六种载荷、四类蓝方目标
     * （近侧/远侧地面建筑、导弹、空间目标）。逐（载荷 × 目标）断言首个未满足条件名与几何量口径：
     * 条件链顺序、α=E+90、距离双精度米、角度 6 位小数、ω 非负、条件名集合。
     */
    @Test
    void 成功样例三类目标混合与六条件名与输出合同() throws Exception {
        ObjectNode request = mapper.createObjectNode();
        request.put("simulationTimeUtc", SIM_TIME);
        ArrayNode satellites = request.putArray("satellites");
        ObjectNode satellite = satellites.addObject();
        satellite.put("satelliteId", "SAT-A").put("name", "观测星A");
        // 圆轨道零角距：历元=仿真时刻，卫星位于 TEME X 轴附近（约 900 km 高度）。
        ObjectNode elements = satellite.putObject("elements");
        elements.put("semiMajorAxisM", 7278137.0).put("eccentricity", 0.0).put("inclinationDeg", 0.0)
                .put("raanDeg", 0.0).put("argumentOfPerigeeDeg", 0.0).put("meanAnomalyDeg", 0.0)
                .put("epochUtc", SIM_TIME);
        ArrayNode payloads = satellite.putArray("payloads");
        // 不限载荷：距离 0 不限、无姿态窗口、SPACE -1 不限速率、太阳回避关闭——近侧目标可见。
        payloads.add(payload("UNLIMITED", "SPACE", 0.0, 0.0, null, null, null, null, -1.0, 0.0));
        // 距离上限 1 米：可见几何下必被距离闭区间拒绝。
        payloads.add(payload("DIST-CAP", "SPACE", 0.0, 0.001, null, null, null, null, -1.0, 0.0));
        // 方位窗口 (90,270)：星下点附近视线方位角约 0 度（沿速度方向），必被方位窗口拒绝。
        payloads.add(payload("AZ-WINDOW", "SPACE", 0.0, 0.0, 90.0, 270.0, null, null, -1.0, 0.0));
        // 俯仰窗口 (-4,60)：星下点附近视线俯仰角约 -85 度，必被俯仰窗口拒绝。
        payloads.add(payload("EL-WINDOW", "SPACE", 0.0, 0.0, null, null, -4.0, 60.0, -1.0, 0.0));
        // 速率上限 1e-6 度/秒：LEO 对地视线角速度约 0.4 度/秒，必被速率拒绝。
        payloads.add(payload("RATE-CAP", "SPACE", 0.0, 0.0, null, null, null, null, 0.000001, 0.0));
        // 太阳回避半角 180 度：只要观测星不在本影即必然拒绝（θ≤180 恒成立）。
        payloads.add(payload("SUN-180", "SPACE", 0.0, 0.0, null, null, null, null, -1.0, 180.0));
        ArrayNode targets = request.putArray("targets");
        // 近侧地面建筑：摆放于星下点附近（东偏 2 度），视线不被地球遮挡。
        targets.add(groundTarget("G-NEAR", "近侧建筑", gmstOffsetDeg(2.0), 0.0));
        // 远侧地面建筑：摆放于地球对侧，视线穿透地球，条件①即拒绝。
        targets.add(groundTarget("G-FAR", "远侧建筑", gmstOffsetDeg(182.0), 0.0));
        // 导弹目标：与弹道窗口接口同机制的已上传引用（服务器参考轨迹路径）+ 发射时间。
        ObjectNode missile = targets.addObject();
        missile.put("targetId", "M-1").put("name", "弹道导弹").put("type", "MISSILE")
                .put("trajectoryPath", TRAJECTORY_CSV).put("launchTimeUtc", LAUNCH_TIME);
        // 空间目标：propMode 缺省=TLE，传 TLE 两行根数。
        ObjectNode blueSat = targets.addObject();
        blueSat.put("targetId", "S-1").put("name", "空间目标").put("type", "SATELLITE");
        blueSat.putObject("tle").put("line1", BLUE_TLE_LINE1).put("line2", BLUE_TLE_LINE2);

        JsonNode response = postJson(request);
        assertEquals(SIM_TIME, response.path("simulationTimeUtc").asText());
        JsonNode results = response.path("results");
        assertEquals(24, results.size(), "行数=卫星×载荷×目标=1×6×4");
        Map<String, JsonNode> byKey = new LinkedHashMap<String, JsonNode>();
        for (JsonNode row : results) {
            byKey.put(row.path("payloadId").asText() + "|" + row.path("targetId").asText(), row);
            // 输出合同逐行检查：身份字段、目标类型、几何量类型与条件名集合。
            assertEquals("SAT-A", row.path("satelliteId").asText());
            assertEquals("观测星A", row.path("satelliteName").asText());
            assertEquals("SPACE", row.path("payloadType").asText());
            assertTrue(row.path("targetType").asText().matches("SATELLITE|MISSILE|GROUND"),
                    row.path("targetType").asText());
            assertTrue(row.path("distanceM").isNumber(), "距离为双精度米数值");
            assertTrue(row.path("lineOfSightRateDegPerSec").isNumber());
            String condition = row.path("firstFailedCondition").isNull()
                    ? null : row.path("firstFailedCondition").asText();
            boolean visible = row.path("visible").asBoolean();
            if (visible) {
                assertEquals(null, condition, "可见行不得带条件名");
            } else {
                assertNotNull(condition, "不可见行必须给出首个未满足条件名");
                assertTrue(CONDITION_NAMES.contains(condition), "条件名须在冻结集合内：" + condition);
            }
            assertAnglePrecision(row, "azimuthDeg");
            assertAnglePrecision(row, "elevationDeg");
            assertAnglePrecision(row, "alphaDeg");
            assertAnglePrecision(row, "sunAvoidanceAngleDeg");
            // α = 90°+E 在 6 位小数口径下逐行成立（加整数不改变舍入结果）。
            if (!row.path("elevationDeg").isNull()) {
                assertEquals(row.path("elevationDeg").asDouble() + 90.0,
                        row.path("alphaDeg").asDouble(), 1e-9, "α=90°+俯仰");
            } else {
                assertTrue(row.path("alphaDeg").isNull(), "俯仰缺失时 α 同步缺失");
            }
            assertTrue(row.path("lineOfSightRateDegPerSec").asDouble() >= 0.0, "矢量法 ω 恒非负");
        }
        // 条件名逐项断言（近侧建筑为参考几何，远侧建筑验证地球遮挡优先于其余条件）。
        assertCondition(byKey, "UNLIMITED|G-NEAR", true, null);
        assertCondition(byKey, "UNLIMITED|G-FAR", false, "EARTH_BLOCK");
        assertCondition(byKey, "SUN-180|G-FAR", false, "EARTH_BLOCK", "链序：遮挡先于太阳回避");
        assertCondition(byKey, "DIST-CAP|G-NEAR", false, "DISTANCE");
        assertCondition(byKey, "AZ-WINDOW|G-NEAR", false, "AZIMUTH_WINDOW");
        assertCondition(byKey, "EL-WINDOW|G-NEAR", false, "ELEVATION_WINDOW");
        assertCondition(byKey, "RATE-CAP|G-NEAR", false, "RATE_LIMIT");
        assertCondition(byKey, "SUN-180|G-NEAR", false, "SUN_AVOIDANCE");
        // 导弹与空间目标行：几何量齐全（视线有效），d>0；判定不预设（依真实几何）。
        JsonNode missileRow = byKey.get("UNLIMITED|M-1");
        assertEquals("MISSILE", missileRow.path("targetType").asText());
        assertTrue(missileRow.path("distanceM").asDouble() > 0.0);
        assertTrue(!missileRow.path("azimuthDeg").isNull() && !missileRow.path("elevationDeg").isNull(),
                "导弹行视线有效时姿态角齐全");
        JsonNode blueRow = byKey.get("UNLIMITED|S-1");
        assertEquals("SATELLITE", blueRow.path("targetType").asText());
        assertTrue(blueRow.path("distanceM").asDouble() > 0.0);
    }

    // ========== 红/蓝方 propMode 规则断言 ==========

    /**
     * propMode 显式指定与缺省规则（文档 2.5 注）：红方缺省 SIX_ELEMENTS、传 TLE 才用 TLE；
     * 蓝方缺省 TLE、传六根数才用六根数。用"非法六根数 + 有效 TLE"的组合区分实际使用的模型：
     * 六根数路径必然 400，TLE 路径必然 200。
     */
    @Test
    void propMode显式指定与缺省规则红蓝两侧() throws Exception {
        // 红方缺省：只传 TLE 不传 propMode → 按 SIX_ELEMENTS 处理 → 缺六根数即 400。
        ObjectNode request = baseRequest();
        ObjectNode redTleOnly = request.putArray("satellites").addObject().put("satelliteId", "SAT-A");
        redTleOnly.putObject("tle").put("line1", BLUE_TLE_LINE1).put("line2", BLUE_TLE_LINE2);
        request.putArray("targets").addAll(emptyTargets());
        postExpect400(request, "红方卫星 SAT-A：propMode=SIX_ELEMENTS 须提供六根数 elements 与历元 epochUtc");
        // 红方缺省：六根数非法（半长轴 -1）+ 有效 TLE 都传、不传 propMode → 六根数路径 400。
        request = baseRequest();
        ObjectNode red = validRedSatellite();
        ObjectNode badElements = red.putObject("elements");
        badElements.put("semiMajorAxisM", -1.0).put("eccentricity", 0.0).put("inclinationDeg", 0.0)
                .put("raanDeg", 0.0).put("argumentOfPerigeeDeg", 0.0).put("meanAnomalyDeg", 0.0)
                .put("epochUtc", SIM_TIME);
        red.putObject("tle").put("line1", BLUE_TLE_LINE1).put("line2", BLUE_TLE_LINE2);
        request.putArray("satellites").add(red);
        request.putArray("targets").addAll(emptyTargets());
        postExpect400(request, "六根数轨道或RK4积分步长无效");
        // 红方显式 propMode=TLE：同一非法六根数被忽略，TLE 路径 200。
        red.put("propMode", "TLE");
        assertEquals(200, postStatus(request));
        // 红方显式 propMode=TLE 但缺 TLE 两行 → 400。
        request = baseRequest();
        request.putArray("satellites").addObject().put("satelliteId", "SAT-A").put("propMode", "TLE");
        request.putArray("targets").addAll(emptyTargets());
        postExpect400(request, "红方卫星 SAT-A：propMode=TLE 须提供两行根数 tle.line1/line2");
        // 红方未知 propMode → 400。
        request = baseRequest();
        ObjectNode redBadMode = validRedSatellite().put("propMode", "SGP4");
        redBadMode.putObject("tle").put("line1", BLUE_TLE_LINE1).put("line2", BLUE_TLE_LINE2);
        request.putArray("satellites").add(redBadMode);
        request.putArray("targets").addAll(emptyTargets());
        postExpect400(request, "propMode 仅支持 SIX_ELEMENTS 或 TLE");

        // 蓝方缺省：只传六根数不传 propMode → 按 TLE 处理 → 缺两行根数即 400。
        request = baseRequest();
        request.putArray("satellites").add(validRedSatellite());
        request.putArray("targets").addObject().put("targetId", "S-1").put("type", "SATELLITE")
                .putObject("elements").put("semiMajorAxisM", 7278137.0).put("eccentricity", 0.0)
                .put("inclinationDeg", 0.0).put("raanDeg", 0.0).put("argumentOfPerigeeDeg", 0.0)
                .put("meanAnomalyDeg", 0.0).put("epochUtc", SIM_TIME);
        postExpect400(request, "蓝方目标 S-1：propMode=TLE 须提供两行根数 tle.line1/line2");
        // 蓝方缺省：非法六根数 + 有效 TLE 都传、不传 propMode → TLE 路径 200（六根数被忽略）。
        request = baseRequest();
        request.putArray("satellites").add(validRedSatellite());
        ObjectNode blueBoth = request.putArray("targets").addObject().put("targetId", "S-1")
                .put("type", "SATELLITE");
        blueBoth.putObject("elements").put("semiMajorAxisM", -1.0);
        blueBoth.putObject("tle").put("line1", BLUE_TLE_LINE1).put("line2", BLUE_TLE_LINE2);
        assertEquals(200, postStatus(request));
        // 蓝方显式 propMode=SIX_ELEMENTS：有效六根数路径 200（TLE 缺失不再要求）。
        blueBoth.putObject("elements").put("semiMajorAxisM", 7278137.0).put("eccentricity", 0.0)
                .put("inclinationDeg", 0.0).put("raanDeg", 0.0).put("argumentOfPerigeeDeg", 0.0)
                .put("meanAnomalyDeg", 0.0).put("epochUtc", SIM_TIME);
        blueBoth.put("propMode", "SIX_ELEMENTS");
        assertEquals(200, postStatus(request));
        // 蓝方显式 propMode=SIX_ELEMENTS 但缺六根数 → 400。
        request = baseRequest();
        request.putArray("satellites").add(validRedSatellite());
        ObjectNode blueNoElements = request.putArray("targets").addObject().put("targetId", "S-1")
                .put("type", "SATELLITE").put("propMode", "SIX_ELEMENTS");
        blueNoElements.putObject("tle").put("line1", BLUE_TLE_LINE1).put("line2", BLUE_TLE_LINE2);
        postExpect400(request, "蓝方目标 S-1：propMode=SIX_ELEMENTS 须提供六根数 elements 与历元 epochUtc");
        // 蓝方显式 propMode=TLE + 缺两行根数 → 400（与缺省同文案，仅标记显式）。
        request = baseRequest();
        request.putArray("satellites").add(validRedSatellite());
        request.putArray("targets").addObject().put("targetId", "S-1").put("type", "SATELLITE")
                .put("propMode", "TLE");
        postExpect400(request, "蓝方目标 S-1：propMode=TLE 须提供两行根数 tle.line1/line2");
    }

    // ========== 400 错误矩阵 ==========

    /** 请求契约内全部 400 分支：顶层、身份、目标类型、导弹文件、地面坐标与载荷。 */
    @Test
    void 错误矩阵参数非法返回400与中文文案() throws Exception {
        // 顶层字段：两侧数组都为空。
        ObjectNode emptySides = baseRequest();
        emptySides.putArray("satellites");
        emptySides.putArray("targets");
        postExpect400(emptySides, "satellites 和 targets 均须至少包含一个对象");
        // 仿真时刻缺失。
        ObjectNode noTime = baseRequest();
        noTime.putArray("satellites").add(validRedSatellite());
        noTime.putArray("targets").addAll(emptyTargets());
        noTime.remove("simulationTimeUtc");
        postExpect400(noTime, "请填写有效的 UTC 仿真时刻");
        // 红方身份：空白与重复。
        ObjectNode blankId = baseRequest();
        blankId.putArray("satellites").add(validRedSatellite().put("satelliteId", "  "));
        blankId.putArray("targets").addAll(emptyTargets());
        postExpect400(blankId, "观测卫星须提供 satelliteId");
        ObjectNode duplicate = baseRequest();
        duplicate.putArray("satellites").add(validRedSatellite()).add(validRedSatellite());
        duplicate.putArray("targets").addAll(emptyTargets());
        postExpect400(duplicate, "同一次请求内身份不得重复：SAT-A");
        // 蓝方身份与类型。
        ObjectNode noTargetId = baseRequest();
        noTargetId.putArray("satellites").add(validRedSatellite());
        noTargetId.putArray("targets").addObject().put("type", "GROUND")
                .put("longitudeDeg", 0.0).put("latitudeDeg", 0.0).put("heightM", 0.0);
        postExpect400(noTargetId, "蓝方目标须提供 targetId");
        ObjectNode badType = baseRequest();
        badType.putArray("satellites").add(validRedSatellite());
        badType.putArray("targets").addObject().put("targetId", "X").put("type", "SHIP");
        postExpect400(badType, "蓝方目标类型仅支持 SATELLITE、MISSILE 或 GROUND");
        ObjectNode duplicateTarget = baseRequest();
        duplicateTarget.putArray("satellites").add(validRedSatellite());
        duplicateTarget.putArray("targets").add(groundTarget("G", "甲", 10.0, 0.0))
                .add(groundTarget("G", "乙", 20.0, 0.0));
        postExpect400(duplicateTarget, "同一次请求内身份不得重复：G");
        // 导弹目标字段。
        ObjectNode noPath = baseRequest();
        noPath.putArray("satellites").add(validRedSatellite());
        noPath.putArray("targets").addObject().put("targetId", "M").put("type", "MISSILE")
                .put("launchTimeUtc", LAUNCH_TIME);
        postExpect400(noPath, "导弹目标 M：须提供轨迹文件位置 trajectoryPath");
        ObjectNode noLaunch = baseRequest();
        noLaunch.putArray("satellites").add(validRedSatellite());
        noLaunch.putArray("targets").addObject().put("targetId", "M").put("type", "MISSILE")
                .put("trajectoryPath", TRAJECTORY_CSV);
        postExpect400(noLaunch, "导弹目标 M：须提供发射时间 launchTimeUtc");
        ObjectNode badPath = baseRequest();
        badPath.putArray("satellites").add(validRedSatellite());
        badPath.putArray("targets").addObject().put("targetId", "M").put("type", "MISSILE")
                .put("trajectoryPath", "definitely-missing-trajectory.csv").put("launchTimeUtc", LAUNCH_TIME);
        postExpect400(badPath, "弹道轨迹文件不可读");
        ObjectNode outOfCoverage = baseRequest();
        outOfCoverage.putArray("satellites").add(validRedSatellite());
        outOfCoverage.putArray("targets").addObject().put("targetId", "M").put("type", "MISSILE")
                .put("trajectoryPath", TRAJECTORY_CSV)
                .put("launchTimeUtc", "2026-07-01T06:00:00Z");
        postExpect400(outOfCoverage, "仿真时刻不在弹道轨迹时间覆盖范围内");
        // 地面目标字段。
        ObjectNode noLat = baseRequest();
        noLat.putArray("satellites").add(validRedSatellite());
        noLat.putArray("targets").addObject().put("targetId", "G").put("type", "GROUND")
                .put("longitudeDeg", 10.0).put("heightM", 0.0);
        postExpect400(noLat, "经度/纬度/高程须为有效数值");
        ObjectNode badLat = baseRequest();
        badLat.putArray("satellites").add(validRedSatellite());
        badLat.putArray("targets").add(groundTarget("G", "地面", 10.0, 95.0));
        postExpect400(badLat, "纬度须在 -90 到 90 度之间");
        // 载荷校验沿用既有文案。
        ObjectNode badPayloadType = baseRequest();
        ObjectNode redBadPayload = validRedSatellite();
        redBadPayload.putArray("payloads").addObject().put("payloadId", "P").put("payloadType", "IR");
        badPayloadType.putArray("satellites").add(redBadPayload);
        badPayloadType.putArray("targets").addAll(emptyTargets());
        postExpect400(badPayloadType, "载荷类型仅支持 SPACE 或 GROUND");
        // 请求体绑定错误：非 JSON 与非 ISO 时间都由本控制器转为 400。
        expectRaw400("{not-json", "请求须为有效 JSON，仿真时刻须为 ISO UTC 时间");
        String raw = "{\"simulationTimeUtc\":\"2026/07/01 08:00:00\",\"satellites\":[],\"targets\":[]}";
        expectRaw400(raw, "请求须为有效 JSON，仿真时刻须为 ISO UTC 时间");
    }

    // ========== 辅助 ==========

    /** 发送 JSON 请求并返回响应 JSON。 */
    private JsonNode postJson(ObjectNode body) throws Exception {
        MvcResult result = mockMvc.perform(post(URL).contentType("application/json")
                        .content(body.toString()))
                .andReturn();
        assertEquals(200, result.getResponse().getStatus(),
                "期望 200：" + result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        return mapper.readTree(result.getResponse().getContentAsByteArray());
    }

    /** 发送请求并断言 400 与错误文案（子串匹配，文案演进时保留关键短语）。 */
    private void postExpect400(ObjectNode body, String expectedFragment) throws Exception {
        MvcResult result = mockMvc.perform(post(URL).contentType("application/json")
                        .content(body.toString()))
                .andReturn();
        assertEquals(400, result.getResponse().getStatus(),
                "期望 400：" + result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        JsonNode error = mapper.readTree(result.getResponse().getContentAsByteArray());
        assertEquals("INVALID_ARGUMENT", error.path("code").asText());
        assertTrue(error.path("error").asText().contains(expectedFragment),
                "错误文案须包含「" + expectedFragment + "」：" + error.path("error").asText());
    }

    /** 发送请求并仅返回状态码（供 propMode 规则的 200/400 对照断言）。 */
    private int postStatus(ObjectNode body) throws Exception {
        return mockMvc.perform(post(URL).contentType("application/json")
                        .content(body.toString()))
                .andReturn()
                .getResponse()
                .getStatus();
    }

    /** 发送原始字符串体并断言 400 与绑定错误文案。 */
    private void expectRaw400(String rawBody, String expectedFragment) throws Exception {
        MvcResult result = mockMvc.perform(post(URL).contentType("application/json").content(rawBody))
                .andReturn();
        assertEquals(400, result.getResponse().getStatus(),
                "期望 400：" + result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        JsonNode error = mapper.readTree(result.getResponse().getContentAsByteArray());
        assertTrue(error.path("error").asText().contains(expectedFragment),
                "错误文案须包含「" + expectedFragment + "」：" + error.path("error").asText());
    }

    /** 断言行判定与条件名（可带注释）。 */
    private void assertCondition(Map<String, JsonNode> byKey, String key, boolean expectedVisible,
                                 String expectedCondition, String... note) {
        JsonNode row = byKey.get(key);
        assertNotNull(row, "缺少行 " + key);
        assertEquals(expectedVisible, row.path("visible").asBoolean(), key + (note.length > 0 ? note[0] : ""));
        if (expectedCondition == null) {
            assertTrue(row.path("firstFailedCondition").isNull(), key);
        } else {
            assertEquals(expectedCondition, row.path("firstFailedCondition").asText(), key);
        }
    }

    /** 断言角度字段为数值且不超过 6 位小数（B1 精度契约）。 */
    private void assertAnglePrecision(JsonNode row, String field) {
        assertTrue(row.path(field).isNumber() || row.path(field).isNull(), field);
        if (row.path(field).isNumber()) {
            String text = row.path(field).asText();
            int dot = text.indexOf('.');
            assertTrue(dot < 0 || text.length() - dot - 1 <= 6, field + " 须为 6 位小数：" + text);
        }
    }

    /** 顶层请求骨架（仿真时刻固定）。 */
    private ObjectNode baseRequest() {
        ObjectNode request = mapper.createObjectNode();
        request.put("simulationTimeUtc", SIM_TIME);
        return request;
    }

    /** 空目标数组占位（红方校验失败在目标校验之前触发即可）。 */
    private ArrayNode emptyTargets() {
        ArrayNode targets = mapper.createArrayNode();
        targets.addObject().put("targetId", "G").put("type", "GROUND")
                .put("longitudeDeg", 0.0).put("latitudeDeg", 0.0).put("heightM", 0.0);
        return targets;
    }

    /** 可通过校验的最小红方卫星（六根数 + 不限载荷）。 */
    private ObjectNode validRedSatellite() {
        ObjectNode satellite = mapper.createObjectNode();
        satellite.put("satelliteId", "SAT-A");
        satellite.putObject("elements").put("semiMajorAxisM", 7278137.0).put("eccentricity", 0.0)
                .put("inclinationDeg", 0.0).put("raanDeg", 0.0).put("argumentOfPerigeeDeg", 0.0)
                .put("meanAnomalyDeg", 0.0).put("epochUtc", SIM_TIME);
        return satellite;
    }

    /** 标准载荷条目（公里距离 + 度窗口；null 表示不限）。 */
    private ObjectNode payload(String id, String type, Double minKm, Double maxKm,
                               Double azMin, Double azMax, Double elMin, Double elMax,
                               Double rate, Double sunAvoid) {
        ObjectNode node = mapper.createObjectNode();
        node.put("payloadId", id).put("payloadName", id).put("payloadType", type);
        if (minKm == null) {
            node.putNull("minDistanceKm");
        } else {
            node.put("minDistanceKm", minKm);
        }
        if (maxKm == null) {
            node.putNull("maxDistanceKm");
        } else {
            node.put("maxDistanceKm", maxKm);
        }
        putNullable(node, "azimuthMinDeg", azMin);
        putNullable(node, "azimuthMaxDeg", azMax);
        putNullable(node, "elevationMinDeg", elMin);
        putNullable(node, "elevationMaxDeg", elMax);
        node.put("angleRateDegPerSec", rate);
        node.put("sunAvoidHalfAngleDeg", sunAvoid);
        node.putNull("startupAngleRateDegPerSec");
        return node;
    }

    private static void putNullable(ObjectNode node, String field, Double value) {
        if (value == null) {
            node.putNull(field);
        } else {
            node.put(field, value);
        }
    }

    /** 地面建筑目标：经度按"星下点经度 + 偏移"摆放，纬度可指定。 */
    private ObjectNode groundTarget(String id, String name, double longitudeDeg, double latitudeDeg) {
        ObjectNode node = mapper.createObjectNode();
        node.put("targetId", id).put("name", name).put("type", "GROUND");
        node.put("longitudeDeg", longitudeDeg).put("latitudeDeg", latitudeDeg).put("heightM", 0.0);
        return node;
    }

    /**
     * 星下点经度偏移：卫星位于 TEME X 轴附近，星下点经度 ≈ -GMST（同 GMST 旋转链），
     * 返回 -GMST+offset 以便测试侧把地面目标摆放到近侧/远侧。GMST 采用与
     * TemeEarthFixedFrames 相同的公开 IAU 近似公式在测试侧复算，仅为摆放目标使用。
     */
    private static double gmstOffsetDeg(double offsetDeg) {
        double gmstDeg = gmstDeg(Instant.parse(SIM_TIME));
        return normalize(-gmstDeg + offsetDeg);
    }

    /** 与 TemeEarthFixedFrames 相同的公开 GMST 近似公式（测试侧独立复算）。 */
    private static double gmstDeg(Instant instant) {
        LocalDateTime utc = LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
        Instant day = utc.toLocalDate().atStartOfDay().toInstant(ZoneOffset.UTC);
        double julianDate = 2_440_587.5 + day.getEpochSecond() / 86_400.0
                + (utc.getHour() * 3600.0 + utc.getMinute() * 60.0 + utc.getSecond()) / 86_400.0;
        double centuries = (julianDate - 2_451_545.0) / 36_525.0;
        double degrees = 280.46061837 + 360.98564736629 * (julianDate - 2_451_545.0)
                + 0.000387933 * centuries * centuries
                - centuries * centuries * centuries / 38_710_000.0;
        return normalize(degrees);
    }

    private static double normalize(double degrees) {
        double value = degrees % 360.0;
        if (value < 0) {
            value += 360.0;
        }
        // 地面站坐标校验要求经度 ∈ [-180, 180]：归一化后超过 180 度的经度折回西经。
        return value > 180.0 ? value - 360.0 : value;
    }
}
