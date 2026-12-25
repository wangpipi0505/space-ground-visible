package com.runisys.orbit.spacevisibility.domain.ballistic.visibility;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraint;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadType;
import com.runisys.orbit.spacevisibility.domain.payload.StandardPayloads;
import com.runisys.orbit.spacevisibility.domain.space.illumination.IlluminationState;
import com.runisys.orbit.spacevisibility.domain.space.illumination.SolarGeometry;
import org.junit.jupiter.api.Test;

import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.BallisticVisibilityGeometry.isStandardTargetObservable;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.BallisticVisibilityGeometry.sunDirectionEci;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator.toDomainVector;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 对地口径本影豁免太阳回避的领域用例（文档对齐改动方案 A2，T32）。
 *
 * <p>政策：太阳回避保护的是观测相机免受直射，豁免判定主体是观测星自身的地影状态——
 * 观测星处于本影（{@link SolarGeometry#illumination} 现有二态模型输出 UMBRA）时豁免，
 * 光照照常执行；当前二态模型没有半影状态，A3/T35 升级三态后半影按保守原则归入
 * “照常执行”（本用例对照侧的“非本影即拒绝”断言届时自动覆盖半影）。</p>
 *
 * <p>几何构造：观测星沿生产太阳方向（T31 起 {@code sunDirectionEci} 为 DE405/EME2000）
 * 放到背日侧 7000 km（超出 WGS84 长半轴，朝阳射线被椭球截断 → 本影），或镜像到朝阳侧
 * 7000 km（背向地球 → 光照）；目标取观测星沿太阳方向前移 1000 米，视线与太阳方向夹角
 * 恒为 0°，必然落入任何正的太阳回避半角锥；载荷距离不限、姿态窗口不限、目标速度取与
 * 观测星相同的向量（A1/T33 矢量法：相对速度为零、角速度为零，速率条件不参与）、
 * 视线无地球遮挡，唯一可能拒绝样本的条件就是太阳回避——断言结果直接反映豁免政策。</p>
 *
 * <p>豁免主体=观测星的归因设计：两用例的视线几何完全相同（同长度、同指向），唯一差别是
 * 观测星从背日侧镜像到朝阳侧，即观测星的地影状态；目标始终与观测星同处一侧（同明同暗），
 * 目标地影状态不参与豁免判定。旧语义（恒回避）不设运行时开关，本用例即新语义的验收口径。</p>
 */
class BallisticUmbraSunAvoidanceExemptionTest {
    private static final double TIME = OrbitCalculator.utcToJ2000Sec("2026/07/01 10:00:00.000");

    /**
     * 距离不限（0=不限）、姿态窗口不限、目标与观测星同速（角速度零），仅保留太阳回避半角一个生效条件。
     * A6/T34 前 rate=0 依赖旧闭边界 0 ≤ 0 放行同速样本；GROUND 的 0 本就是真实零上限，
     * 严格化后 ω ≥ 0 恒拒绝，表达“速率不参与本用例”必须显式使用有限大上限。
     */
    private static PayloadConstraint constraint(double sunAvoidHalfAngleDeg) {
        return StandardPayloads.create(PayloadType.GROUND, 0.0, 0.0, null, null, null, null,
                Double.MAX_VALUE, sunAvoidHalfAngleDeg, null);
    }

    /** 弹道 Vector3（OrbitCalculator.Vector3）转共用域 Vector3，供 SolarGeometry 本影判定与生产入口一致取位。 */
    private static Vector3 domain(OrbitCalculator.Vector3 vector) {
        return toDomainVector(vector);
    }

    @Test
    void 观测星在本影且视线在太阳回避锥内时豁免可见() {
        // 生产太阳方向：DE405/EME2000（T31 起唯一来源），观测星、目标、太阳同帧。
        OrbitCalculator.Vector3 sun = sunDirectionEci(TIME);
        // 观测星放到背日侧 7000 km：指向太阳的射线穿过 WGS84 椭球，先核实本影几何前提。
        OrbitCalculator.Vector3 satellite = sun.scale(-7000000.0);
        OrbitCalculator.Vector3 target = satellite.add(sun.scale(1000.0));
        // LVLH 构造需要不平行径向的速度：取太阳方向的正交方向即可，本用例姿态窗口不限。
        Vector3 velocity = domain(sun).cross(new Vector3(0, 0, 1)).scale(7500.0);
        assertEquals(IlluminationState.UMBRA, SolarGeometry.illumination(domain(satellite), domain(sun)),
                "几何前提：背日侧观测星应处于本影（二态模型）");
        // 太阳回避半角 10°：视线与太阳夹角 0° < 10°，T32 前恒拒绝，A2 本影豁免后必须可见。
        assertTrue(isStandardTargetObservable(satellite, velocity, target, velocity, constraint(10.0), TIME),
                "本影豁免：观测星在地影内且视线在太阳回避锥内应判可见");
        // 对照：太阳回避关闭（0）时同样可见，证明可见并非其它条件意外放行。
        assertTrue(isStandardTargetObservable(satellite, velocity, target, velocity, constraint(0.0), TIME),
                "对照：太阳回避关闭时可见");
    }

    @Test
    void 光照区同几何仍执行太阳回避拒绝() {
        OrbitCalculator.Vector3 sun = sunDirectionEci(TIME);
        // 与本影用例同几何，仅把观测星镜像到朝阳侧：唯一变量是观测星光照状态。
        OrbitCalculator.Vector3 satellite = sun.scale(7000000.0);
        OrbitCalculator.Vector3 target = satellite.add(sun.scale(1000.0));
        Vector3 velocity = domain(sun).cross(new Vector3(0, 0, 1)).scale(7500.0);
        assertEquals(IlluminationState.SUNLIT, SolarGeometry.illumination(domain(satellite), domain(sun)),
                "几何前提：朝阳侧观测星应为光照（二态模型）");
        // 光照照常执行太阳回避：夹角 0° < 10° → 拒绝；T35 三态后半影按同一“非本影即执行”分支拒绝。
        assertFalse(isStandardTargetObservable(satellite, velocity, target, velocity, constraint(10.0), TIME),
                "光照不豁免：阳照侧同几何仍应因太阳回避拒绝");
        // 对照：太阳回避关闭（0）时可见，排除其它条件误拒。
        assertTrue(isStandardTargetObservable(satellite, velocity, target, velocity, constraint(0.0), TIME),
                "对照：太阳回避关闭时可见");
    }
}
