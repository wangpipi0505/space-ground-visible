package com.runisys.orbit.spacevisibility.domain.orbit;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import java.time.Instant;

/**
 * 轨道状态提供器：对外只暴露按时刻获取轨道状态的能力，是轨道外推与窗口计算之间的唯一接口。
 * 窗口扫描（domain.window）只消费本接口返回的位置/速度，不感知 SGP4、数值积分等具体外推实现；
 * 其他功能需要轨道外推时，直接以 TLE 两行根数或历元六根数构造具体实现类即可独立使用。
 *
 * <p>坐标系统一约定：所有实现输出的位置/速度均为 TEME 系（真赤道平春分点 of-date 系）。
 * TLE/SGP4 原生输出即 TEME；六根数数值积分在 EME2000 惯性系计算后经 Orekit 完整 PV 变换
 * （同时变换位置与速度，含帧旋转项）转换到 TEME。该约定与站心几何的 GMST 旋转、DE405/TEME
 * 太阳方向配套。</p>
 *
 * <p>速度契约（改动方案 A1/T33）：{@link #velocityAt} 必须返回显式瞬时速度——SGP4/积分状态/解析
 * 公式给出的真实速度，禁止以位置差分冒充。默认实现自 T33 起抛出不支持异常，防止真实 provider
 * 静默回落中心差分、让矢量法退化为“对差分速度再做叉乘”；位置差分只保留为
 * {@link #centralDifferenceVelocityAt} 明确命名的测试/兼容工具，供收敛对照与历史口径复现。</p>
 */
public interface OrbitStateProvider {

    /**
     * 返回指定时刻的 TEME 系位置。
     *
     * @param instant 外推时刻（UTC）
     * @return TEME 位置，单位米
     */
    Vector3 positionAt(Instant instant);

    /**
     * 返回指定时刻的 TEME 系显式瞬时速度（米/秒）。
     *
     * <p>真实 provider 必须覆盖本方法：TLE 档取 SGP4 完整 PV 的 TEME 瞬时速度；六根数档取
     * 数值积分状态速度经 EME2000→TEME 完整 PV 变换的分量。未实现显式瞬时速度的 provider
     * 直接抛出不支持异常，绝不静默套用中心差分——改动方案 A1 强制约束。</p>
     *
     * @param instant 外推时刻（UTC）
     * @return TEME 速度，单位米/秒
     */
    default Vector3 velocityAt(Instant instant) {
        throw new UnsupportedOperationException(
                getClass().getName() + " 未实现显式瞬时速度 velocityAt；"
                        + "改动方案 A1/T33 禁止回落默认中心差分，请实现传播器瞬时速度");
    }

    /**
     * 明确命名的位置中心差分速度（米/秒）：[position(t+1s) − position(t−1s)] / 2。
     *
     * <p>只允许两类用途：①测试中作为“显式瞬时速度 ≠ 默认中心差分”单元测试的对照参考；
     * ②历史兼容工具复现旧口径。生产判定链（窗口扫描、载荷可见性）禁止调用本方法——
     * 该方法体就是原默认实现，保留于此是为了让差分口径在代码中只有一个权威出处，
     * 并在其名称与调用点上显式可见，而不是藏在接口默认方法里被静默使用。</p>
     *
     * @param provider 位置来源 provider
     * @param instant 差分中心时刻（UTC）
     * @return 中心差分速度，单位米/秒
     */
    static Vector3 centralDifferenceVelocityAt(OrbitStateProvider provider, Instant instant) {
        Vector3 before = provider.positionAt(instant.minusSeconds(1));
        Vector3 after = provider.positionAt(instant.plusSeconds(1));
        return after.subtract(before).scale(0.5);
    }
}
