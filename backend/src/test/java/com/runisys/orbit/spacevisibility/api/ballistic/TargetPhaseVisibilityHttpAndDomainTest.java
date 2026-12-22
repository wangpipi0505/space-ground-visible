package com.runisys.orbit.spacevisibility.api.ballistic;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.JsonNodeFactory;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.util.TestPropertyValues;
import org.springframework.context.ApplicationContextInitializer;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.test.context.ContextConfiguration;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * 目标飞行阶段、相机细分角色与全过程最低海拔高度约束的领域及真实 Spring MVC 流式 HTTP 契约测试。
 *
 * <p>验证重点：
 * <ol>
 *   <li>弹道目标助推段、关机后自由段、再入段对四类相机的可见矩阵及全时段海拔门槛（含恰好等于门槛边界）；</li>
 *   <li>高超目标五阶段（含滑翔结束与再入开始之间的独立间隔段、紧邻边界无缝衔接）可见矩阵；</li>
 *   <li>标准载荷默认监视引导角色兼容、旧中文四类角色映射、多偏移下原 best 与阶段 best 独立选优；</li>
 *   <li>非法目标类型、阶段顺序、滑翔参数越权、非法相机角色的 HTTP 400 错误契约；</li>
 *   <li>单目标兼容路径（顶层阶段字段）与多目标路径的阶段弧段一致；多目标请求携带顶层阶段字段时拒绝；</li>
 *   <li>混合多目标中未配置阶段的目标在阶段结果中保持原样；轨迹点关闭时阶段摘要元数据仍完整；</li>
 *   <li>启用阶段参数时原 payloadResults 逐字节不变；同一阶段内海拔跌破门槛后回升按采样点拆分弧段；
 *       阶段切分出的单点碎片不作为稳定窗口输出。</li>
 * </ol>
 * </p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ContextConfiguration(initializers = TargetPhaseVisibilityHttpAndDomainTest.StorageInitializer.class)
class TargetPhaseVisibilityHttpAndDomainTest {

    @TempDir
    static Path storageRoot;

    @Autowired
    private MockMvc mockMvc;

    @Autowired
    private ObjectMapper mapper;

    public static class StorageInitializer implements ApplicationContextInitializer<ConfigurableApplicationContext> {
        @Override
        public void initialize(ConfigurableApplicationContext context) {
            TestPropertyValues.of("ballistic.files.root=" + storageRoot).applyTo(context);
        }
    }

    /**
     * 构造位于赤道 (lat=0, lon=0) 正上方约 2000 km 的天顶观测卫星，使 [0s, 30s] 全部采样点满足几何无遮挡与宽视场条件，
     * 从而精确隔离验证阶段规则与海拔高度门槛的切分结果。
     */
    @Test
    void 弹道目标三阶段四类相机矩阵与全过程海拔门槛精确切分且保留原窗口() throws Exception {
        double[] altitudes = ballisticPhaseAltitudes();

        Path csv = writeEquatorialVerticalCsv("ballistic-phase.csv", altitudes);
        ObjectNode req = baseOverheadRequest(csv);
        ObjectNode target = (ObjectNode) req.at("/ballistics/0");
        target.put("targetType", "BALLISTIC")
                .put("boostDurationSec", 8.0)
                .put("reentryStartSec", 20.0)
                .put("minimumAltitudeM", 10000.0);

        JsonNode body = postSearchOk(req);
        assertEquals(3, body.size());
        assertFalse(body.get("phasePayloadResults").isNull());

        // 1. 原有 payloadResults 完全不受阶段和海拔门槛影响，四个载荷均为完整 [0, 30] 30秒单弧段
        JsonNode rawGround = groupByType(body.path("payloadResults"), "GROUND");
        JsonNode rawSpace = groupByType(body.path("payloadResults"), "SPACE");
        assertEquals(60.0, rawGround.path("best").path("visibleDurationSec").asDouble(), 1e-6);
        assertEquals(60.0, rawSpace.path("best").path("visibleDurationSec").asDouble(), 1e-6);

        // 2. 阶段约束结果 phasePayloadResults 按规则精确过滤
        JsonNode phaseGround = groupByType(body.path("phasePayloadResults"), "GROUND");
        JsonNode phaseSpace = groupByType(body.path("phasePayloadResults"), "SPACE");

        JsonNode fineGroundArcs = arcsForPayload(phaseGround.path("best"), "P-G-FINE");
        assertEquals(2, fineGroundArcs.size(), "对地精跟在关机后自由段不可见，须拆分为助推段与再入段两条弧段");
        assertArcRangeAndPhases(fineGroundArcs.get(0), 2.0, 8.0, "FINE_TRACKING", Arrays.asList("BOOST"));
        assertEquals(10000.0, fineGroundArcs.get(0).path("trajectoryPoints").get(0).path("heightM").asDouble(), 1e-8,
                "首点海拔恰好等于最低海拔高度门槛 10000m 时须满足条件");
        assertArcRangeAndPhases(fineGroundArcs.get(1), 20.0, 26.0, "FINE_TRACKING", Arrays.asList("REENTRY"));

        JsonNode survGroundArcs = arcsForPayload(phaseGround.path("best"), "P-G-SURV");
        assertEquals(1, survGroundArcs.size(), "对地监视引导在助推、关机后自由段、再入段连续可见");
        assertArcRangeAndPhases(survGroundArcs.get(0), 2.0, 26.0, "SURVEILLANCE_GUIDANCE",
                Arrays.asList("BOOST", "MIDCOURSE", "REENTRY"));

        JsonNode fineSpaceArcs = arcsForPayload(phaseSpace.path("best"), "P-S-FINE");
        assertEquals(1, fineSpaceArcs.size(), "对空精跟仅在关机后自由段可见，再入段不可见");
        assertArcRangeAndPhases(fineSpaceArcs.get(0), 9.0, 19.0, "FINE_TRACKING", Arrays.asList("MIDCOURSE"));

        JsonNode survSpaceArcs = arcsForPayload(phaseSpace.path("best"), "P-S-SURV");
        assertEquals(1, survSpaceArcs.size(), "对空监视仅在关机后自由段可见，再入段不可见");
        assertArcRangeAndPhases(survSpaceArcs.get(0), 9.0, 19.0, "SURVEILLANCE_GUIDANCE", Arrays.asList("MIDCOURSE"));
    }

    @Test
    void 高超目标五阶段含滑翔后独立间隔段与紧邻边界规则正确() throws Exception {
        double[] altitudes = new double[31];
        altitudes[0] = 1000.0;
        altitudes[1] = 4999.9;
        for (int t = 2; t <= 28; t++) {
            altitudes[t] = 5000.0 + t * 1000.0;
        }
        altitudes[29] = 4999.9;
        altitudes[30] = 0.0;

        Path csv = writeEquatorialVerticalCsv("hypersonic-phase.csv", altitudes);
        ObjectNode req = baseOverheadRequest(csv);
        // P-G-SURV 省略 cameraRole，验证未传时默认按 SURVEILLANCE_GUIDANCE 兼容
        ((ObjectNode) req.at("/satellites/0/payloads/1")).remove("cameraRole");
        ObjectNode target = (ObjectNode) req.at("/ballistics/0");
        target.put("targetType", "HYPERSONIC")
                .put("boostDurationSec", 5.0)
                .put("glideStartSec", 10.0)
                .put("glideEndSec", 18.0)
                .put("reentryStartSec", 24.0)
                .put("minimumAltitudeM", 5000.0);

        JsonNode body = postSearchOk(req);
        JsonNode phaseGround = groupByType(body.path("phasePayloadResults"), "GROUND");
        JsonNode phaseSpace = groupByType(body.path("phasePayloadResults"), "SPACE");

        for (String payloadId : new String[]{"P-G-FINE", "P-G-SURV"}) {
            JsonNode arcs = arcsForPayload(phaseGround.path("best"), payloadId);
            assertEquals(3, arcs.size(), payloadId + " 应在助推、滑翔、再入三段可见");
            String expectedRole = "P-G-FINE".equals(payloadId) ? "FINE_TRACKING" : "SURVEILLANCE_GUIDANCE";
            assertArcRangeAndPhases(arcs.get(0), 2.0, 5.0, expectedRole, Arrays.asList("BOOST"));
            assertArcRangeAndPhases(arcs.get(1), 10.0, 18.0, expectedRole, Arrays.asList("GLIDE"));
            assertArcRangeAndPhases(arcs.get(2), 24.0, 28.0, expectedRole, Arrays.asList("REENTRY"));
        }

        for (String payloadId : new String[]{"P-S-FINE", "P-S-SURV"}) {
            JsonNode arcs = arcsForPayload(phaseSpace.path("best"), payloadId);
            assertEquals(2, arcs.size(), payloadId + " 应在滑翔前过渡段与滑翔后间隔段可见");
            assertArcRangeAndPhases(arcs.get(0), 6.0, 9.0,
                    "P-S-FINE".equals(payloadId) ? "FINE_TRACKING" : "SURVEILLANCE_GUIDANCE",
                    Arrays.asList("PRE_GLIDE"));
            assertArcRangeAndPhases(arcs.get(1), 19.0, 23.0,
                    "P-S-FINE".equals(payloadId) ? "FINE_TRACKING" : "SURVEILLANCE_GUIDANCE",
                    Arrays.asList("POST_GLIDE"));
        }

        // 紧邻边界：boost == glideStart 且 glideEnd == reentryStart 时无过渡缝隙，对空全空，对地连续贯通
        target.put("glideStartSec", 5.0).put("reentryStartSec", 18.0);
        JsonNode seamless = postSearchOk(req);
        JsonNode seamlessGround = arcsForPayload(
                groupByType(seamless.path("phasePayloadResults"), "GROUND").path("best"), "P-G-FINE");
        assertEquals(1, seamlessGround.size());
        assertArcRangeAndPhases(seamlessGround.get(0), 2.0, 28.0, "FINE_TRACKING",
                Arrays.asList("BOOST", "GLIDE", "REENTRY"));
        assertEquals(0, groupByType(seamless.path("phasePayloadResults"), "SPACE")
                .path("best").path("visibleArcCount").asInt());
    }

    @Test
    void 旧中文四类映射及原最优与阶段最优独立选优() throws Exception {
        double[] altitudes = new double[21];
        Arrays.fill(altitudes, 20000.0);
        Path csv = writeEquatorialVerticalCsv("legacy-role.csv", altitudes);

        ObjectNode req = baseOverheadRequest(csv);
        ArrayNode payloads = ((ObjectNode) req.at("/satellites/0")).putArray("payloads");
        payloads.addObject().put("payloadId", "L-GT").put("payloadType", "对地跟踪").put("sunExclusionAngleDeg", 0.0);
        payloads.addObject().put("payloadId", "L-GS").put("payloadType", "对地监视").put("sunExclusionAngleDeg", 0.0);
        ((ObjectNode) req.at("/ballistics/0"))
                .put("targetType", "BALLISTIC")
                .put("boostDurationSec", 4.0)
                .put("reentryStartSec", 16.0)
                .put("minimumAltitudeM", 10000.0);

        JsonNode body = postSearchOk(req);
        JsonNode gtBest = groupByType(body.path("phasePayloadResults"), "对地跟踪").path("best");
        JsonNode gsBest = groupByType(body.path("phasePayloadResults"), "对地监视").path("best");
        assertEquals(2, gtBest.path("visibleArcCount").asInt(), "旧对地跟踪映射为对地精跟，中段不可见");
        assertEquals(1, gsBest.path("visibleArcCount").asInt(), "旧对地监视映射为对地监视引导，全程可见");

        // 验证原结果与阶段结果各自按自身累计时长独立选出不同的 best 偏移：
        // 窄视场天底精跟相机半角约 3°（地面足迹半径约 33 km，卫星相对地面速度约 7.05 km/s，单次过顶窗口约 9 秒）。
        // 设定历元使卫星在 12:00:13 位于经度 0° 正上方：
        //   - offset = -10（11:59:50 发射）：轨迹 [0..20s] 对应绝对时刻 [11:59:50..12:00:10]，仅尾段进入足迹（约 2s），且落在中段被精跟剔除；
        //   - offset = 0  （12:00:00 发射）：轨迹 [0..20s] 在 t=[9..17s] 过顶（原几何窗口约 8s，最长！），但全部落在中段 (6, 19)，精跟阶段窗口为 0s；
        //   - offset = +10（12:00:10 发射）：轨迹在 t=[0..6s] 助推段恰处于过顶窗口内（约 6s），精跟阶段窗口为 6s（阶段最优！）。
        OrbitCalculator.OrbitElements sat = new OrbitCalculator.OrbitElements();
        sat.satelliteId = "FAST-SAT";
        sat.name = "FAST-SAT";
        sat.semiMajorAxisM = 7000000.0;
        sat.eccentricity = 0.0;
        sat.inclinationDeg = 0.0;
        sat.raanDeg = 0.0;
        sat.argumentOfPerigeeDeg = 0.0;
        double passOverJ2000 = OrbitCalculator.utcToJ2000Sec("2026/07/01 12:00:13.000");
        double lonAtPassDeg = OrbitCalculator.ecefToGeodetic(
                OrbitCalculator.eciToEcefPos(new OrbitCalculator.Vector3(7000000.0, 0.0, 0.0), passOverJ2000))[1];
        sat.meanAnomalyDeg = -lonAtPassDeg;
        sat.epochSec = passOverJ2000;
        OrbitCalculator.SatellitePayloadConfig fineGround = new OrbitCalculator.SatellitePayloadConfig();
        fineGround.payloadId = "FINE";
        fineGround.payloadName = "对地精跟";
        fineGround.sensorConfig = OrbitCalculator.SensorVisibilityConfig.standard(
                com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraint.ground(
                        0.0, 800000.0, null, null, -91.0, -87.0, 10.0, 0.0, null, 180.0),
                OrbitCalculator.CameraRole.FINE_TRACKING);
        sat.payloads.add(fineGround);

        OrbitCalculator.ParsedBallisticCsv parsed = OrbitCalculator.parseBallisticCsvWithReference(csv);
        OrbitCalculator.TargetPhaseConfig phaseConfig = new OrbitCalculator.TargetPhaseConfig(
                OrbitCalculator.TargetCategory.BALLISTIC, 6.0, null, null, 19.0, 0.0);
        OrbitCalculator.LaunchSearchResultV2 searchResult = OrbitCalculator.searchLaunchOffsetsV2(
                parsed.referenceEpochSec, -10L, 10L, 3L,
                java.util.Collections.singletonList(sat), parsed.points,
                140.0, OrbitCalculator.OrbitModel.TWO_BODY, 1.0, parsed.referenceEpochSec, 0,
                fineGround.sensorConfig, phaseConfig, null);
        assertEquals(0L, searchResult.best.offsetSecond, "原始几何窗口在 offset=0 覆盖中段过顶弧段最长");
        assertEquals(10L, searchResult.phaseBest.offsetSecond, "对地精跟受中段禁看约束后，阶段最优独立选出覆盖助推段的 offset=+10");
        assertTrue(searchResult.phaseBest.totalObservableDurationSec() > 0.0);
    }

    @Test
    void 非法阶段参数与非法相机角色返回400单字段错误() throws Exception {
        double[] altitudes = new double[]{10000.0, 10000.0, 10000.0};
        Path csv = writeEquatorialVerticalCsv("invalid-phase.csv", altitudes);

        List<ObjectNode> invalidRequests = new ArrayList<ObjectNode>();

        // 1. 未传 targetType 但传了阶段秒数
        ObjectNode missingType = baseOverheadRequest(csv);
        ((ObjectNode) missingType.at("/ballistics/0")).put("boostDurationSec", 1.0);
        invalidRequests.add(missingType);

        // 2. 未知 targetType
        ObjectNode badType = baseOverheadRequest(csv);
        ((ObjectNode) badType.at("/ballistics/0")).put("targetType", "UNKNOWN");
        invalidRequests.add(badType);

        // 3. 弹道目标携带滑翔字段
        ObjectNode ballisticWithGlide = baseOverheadRequest(csv);
        ((ObjectNode) ballisticWithGlide.at("/ballistics/0"))
                .put("targetType", "BALLISTIC")
                .put("boostDurationSec", 1.0)
                .put("glideStartSec", 1.5)
                .put("reentryStartSec", 2.0)
                .put("minimumAltitudeM", 0.0);
        invalidRequests.add(ballisticWithGlide);

        // 4. 弹道再入早于助推结束
        ObjectNode badBallisticOrder = baseOverheadRequest(csv);
        ((ObjectNode) badBallisticOrder.at("/ballistics/0"))
                .put("targetType", "BALLISTIC")
                .put("boostDurationSec", 2.0)
                .put("reentryStartSec", 1.0)
                .put("minimumAltitudeM", 0.0);
        invalidRequests.add(badBallisticOrder);

        // 5. 高超滑翔起止重合
        ObjectNode equalGlide = baseOverheadRequest(csv);
        ((ObjectNode) equalGlide.at("/ballistics/0"))
                .put("targetType", "HYPERSONIC")
                .put("boostDurationSec", 1.0)
                .put("glideStartSec", 2.0)
                .put("glideEndSec", 2.0)
                .put("reentryStartSec", 3.0)
                .put("minimumAltitudeM", 0.0);
        invalidRequests.add(equalGlide);

        // 6. 非法相机角色
        ObjectNode badRole = baseOverheadRequest(csv);
        ((ObjectNode) badRole.at("/satellites/0/payloads/0")).put("cameraRole", "BAD_ROLE");
        invalidRequests.add(badRole);

        for (ObjectNode invalid : invalidRequests) {
            MvcResult pending = mockMvc.perform(post("/api/orbit/visibility/search")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsBytes(invalid)))
                    .andReturn();
            byte[] responseBytes = pending.getRequest().isAsyncStarted()
                    ? mockMvc.perform(asyncDispatch(pending)).andExpect(status().isBadRequest())
                            .andReturn().getResponse().getContentAsByteArray()
                    : pending.getResponse().getContentAsByteArray();
            if (!pending.getRequest().isAsyncStarted()) {
                assertEquals(400, pending.getResponse().getStatus());
            }
            JsonNode error = mapper.readTree(responseBytes);
            assertEquals(1, error.size());
            assertFalse(error.path("error").asText().isEmpty());
        }

        // 载荷预览辅助接口同步校验 cameraRole 回显与非法拒绝
        ObjectNode previewPayload = mapper.createObjectNode()
                .put("payloadId", "P1").put("payloadName", "精跟载荷").put("payloadType", "GROUND")
                .put("cameraRole", "fine_tracking")
                .put("minDistanceKm", 0.0).put("maxDistanceKm", 5000.0)
                .put("angleRateDegPerSec", 5.0).put("sunAvoidHalfAngleDeg", 0.0).put("fovHalfAngleDeg", 180.0);
        JsonNode previewOk = mapper.readTree(mockMvc.perform(post("/api/v1/ballistic/payloads/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(previewPayload)))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray());
        assertEquals("FINE_TRACKING", previewOk.path("cameraRole").asText());

        previewPayload.put("cameraRole", "INVALID");
        mockMvc.perform(post("/api/v1/ballistic/payloads/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(previewPayload)))
                .andExpect(status().isBadRequest());
    }

    /**
     * 视场半角是标准载荷必填参数：预览接口对缺失、非法取值一律 400，
     * 错误文案区分“缺字段”与“取值越界”两类输入错误。
     */
    @Test
    void payloadPreviewRejectsMissingAndOutOfRangeFovHalfAngle() throws Exception {
        ObjectMapper mapper = new ObjectMapper();
        ObjectNode payload = mapper.createObjectNode()
                .put("payloadId", "P1").put("payloadName", "视场载荷").put("payloadType", "SPACE")
                .put("minDistanceKm", 1000.0).put("maxDistanceKm", 4000.0)
                .put("angleRateDegPerSec", 0.3).put("sunAvoidHalfAngleDeg", 90.0).put("pointingMode", "FOV_CONE");

        // 缺 fovHalfAngleDeg：必填校验拒绝。
        byte[] missing = mockMvc.perform(post("/api/v1/ballistic/payloads/preview")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(payload)))
                .andExpect(status().isBadRequest())
                .andReturn().getResponse().getContentAsByteArray();
        assertTrue(mapper.readTree(missing).path("error").asText().contains("视场锥半角"));

        // 数值越界（0、负值、超过 180）：范围校验拒绝。
        for (double invalid : new double[]{0.0, -1.0, 180.1}) {
            byte[] body = mockMvc.perform(post("/api/v1/ballistic/payloads/preview")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsBytes(
                                    payload.deepCopy().put("fovHalfAngleDeg", invalid))))
                    .andExpect(status().isBadRequest())
                    .andReturn().getResponse().getContentAsByteArray();
            assertTrue(mapper.readTree(body).path("error").asText().contains("视场锥半角"));
        }

        // 边界值 180（全空间等效不限）与 57.5 合法，预览通过。
        for (double valid : new double[]{57.5, 180.0}) {
            mockMvc.perform(post("/api/v1/ballistic/payloads/preview")
                            .contentType(MediaType.APPLICATION_JSON)
                            .content(mapper.writeValueAsBytes(
                                    payload.deepCopy().put("fovHalfAngleDeg", valid))))
                    .andExpect(status().isOk());
        }
    }

    @Test
    void 单目标兼容路径的顶层阶段字段与多目标路径产出相同阶段弧段() throws Exception {
        Path csv = writeEquatorialVerticalCsv("single-phase.csv", ballisticPhaseAltitudes());
        ObjectNode multi = baseOverheadRequest(csv);
        ((ObjectNode) multi.at("/ballistics/0"))
                .put("targetType", "BALLISTIC")
                .put("boostDurationSec", 8.0)
                .put("reentryStartSec", 20.0)
                .put("minimumAltitudeM", 10000.0);
        JsonNode multiBody = postSearchOk(multi);

        // 旧单目标输入：ballistics 留空，弹道与阶段字段全部放在顶层；卫星、载荷和搜索条件不变。
        JsonNode first = multi.at("/ballistics/0");
        ObjectNode single = ((ObjectNode) multi.deepCopy());
        single.remove("ballistics");
        single.put("ballisticCsvPath", first.get("csvPath").asText())
                .put("baseLaunchUTC", first.get("baseLaunchUTC").asText())
                .put("targetType", "BALLISTIC")
                .put("boostDurationSec", 8.0)
                .put("reentryStartSec", 20.0)
                .put("minimumAltitudeM", 10000.0);
        JsonNode singleBody = postSearchOk(single);

        assertFalse(singleBody.get("phasePayloadResults").isNull(), "单目标路径配置阶段参数后必须返回阶段结果");
        for (String payloadId : new String[]{"P-G-FINE", "P-G-SURV", "P-S-FINE", "P-S-SURV"}) {
            String type = payloadId.contains("-G-") ? "GROUND" : "SPACE";
            JsonNode multiArcs = arcsForPayload(
                    groupByType(multiBody.path("phasePayloadResults"), type).path("best"), payloadId);
            JsonNode singleArcs = arcsForPayload(
                    groupByType(singleBody.path("phasePayloadResults"), type).path("best"), payloadId);
            assertEquals(multiArcs, singleArcs, payloadId + " 在单目标与多目标路径下的阶段弧段应完全一致");
        }
        JsonNode singleTarget = groupByType(singleBody.path("phasePayloadResults"), "GROUND")
                .path("best").path("targets").get(0);
        assertEquals("BALLISTIC", singleTarget.path("targetType").asText());
        assertEquals(10000.0, singleTarget.path("minimumAltitudeM").asDouble(), 1e-9);
    }

    @Test
    void 多目标请求携带顶层阶段字段时返回400而不静默忽略() throws Exception {
        Path csv = writeEquatorialVerticalCsv("top-level-phase.csv", ballisticPhaseAltitudes());
        ObjectNode req = baseOverheadRequest(csv);
        // ballistics[0] 未配置阶段；若顶层字段被静默忽略，服务会按“未启用阶段约束”返回 200
        req.put("targetType", "BALLISTIC")
                .put("boostDurationSec", 8.0)
                .put("reentryStartSec", 20.0)
                .put("minimumAltitudeM", 10000.0);
        JsonNode error = postSearchExpectBadRequest(req);
        assertTrue(error.path("error").asText().contains("ballistics[i]"),
                "错误文案应指出阶段参数须填写在 ballistics[i] 内：" + error);
    }

    @Test
    void 混合多目标中未配置阶段的目标在阶段结果中保持原样() throws Exception {
        double[] altitudes = new double[31];
        Arrays.fill(altitudes, 20000.0);
        Path csv = writeEquatorialVerticalCsv("mixed-phase.csv", altitudes);
        ObjectNode req = baseOverheadRequest(csv);
        ((ObjectNode) req.at("/ballistics/0"))
                .put("targetType", "BALLISTIC")
                .put("boostDurationSec", 8.0)
                .put("reentryStartSec", 20.0)
                .put("minimumAltitudeM", 10000.0);
        ((ArrayNode) req.get("ballistics")).addObject()
                .put("targetId", "TGT-PLAIN")
                .put("targetName", "未配置阶段目标")
                .put("csvPath", csv.toString())
                .put("baseLaunchUTC", "2026/07/01 12:00:00.000");

        JsonNode body = postSearchOk(req);
        JsonNode phaseGround = groupByType(body.path("phasePayloadResults"), "GROUND").path("best");
        JsonNode rawGround = groupByType(body.path("payloadResults"), "GROUND").path("best");

        // 已配置阶段的目标：对地精跟在关机后自由段不可见，助推段与再入段各一条弧段
        JsonNode configuredFine = arcsForTarget(phaseGround, "P-G-FINE", "TGT-PHASE-1");
        assertEquals(2, configuredFine.size());
        assertArcRangeAndPhases(configuredFine.get(0), 0.0, 8.0, "FINE_TRACKING", Arrays.asList("BOOST"));
        assertArcRangeAndPhases(configuredFine.get(1), 20.0, 30.0, "FINE_TRACKING", Arrays.asList("REENTRY"));

        // 未配置阶段的目标：阶段弧段与原始弧段逐点相同，不附带阶段/海拔元数据，但保留解析出的相机角色
        JsonNode plainFine = arcsForTarget(phaseGround, "P-G-FINE", "TGT-PLAIN");
        JsonNode plainRaw = arcsForTarget(rawGround, "P-G-FINE", "TGT-PLAIN");
        assertEquals(1, plainFine.size());
        assertEquals(1, plainRaw.size());
        assertEquals(plainRaw.get(0).path("startTime"), plainFine.get(0).path("startTime"));
        assertEquals(plainRaw.get(0).path("endTime"), plainFine.get(0).path("endTime"));
        assertEquals(plainRaw.get(0).path("pointCount"), plainFine.get(0).path("pointCount"));
        JsonNode plainPoints = plainFine.get(0).path("trajectoryPoints");
        JsonNode plainRawPoints = plainRaw.get(0).path("trajectoryPoints");
        assertEquals(plainRawPoints.size(), plainPoints.size(), "未配置阶段时阶段弧段与原始弧段逐点相同");
        for (int i = 0; i < plainPoints.size(); i++) {
            assertEquals(plainRawPoints.get(i).path("relativeTimeSec"), plainPoints.get(i).path("relativeTimeSec"));
            assertEquals(plainRawPoints.get(i).path("heightM"), plainPoints.get(i).path("heightM"));
            assertTrue(plainPoints.get(i).get("flightPhase").isNull(), "未配置阶段的目标轨迹点 flightPhase 为 null");
        }
        assertEquals(0, plainFine.get(0).path("flightPhases").size());
        assertEquals("FINE_TRACKING", plainFine.get(0).path("cameraRole").asText());

        // 目标摘要：已配置目标带类型与门槛，未配置目标两字段均为 null
        JsonNode targets = phaseGround.path("targets");
        assertEquals("BALLISTIC", targetSummary(targets, "TGT-PHASE-1").path("targetType").asText());
        assertEquals(10000.0, targetSummary(targets, "TGT-PHASE-1").path("minimumAltitudeM").asDouble(), 1e-9);
        assertTrue(targetSummary(targets, "TGT-PLAIN").path("targetType").isNull());
        assertTrue(targetSummary(targets, "TGT-PLAIN").path("minimumAltitudeM").isNull());
    }

    @Test
    void 轨迹点关闭时阶段摘要仍带相机角色与阶段信息() throws Exception {
        Path csv = writeEquatorialVerticalCsv("phase-points-off.csv", ballisticPhaseAltitudes());
        ObjectNode req = baseOverheadRequest(csv);
        req.put("trajectoryPointOutput", 0);
        ((ObjectNode) req.at("/ballistics/0"))
                .put("targetType", "BALLISTIC")
                .put("boostDurationSec", 8.0)
                .put("reentryStartSec", 20.0)
                .put("minimumAltitudeM", 10000.0);
        JsonNode body = postSearchOk(req);
        JsonNode phaseGround = groupByType(body.path("phasePayloadResults"), "GROUND").path("best");

        JsonNode fineArcs = arcsForPayload(phaseGround, "P-G-FINE");
        assertEquals(2, fineArcs.size());
        JsonNode boostArc = fineArcs.get(0);
        assertEquals(0, boostArc.path("trajectoryPoints").size(), "轨迹点关闭时不输出点明细");
        assertEquals(7, boostArc.path("pointCount").asInt(), "点数仍按 2..8 秒共 7 个采样点统计");
        assertEquals(6.0, boostArc.path("durationSeconds").asDouble(), 1e-9);
        assertEquals("FINE_TRACKING", boostArc.path("cameraRole").asText());
        assertEquals(1, boostArc.path("flightPhases").size());
        assertEquals("BOOST", boostArc.path("flightPhases").get(0).asText());

        JsonNode survArcs = arcsForPayload(phaseGround, "P-G-SURV");
        assertEquals(25, survArcs.get(0).path("pointCount").asInt());
        assertEquals(24.0, survArcs.get(0).path("durationSeconds").asDouble(), 1e-9);
        assertEquals(Arrays.asList("BOOST", "MIDCOURSE", "REENTRY"), textValues(survArcs.get(0).path("flightPhases")));

        // 目标级窗口摘要同样携带阶段信息，供只取摘要的调用方使用
        JsonNode windows = phaseGround.path("targets").get(0).path("visibleWindows");
        boolean found = false;
        for (JsonNode window : windows) {
            if ("P-G-SURV".equals(window.path("payloadId").asText())) {
                found = true;
                assertEquals(Arrays.asList("BOOST", "MIDCOURSE", "REENTRY"), textValues(window.path("flightPhases")));
                assertEquals("SURVEILLANCE_GUIDANCE", window.path("cameraRole").asText());
                assertEquals(25, window.path("pointCount").asInt());
            }
        }
        assertTrue(found, "目标窗口摘要中应包含对地监视引导载荷的窗口");
    }

    @Test
    void 启用阶段参数时原payloadResults逐字节不变() throws Exception {
        Path csv = writeEquatorialVerticalCsv("raw-unchanged.csv", ballisticPhaseAltitudes());
        ObjectNode plain = baseOverheadRequest(csv);
        ObjectNode phased = baseOverheadRequest(csv);
        ((ObjectNode) phased.at("/ballistics/0"))
                .put("targetType", "BALLISTIC")
                .put("boostDurationSec", 8.0)
                .put("reentryStartSec", 20.0)
                .put("minimumAltitudeM", 10000.0);

        byte[] plainBytes = postSearchRaw(plain);
        byte[] phasedBytes = postSearchRaw(phased);
        // ISO-8859-1 逐字节映射，便于按字节定位顶层分隔符
        String plainText = new String(plainBytes, StandardCharsets.ISO_8859_1);
        String phasedText = new String(phasedBytes, StandardCharsets.ISO_8859_1);
        String marker = ",\"phasePayloadResults\":";
        int plainIndex = plainText.lastIndexOf(marker);
        int phasedIndex = phasedText.lastIndexOf(marker);
        assertTrue(plainIndex > 0 && phasedIndex > 0, "两份响应都应包含顶层 phasePayloadResults 字段");
        // referenceUtc 与 payloadResults 两段在启用阶段参数前后逐字节相同
        assertEquals(plainText.substring(0, plainIndex), phasedText.substring(0, phasedIndex));
        assertEquals("null}", plainText.substring(plainIndex + marker.length()));
        assertTrue(phasedText.substring(phasedIndex + marker.length()).startsWith("[{\"payloadType\""));

        String rawSegment = phasedText.substring(0, phasedIndex);
        assertFalse(rawSegment.contains("cameraRole"), "原始结果不得输出相机角色");
        assertFalse(rawSegment.contains("flightPhases"), "原始结果不得输出阶段列表");
        assertFalse(rawSegment.contains("targetType"), "原始结果不得输出目标类型");
        assertFalse(rawSegment.contains("flightPhase\""), "原始结果不得输出逐点阶段");

        JsonNode plainBody = mapper.readTree(plainBytes);
        JsonNode phasedBody = mapper.readTree(phasedBytes);
        assertTrue(plainBody.get("phasePayloadResults").isNull());
        assertEquals(plainBody.path("payloadResults"), phasedBody.path("payloadResults"));
        assertEquals(3, phasedBody.size(), "顶层仍只有三个字段");
    }

    @Test
    void 同一阶段内海拔跌破门槛后回升时按采样点拆分弧段() throws Exception {
        double[] altitudes = new double[31];
        Arrays.fill(altitudes, 30000.0);
        // t=10..12 海拔跌到 5000m，低于 10000m 门槛；阶段不变（全程助推段），仅海拔门槛生效
        for (int t = 10; t <= 12; t++) {
            altitudes[t] = 5000.0;
        }
        Path csv = writeEquatorialVerticalCsv("altitude-dip.csv", altitudes);
        ObjectNode req = baseOverheadRequest(csv);
        ((ObjectNode) req.at("/ballistics/0"))
                .put("targetType", "BALLISTIC")
                .put("boostDurationSec", 30.0)
                .put("reentryStartSec", 30.0)
                .put("minimumAltitudeM", 10000.0);

        JsonNode body = postSearchOk(req);
        JsonNode rawGround = groupByType(body.path("payloadResults"), "GROUND").path("best");
        JsonNode phaseGround = groupByType(body.path("phasePayloadResults"), "GROUND").path("best");

        // 原始结果不应用海拔门槛：每台对地相机一条完整弧段
        assertEquals(1, arcsForPayload(rawGround, "P-G-FINE").size());
        assertEquals(1, arcsForPayload(rawGround, "P-G-SURV").size());

        // 阶段结果：海拔低于门槛的 3 个采样点被剔除，对地精跟与对地监视引导各拆成两条弧段
        for (String payloadId : new String[]{"P-G-FINE", "P-G-SURV"}) {
            String role = "P-G-FINE".equals(payloadId) ? "FINE_TRACKING" : "SURVEILLANCE_GUIDANCE";
            JsonNode arcs = arcsForPayload(phaseGround, payloadId);
            assertEquals(2, arcs.size(), payloadId + " 应被海拔低谷拆成两条弧段");
            assertArcRangeAndPhases(arcs.get(0), 0.0, 9.0, role, Arrays.asList("BOOST"));
            assertArcRangeAndPhases(arcs.get(1), 13.0, 30.0, role, Arrays.asList("BOOST"));
            for (JsonNode point : arcs.get(0).path("trajectoryPoints")) {
                assertTrue(point.path("heightM").asDouble() >= 10000.0);
            }
            for (JsonNode point : arcs.get(1).path("trajectoryPoints")) {
                assertTrue(point.path("heightM").asDouble() >= 10000.0);
            }
        }
        // 全程助推段：对空载荷不可见
        assertEquals(0, groupByType(body.path("phasePayloadResults"), "SPACE")
                .path("best").path("visibleArcCount").asInt());
    }

    @Test
    void 阶段切分出的单点碎片不作为稳定窗口输出() throws Exception {
        double[] altitudes = new double[31];
        Arrays.fill(altitudes, 20000.0);
        Path csv = writeEquatorialVerticalCsv("single-point-fragment.csv", altitudes);
        ObjectNode req = baseOverheadRequest(csv);
        // 助推时长 0.5 秒、1 秒采样：仅 t=0 一个采样点落在助推段，对地精跟的助推弧段只有一个点
        ((ObjectNode) req.at("/ballistics/0"))
                .put("targetType", "BALLISTIC")
                .put("boostDurationSec", 0.5)
                .put("reentryStartSec", 20.0)
                .put("minimumAltitudeM", 10000.0);

        JsonNode body = postSearchOk(req);
        JsonNode fineArcs = arcsForPayload(
                groupByType(body.path("phasePayloadResults"), "GROUND").path("best"), "P-G-FINE");
        assertEquals(1, fineArcs.size(), "单点助推碎片应被稳定弧段规则剔除，只剩再入段弧段");
        assertArcRangeAndPhases(fineArcs.get(0), 20.0, 30.0, "FINE_TRACKING", Arrays.asList("REENTRY"));
        // 对地监视引导在助推、自由段、再入段连续可见，不受碎片过滤影响
        JsonNode survArcs = arcsForPayload(
                groupByType(body.path("phasePayloadResults"), "GROUND").path("best"), "P-G-SURV");
        assertEquals(1, survArcs.size());
        assertArcRangeAndPhases(survArcs.get(0), 0.0, 30.0, "SURVEILLANCE_GUIDANCE",
                Arrays.asList("BOOST", "MIDCOURSE", "REENTRY"));
    }

    /**
     * 弹道阶段矩阵用例的海拔剖面（31 个整秒采样点，相对发射 0..30 秒）。
     * t=0..1 低于门槛 10000m；t=2..3 构造平坦 10000.0m 台阶以精确验证 heightM == minimumAltitudeM 等于门槛可见；
     * t=2..8 助推段；t=9..19 关机后自由段；t=20..26 再入段；t=27..30 低于 10000m。
     */
    private static double[] ballisticPhaseAltitudes() {
        double[] altitudes = new double[31];
        altitudes[0] = 0.0;
        altitudes[1] = 9999.0;
        altitudes[2] = 10000.0;
        altitudes[3] = 10000.0;
        for (int t = 4; t <= 8; t++) {
            altitudes[t] = 10000.0 + (t - 3) * 8000.0;
        }
        for (int t = 9; t <= 19; t++) {
            altitudes[t] = 120000.0;
        }
        for (int t = 20; t <= 26; t++) {
            altitudes[t] = 10000.0 + (26 - t) * 8000.0;
        }
        altitudes[27] = 9999.0;
        altitudes[28] = 5000.0;
        altitudes[29] = 1000.0;
        altitudes[30] = 0.0;
        return altitudes;
    }

    private Path writeEquatorialVerticalCsv(String filename, double[] altitudesM) throws Exception {
        // 采用 12:00:00.000 UTC 作为测试轨迹首点，使儒略日小数部分精确对齐整秒，避免采样插值在上升斜坡处早于首点 1e-7 秒。
        double baseSec = OrbitCalculator.utcToJ2000Sec("2026/07/01 12:00:00.000");
        StringBuilder sb = new StringBuilder();
        sb.append("YYYY,MM,dd,HH,mm,ss.SSS,ECEF_X,ECEF_Y,ECEF_Z,energy,dt,ECI_X,ECI_Y,ECI_Z,ECI_VX,ECI_VY,ECI_VZ,ECEF_Vx,ECEF_Vy,ECEF_Vz\n");
        for (int t = 0; t < altitudesM.length; t++) {
            double absSec = baseSec + t;
            String utc = OrbitCalculator.j2000ToUtcMillis(absSec);
            String[] dateTime = utc.split(" ");
            String[] ymd = dateTime[0].split("/");
            String[] hms = dateTime[1].split(":");
            double ecefX = OrbitCalculator.EARTH_EQUATORIAL_RADIUS_M + altitudesM[t];
            OrbitCalculator.Vector3 eci = OrbitCalculator.ecefToEciPos(
                    new OrbitCalculator.Vector3(ecefX, 0.0, 0.0), absSec);
            sb.append(String.format(Locale.US,
                    "%s,%s,%s,%s,%s,%s,%.6f,0.0,0.0,0.0,1.0,%.6f,%.6f,%.6f,0.0,0.0,0.0,0.0,0.0,0.0\n",
                    ymd[0], ymd[1], ymd[2], hms[0], hms[1], hms[2], ecefX, eci.x, eci.y, eci.z));
        }
        Path path = storageRoot.resolve(filename);
        Files.write(path, sb.toString().getBytes(StandardCharsets.UTF_8));
        return path;
    }

    private ObjectNode baseOverheadRequest(Path csv) {
        double epochJ2000 = OrbitCalculator.utcToJ2000Sec("2026/07/01 12:00:00.000");
        // 求历元时刻 J2000 +X 轴对应的地固经度，将赤道圆轨卫星置于地固经度 0° 正上方
        double lonAtEpochDeg = OrbitCalculator.ecefToGeodetic(
                OrbitCalculator.eciToEcefPos(new OrbitCalculator.Vector3(8378137.0, 0.0, 0.0), epochJ2000))[1];

        ObjectNode req = mapper.createObjectNode();
        req.put("startOffsetSec", 0)
                .put("stepSizeSec", 10)
                .put("numCalculations", 1)
                .put("targetSampleStepSec", 1.0)
                .put("trajectoryPointOutput", 1)
                .put("orbitModel", "TWO_BODY");
        req.putArray("ballistics").addObject()
                .put("targetId", "TGT-PHASE-1")
                .put("targetName", "阶段测试目标")
                .put("csvPath", csv.toString())
                .put("baseLaunchUTC", "2026/07/01 12:00:00.000");

        ObjectNode sat = req.putArray("satellites").addObject();
        sat.put("satelliteId", "SAT-OVERHEAD")
                .put("name", "天顶星")
                .put("semiMajorAxisM", 8378137.0)
                .put("eccentricity", 0.0)
                .put("inclinationDeg", 0.0)
                .put("raanDeg", 0.0)
                .put("argumentOfPerigeeDeg", 0.0)
                .put("meanAnomalyDeg", -lonAtEpochDeg)
                .put("epochUtc", "2026/07/01 12:00:00.000");
        ArrayNode payloads = sat.putArray("payloads");
        payloads.add(standardPayload("P-G-FINE", "GROUND", "FINE_TRACKING"));
        payloads.add(standardPayload("P-G-SURV", "GROUND", "SURVEILLANCE_GUIDANCE"));
        payloads.add(standardPayload("P-S-FINE", "SPACE", "FINE_TRACKING"));
        payloads.add(standardPayload("P-S-SURV", "SPACE", "SURVEILLANCE_GUIDANCE"));
        return req;
    }

    private ObjectNode standardPayload(String id, String type, String role) {
        ObjectNode node = mapper.createObjectNode();
        node.put("payloadId", id)
                .put("payloadName", id)
                .put("payloadType", type)
                .put("cameraRole", role)
                .put("minDistanceKm", 0.0)
                .put("maxDistanceKm", 10000.0)
                .put("angleRateDegPerSec", "SPACE".equals(type) ? -1.0 : 90.0)
                .put("sunAvoidHalfAngleDeg", 0.0).put("fovHalfAngleDeg", 180.0)
                .put("startupAngleRateDegPerSec", -1.0);
        node.putNull("azimuthMinDeg").putNull("azimuthMaxDeg")
                .putNull("elevationMinDeg").putNull("elevationMaxDeg");
        return node;
    }

    private JsonNode postSearchOk(ObjectNode req) throws Exception {
        MvcResult pending = mockMvc.perform(post("/api/orbit/visibility/search")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(req)))
                .andExpect(request().asyncStarted())
                .andReturn();
        pending.getAsyncResult(30000);
        byte[] bytes = mockMvc.perform(asyncDispatch(pending))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();
        return mapper.readTree(bytes);
    }

    /** 提交窗口搜索并返回 HTTP 原始响应字节，供逐字节比较；流式成功响应经异步分发后才写正文。 */
    private byte[] postSearchRaw(JsonNode req) throws Exception {
        MvcResult pending = mockMvc.perform(post("/api/orbit/visibility/search")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(req)))
                .andReturn();
        if (pending.getRequest().isAsyncStarted()) {
            pending.getAsyncResult(30000);
            return mockMvc.perform(asyncDispatch(pending)).andReturn().getResponse().getContentAsByteArray();
        }
        return pending.getResponse().getContentAsByteArray();
    }

    /** 断言参数错误沿用 400 单字段 {"error"} 合同（错误体同样以流式类型返回，兼容两种分发路径），返回错误体。 */
    private JsonNode postSearchExpectBadRequest(JsonNode req) throws Exception {
        MvcResult pending = mockMvc.perform(post("/api/orbit/visibility/search")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(mapper.writeValueAsBytes(req)))
                .andReturn();
        byte[] bytes;
        int status;
        if (pending.getRequest().isAsyncStarted()) {
            pending.getAsyncResult(30000);
            MvcResult dispatched = mockMvc.perform(asyncDispatch(pending))
                    .andExpect(status().isBadRequest())
                    .andReturn();
            bytes = dispatched.getResponse().getContentAsByteArray();
            status = dispatched.getResponse().getStatus();
        } else {
            bytes = pending.getResponse().getContentAsByteArray();
            status = pending.getResponse().getStatus();
            assertEquals(400, status);
        }
        JsonNode error = mapper.readTree(bytes);
        assertEquals(1, error.size(), "错误响应只能有 error 一个字段");
        assertFalse(error.path("error").asText().isEmpty());
        return error;
    }

    /** 返回指定载荷对指定目标的可见弧段数组；该组合没有弧段时返回空数组。 */
    private static JsonNode arcsForTarget(JsonNode offsetNode, String payloadId, String targetId) {
        for (JsonNode sat : offsetNode.path("visibleSatellites")) {
            for (JsonNode payload : sat.path("payloadResults")) {
                if (!payloadId.equals(payload.path("payloadId").asText())) {
                    continue;
                }
                for (JsonNode target : payload.path("targets")) {
                    if (targetId.equals(target.path("targetId").asText())) {
                        return target.path("visibleArcs");
                    }
                }
            }
        }
        return JsonNodeFactory.instance.arrayNode();
    }

    /** 在偏移结果的 targets 摘要中按目标 ID 查找目标摘要。 */
    private static JsonNode targetSummary(JsonNode targets, String targetId) {
        for (JsonNode target : targets) {
            if (targetId.equals(target.path("targetId").asText())) {
                return target;
            }
        }
        fail("未找到目标摘要: " + targetId);
        return null;
    }

    /** 把 JSON 字符串数组转成 Java 列表，便于与 Arrays.asList 直接比较。 */
    private static List<String> textValues(JsonNode array) {
        List<String> values = new ArrayList<String>();
        for (JsonNode value : array) {
            values.add(value.asText());
        }
        return values;
    }

    private static JsonNode groupByType(JsonNode groups, String type) {
        for (JsonNode group : groups) {
            if (type.equals(group.path("payloadType").asText())) {
                return group;
            }
        }
        fail("未找到载荷分组: " + type);
        return null;
    }

    private static JsonNode arcsForPayload(JsonNode offsetNode, String payloadId) {
        for (JsonNode sat : offsetNode.path("visibleSatellites")) {
            for (JsonNode payload : sat.path("payloadResults")) {
                if (payloadId.equals(payload.path("payloadId").asText())) {
                    return payload.path("targets").get(0).path("visibleArcs");
                }
            }
        }
        fail("未找到载荷可见结果: " + payloadId);
        return null;
    }

    private static void assertArcRangeAndPhases(JsonNode arc, double expectedStartRelSec, double expectedEndRelSec,
                                                String expectedRole, List<String> expectedPhases) {
        assertEquals(expectedRole, arc.path("cameraRole").asText());
        List<String> actualPhases = new ArrayList<String>();
        for (JsonNode phase : arc.path("flightPhases")) {
            actualPhases.add(phase.asText());
        }
        assertEquals(expectedPhases, actualPhases);
        JsonNode points = arc.path("trajectoryPoints");
        assertTrue(points.size() >= 2);
        assertEquals(expectedStartRelSec, points.get(0).path("relativeTimeSec").asDouble(), 1e-6);
        assertEquals(expectedEndRelSec, points.get(points.size() - 1).path("relativeTimeSec").asDouble(), 1e-6);
        assertEquals(expectedEndRelSec - expectedStartRelSec, arc.path("durationSeconds").asDouble(), 1e-6);
    }
}
