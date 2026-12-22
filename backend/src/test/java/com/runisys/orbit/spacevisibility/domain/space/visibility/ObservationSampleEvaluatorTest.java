package com.runisys.orbit.spacevisibility.domain.space.visibility;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitStateProvider;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraint;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadPointingMode;
import com.runisys.orbit.spacevisibility.domain.space.visibility.VisibilitySample;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

class ObservationSampleEvaluatorTest {

    /** 验证单时刻观测判定统一读取双方轨道状态、构造前一时刻视线并返回载荷与光照结果。 */
    @Test
    void evaluatesPayloadAndIlluminationFromOrbitStates() {
        AtomicInteger observerCalls = new AtomicInteger();
        AtomicInteger targetCalls = new AtomicInteger();
        OrbitStateProvider observerOrbit = instant -> {
            observerCalls.incrementAndGet();
            return new Vector3(7_000_000.0, 0.0, 0.0);
        };
        OrbitStateProvider targetOrbit = instant -> {
            targetCalls.incrementAndGet();
            return new Vector3(7_000_000.0, 1_000_000.0, 0.0);
        };
        VisibilityObserver observer = new VisibilityObserver("A", observerOrbit,
                PayloadConstraint.space(0.0, 2_000_000.0, null, null, null, null, 0.0, 0.0, null, null, PayloadPointingMode.ATTITUDE_WINDOW));
        VisibilityTarget target = new VisibilityTarget("T", targetOrbit);

        ObservationSampleEvaluator evaluator = new ObservationSampleEvaluator();
        OrbitPositionCache observerCache = new OrbitPositionCache(10);
        OrbitPositionCache targetCache = new OrbitPositionCache(10);
        Instant instant = Instant.parse("2026-01-01T00:00:01Z");
        VisibilitySample sample = evaluator.evaluate(observer, target, observerCache, targetCache, instant, 1.0);
        evaluator.evaluate(observer, target, observerCache, targetCache, instant, 1.0);

        assertThat(sample.isGeometryVisible()).isTrue();
        assertThat(sample.getObserverIllumination()).isNotNull();
        assertThat(sample.getTargetIllumination()).isNotNull();
        assertThat(observerCalls).hasValue(3);
        assertThat(targetCalls).hasValue(2);
    }

    /** 视场半角锥注入：空间目标观测中几何可见但落在天底视场锥外的采样点按不可见返回。 */
    @Test
    void appliesFovConeToTargetObservationSamples() {
        // 观测星在 +X 轴 7000 公里处；目标沿天底方向偏转 60 度、斜距 5000 公里。
        OrbitStateProvider observerOrbit = instant -> new Vector3(7_000_000.0, 0.0, 0.0);
        OrbitStateProvider targetOrbit = instant ->
                new Vector3(6_250_000.0, 1_299_038.0, 0.0);
        ObservationSampleEvaluator evaluator = new ObservationSampleEvaluator();
        OrbitPositionCache observerCache = new OrbitPositionCache(10);
        OrbitPositionCache targetCache = new OrbitPositionCache(10);
        Instant instant = Instant.parse("2026-01-01T00:00:01Z");
        VisibilityObserver narrow = new VisibilityObserver("A", observerOrbit,
                PayloadConstraint.space(0.0, 2_000_000.0, null, null, null, null, 0.0, 0.0, null, 57.5, PayloadPointingMode.FOV_CONE));
        VisibilityObserver wide = new VisibilityObserver("A", observerOrbit,
                PayloadConstraint.space(0.0, 2_000_000.0, null, null, null, null, 0.0, 0.0, null, 65.0, PayloadPointingMode.FOV_CONE));
        VisibilityTarget target = new VisibilityTarget("T", targetOrbit);

        assertThat(evaluator.evaluate(narrow, target, observerCache, targetCache, instant, 1.0)
                .isGeometryVisible()).isFalse();
        assertThat(evaluator.evaluate(wide, target, observerCache, targetCache, instant, 1.0)
                .isGeometryVisible()).isTrue();
    }
}
