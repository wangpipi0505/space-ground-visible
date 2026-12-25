package com.runisys.orbit.spacevisibility.domain.space.visibility;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import java.time.Instant;

/**
 * 执行单个采样时刻的观测判定。
 * 将双方轨道状态读取（位置与显式瞬时速度）与载荷/光照判定隔离，窗口扫描只关心返回的可见状态。
 * 改动方案 A1/T33：观测星与目标速度一律取 provider 的显式瞬时速度
 * （TLE=SGP4 PV、六根数=积分状态速度经完整帧变换），不再做位置中心差分，
 * 也不再构造“上一采样时刻视线”——矢量法视线角速度 ω=|r×v|/|r|² 每时刻可独立判定。
 */
public final class ObservationSampleEvaluator {

    /**
     * 读取观测星和目标星的轨道状态（位置与瞬时速度），并委托领域载荷判定器生成采样结果。
     *
     * @param observer 我方观测星及载荷约束
     * @param target 被观测空间目标
     * @param observerPositionCache 当前规划内的观测星位置缓存
     * @param targetPositionCache 目标位置缓存（同一规划内复用，避免重复外推）
     * @param instant 当前采样时刻
     * @return 当前时刻的几何可见性、矢量法视线角速度与双方光照状态
     */
    public VisibilitySample evaluate(VisibilityObserver observer,
                              VisibilityTarget target,
                              OrbitPositionCache observerPositionCache,
                              OrbitPositionCache targetPositionCache,
                              Instant instant) {
        return evaluate(observer, target, observerPositionCache, targetPositionCache, instant,
                com.runisys.orbit.spacevisibility.domain.space.illumination.SolarGeometry.DEFAULT_SUN_ANGULAR_RADIUS_DEG);
    }

    /**
     * 按本次规划形参计算采样结果。太阳视半径形参为历史兼容形参：A3/T35 起载荷判定域的光照
     * 一律按 {@code SolarGeometry} 球面三态模型（γ=16′ 内部常量，半影真实产生）判定，传入值
     * 不参与判定；目标观测与下传的光照按各自域口径独立成立（下传保持 WinTool 确认的圆柱影）。
     */
    public VisibilitySample evaluate(VisibilityObserver observer,
                              VisibilityTarget target,
                              OrbitPositionCache observerPositionCache,
                              OrbitPositionCache targetPositionCache,
                              Instant instant,
                              double sunAngularRadiusDeg) {
        Vector3 observerPosition = observerPositionCache.positionAt(observer.getOrbit(), instant);
        Vector3 targetPosition = targetPositionCache.positionAt(target.getOrbit(), instant);
        // 双方速度均为 provider 显式瞬时速度（A1/T33）；provider 未实现显式速度时按接口契约抛出
        // 不支持异常，绝不静默回落位置差分。相对速度与 ω 由 PayloadVisibilityEvaluator 统一计算。
        Vector3 observerVelocity = observer.getOrbit().velocityAt(instant);
        Vector3 targetVelocity = target.getOrbit().velocityAt(instant);
        return PayloadVisibilityEvaluator.evaluate(observerPosition, observerVelocity, targetPosition,
                targetVelocity, observer.getPayload(), instant, sunAngularRadiusDeg);
    }
}
