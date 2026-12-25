package com.runisys.orbit.spacevisibility.domain.space.orbit;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitStateProvider;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

/** M1：高保真档位契约——显式瞬时速度、全力模型生效、元数据与天气新鲜度、星历区间扩展确定性。 */
class HighFidelityOrbitStateProviderTest {

    private static final Instant EPOCH = Instant.parse("2026-07-01T10:00:00Z");
    private static final double SEMI_MAJOR_M = 7_000_000.0;

    private HighFidelityOrbitStateProvider provider() {
        return new HighFidelityOrbitStateProvider(SEMI_MAJOR_M, 0.001, 51.4, 120.0, 30.0, 0.0, EPOCH);
    }

    /** 改动方案 A1 契约：velocityAt 必须是积分状态瞬时速度，与 ±1s 位置差分不是逐位相等。 */
    @Test
    void explicitVelocityDiffersFromCentralDifferenceContract() {
        HighFidelityOrbitStateProvider provider = provider();
        Instant sample = EPOCH.plusSeconds(600);
        Vector3 explicit = provider.velocityAt(sample);
        Vector3 differenced = OrbitStateProvider.centralDifferenceVelocityAt(provider, sample);
        assertThat(explicit.getX()).isNotEqualTo(differenced.getX());
        assertThat(explicit.norm()).isCloseTo(differenced.norm(), within(1.0));
    }

    /** 全力模型生效：相对 J2 RK4 缺省档位，12 小时弧长上位置差必须为可测量级。
     *  注：该差异由两部分构成——全力模型与 J2-only 的真实模型差，以及缺省档位自身的
     *  J2 归一化潜伏缺陷（WGS84_EARTH_C20 非归一化值被当归一化传入，J2 强度 sqrt5 倍，
     *  详见台账 M1 小节与文档方反馈清单）；本用例只固定"差异存在且量级合理"。 */
    @Test
    void forceModelsShiftTrajectoryBeyondJ2Rk4Baseline() {
        HighFidelityOrbitStateProvider hpop = provider();
        KeplerOrbitStateProvider j2 = new KeplerOrbitStateProvider(
                SEMI_MAJOR_M, 0.001, 51.4, 120.0, 30.0, 0.0, EPOCH);
        Instant target = EPOCH.plusSeconds(43200);
        double distanceM = hpop.positionAt(target).subtract(j2.positionAt(target)).norm();
        assertThat(distanceM).isGreaterThan(1.0).isLessThan(2_000_000.0);
    }

    /** 元数据（M1 数据引入规范）：引力场标识、天气数据版本与通用默认值必须可从代码外读取。 */
    @Test
    void metadataRecordsGravityWeatherAndDefaults() {
        HighFidelityEphemerisMetadata metadata = HighFidelityOrbitStateProvider.metadata();
        assertThat(metadata.getGravityFieldId()).contains("EGM2008");
        assertThat(metadata.getGravityFileName()).isEqualTo("EGM2008-t21x21.gfc");
        assertThat(metadata.getSpaceWeatherFileName()).isEqualTo("SpaceWeather-All-v1.2.txt");
        assertThat(metadata.getSpaceWeatherLastObservedUtc()).isNotNull();
        assertThat(metadata.getSpaceWeatherLastDailyPredictedUtc()).isNotNull();
        assertThat(metadata.getForceModelDefaults()).contains("mass=1000kg").contains("Cd=2.2").contains("Cr=1.3");
    }

    /** 天气新鲜度规则（M1）：90 天阈值的三条分支按数据文件实际日期推导。 */
    @Test
    void weatherStalenessRulesFollowNinetyDayThreshold() {
        HighFidelityEphemerisMetadata metadata = HighFidelityOrbitStateProvider.metadata();
        Instant lastObserved = Instant.parse(metadata.getSpaceWeatherLastObservedUtc());
        // 远超预测终点：预测数据未覆盖计算历元，属真问题
        Instant farBeyond = lastObserved.plusSeconds(3600L * 24 * 365 * 80);
        List<String> beyond = HighFidelityOrbitStateProvider.weatherWarningsFor(farBeyond);
        assertThat(beyond).anyMatch(w -> w.contains("空间天气预测终点"));
        // 最近实测 +91 天：仍在预测覆盖内，输出预测通量精度提示
        List<String> stale = HighFidelityOrbitStateProvider.weatherWarningsFor(
                lastObserved.plusSeconds(91L * 24 * 3600));
        assertThat(stale).anyMatch(w -> w.contains("90") && w.contains("预测值"));
        // 最近实测 +30 天：实测覆盖期内，无提示
        List<String> fresh = HighFidelityOrbitStateProvider.weatherWarningsFor(
                lastObserved.plusSeconds(30L * 24 * 3600));
        assertThat(fresh).isEmpty();
    }

    /** 星历区间扩展：远期请求触发重建后仍可回查；历元点在星历起点边界，任何查询顺序下逐位一致。 */
    @Test
    void rangeExtensionCoversFarFutureQueriesWithDeterministicEpoch() {
        HighFidelityOrbitStateProvider extended = provider();
        Vector3 far = extended.positionAt(EPOCH.plusSeconds(3 * 3600));
        assertThat(far.norm()).isCloseTo(SEMI_MAJOR_M, within(50_000.0));
        Vector3 epochAfterExtension = extended.positionAt(EPOCH);
        HighFidelityOrbitStateProvider fresh = provider();
        Vector3 epochFresh = fresh.positionAt(EPOCH);
        assertThat(epochAfterExtension.getX()).isEqualTo(epochFresh.getX());
        assertThat(epochAfterExtension.getY()).isEqualTo(epochFresh.getY());
        assertThat(epochAfterExtension.getZ()).isEqualTo(epochFresh.getZ());
    }
}
