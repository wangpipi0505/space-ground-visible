package com.runisys.orbit.spacevisibility.api.space;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Paths;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

/**
 * 2.1 目标可见窗口计算接口 HTTP 层用例（改动方案 B3/T38 契约冻结）。
 *
 * <p>覆盖五组断言：①成功样例与输出合同（行头卫星列表 + 窗口详情行 + propagationMode 默认
 * 元数据 + 时长/总时长口径 + 零窗口卫星输出）；②"开始时间 + 结束时间/时长"输入规则；
 * ③外推档位与扫描步长（缺省 J2_RK4、未接入档位显式拒绝）；④400 错误矩阵（身份、propMode、
 * 导弹覆盖预检、载荷与请求体绑定）；⑤<b>同源一致性关键验收</b>——同一输入在 2.1 与既有
 * 空间窗口接口 {@code /api/v1/space/visibility/search} 的窗口逐项相等（起止/时长/顺序），
 * 用测试锁死"并列不分叉"；另附 2.5 单时刻验证接口联动断言（窗口内可见、窗口外不可见）。</p>
 *
 * <p>几何控制方式与 2.5 用例一致：红方六根数取历元=开始时刻、圆轨道零角距，卫星位于
 * TEME X 轴附近（0.4° 级 EME2000→TEME 帧差不影响近/远侧判定）；地面目标经度按测试侧
 * 复算的 GMST 公式摆放（与生产同一条公开 IAU 公式，仅用于测试侧摆放目标）。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
class VisibilityWindowsControllerHttpTest {

    private static final String URL = "/api/v1/space/visibility-windows";
    /** 既有空间窗口搜索接口（2.4，同源一致性对照面）。 */
    private static final String SEARCH_URL = "/api/v1/space/visibility/search";
    /** 2.5 单时刻验证接口（联动断言对照面）。 */
    private static final String CHECK_URL = "/api/v1/space/visibility-check";
    /** 参考弹道轨迹（与弹道窗口及 2.5 用例同一份有来源参考数据）。 */
    private static final String TRAJECTORY_CSV =
            Paths.get("../test-data/reference/ballistic/trajectory-0.1s-standard.csv")
                    .toAbsolutePath().normalize().toString();
    /** 参考轨迹首点（参考历元）即发射时刻；文件覆盖 07:57:00.000 ～ 08:11:15.800。 */
    private static final String LAUNCH_TIME = "2026-07-01T07:57:00Z";
    /** 成功样例开始时刻：取轨迹原生采样点 tSec=97 之后，保证导弹目标全程在覆盖范围内。 */
    private static final String START = "2026-07-01T07:58:37Z";
    /** 一致性用例开始时刻：与弹道/2.5 用例无耦合的独立时刻。 */
    private static final String CONSISTENCY_START = "2026-07-01T10:00:00Z";
    /** 已有空间 TLE 用例在用的有效两行根数（蓝方卫星 TLE 路径）。 */
    private static final String BLUE_TLE_LINE1 = "1 25544U 98067A   24100.51782528  .00014321  00000+0  25813-3 0  9997";
    private static final String BLUE_TLE_LINE2 = "2 25544  51.6396  46.5178 0004400  75.0248  50.3079 15.50175300448688";

    @Autowired
    private MockMvc mockMvc;
    @Autowired
    private ObjectMapper mapper;

    // ========== ① 成功样例与输出合同 ==========

    /**
     * 成功样例：一颗红方卫星（六根数缺省 propMode）带两台载荷（对空不限/对地不限）、
     * 四类蓝方目标（近侧/远侧地面建筑、导弹、空间目标）。断言输出合同：行头卫星列表字段、
     * 目标数量按产生可见窗口的目标去重、总时长=窗口时长之和、窗口行字段与顺序、
     * 零窗口目标不产生详情行、propagationMode 缺省 J2_RK4、步长回显。
     */
    @Test
    void 成功样例输出合同与propagationMode默认元数据() throws Exception {
        ObjectNode request = baseWindowRequest(START, 60.0);
        ArrayNode satellites = request.withArray("satellites");
        ObjectNode satellite = satellites.addObject();
        satellite.put("satelliteId", "SAT-A").put("name", "观测星A");
        satellite.putObject("elements").put("semiMajorAxisM", 7278137.0).put("eccentricity", 0.0)
                .put("inclinationDeg", 0.0).put("raanDeg", 0.0).put("argumentOfPerigeeDeg", 0.0)
                .put("meanAnomalyDeg", 0.0).put("epochUtc", START);
        ArrayNode payloads = satellite.withArray("payloads");
        // 对空不限载荷：距离 0/0 双不限、姿态窗口不限、SPACE -1 不限速率、太阳回避 0 关闭。
        payloads.add(payload("P-SPACE", "对空不限", "SPACE", 0.0, 0.0, null, null, null, null, -1.0, 0.0));
        // 对地载荷：速率给充足余量（近天顶相对角速度接近 1 度/秒），验证 GROUND 载荷行。
        payloads.add(payload("P-GROUND", "对地不限", "GROUND", 0.0, 0.0, null, null, null, null, 5.0, 0.0));
        ArrayNode targets = request.withArray("targets");
        // 近侧地面建筑：摆放于开始时刻星下点附近（东偏 2 度），整段可见。
        targets.add(groundTarget("G-NEAR", "近侧建筑", gmstOffsetDeg(START, 2.0), 0.0));
        // 远侧地面建筑：地球对侧，全程地球遮挡，不得产生窗口。
        targets.add(groundTarget("G-FAR", "远侧建筑", gmstOffsetDeg(START, 182.0), 0.0));
        // 导弹目标：与既有弹道窗口接口同机制的轨迹引用 + 发射时间（覆盖预检通过）。
        ObjectNode missile = targets.addObject();
        missile.put("targetId", "M-1").put("name", "弹道导弹").put("type", "MISSILE")
                .put("trajectoryPath", TRAJECTORY_CSV).put("launchTimeUtc", LAUNCH_TIME);
        // 空间目标：propMode 缺省=TLE。
        ObjectNode blueSat = targets.addObject();
        blueSat.put("targetId", "S-1").put("name", "空间目标").put("type", "SATELLITE");
        blueSat.putObject("tle").put("line1", BLUE_TLE_LINE1).put("line2", BLUE_TLE_LINE2);

        JsonNode response = postJson(URL, request);
        // 元数据回显：propagationMode 缺省请求返回默认档位（B4 元数据口径）。
        assertEquals("J2_RK4", response.path("propagationMode").asText());
        assertEquals(START, response.path("startTimeUtc").asText());
        assertEquals(Instant.parse(START).plusSeconds(60).toString(), response.path("endTimeUtc").asText());
        assertEquals(60.0, response.path("coarseStepSec").asDouble(), 1e-9);
        assertEquals(1.0, response.path("fineStepSec").asDouble(), 1e-9);

        JsonNode satRows = response.path("satellites");
        assertEquals(1, satRows.size(), "行头卫星列表与请求卫星一一对应");
        JsonNode satRow = satRows.get(0);
        assertEquals("SAT-A", satRow.path("satelliteId").asText());
        assertEquals("观测星A", satRow.path("satelliteName").asText());
        JsonNode windows = satRow.path("windows");
        assertTrue(windows.isArray());
        // 远侧建筑全程地球遮挡：不产生任何窗口，且不进入目标数量。
        List<String> windowTargetIds = new ArrayList<>();
        List<String> windowPayloadIds = new ArrayList<>();
        BigDecimal durationSum = BigDecimal.ZERO;
        for (JsonNode window : windows) {
            String targetId = window.path("targetId").asText();
            windowTargetIds.add(targetId);
            windowPayloadIds.add(window.path("payloadId").asText());
            assertTrue(!"G-FAR".equals(targetId), "G-FAR 不产生窗口");
            // 窗口行合同：目标身份、载荷身份与类型、起止 ISO UTC、时长为正。
            assertTrue(window.path("targetName").asText().length() > 0);
            assertTrue(window.path("targetType").asText().matches("SATELLITE|MISSILE|GROUND"));
            assertTrue(windowPayloadIds.contains("P-SPACE") || windowPayloadIds.contains("P-GROUND"),
                    "载荷身份须来自请求载荷");
            assertTrue(window.path("payloadType").asText().matches("SPACE|GROUND"));
            Instant windowStart = Instant.parse(window.path("startTimeUtc").asText());
            Instant windowEnd = Instant.parse(window.path("endTimeUtc").asText());
            assertTrue(windowEnd.isAfter(windowStart), "窗口起止须正区间");
            assertTrue(!windowStart.isBefore(Instant.parse(START)), "窗口起点不得早于计算时段起点");
            assertTrue(!windowEnd.isAfter(Instant.parse(START).plusSeconds(60)), "窗口终点不得晚于计算时段终点");
            assertEquals(0, BigDecimal.valueOf(secondsBetween(windowStart, windowEnd))
                            .compareTo(window.path("durationSec").decimalValue()),
                    "时长=结束-开始（纳秒精度十进制）");
            durationSum = durationSum.add(window.path("durationSec").decimalValue());
        }
        // 近侧建筑在两台载荷下均可见（对空 + 对地窗口行都存在）。
        assertTrue(windowTargetIds.contains("G-NEAR"), "近侧建筑应产生窗口");
        assertTrue(windowPayloadIds.contains("P-SPACE"), "对空载荷应产生窗口行");
        assertTrue(windowPayloadIds.contains("P-GROUND"), "对地载荷应产生窗口行");
        // 目标数量 = 产生可见窗口的蓝方目标去重数；观测总时长 = 窗口时长之和。
        long distinctTargets = windowTargetIds.stream().distinct().count();
        assertEquals(distinctTargets, satRow.path("targetCount").asLong(), "目标数量按产生窗口的目标去重");
        assertEquals(0, durationSum.compareTo(satRow.path("totalVisibleDurationSec").decimalValue()),
                "观测总时长=窗口时长之和");
        assertTrue(satRow.path("totalVisibleDurationSec").decimalValue().signum() > 0);
    }

    // ========== ② "开始时间 + 结束时间/时长"输入规则 ==========

    /** 时间输入契约：endTimeUtc 与 durationSec 二选一、先后顺序、正时长与缺参拒绝。 */
    @Test
    void 时间输入规则结束时间与时长二选一() throws Exception {
        // 只给结束时间：合法，结束时刻原样回显。
        ObjectNode withEnd = skeleton(START);
        withEnd.put("endTimeUtc", "2026-07-01T07:59:37Z");
        fillMinimalInput(withEnd);
        JsonNode response = postJson(URL, withEnd);
        assertEquals("2026-07-01T07:59:37Z", response.path("endTimeUtc").asText());
        // 只给时长：合法，结束时刻=开始+时长推算并回显。
        ObjectNode withDuration = skeleton(START);
        withDuration.put("durationSec", 120.0);
        fillMinimalInput(withDuration);
        response = postJson(URL, withDuration);
        assertEquals(Instant.parse(START).plusSeconds(120).toString(), response.path("endTimeUtc").asText());
        // 同时提供结束时间与时长：歧义拒绝。
        ObjectNode both = skeleton(START);
        both.put("endTimeUtc", "2026-07-01T07:59:37Z").put("durationSec", 60.0);
        fillMinimalInput(both);
        postExpect400(both, "endTimeUtc 与 durationSec 二选一");
        // 都不提供：缺参拒绝。
        ObjectNode neither = skeleton(START);
        fillMinimalInput(neither);
        postExpect400(neither, "须提供结束时间 endTimeUtc 或时长 durationSec");
        // 结束时间不晚于开始：拒绝。
        ObjectNode sameEnd = skeleton(START);
        sameEnd.put("endTimeUtc", START);
        fillMinimalInput(sameEnd);
        postExpect400(sameEnd, "结束时间须晚于开始时间");
        // 时长非正：拒绝。
        ObjectNode zeroDuration = skeleton(START);
        zeroDuration.put("durationSec", 0.0);
        fillMinimalInput(zeroDuration);
        postExpect400(zeroDuration, "时长 durationSec 须为正数");
        ObjectNode negativeDuration = skeleton(START);
        negativeDuration.put("durationSec", -5.0);
        fillMinimalInput(negativeDuration);
        postExpect400(negativeDuration, "时长 durationSec 须为正数");
        // 超大时长（浮点饱和会得到约 292 年后的"合法"结束时刻）：时段上限先行拒绝，防止无限扫描。
        ObjectNode hugeDuration = skeleton(START);
        hugeDuration.put("durationSec", 1.0e300);
        fillMinimalInput(hugeDuration);
        postExpect400(hugeDuration, "计算时段长度不得超过 7 天");
        // 结束时间路径的超长时段同样拒绝。
        ObjectNode farEnd = skeleton(START);
        farEnd.put("endTimeUtc", "2027-07-01T07:59:37Z");
        fillMinimalInput(farEnd);
        postExpect400(farEnd, "计算时段长度不得超过 7 天");
        // 开始时间缺失：拒绝。
        ObjectNode noStart = baseWindowRequest(START, 60.0);
        noStart.remove("startTimeUtc");
        postExpect400(noStart, "请填写有效的 UTC 开始时间");
        // 非法 JSON 与非 ISO 时间：绑定错误按本控制器先例转 400。
        expectRaw400("{not-json", "请求须为有效 JSON，开始/结束时间须为 ISO UTC 时间");
        String raw = "{\"startTimeUtc\":\"2026/07/01 08:00:00\",\"satellites\":[],\"targets\":[]}";
        expectRaw400(raw, "请求须为有效 JSON，开始/结束时间须为 ISO UTC 时间");
    }

    // ========== ③ 外推档位与扫描步长 ==========

    /** 外推档位契约：缺省/显式 J2_RK4（含小写）回显生效值；未接入档位显式拒绝不静默降级。 */
    @Test
    void 外推档位与扫描步长契约() throws Exception {
        // 显式 J2_RK4：合法并回显。
        ObjectNode explicit = baseWindowRequest(START, 60.0);
        explicit.put("propagationMode", "J2_RK4");
        fillMinimalInput(explicit);
        assertEquals("J2_RK4", postJson(URL, explicit).path("propagationMode").asText());
        // 小写与空白：按大小写不敏感归一后回显生效值。
        ObjectNode lowercase = baseWindowRequest(START, 60.0);
        lowercase.put("propagationMode", "j2_rk4");
        fillMinimalInput(lowercase);
        assertEquals("J2_RK4", postJson(URL, lowercase).path("propagationMode").asText());
        // M1：二体档位解禁——合法并回显；窗口级档位差异由 V7 探针量化，本用例固定契约回显。
        ObjectNode twoBody = baseWindowRequest(START, 60.0);
        twoBody.put("propagationMode", "TWO_BODY");
        fillMinimalInput(twoBody);
        assertEquals("TWO_BODY", postJson(URL, twoBody).path("propagationMode").asText());
        // M1：高保真档位解禁——回显档位并附带力模型/数据溯源元数据与天气新鲜度提示。
        ObjectNode highFidelity = baseWindowRequest(START, 60.0);
        highFidelity.put("propagationMode", "HIGH_FIDELITY");
        fillMinimalInput(highFidelity);
        JsonNode highFidelityResponse = postJson(URL, highFidelity);
        assertEquals("HIGH_FIDELITY", highFidelityResponse.path("propagationMode").asText());
        assertTrue(highFidelityResponse.path("propagationDetails").path("gravityFieldId").asText()
                .contains("EGM2008"));
        assertTrue(highFidelityResponse.path("propagationDetails").path("forceModelDefaults").asText()
                .contains("Cd=2.2"));
        // 未知档位：显式拒绝不静默降级（消息随 M1 更新为三档枚举）。
        ObjectNode unknown = baseWindowRequest(START, 60.0);
        unknown.put("propagationMode", "HPOP");
        fillMinimalInput(unknown);
        postExpect400(unknown, "外推档位 propagationMode 仅支持 J2_RK4、TWO_BODY、HIGH_FIDELITY");
        // 扫描步长：非默认值合法并回显（粗选 30/精选 5）。
        ObjectNode steps = baseWindowRequest(START, 60.0);
        steps.put("coarseStepSec", 30.0).put("fineStepSec", 5.0);
        fillMinimalInput(steps);
        JsonNode response = postJson(URL, steps);
        assertEquals(30.0, response.path("coarseStepSec").asDouble(), 1e-9);
        assertEquals(5.0, response.path("fineStepSec").asDouble(), 1e-9);
        // 精选大于粗选：拒绝。
        ObjectNode inverted = baseWindowRequest(START, 60.0);
        inverted.put("coarseStepSec", 10.0).put("fineStepSec", 20.0);
        fillMinimalInput(inverted);
        postExpect400(inverted, "精选步长 fineStepSec 不得大于粗选步长");
        // 非正步长：拒绝。
        ObjectNode zeroCoarse = baseWindowRequest(START, 60.0);
        zeroCoarse.put("coarseStepSec", 0.0);
        fillMinimalInput(zeroCoarse);
        postExpect400(zeroCoarse, "粗选步长 coarseStepSec 须为正数");
        ObjectNode zeroFine = baseWindowRequest(START, 60.0);
        zeroFine.put("fineStepSec", 0.0);
        fillMinimalInput(zeroFine);
        postExpect400(zeroFine, "精选步长 fineStepSec 须为正数");
    }

    // ========== ④ 400 错误矩阵 ==========

    /** 输入解析与既有 2.5 同源的 400 分支抽样固化：身份、propMode、目标类型、导弹、地面、载荷。 */
    @Test
    void 错误矩阵参数非法返回400与中文文案() throws Exception {
        // 两侧数组为空。
        ObjectNode emptySides = baseWindowRequest(START, 60.0);
        emptySides.withArray("satellites");
        emptySides.withArray("targets");
        postExpect400(emptySides, "satellites 和 targets 均须至少包含一个对象");
        // 红方身份空白与重复。
        ObjectNode blankId = baseWindowRequest(START, 60.0);
        blankId.withArray("satellites").add(validRedSatellite("  "));
        fillMinimalInput(blankId);
        postExpect400(blankId, "观测卫星须提供 satelliteId");
        ObjectNode duplicate = baseWindowRequest(START, 60.0);
        duplicate.withArray("satellites").add(validRedSatellite("SAT-A")).add(validRedSatellite("SAT-A"));
        fillMinimalInput(duplicate);
        postExpect400(duplicate, "同一次请求内身份不得重复：SAT-A");
        // 红方 propMode=TLE 缺两行根数。
        ObjectNode redTleMissing = baseWindowRequest(START, 60.0);
        redTleMissing.withArray("satellites").addObject().put("satelliteId", "SAT-A").put("propMode", "TLE");
        fillMinimalInput(redTleMissing);
        postExpect400(redTleMissing, "红方卫星 SAT-A：propMode=TLE 须提供两行根数 tle.line1/line2");
        // 蓝方目标类型非法。
        ObjectNode badType = baseWindowRequest(START, 60.0);
        badScoredSatellite(badType);
        badType.withArray("targets").addObject().put("targetId", "X").put("type", "SHIP");
        postExpect400(badType, "蓝方目标类型仅支持 SATELLITE、MISSILE 或 GROUND");
        // 导弹目标缺轨迹与缺发射时间。
        ObjectNode noPath = baseWindowRequest(START, 60.0);
        badScoredSatellite(noPath);
        noPath.withArray("targets").addObject().put("targetId", "M").put("type", "MISSILE")
                .put("launchTimeUtc", LAUNCH_TIME);
        postExpect400(noPath, "导弹目标 M：须提供轨迹文件位置 trajectoryPath");
        ObjectNode noLaunch = baseWindowRequest(START, 60.0);
        badScoredSatellite(noLaunch);
        noLaunch.withArray("targets").addObject().put("targetId", "M").put("type", "MISSILE")
                .put("trajectoryPath", TRAJECTORY_CSV);
        postExpect400(noLaunch, "导弹目标 M：须提供发射时间 launchTimeUtc");
        // 导弹轨迹不可读。
        ObjectNode badPath = baseWindowRequest(START, 60.0);
        badScoredSatellite(badPath);
        badPath.withArray("targets").addObject().put("targetId", "M").put("type", "MISSILE")
                .put("trajectoryPath", "definitely-missing-trajectory.csv").put("launchTimeUtc", LAUNCH_TIME);
        postExpect400(badPath, "弹道轨迹文件不可读");
        // 导弹覆盖预检：计算时段早于轨迹覆盖，快速 400 且指明目标与时段。
        ObjectNode outOfCoverage = baseWindowRequest("2026-07-01T06:00:00Z", 60.0);
        badScoredSatellite(outOfCoverage);
        outOfCoverage.withArray("targets").addObject().put("targetId", "M").put("type", "MISSILE")
                .put("trajectoryPath", TRAJECTORY_CSV).put("launchTimeUtc", LAUNCH_TIME);
        postExpect400(outOfCoverage, "导弹目标 M：计算时段 2026-07-01T06:00:00Z ~ 2026-07-01T06:01:00Z 超出弹道轨迹时间覆盖范围");
        // 地面目标缺纬度。
        ObjectNode noLat = baseWindowRequest(START, 60.0);
        badScoredSatellite(noLat);
        noLat.withArray("targets").addObject().put("targetId", "G").put("type", "GROUND")
                .put("longitudeDeg", 10.0).put("heightM", 0.0);
        postExpect400(noLat, "经度/纬度/高程须为有效数值");
        // 载荷类型沿用既有文案。
        ObjectNode badPayloadType = baseWindowRequest(START, 60.0);
        ObjectNode red = validRedSatellite("SAT-A");
        red.withArray("payloads").addObject().put("payloadId", "P").put("payloadType", "IR");
        badPayloadType.withArray("satellites").add(red);
        fillMinimalInput(badPayloadType);
        postExpect400(badPayloadType, "载荷类型仅支持 SPACE 或 GROUND");
        // TLE 校验沿用既有文案（两行根数编号不一致）。
        ObjectNode badTle = baseWindowRequest(START, 60.0);
        badScoredSatellite(badTle);
        ObjectNode blue = badTle.withArray("targets").addObject().put("targetId", "S-1").put("type", "SATELLITE");
        blue.putObject("tle")
                .put("line1", "1 25544U 98067A   24100.51782528  .00014321  00000+0  25813-3 0  9997")
                .put("line2", "2 25545  51.6396  46.5178 0004400  75.0248  50.3079 15.50175300448688");
        postExpect400(badTle, "TLE 须提供同一编号的完整两行根数");
    }

    // ========== ⑤ 同源一致性（关键验收） ==========

    /**
     * 关键验收：同一输入在 2.1 与既有空间窗口接口的窗口结果一致性。
     *
     * <p>红方一颗卫星（六根数）+ 一台不限载荷，蓝方两个空间目标（共面六根数近距目标 + ISS TLE），
     * 同一时段、同一粗选/精选步长，分别调用 2.1 与 {@code /api/v1/space/visibility/search}
     * （单候选 offset=0），逐（载荷 × 目标）断言窗口起止与时长逐项相等、顺序一致；
     * 既有接口未输出（零弧段）的组合 2.1 也不得有窗口。两接口共享同一传播器、同一判定数学
     * 与同一扫描器，窗口一致即锁死"并列不分叉"。</p>
     */
    @Test
    void 同源一致性同一输入窗口与既有空间窗口接口逐项相等() throws Exception {
        String start = CONSISTENCY_START;
        Instant startInstant = Instant.parse(start);
        Instant endInstant = startInstant.plusSeconds(3600);
        String end = endInstant.toString();

        // —— 2.1 请求：红方卫星（缺省 propMode=SIX_ELEMENTS）+ 不限载荷 + 两个空间目标 ——
        ObjectNode request = baseWindowRequest(start, 3600.0);
        request.put("coarseStepSec", 60.0).put("fineStepSec", 1.0);
        ObjectNode elements = circularElements(start, 0.0);
        ObjectNode red = request.withArray("satellites").addObject();
        red.put("satelliteId", "SAT-A").put("name", "观测星A");
        red.set("elements", elements.deepCopy());
        red.withArray("payloads").add(payload("P-1", "不限", "SPACE", 0.0, 4000.0, null, null, null, null, -1.0, 0.0));
        // 近距共面目标：同轨道平近点角差 8 度，距离约 1000 公里，整段持续可见（按光照分段）。
        ObjectNode nearTarget = request.withArray("targets").addObject();
        nearTarget.put("targetId", "T-NEAR").put("name", "共面目标").put("type", "SATELLITE")
                .put("propMode", "SIX_ELEMENTS");
        nearTarget.set("elements", circularElements(start, 8.0));
        // ISS TLE 目标：真实两行根数，窗口按实际几何产出（可能为零）。
        ObjectNode tleTarget = request.withArray("targets").addObject();
        tleTarget.put("targetId", "T-TLE").put("name", "空间目标").put("type", "SATELLITE");
        tleTarget.putObject("tle").put("line1", BLUE_TLE_LINE1).put("line2", BLUE_TLE_LINE2);
        JsonNode windowsResponse = postJson(URL, request);

        // —— 既有空间窗口接口请求：同一轨道、同一载荷、同一时段与步长（单候选 offset=0）——
        ObjectNode search = mapper.createObjectNode();
        search.put("startTime", start).put("endTime", end);
        search.put("coarseStepSec", 60.0).put("fineStepSec", 1.0);
        ObjectNode searchRed = search.withArray("satellites").addObject();
        searchRed.put("satelliteId", "SAT-A").put("name", "观测星A");
        searchRed.set("orbit", keplerOrbit(start, 0.0));
        searchRed.withArray("payloads").add(payload("P-1", "不限", "SPACE", 0.0, 4000.0, null, null, null, null, -1.0, 0.0));
        ObjectNode searchNear = search.withArray("targets").addObject();
        searchNear.put("targetId", "T-NEAR").put("name", "共面目标");
        searchNear.set("orbit", keplerOrbit(start, 8.0));
        ObjectNode searchTle = search.withArray("targets").addObject();
        searchTle.put("targetId", "T-TLE").put("name", "空间目标");
        searchTle.set("orbit", tleOrbit());
        JsonNode searchResponse = postJson(SEARCH_URL, search);

        // —— 解析既有接口单候选（offset=0）输出：payloadType 分组 → 候选 → 卫星 → 载荷 → 目标弧段 ——
        Map<String, List<JsonNode>> searchArcs = new LinkedHashMap<>();
        for (JsonNode group : searchResponse.path("payloadResults")) {
            for (JsonNode candidate : group.path("allResults")) {
                if (candidate.path("offsetSecond").asLong() != 0L) {
                    continue;
                }
                for (JsonNode satelliteNode : candidate.path("visibleSatellites")) {
                    for (JsonNode payloadNode : satelliteNode.path("payloadResults")) {
                        for (JsonNode targetNode : payloadNode.path("targets")) {
                            String key = payloadNode.path("payloadId").asText() + "|" + targetNode.path("targetId").asText();
                            List<JsonNode> arcs = searchArcs.get(key);
                            if (arcs == null) {
                                arcs = new ArrayList<>();
                                searchArcs.put(key, arcs);
                            }
                            for (JsonNode arc : targetNode.path("visibleArcs")) {
                                arcs.add(arc);
                            }
                        }
                    }
                }
            }
        }

        // —— 解析 2.1 输出：行头卫星 → 窗口详情行 ——
        Map<String, List<JsonNode>> myWindows = new LinkedHashMap<>();
        JsonNode satRows = windowsResponse.path("satellites");
        assertEquals(1, satRows.size());
        for (JsonNode window : satRows.get(0).path("windows")) {
            String key = window.path("payloadId").asText() + "|" + window.path("targetId").asText();
            List<JsonNode> list = myWindows.get(key);
            if (list == null) {
                list = new ArrayList<>();
                myWindows.put(key, list);
            }
            list.add(window);
        }
        assertEquals("J2_RK4", windowsResponse.path("propagationMode").asText());

        // —— 逐（载荷 × 目标）断言：既有接口有弧段的组合 2.1 窗口逐项相等；无弧段组合 2.1 为空 ——
        java.util.TreeSet<String> allKeys = new java.util.TreeSet<>();
        allKeys.addAll(searchArcs.keySet());
        allKeys.addAll(myWindows.keySet());
        assertTrue(allKeys.contains("P-1|T-NEAR"), "共面近距目标应产出窗口组合");
        for (String key : allKeys) {
            List<JsonNode> arcs = searchArcs.get(key);
            List<JsonNode> windows = myWindows.get(key);
            int expectedCount = arcs == null ? 0 : arcs.size();
            int actualCount = windows == null ? 0 : windows.size();
            assertEquals(expectedCount, actualCount, "窗口数量一致：" + key);
            for (int index = 0; index < expectedCount; index++) {
                JsonNode arc = arcs.get(index);
                JsonNode window = windows.get(index);
                assertEquals(arc.path("startTime").asText(), window.path("startTimeUtc").asText(),
                        "窗口起点逐项相等（纳秒精度 ISO UTC 字符串）：" + key + "#" + index);
                assertEquals(arc.path("endTime").asText(), window.path("endTimeUtc").asText(),
                        "窗口终点逐项相等：" + key + "#" + index);
                assertEquals(0, arc.path("durationSeconds").decimalValue()
                                .compareTo(window.path("durationSec").decimalValue()),
                        "窗口时长逐项相等：" + key + "#" + index);
            }
        }
    }

    // ========== ⑤b 与 2.5 单时刻验证接口联动 ==========

    /**
     * 2.1 扫描窗口与 2.5 单时刻判定的行为联动：对近侧地面目标取 2.1 首个窗口起点+1 秒
     * （窗口内）调 2.5 应判可见；最后一个窗口终点+10 秒（越过出视界边界）应判不可见且
     * 首个未满足条件为地球遮挡。同一判定数学在"扫描"与"单时刻直查"两条入口的行为一致。
     *
     * <p>几何控制：卫星历元=时段起点（位于 TEME X 轴附近），地面目标摆在星下点以东约
     * 34.5 度——星下点地迹以约 0.057 度/秒东移，视界（地心角约 28.75 度）在时段起点之后
     * 约 100 秒进入、约 1110 秒离开，窗口两端均落在 1200 秒时段内部。</p>
     */
    @Test
    void 与单时刻验证接口联动窗口内外判定一致() throws Exception {
        String start = Instant.parse("2026-07-01T07:58:37Z").minusSeconds(600).toString();
        ObjectNode request = baseWindowRequest(start, 1200.0);
        request.put("coarseStepSec", 30.0).put("fineStepSec", 1.0);
        ObjectNode red = request.withArray("satellites").addObject();
        red.put("satelliteId", "SAT-A").put("name", "观测星A");
        red.set("elements", circularElements(start, 0.0));
        red.withArray("payloads").add(payload("P-1", "不限", "SPACE", 0.0, 0.0, null, null, null, null, -1.0, 0.0));
        request.withArray("targets").add(groundTarget("G-NEAR", "近侧建筑", gmstOffsetDeg(start, 34.5), 0.0));
        JsonNode windowsResponse = postJson(URL, request);
        JsonNode windows = windowsResponse.path("satellites").get(0).path("windows");
        assertTrue(windows.size() >= 1, "近侧建筑应产生窗口");
        Instant firstStart = Instant.parse(windows.get(0).path("startTimeUtc").asText());
        Instant lastEnd = Instant.parse(windows.get(windows.size() - 1).path("endTimeUtc").asText());
        Instant rangeStart = Instant.parse(start);
        Instant rangeEnd = rangeStart.plusSeconds(1200);
        assertTrue(firstStart.isAfter(rangeStart), "窗口起点应落在时段内部（视界进入边界）");
        assertTrue(lastEnd.isBefore(rangeEnd), "窗口终点应落在时段内部（视界离开边界）");

        // 窗口内（首窗起点+1 秒）：2.5 判可见。
        ObjectNode inside = singleTimeRequest(firstStart.plusSeconds(1).toString(), start);
        JsonNode insideResponse = postJson(CHECK_URL, inside);
        JsonNode insideRow = findRow(insideResponse, "G-NEAR");
        assertTrue(insideRow.path("visible").asBoolean(), "窗口内样本 2.5 应判可见");
        assertTrue(insideRow.path("firstFailedCondition").isNull(), "可见行不得带条件名");

        // 窗口外（末窗终点+10 秒，越过视界边界）：2.5 判不可见且归因地球遮挡。
        ObjectNode outside = singleTimeRequest(lastEnd.plusSeconds(10).toString(), start);
        JsonNode outsideResponse = postJson(CHECK_URL, outside);
        JsonNode outsideRow = findRow(outsideResponse, "G-NEAR");
        assertEquals(false, outsideRow.path("visible").asBoolean(), "窗口外样本 2.5 应判不可见");
        assertEquals("EARTH_BLOCK", outsideRow.path("firstFailedCondition").asText(),
                "越过视界边界后的首个未满足条件应为地球遮挡");
    }

    // ========== 辅助 ==========

    /**
     * 2.5 单时刻验证请求：与窗口扫描同一颗卫星、同一载荷与同一地面目标（地面目标同样按
     * 卫星历元=时段起点的星下点东偏 34.5 度摆放），保证联动断言比较的是同一几何与同一约束口径。
     */
    private ObjectNode singleTimeRequest(String simulationTimeUtc, String epochUtc) {
        ObjectNode request = mapper.createObjectNode();
        request.put("simulationTimeUtc", simulationTimeUtc);
        ObjectNode red = request.withArray("satellites").addObject();
        red.put("satelliteId", "SAT-A").put("name", "观测星A");
        red.set("elements", circularElements(epochUtc, 0.0));
        red.withArray("payloads").add(payload("P-1", "不限", "SPACE", 0.0, 0.0, null, null, null, null, -1.0, 0.0));
        request.withArray("targets").add(groundTarget("G-NEAR", "近侧建筑", gmstOffsetDeg(epochUtc, 34.5), 0.0));
        return request;
    }

    /** 发送 JSON 请求并返回响应 JSON（断言 200）。 */
    private JsonNode postJson(String url, ObjectNode body) throws Exception {
        MvcResult result = mockMvc.perform(post(url).contentType("application/json")
                        .content(body.toString()))
                .andReturn();
        assertEquals(200, result.getResponse().getStatus(),
                "期望 200：" + result.getResponse().getContentAsString(StandardCharsets.UTF_8));
        return mapper.readTree(result.getResponse().getContentAsByteArray());
    }

    /** 发送请求并断言 400 与错误文案（子串匹配）。 */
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

    /** 在 2.5 响应中查找指定目标的判定行（默认载荷单行）。 */
    private static JsonNode findRow(JsonNode response, String targetId) {
        for (JsonNode row : response.path("results")) {
            if (targetId.equals(row.path("targetId").asText())) {
                return row;
            }
        }
        throw new AssertionError("缺少目标行：" + targetId);
    }

    /** 顶层请求骨架：仅开始时刻（时间输入规则用例各自补结束时间或时长）。 */
    private ObjectNode skeleton(String start) {
        ObjectNode request = mapper.createObjectNode();
        request.put("startTimeUtc", start);
        return request;
    }

    /** 顶层窗口请求：开始时刻 + 时长（秒）。 */
    private ObjectNode baseWindowRequest(String start, double durationSec) {
        ObjectNode request = mapper.createObjectNode();
        request.put("startTimeUtc", start);
        request.put("durationSec", durationSec);
        return request;
    }

    /** 为时间规则用例填充最小合法输入（一颗六根数卫星 + 一个近侧地面目标）。 */
    private void fillMinimalInput(ObjectNode request) {
        String start = request.path("startTimeUtc").isNull() || request.path("startTimeUtc").isMissingNode()
                ? START : request.path("startTimeUtc").asText();
        ObjectNode red = request.withArray("satellites").addObject();
        red.put("satelliteId", "SAT-A").put("name", "观测星A");
        red.set("elements", circularElements(start, 0.0));
        request.withArray("targets").add(groundTarget("G-NEAR", "近侧建筑", gmstOffsetDeg(start, 2.0), 0.0));
    }

    /** 只填非法红方卫星前的骨架卫星（六根数 + 身份 SAT-A），供目标类 400 用例复用。 */
    private void badScoredSatellite(ObjectNode request) {
        request.withArray("satellites").add(validRedSatellite("SAT-A"));
    }

    /** 可通过校验的红方卫星（六根数历元=开始时刻圆轨道 + 不限对空载荷）。 */
    private ObjectNode validRedSatellite(String satelliteId) {
        ObjectNode satellite = mapper.createObjectNode();
        satellite.put("satelliteId", satelliteId).put("name", "观测星");
        satellite.set("elements", circularElements(START, 0.0));
        satellite.withArray("payloads").add(payload("P-1", "不限", "SPACE", 0.0, 0.0, null, null, null, null, -1.0, 0.0));
        return satellite;
    }

    /** 圆轨道六根数（历元=指定时刻、零角距或指定平近点角）。 */
    private ObjectNode circularElements(String epochUtc, double meanAnomalyDeg) {
        ObjectNode elements = mapper.createObjectNode();
        elements.put("semiMajorAxisM", 7278137.0).put("eccentricity", 0.0).put("inclinationDeg", 0.0)
                .put("raanDeg", 0.0).put("argumentOfPerigeeDeg", 0.0).put("meanAnomalyDeg", meanAnomalyDeg)
                .put("epochUtc", epochUtc);
        return elements;
    }

    /** 既有搜索接口的内联六根数轨道（KEPLER_6，同一几何来源）。 */
    private ObjectNode keplerOrbit(String epochUtc, double meanAnomalyDeg) {
        ObjectNode orbit = mapper.createObjectNode();
        orbit.put("modelType", "KEPLER_6");
        orbit.put("semiMajorAxisM", 7278137.0).put("eccentricity", 0.0).put("inclinationDeg", 0.0)
                .put("raanDeg", 0.0).put("argumentOfPerigeeDeg", 0.0).put("meanAnomalyDeg", meanAnomalyDeg)
                .put("epochUtc", epochUtc);
        return orbit;
    }

    /** 既有搜索接口的内联 TLE 轨道（TLE_SGP4）。 */
    private ObjectNode tleOrbit() {
        ObjectNode orbit = mapper.createObjectNode();
        orbit.put("modelType", "TLE_SGP4");
        orbit.put("line1", BLUE_TLE_LINE1).put("line2", BLUE_TLE_LINE2);
        return orbit;
    }

    /** 标准载荷条目（公里距离 + 度窗口；null 表示不限）。 */
    private ObjectNode payload(String id, String name, String type, Double minKm, Double maxKm,
                               Double azMin, Double azMax, Double elMin, Double elMax,
                               Double rate, Double sunAvoid) {
        ObjectNode node = mapper.createObjectNode();
        node.put("payloadId", id).put("payloadName", name).put("payloadType", type);
        putNullable(node, "minDistanceKm", minKm);
        putNullable(node, "maxDistanceKm", maxKm);
        putNullable(node, "azimuthMinDeg", azMin);
        putNullable(node, "azimuthMaxDeg", azMax);
        putNullable(node, "elevationMinDeg", elMin);
        putNullable(node, "elevationMaxDeg", elMax);
        putNullable(node, "angleRateDegPerSec", rate);
        putNullable(node, "sunAvoidHalfAngleDeg", sunAvoid);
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

    /** 地面建筑目标：经度按"星下点经度 + 偏移"摆放。 */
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
    private static double gmstOffsetDeg(String epochUtc, double offsetDeg) {
        double gmstDeg = gmstDeg(Instant.parse(epochUtc));
        return normalize(-gmstDeg + offsetDeg);
    }

    /** 公开 GMST 近似公式（测试侧独立复算，仅用于摆放目标）。 */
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

    /** 两个 Instant 之间的秒数（含小数），供时长断言复算。 */
    private static double secondsBetween(Instant start, Instant end) {
        return end.getEpochSecond() - start.getEpochSecond()
                + (end.getNano() - start.getNano()) / 1_000_000_000.0;
    }
}
