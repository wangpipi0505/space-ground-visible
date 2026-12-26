package com.runisys.orbit.spacevisibility.application.ballistic;

import com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator;
import com.runisys.orbit.spacevisibility.infrastructure.ballistic.files.TrajectoryFileResolver;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;

/**
 * 弹道窗口应用编排：按输入视图转换参数，保留默认双星、单/多目标分支和 V2 搜索顺序。
 * Web 构造器经文件解析服务持有上传租约或远程作用域，输入完整加载后立即释放，计算只访问内存。
 * 无参构造器支持独立 Java 调用，通过文件设施解析地址；数值算法、JSON 写出和 HTTP 响应由各自层负责。
 */
@Service
public class BallisticVisibilityService {
    private final OrbitCalculator.BallisticCsvLoader loader;

    /** 正式 Web 使用显式资源生命周期；原 URI 仍从请求传给算法，不替换成临时文件路径。 */
    @Autowired
    public BallisticVisibilityService(BallisticTrajectoryService trajectories) {
        this.loader = source -> {
            // 窗口旧接口的空源错误文案含句号；文件辅助入口自行保留其既有协议，不让辅助文案覆盖计算合同。
            if (source == null || source.trim().isEmpty()) {
                throw new IllegalArgumentException("弹道文件位置不能为空。");
            }
            return trajectories.parse(source).parsed;
        };
    }

    /** 保留直接 Java 调用的原解析策略，不要求启动 Spring 容器。 */
    public BallisticVisibilityService() {
        this.loader = TrajectoryFileResolver::parseBallisticCsvWithReference;
    }

    /**
     * 按原控制器顺序转换、加载与搜索；每份源数据携带自身参考历元，绝不写静态 referenceEpochSec。
     * STK06 缺陷3（2026-12-27）：Web 请求链路不再读写 OrbitCalculator 的全局可变字段
     * utcOffsetSec/referenceEpochSec——UTC 偏移按 HTTP 约定恒为 0，随本次请求显式传参贯穿
     * 解析、传播与判定，并发请求之间无互扰（此前⑥与②并发曾出现一次 HTTP 500）；
     * 单线程数值结果与修复前逐位一致。
     * @param request 应用输入视图，单位、缺省值及别名由输入适配器保留
     * @return 原 V2 结果，由控制器调用 writeJsonTo 流式输出
     * @throws IOException 原源文件读取错误，控制器保持原 500 语义
     */
    public OrbitCalculator.LaunchSearchResultV2 search(BallisticVisibilityInput request) throws IOException {
        // HTTP 输入一律为真 UTC 字面量，请求局部时区偏移恒为 0（不再写入全局 utcOffsetSec）。
        final double requestUtcOffsetSec = 0.0;

        // 1. 解析卫星列表（空则用默认星座）
        List<OrbitCalculator.OrbitElements> satellites = request.getSatellites().isEmpty()
                ? defaultSatellites()
                : request.toSatellites();

        OrbitCalculator.LaunchSearchResultV2 result;
        if (!request.getBallistics().isEmpty()) {
            result = OrbitCalculator.searchLaunchOffsetsV2(
                    request.toBallisticInputs(),
                    request.getStartOffsetSec(),
                    request.getStepSizeSec(),
                    request.getNumCalculations(),
                    satellites,
                    request.getSensorFovDeg(),
                    request.toOrbitModel(),
                    request.getTargetSampleStepSec(),
                    request.getTrajectoryPointOutput(),
                    request.toSensorVisibilityConfig(),
                    requestUtcOffsetSec, null, loader);
        } else {
            // 2. 兼容旧单目标输入：先校验空路径，再校验可选阶段参数与解析弹道文件（支持CSV和Excel）
            String singlePath = request.getBallisticCsvPath();
            if (singlePath == null || singlePath.trim().isEmpty()) {
                throw new IllegalArgumentException("弹道文件位置不能为空。");
            }
            OrbitCalculator.TargetPhaseConfig singlePhaseConfig = request.toSingleTargetPhaseConfig();
            OrbitCalculator.ParsedBallisticCsv parsedBallistic =
                    loader.load(singlePath);
            List<OrbitCalculator.BallisticPoint> ballisticPoints = parsedBallistic.points;

            // 3. 确定基准发射时间（请求局部偏移口径，不读全局 utcOffsetSec）
            String utcInput = request.getBaseLaunchUtc();
            double baseLaunchJ2000;
            if (utcInput != null && !utcInput.trim().isEmpty()) {
                baseLaunchJ2000 = OrbitCalculator.utcToJ2000Sec(utcInput.trim(), requestUtcOffsetSec);
            } else {
                baseLaunchJ2000 = parsedBallistic.referenceEpochSec;
            }

            // 4. 执行单目标搜索（请求局部偏移口径）
            result = OrbitCalculator.searchLaunchOffsetsV2(
                    baseLaunchJ2000,
                    request.getStartOffsetSec(),
                    request.getStepSizeSec(),
                    request.getNumCalculations(),
                    satellites,
                    ballisticPoints,
                    request.getSensorFovDeg(),
                    request.toOrbitModel(),
                    request.getTargetSampleStepSec(),
                    parsedBallistic.referenceEpochSec,
                    request.getTrajectoryPointOutput(),
                    request.toSensorVisibilityConfig(),
                    singlePhaseConfig,
                    requestUtcOffsetSec,
                    null);
        }

        return result;
    }

    // ========== 内置默认星座 ==========

    private static List<OrbitCalculator.OrbitElements> defaultSatellites() {
        List<OrbitCalculator.OrbitElements> list = new ArrayList<>();
        list.add(defaultSat("SAT-A", 30.0));
        list.add(defaultSat("SAT-B", 0.0));
        return list;
    }

    private static OrbitCalculator.OrbitElements defaultSat(String name, double meanAnomalyDeg) {
        OrbitCalculator.OrbitElements e = new OrbitCalculator.OrbitElements();
        e.satelliteId = name;
        e.name = name;
        e.semiMajorAxisM = 7530612.0;
        e.eccentricity = 0.00085;
        e.inclinationDeg = 64.8;
        e.raanDeg = 120.0;
        e.argumentOfPerigeeDeg = 270.0;
        e.meanAnomalyDeg = meanAnomalyDeg;
        // 默认星座历元同样走请求局部偏移口径（HTTP 的 UTC 约定为 0），不读全局 utcOffsetSec。
        e.epochSec = OrbitCalculator.getDefaultSatelliteEpochSec(0.0);
        return e;
    }

}
