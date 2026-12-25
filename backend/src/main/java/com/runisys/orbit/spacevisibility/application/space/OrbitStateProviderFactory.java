package com.runisys.orbit.spacevisibility.application.space;

import com.runisys.orbit.spacevisibility.domain.orbit.OrbitStateProvider;
import com.runisys.orbit.spacevisibility.domain.space.orbit.HighFidelityOrbitStateProvider;
import com.runisys.orbit.spacevisibility.domain.space.orbit.SpaceOrbitStateProvider;
import com.runisys.orbit.spacevisibility.domain.space.orbit.TwoBodyOrbitStateProvider;
import com.runisys.orbit.spacevisibility.infrastructure.space.persistence.entity.SatelliteEntity;
import com.runisys.orbit.spacevisibility.infrastructure.space.persistence.entity.TargetEntity;
import java.time.Instant;
import java.time.ZoneOffset;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * 把空间持久化实体转换为普通领域参数并接入公共轨道传播工具。
 * BigDecimal 的原 doubleValue 顺序及 LocalDateTime 按 UTC 转 Instant 保留在应用层；
 * 返回值仍为旧 OrbitStateProvider，窗口扫描和应用调用签名无需改变。
 */
@Component
public class OrbitStateProviderFactory {

    /** 外推档位常量（M1）：缺省 J2 RK4；二体/高保真为 2.1 显式可选档位，TLE 口径与档位无关。 */
    public static final String PROPAGATION_MODE_J2_RK4 = "J2_RK4";
    public static final String PROPAGATION_MODE_TWO_BODY = "TWO_BODY";
    public static final String PROPAGATION_MODE_HIGH_FIDELITY = "HIGH_FIDELITY";

    /** 原应用 RK4 配置步长，秒；默认10秒，合法性继续由原传播器校验。 */
    private final double keplerRk4StepSec;

    /** 接收原应用配置，不提前校验，以保留 TLE 路径不受六根数步长影响的旧行为。 */
    public OrbitStateProviderFactory(@Value("${space.visibility.orbit.kepler-rk4-step-sec:10}") double keplerRk4StepSec) {
        this.keplerRk4StepSec = keplerRk4StepSec;
    }

    /**
     * 将我方卫星表记录转换为可按时刻外推位置的轨道提供器，支持 TLE_SGP4 和 KEPLER_6 两种模型。
     *
     * @param entity 我方卫星持久化实体
     * @return 对应轨道外推器
     */
    public OrbitStateProvider fromSatellite(SatelliteEntity entity) {
        return fromSatellite(entity, PROPAGATION_MODE_J2_RK4);
    }

    /**
     * 带外推档位的卫星转换（M1）：TLE_SGP4 与档位无关（恒 SGP4/SDP4，档位参数忽略）；
     * KEPLER_6 按 propagationMode 路由——J2_RK4（缺省）/ TWO_BODY / HIGH_FIDELITY。
     *
     * @param entity 我方卫星持久化实体
     * @param propagationMode 外推档位（已归一化或原始文本，归一化幂等）
     * @return 对应轨道外推器
     */
    public OrbitStateProvider fromSatellite(SatelliteEntity entity, String propagationMode) {
        return create(entity.getModelType(), entity.getFirstOrbit(), entity.getSecondOrbit(),
                entity.getSemiMajorAxis(), entity.getEccentricity(), entity.getInclination(),
                entity.getRaan(), entity.getArgumentOfPerigee(), entity.getMeanAnomaly(), entity.getEpochTime(),
                normalizePropagationMode(propagationMode));
    }

    /**
     * 外推档位归一化：缺省/空白回填 J2_RK4，大小写不敏感；未知取值显式拒绝，不静默降级
     * （M1 解禁 TWO_BODY/HIGH_FIDELITY，T38 冻结的字段名与缺省值不变）。
     */
    public static String normalizePropagationMode(String raw) {
        String mode = raw == null || raw.trim().isEmpty()
                ? PROPAGATION_MODE_J2_RK4 : raw.trim().toUpperCase(java.util.Locale.ROOT);
        if (!PROPAGATION_MODE_J2_RK4.equals(mode) && !PROPAGATION_MODE_TWO_BODY.equals(mode)
                && !PROPAGATION_MODE_HIGH_FIDELITY.equals(mode)) {
            throw new IllegalArgumentException("外推档位 propagationMode 仅支持 J2_RK4、TWO_BODY、HIGH_FIDELITY"
                    + "（TLE 口径恒为 SGP4/SDP4，与档位无关）");
        }
        return mode;
    }

    /**
     * 将空间目标表记录转换为可按时刻外推位置的轨道提供器。
     *
     * @param entity 空间目标持久化实体
     * @return 对应轨道外推器
     */
    public OrbitStateProvider fromTarget(TargetEntity entity) {
        // 规划/目录口径（2.4 等）不做档位参数扩展：恒按缺省 J2 RK4（B4 规则）
        return create(entity.getModelType(), entity.getFirstOrbit(), entity.getSecondOrbit(),
                entity.getSemiMajorAxis(), entity.getEccentricity(), entity.getInclination(),
                entity.getRaan(), entity.getArgumentOfPerigee(), entity.getMeanAnomaly(), entity.getEpochTime(),
                PROPAGATION_MODE_J2_RK4);
    }

    /**
     * 根据轨道模型选择 TLE SGP4 或六根数开普勒外推，并在所需字段缺失时尽早返回明确输入错误。
     *
     * @param modelType 轨道模型标识
     * @param firstOrbit TLE 第一行
     * @param secondOrbit TLE 第二行
     * @param semiMajorAxis 半长轴（米）
     * @param eccentricity 偏心率
     * @param inclination 轨道倾角（度）
     * @param raan 升交点赤经（度）
     * @param argumentOfPerigee 近地点幅角（度）
     * @param meanAnomaly 平近点角（度）
     * @param epochTime 六根数历元（UTC）
     * @return 轨道外推器
     */
    private OrbitStateProvider create(String modelType,
                                      String firstOrbit,
                                      String secondOrbit,
                                      java.math.BigDecimal semiMajorAxis,
                                      java.math.BigDecimal eccentricity,
                                      java.math.BigDecimal inclination,
                                      java.math.BigDecimal raan,
                                      java.math.BigDecimal argumentOfPerigee,
                                      java.math.BigDecimal meanAnomaly,
                                      java.time.LocalDateTime epochTime,
        String propagationMode) {
        if ("TLE_SGP4".equalsIgnoreCase(modelType)) {
            return SpaceOrbitStateProvider.fromTle(firstOrbit, secondOrbit);
        }
        if (!"KEPLER_6".equalsIgnoreCase(modelType) || semiMajorAxis == null || eccentricity == null
                || inclination == null || raan == null || argumentOfPerigee == null || meanAnomaly == null
                || epochTime == null) {
            throw new IllegalArgumentException("轨道模型或轨道参数无效");
        }
        Instant epochInstant = epochTime.toInstant(ZoneOffset.UTC);
        double a = semiMajorAxis.doubleValue();
        double e = eccentricity.doubleValue();
        double i = inclination.doubleValue();
        double raanValue = raan.doubleValue();
        double argp = argumentOfPerigee.doubleValue();
        double ma = meanAnomaly.doubleValue();
        // M1 档位路由：缺省 J2 RK4 保持既有实现；二体/高保真为显式可选档位
        if (PROPAGATION_MODE_TWO_BODY.equals(propagationMode)) {
            return new TwoBodyOrbitStateProvider(a, e, i, raanValue, argp, ma, epochInstant);
        }
        if (PROPAGATION_MODE_HIGH_FIDELITY.equals(propagationMode)) {
            return new HighFidelityOrbitStateProvider(a, e, i, raanValue, argp, ma, epochInstant);
        }
        return SpaceOrbitStateProvider.fromElements(a, e, i, raanValue, argp, ma, epochInstant, keplerRk4StepSec);
    }
}
