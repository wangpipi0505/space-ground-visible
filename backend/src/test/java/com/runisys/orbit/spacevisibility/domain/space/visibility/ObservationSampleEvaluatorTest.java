package com.runisys.orbit.spacevisibility.domain.space.visibility;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitStateProvider;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraint;
import com.runisys.orbit.spacevisibility.domain.space.visibility.VisibilitySample;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class ObservationSampleEvaluatorTest {

    private static final Instant INSTANT = Instant.parse("2026-01-01T00:00:01Z");

    /** 记录型位置 provider：按调用计数返回固定位置，速度经匿名实现显式给出（T33 契约）。 */
    private static OrbitStateProvider positionProvider(AtomicInteger calls, Vector3 position, Vector3 velocity) {
        return new OrbitStateProvider() {
            @Override
            public Vector3 positionAt(Instant instant) {
                calls.incrementAndGet();
                return position;
            }

            @Override
            public Vector3 velocityAt(Instant instant) {
                return velocity;
            }
        };
    }

    /**
     * 验证单时刻观测判定读取双方位置与显式瞬时速度（不再构造前一时刻视线、不做速度差分），
     * 并返回载荷与光照结果；A1/T33 矢量法下双方速度各查询一次、位置各缓存一次。
     */
    @Test
    void evaluatesPayloadAndIlluminationFromOrbitStates() {
        AtomicInteger observerCalls = new AtomicInteger();
        AtomicInteger targetCalls = new AtomicInteger();
        Vector3 observerVelocity = new Vector3(0.0, 7_500.0, 0.0);
        OrbitStateProvider observerOrbit = positionProvider(observerCalls,
                new Vector3(7_000_000.0, 0.0, 0.0), observerVelocity);
        OrbitStateProvider targetOrbit = positionProvider(targetCalls,
                new Vector3(7_000_000.0, 1_000_000.0, 0.0), observerVelocity);
        // A6/T34 前 rate=0 依赖旧闭边界 0 ≤ 0 放行同速样本（ω=0）；严格化后 0 是恒拒绝的真零上限，
        // 表达“速率不参与本用例”必须显式使用有限大上限。
        VisibilityObserver observer = new VisibilityObserver("A", observerOrbit,
                PayloadConstraint.space(0.0, 2_000_000.0, null, null, null, null,
                        Double.MAX_VALUE, 0.0, null));
        VisibilityTarget target = new VisibilityTarget("T", targetOrbit);

        ObservationSampleEvaluator evaluator = new ObservationSampleEvaluator();
        OrbitPositionCache observerCache = new OrbitPositionCache(10);
        OrbitPositionCache targetCache = new OrbitPositionCache(10);
        VisibilitySample sample = evaluator.evaluate(observer, target, observerCache, targetCache, INSTANT);
        evaluator.evaluate(observer, target, observerCache, targetCache, INSTANT);

        assertThat(sample.isGeometryVisible()).isTrue();
        assertThat(sample.getObserverIllumination()).isNotNull();
        assertThat(sample.getTargetIllumination()).isNotNull();
        // 每侧恰好一次位置（缓存命中后不再外推）加一次速度：不再有 ±1 秒差分与前一时刻位置查询。
        assertThat(observerCalls).hasValue(1);
        assertThat(targetCalls).hasValue(1);
    }

    /** provider 未实现显式速度时按接口契约抛出不支持异常，绝不静默回落位置差分（A1/T33 强制约束）。 */
    @Test
    void rejectsProviderWithoutExplicitInstantaneousVelocity() {
        OrbitStateProvider positionOnly = instant -> new Vector3(7_000_000.0, 0.0, 0.0);
        VisibilityObserver observer = new VisibilityObserver("A", positionOnly,
                PayloadConstraint.space(0.0, 2_000_000.0, null, null, null, null, 0.0, 0.0, null));
        VisibilityTarget target = new VisibilityTarget("T", positionOnly);

        ObservationSampleEvaluator evaluator = new ObservationSampleEvaluator();
        assertThat(org.assertj.core.api.Assertions.catchThrowable(() -> evaluator.evaluate(observer, target,
                new OrbitPositionCache(10), new OrbitPositionCache(10), INSTANT)))
                .isInstanceOf(UnsupportedOperationException.class)
                .hasMessageContaining("显式瞬时速度");
    }
}
