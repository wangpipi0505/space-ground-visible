package com.runisys.orbit.spacevisibility.domain.ballistic.visibility;

import com.runisys.orbit.spacevisibility.domain.ballistic.propagation.BallisticOrbitPropagation;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitDefinition;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitTime;
import com.runisys.orbit.spacevisibility.domain.window.SampledStateRuns;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletionService;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorCompletionService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.BallisticArcSupport.firstVisibilityConstraint;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.BallisticArcSupport.hasVisiblePoints;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.BallisticArcSupport.stableVisibleArcs;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.BallisticSampledWindows.interpolateBallistic;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.BallisticSampledWindows.sortedBallistic;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.BallisticSampledWindows.visibilitySampleStepSec;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.BallisticVisibilityGeometry.isStandardTargetObservable;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.BallisticVisibilityGeometry.isTargetObservableFromSatelliteStable;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.BallisticVisibilityGeometry.normalizeSensorConfig;
import static com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator.*;

/**
 * 弹道发射偏移搜索实现：准备目标采样、并行计算、按输入顺序回填并选择最优结果。
 * 每目标携带独立参考历元，单次搜索独占卫星位置缓存与载荷历史。
 * 保持积分模型、采样节点、稳定弧段、同分取首项及逐星逐载荷累计规则；
 * 当目标提供阶段与最低海拔高度参数时，在同一采样遍历中并列产出阶段约束窗口结果，不改变既有全结果。
 */
final class BallisticLaunchSearch {
    private BallisticLaunchSearch() {
    }

    /** 稳定可见弧段至少需要两个采样点，避免单点抖动形成伪窗口。 */
    private static final int MIN_STABLE_VISIBLE_POINT_COUNT = 2;

    /** 稳定可见弧段最小时长，单位秒；保持很小的默认值，避免改变正常短窗口。 */
    private static final double MIN_STABLE_VISIBLE_DURATION_SEC = 1e-3;

    private static final class PreparedBallisticTarget {
        final BallisticTargetInput input;
        final List<BallisticPoint> points;
        final double sourceReferenceEpochSec;
        final double baseLaunchJ2000Sec;
        final String baseLaunchUtc;

        PreparedBallisticTarget(BallisticTargetInput input,
                                List<BallisticPoint> points,
                                double sourceReferenceEpochSec,
                                double baseLaunchJ2000Sec,
                                String baseLaunchUtc) {
            this.input = input;
            this.points = points;
            this.sourceReferenceEpochSec = sourceReferenceEpochSec;
            this.baseLaunchJ2000Sec = baseLaunchJ2000Sec;
            this.baseLaunchUtc = baseLaunchUtc;
        }
    }

    /** 单个目标在单个偏移下的原结果与可选阶段约束结果对。 */
    private static final class OffsetCalculationPair {
        final LaunchOffsetCalcResult rawCalc;
        final LaunchOffsetCalcResult phaseCalc;

        OffsetCalculationPair(LaunchOffsetCalcResult rawCalc, LaunchOffsetCalcResult phaseCalc) {
            this.rawCalc = rawCalc;
            this.phaseCalc = phaseCalc;
        }
    }

    private static final class IndexedLaunchOffsetCalc {
        final int targetIndex;
        final int offsetIndex;
        final OffsetCalculationPair pair;

        IndexedLaunchOffsetCalc(int targetIndex, int offsetIndex, OffsetCalculationPair pair) {
            this.targetIndex = targetIndex;
            this.offsetIndex = offsetIndex;
            this.pair = pair;
        }
    }

    /**
     * 保存可见点的绝对时间和可选轨迹明细；相对首末时间与点数紧随本方法由共用段记录回填。
     * 用回填前的visiblePointCount识别首点，保持原绝对秒运算与metadata-only输出语义。
     *
     * @param flightPhase 该采样点所属飞行阶段编码；原几何结果固定传 null，
     *                    阶段结果传 {@link FlightPhase#name()}，按采样出现顺序去重记入弧段的 flightPhases，
     *                    并在开启轨迹明细时逐点写入。是否记录阶段不依赖轨迹点开关，关闭轨迹点时摘要仍带阶段信息。
     */
    private static void recordVisiblePoint(SatelliteVisibilityResult arc, double longitudeDeg, double latitudeDeg,
            double heightM, double absoluteTimeSec, double relativeTimeSec, boolean includeTrajectoryPoints,
            String flightPhase) {
        if (arc.visiblePointCount == 0) {
            arc.startJ2000Sec = absoluteTimeSec;
        }
        arc.endJ2000Sec = absoluteTimeSec;
        if (flightPhase != null && !arc.flightPhases.contains(flightPhase)) {
            arc.flightPhases.add(flightPhase);
        }
        if (includeTrajectoryPoints) {
            arc.trajectoryPoints.add(new VisibleTrajectoryPoint(
                    longitudeDeg, latitudeDeg, heightM, absoluteTimeSec, relativeTimeSec, flightPhase));
        }
    }

    private static boolean includeTrajectoryPoints(int trajectoryPointOutput) {
        if (trajectoryPointOutput == 0) {
            return false;
        }
        if (trajectoryPointOutput == 1) {
            return true;
        }
        throw new IllegalArgumentException("trajectoryPointOutput只能为0或1。");
    }

    private interface SatellitePositionProvider {
        Vector3 position(int satelliteIndex, OrbitElements elements, double absoluteJ2000Sec, OrbitModel orbitModel);
    }

    private static final class CachedSatellitePositionProvider implements SatellitePositionProvider {
        private final List<ConcurrentHashMap<Long, Vector3>> caches;

        CachedSatellitePositionProvider(int satelliteCount) {
            caches = new ArrayList<ConcurrentHashMap<Long, Vector3>>();
            for (int i = 0; i < satelliteCount; i++) {
                caches.add(new ConcurrentHashMap<Long, Vector3>());
            }
        }

        @Override
        public Vector3 position(int satelliteIndex, OrbitElements elements, double absoluteJ2000Sec, OrbitModel orbitModel) {
            ConcurrentHashMap<Long, Vector3> cache = caches.get(satelliteIndex);
            Long key = Long.valueOf(Double.doubleToLongBits(absoluteJ2000Sec));
            Vector3 cached = cache.get(key);
            if (cached != null) {
                return cached;
            }
            Vector3 computed = propagateAtAbsolute(elements, absoluteJ2000Sec, orbitModel);
            Vector3 previous = cache.putIfAbsent(key, computed);
            return previous == null ? computed : previous;
        }
    }

    static LaunchSearchResultV2 searchSingle(double baseLaunchJ2000Sec, long startOffsetSec, long stepSizeSec,
            long numCalculations, List<OrbitElements> satellites, List<BallisticPoint> ballisticPoints,
            double sensorFovDeg, OrbitModel orbitModel, double targetSampleStepSec, double sourceReferenceEpochSec,
            int trajectoryPointOutput, SensorVisibilityConfig sensorConfig, TargetPhaseConfig targetPhaseConfig,
            double utcOffsetSec, ProgressCallback progressCallback) {
        validateSearchInputsV2(stepSizeSec, numCalculations, satellites, ballisticPoints, sensorFovDeg);
        return searchLaunchOffsetsV2Internal(
                baseLaunchJ2000Sec,
                startOffsetSec,
                stepSizeSec,
                numCalculations,
                satellites,
                ballisticPoints,
                sensorFovDeg,
                orbitModel,
                targetSampleStepSec,
                sourceReferenceEpochSec,
                normalizeSensorConfig(sensorConfig, sensorFovDeg),
                includeTrajectoryPoints(trajectoryPointOutput),
                targetPhaseConfig,
                new CachedSatellitePositionProvider(satellites.size()),
                utcOffsetSec,
                progressCallback);
    }

    /**
     * 单目标搜索主体。utcOffsetSec 为请求局部时区偏移（STK06 缺陷3，2026-12-27）：
     * 贯穿发射时间格式化、卫星传播时间基准与太阳方向计算，不再读取全局可变字段；
     * Web 的 UTC 约定偏移恒为 0，单线程数值与旧口径逐位一致。
     */
    private static LaunchSearchResultV2 searchLaunchOffsetsV2Internal(double baseLaunchJ2000Sec,
            long startOffsetSec, long stepSizeSec, long numCalculations, List<OrbitElements> satellites,
            List<BallisticPoint> ballisticPoints, double sensorFovDeg, OrbitModel orbitModel,
            double targetSampleStepSec, double sourceReferenceEpochSec, SensorVisibilityConfig sensorConfig,
            boolean includeTrajectoryPoints, TargetPhaseConfig targetPhaseConfig,
            SatellitePositionProvider satellitePositionProvider, double utcOffsetSec,
            ProgressCallback progressCallback) {
        OrbitModel activeModel = orbitModel == null ? OrbitModel.TWO_BODY : orbitModel;
        boolean computePhase = targetPhaseConfig != null;

        List<BallisticPoint> sorted = sortedBallistic(ballisticPoints);
        List<BallisticPoint> samples = interpolateBallistic(sorted, visibilitySampleStepSec(sorted, targetSampleStepSec));
        int offsetCount = checkedCalculationCount(numCalculations);
        OffsetCalculationPair[] indexedPairs = new OffsetCalculationPair[offsetCount];
        LaunchOffsetCalcResult best = null;
        String baseLaunchUtc = j2000ToUtcMillis(baseLaunchJ2000Sec, utcOffsetSec);

        runOffsetSearch(
                -1,
                null,
                baseLaunchJ2000Sec,
                baseLaunchUtc,
                startOffsetSec,
                stepSizeSec,
                offsetCount,
                satellites,
                samples,
                sensorFovDeg,
                activeModel,
                sourceReferenceEpochSec,
                sensorConfig,
                includeTrajectoryPoints,
                computePhase,
                targetPhaseConfig,
                satellitePositionProvider,
                indexedPairs,
                utcOffsetSec,
                progressCallback);

        List<LaunchOffsetCalcResult> allResults = new ArrayList<LaunchOffsetCalcResult>(offsetCount);
        List<LaunchOffsetCalcResult> phaseAllResults = computePhase
                ? new ArrayList<LaunchOffsetCalcResult>(offsetCount)
                : null;
        LaunchOffsetCalcResult phaseBest = null;
        for (int i = 0; i < offsetCount; i++) {
            LaunchOffsetCalcResult calc = indexedPairs[i].rawCalc;
            allResults.add(calc);
            if (best == null || calc.totalObservableDurationSec() > best.totalObservableDurationSec()) {
                best = calc;
            }
            if (computePhase) {
                LaunchOffsetCalcResult phaseCalc = indexedPairs[i].phaseCalc;
                phaseAllResults.add(phaseCalc);
                if (phaseBest == null || phaseCalc.totalObservableDurationSec() > phaseBest.totalObservableDurationSec()) {
                    phaseBest = phaseCalc;
                }
            }
        }
        return new LaunchSearchResultV2(
                allResults,
                best,
                j2000ToUtcMillis(sourceReferenceEpochSec, utcOffsetSec),
                hasStandardPayloads(satellites) ? firstVisibilityConstraint(allResults, best)
                        : VisibilityConstraintSummary.fromConfig(sensorConfig),
                phaseAllResults,
                phaseBest);
    }

    /**
     * 多目标搜索主体。utcOffsetSec 为请求局部时区偏移（STK06 缺陷3，2026-12-27）：
     * 贯穿发射时间格式化、卫星传播时间基准与太阳方向计算，不再读取全局可变字段；
     * Web 的 UTC 约定偏移恒为 0，单线程数值与旧口径逐位一致。
     */
    static LaunchSearchResultV2 searchMultiple(List<BallisticTargetInput> targets, long startOffsetSec,
            long stepSizeSec, long numCalculations, List<OrbitElements> satellites, double sensorFovDeg,
            OrbitModel orbitModel, double targetSampleStepSec, int trajectoryPointOutput,
            SensorVisibilityConfig sensorConfig, double utcOffsetSec, ProgressCallback progressCallback, BallisticCsvLoader loader) throws IOException {
        validateMultiTargetInputs(targets);
        validateSearchInputsV2(stepSizeSec, numCalculations, satellites, java.util.Collections.<BallisticPoint>singletonList(new BallisticPoint()), sensorFovDeg);
        OrbitModel activeModel = orbitModel == null ? OrbitModel.TWO_BODY : orbitModel;
        final SensorVisibilityConfig activeSensorConfig = normalizeSensorConfig(sensorConfig, sensorFovDeg);
        final boolean includeTrajectoryPoints = includeTrajectoryPoints(trajectoryPointOutput);
        final int offsetCount = checkedCalculationCount(numCalculations);

        List<PreparedBallisticTarget> preparedTargets = new ArrayList<PreparedBallisticTarget>();
        String firstReferenceUtc = null;
        boolean hasPhaseTarget = false;
        for (int targetIndex = 0; targetIndex < targets.size(); targetIndex++) {
            BallisticTargetInput input = normalizedTargetInput(targets.get(targetIndex), targetIndex);
            if (input.phaseConfig != null) {
                hasPhaseTarget = true;
            }
            ParsedBallisticCsv parsed = loader.load(input.csvPath);
            List<BallisticPoint> points = parsed.points;
            double sourceReference = parsed.referenceEpochSec;
            String baseLaunchUtc = isBlank(input.baseLaunchUtc)
                    ? j2000ToUtcMillis(sourceReference, utcOffsetSec)
                    : input.baseLaunchUtc.trim();
            double baseLaunchJ2000 = isBlank(input.baseLaunchUtc)
                    ? sourceReference
                    : utcToJ2000Sec(input.baseLaunchUtc.trim(), utcOffsetSec);
            if (firstReferenceUtc == null) {
                firstReferenceUtc = parsed.referenceUtc;
            }
            preparedTargets.add(new PreparedBallisticTarget(input, points, sourceReference, baseLaunchJ2000, baseLaunchUtc));
        }
        final boolean computePhase = hasPhaseTarget;

        final List<List<BallisticPoint>> targetSamples = new ArrayList<List<BallisticPoint>>();
        for (PreparedBallisticTarget target : preparedTargets) {
            List<BallisticPoint> sorted = sortedBallistic(target.points);
            targetSamples.add(interpolateBallistic(sorted, visibilitySampleStepSec(sorted, targetSampleStepSec)));
        }

        final long totalProgress = (long) offsetCount * preparedTargets.size();
        final CachedSatellitePositionProvider sharedProvider = new CachedSatellitePositionProvider(satellites.size());
        int threadCount = recommendedSearchThreadCount(totalProgress);
        final OffsetCalculationPair[][] perTargetResults =
                new OffsetCalculationPair[preparedTargets.size()][offsetCount];

        if (threadCount <= 1) {
            long completed = 0L;
            for (int targetIndex = 0; targetIndex < preparedTargets.size(); targetIndex++) {
                PreparedBallisticTarget target = preparedTargets.get(targetIndex);
                List<BallisticPoint> samples = targetSamples.get(targetIndex);
                for (int offsetIndex = 0; offsetIndex < offsetCount; offsetIndex++) {
                    perTargetResults[targetIndex][offsetIndex] = analyzeOffset(
                            offsetIndex,
                            target.baseLaunchJ2000Sec,
                            target.input.targetId,
                            target.input.targetName,
                            target.input.csvPath,
                            target.baseLaunchUtc,
                            startOffsetSec,
                            stepSizeSec,
                            satellites,
                            samples,
                            sensorFovDeg,
                            activeModel,
                            target.sourceReferenceEpochSec,
                            activeSensorConfig,
                            includeTrajectoryPoints,
                            computePhase,
                            target.input.phaseConfig,
                            sharedProvider,
                            utcOffsetSec);
                    completed++;
                    if (progressCallback != null) {
                        progressCallback.onProgress(completed, totalProgress);
                    }
                }
            }
        } else {
            ExecutorService executor = Executors.newFixedThreadPool(threadCount);
            try {
                CompletionService<IndexedLaunchOffsetCalc> completion =
                        new ExecutorCompletionService<IndexedLaunchOffsetCalc>(executor);
                int submitted = 0;
                for (int targetIndex = 0; targetIndex < preparedTargets.size(); targetIndex++) {
                    final int ti = targetIndex;
                    final PreparedBallisticTarget target = preparedTargets.get(targetIndex);
                    final List<BallisticPoint> samples = targetSamples.get(targetIndex);
                    for (int offsetIndex = 0; offsetIndex < offsetCount; offsetIndex++) {
                        final int oi = offsetIndex;
                        completion.submit(new Callable<IndexedLaunchOffsetCalc>() {
                            @Override
                            public IndexedLaunchOffsetCalc call() {
                                OffsetCalculationPair pair = analyzeOffset(
                                        oi,
                                        target.baseLaunchJ2000Sec,
                                        target.input.targetId,
                                        target.input.targetName,
                                        target.input.csvPath,
                                        target.baseLaunchUtc,
                                        startOffsetSec,
                                        stepSizeSec,
                                        satellites,
                                        samples,
                                        sensorFovDeg,
                                        activeModel,
                                        target.sourceReferenceEpochSec,
                                        activeSensorConfig,
                                        includeTrajectoryPoints,
                                        computePhase,
                                        target.input.phaseConfig,
                                        sharedProvider,
                                        utcOffsetSec);
                                return new IndexedLaunchOffsetCalc(ti, oi, pair);
                            }
                        });
                        submitted++;
                    }
                }
                for (int done = 0; done < submitted; done++) {
                    try {
                        IndexedLaunchOffsetCalc indexed = completion.take().get();
                        perTargetResults[indexed.targetIndex][indexed.offsetIndex] = indexed.pair;
                        if (progressCallback != null) {
                            progressCallback.onProgress(done + 1L, totalProgress);
                        }
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        throw new IllegalStateException("多目标可见性计算被中断。", ex);
                    } catch (Exception ex) {
                        throw new IllegalStateException("多目标可见性计算失败：" + ex.getMessage(), ex);
                    }
                }
            } finally {
                executor.shutdownNow();
            }
        }

        List<LaunchOffsetCalcResult> allResults = new ArrayList<LaunchOffsetCalcResult>();
        LaunchOffsetCalcResult best = null;
        List<LaunchOffsetCalcResult> phaseAllResults = computePhase
                ? new ArrayList<LaunchOffsetCalcResult>()
                : null;
        LaunchOffsetCalcResult phaseBest = null;

        for (int offsetIndex = 0; offsetIndex < offsetCount; offsetIndex++) {
            LaunchOffsetCalcResult merged = mergeOffsetTargets(perTargetResults, offsetIndex, false);
            allResults.add(merged);
            if (best == null || merged.totalObservableDurationSec() > best.totalObservableDurationSec()) {
                best = merged;
            }
            if (computePhase) {
                LaunchOffsetCalcResult phaseMerged = mergeOffsetTargets(perTargetResults, offsetIndex, true);
                phaseAllResults.add(phaseMerged);
                if (phaseBest == null || phaseMerged.totalObservableDurationSec() > phaseBest.totalObservableDurationSec()) {
                    phaseBest = phaseMerged;
                }
            }
        }

        return new LaunchSearchResultV2(
                allResults,
                best,
                firstReferenceUtc == null ? "" : firstReferenceUtc,
                hasStandardPayloads(satellites) ? firstVisibilityConstraint(allResults, best)
                        : VisibilityConstraintSummary.fromConfig(activeSensorConfig),
                phaseAllResults,
                phaseBest);
    }

    /**
     * 按目标输入顺序聚合同一发射偏移下的多目标结果。
     * 外层发射时刻、偏移与约束摘要沿用第一个目标的展示值；各目标、各卫星弧段的真实时间写在弧段自身字段中。
     *
     * @param phase true 时聚合阶段约束结果，false 时聚合原几何结果；两者的聚合规则完全相同
     */
    private static LaunchOffsetCalcResult mergeOffsetTargets(OffsetCalculationPair[][] perTargetResults,
            int offsetIndex, boolean phase) {
        LaunchOffsetCalcResult merged = new LaunchOffsetCalcResult();
        // 多目标合并时外层发射时间保留第一个目标的兼容展示值；
        // 每个目标、每个卫星弧段的真实时间写在弧段自身字段中。
        LaunchOffsetCalcResult first = phase
                ? perTargetResults[0][offsetIndex].phaseCalc
                : perTargetResults[0][offsetIndex].rawCalc;
        merged.offsetSecond = first.offsetSecond;
        merged.launchTimeUtc = first.launchTimeUtc;
        merged.launchTimeJ2000Sec = first.launchTimeJ2000Sec;
        merged.sourceReferenceEpochSec = first.sourceReferenceEpochSec;
        merged.payloadType = first.payloadType;
        merged.visibilityConstraint = first.visibilityConstraint;

        for (int targetIndex = 0; targetIndex < perTargetResults.length; targetIndex++) {
            LaunchOffsetCalcResult targetCalc = phase
                    ? perTargetResults[targetIndex][offsetIndex].phaseCalc
                    : perTargetResults[targetIndex][offsetIndex].rawCalc;
            merged.targets.addAll(targetCalc.targets);
            merged.visibleSatellites.addAll(targetCalc.visibleSatellites);
        }
        return merged;
    }

    private static void runOffsetSearch(final int targetIndex, final PreparedBallisticTarget target,
            final double baseLaunchJ2000Sec, final String baseLaunchUtc, final long startOffsetSec,
            final long stepSizeSec, final int offsetCount, final List<OrbitElements> satellites,
            final List<BallisticPoint> samples, final double sensorFovDeg, final OrbitModel activeModel,
            final double sourceReferenceEpochSec, final SensorVisibilityConfig sensorConfig,
            final boolean includeTrajectoryPoints, final boolean computePhase,
            final TargetPhaseConfig targetPhaseConfig,
            final SatellitePositionProvider satellitePositionProvider,
            final OffsetCalculationPair[] results, final double utcOffsetSec,
            final ProgressCallback progressCallback) {
        int threadCount = recommendedSearchThreadCount(offsetCount);
        final String targetId = target == null ? "TGT-001" : target.input.targetId;
        final String targetName = target == null ? "TGT-001" : target.input.targetName;
        final String csvPath = target == null ? null : target.input.csvPath;

        if (threadCount <= 1) {
            for (int offsetIndex = 0; offsetIndex < offsetCount; offsetIndex++) {
                results[offsetIndex] = analyzeOffset(
                        offsetIndex,
                        baseLaunchJ2000Sec,
                        targetId,
                        targetName,
                        csvPath,
                        baseLaunchUtc,
                        startOffsetSec,
                        stepSizeSec,
                        satellites,
                        samples,
                        sensorFovDeg,
                        activeModel,
                        sourceReferenceEpochSec,
                        sensorConfig,
                        includeTrajectoryPoints,
                        computePhase,
                        targetPhaseConfig,
                        satellitePositionProvider,
                        utcOffsetSec);
                if (progressCallback != null) {
                    progressCallback.onProgress(offsetIndex + 1L, offsetCount);
                }
            }
            return;
        }

        ExecutorService executor = Executors.newFixedThreadPool(threadCount);
        try {
            CompletionService<IndexedLaunchOffsetCalc> completion =
                    new ExecutorCompletionService<IndexedLaunchOffsetCalc>(executor);
            for (int offsetIndex = 0; offsetIndex < offsetCount; offsetIndex++) {
                final int oi = offsetIndex;
                completion.submit(new Callable<IndexedLaunchOffsetCalc>() {
                    @Override
                    public IndexedLaunchOffsetCalc call() {
                        OffsetCalculationPair pair = analyzeOffset(
                                oi,
                                baseLaunchJ2000Sec,
                                targetId,
                                targetName,
                                csvPath,
                                baseLaunchUtc,
                                startOffsetSec,
                                stepSizeSec,
                                satellites,
                                samples,
                                sensorFovDeg,
                                activeModel,
                                sourceReferenceEpochSec,
                                sensorConfig,
                                includeTrajectoryPoints,
                                computePhase,
                                targetPhaseConfig,
                                satellitePositionProvider,
                                utcOffsetSec);
                        return new IndexedLaunchOffsetCalc(targetIndex, oi, pair);
                    }
                });
            }
            for (int done = 0; done < offsetCount; done++) {
                try {
                    IndexedLaunchOffsetCalc indexed = completion.take().get();
                    results[indexed.offsetIndex] = indexed.pair;
                    if (progressCallback != null) {
                        progressCallback.onProgress(done + 1L, offsetCount);
                    }
                } catch (InterruptedException ex) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException("偏移量可见性计算被中断。", ex);
                } catch (Exception ex) {
                    throw new IllegalStateException("偏移量可见性计算失败：" + ex.getMessage(), ex);
                }
            }
        } finally {
            executor.shutdownNow();
        }
    }

    private static OffsetCalculationPair analyzeOffset(int offsetIndex, double baseLaunchJ2000Sec,
            String targetId, String targetName, String csvPath, String baseLaunchUtc, long startOffsetSec,
            long stepSizeSec, List<OrbitElements> satellites, List<BallisticPoint> samples, double sensorFovDeg,
            OrbitModel activeModel, double sourceReferenceEpochSec, SensorVisibilityConfig sensorConfig,
            boolean includeTrajectoryPoints, boolean computePhase, TargetPhaseConfig targetPhaseConfig,
            SatellitePositionProvider satellitePositionProvider, double utcOffsetSec) {
        long offsetSec = startOffsetSec + (long) offsetIndex * stepSizeSec;
        double launchJ2000 = baseLaunchJ2000Sec + offsetSec;
        String launchUtc = j2000ToUtcMillis(launchJ2000, utcOffsetSec);
        OffsetCalculationPair pair = analyzeLaunchOffsetV2(
                launchJ2000,
                offsetSec,
                launchUtc,
                satellites,
                samples,
                sensorFovDeg,
                activeModel,
                sourceReferenceEpochSec,
                sensorConfig,
                includeTrajectoryPoints,
                computePhase,
                targetPhaseConfig,
                satellitePositionProvider,
                utcOffsetSec);
        String normalizedId = isBlank(targetId) ? "TGT-001" : targetId;
        String normalizedName = isBlank(targetName) ? normalizedId : targetName;
        decorateCalculationTarget(
                pair.rawCalc,
                normalizedId,
                normalizedName,
                csvPath,
                baseLaunchUtc,
                sourceReferenceEpochSec,
                null);
        if (pair.phaseCalc != null) {
            decorateCalculationTarget(
                    pair.phaseCalc,
                    normalizedId,
                    normalizedName,
                    csvPath,
                    baseLaunchUtc,
                    sourceReferenceEpochSec,
                    targetPhaseConfig);
        }
        return pair;
    }

    private static int recommendedSearchThreadCount(long taskCount) {
        if (taskCount <= 1L) {
            return 1;
        }
        int processors = Runtime.getRuntime().availableProcessors();
        int workerLimit = Math.max(1, processors - 1);
        return (int) Math.max(1L, Math.min(taskCount, workerLimit));
    }

    private static int checkedCalculationCount(long numCalculations) {
        if (numCalculations > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("numCalculations过大。");
        }
        return (int) numCalculations;
    }

    private static void validateMultiTargetInputs(List<BallisticTargetInput> targets) {
        if (targets == null || targets.isEmpty()) {
            throw new IllegalArgumentException("ballistics不能为空。");
        }
        for (int i = 0; i < targets.size(); i++) {
            BallisticTargetInput input = targets.get(i);
            if (input == null || isBlank(input.csvPath)) {
                throw new IllegalArgumentException("ballistics[" + i + "].csvPath不能为空。");
            }
        }
    }

    private static BallisticTargetInput normalizedTargetInput(BallisticTargetInput input, int index) {
        BallisticTargetInput result = new BallisticTargetInput();
        result.csvPath = input.csvPath == null ? "" : input.csvPath.trim();
        result.baseLaunchUtc = input.baseLaunchUtc == null ? null : input.baseLaunchUtc.trim();
        result.targetId = isBlank(input.targetId) ? "TGT-" + (index + 1) : input.targetId.trim();
        result.targetName = isBlank(input.targetName) ? result.targetId : input.targetName.trim();
        result.phaseConfig = input.phaseConfig;
        return result;
    }

    private static void decorateCalculationTarget(LaunchOffsetCalcResult calc, String targetId, String targetName,
            String csvPath, String baseLaunchUtc, double sourceReferenceEpochSec, TargetPhaseConfig phaseConfig) {
        calc.targetId = targetId;
        calc.targetName = targetName;
        calc.ballisticCsvPath = csvPath;
        calc.baseLaunchUTC = baseLaunchUtc;
        calc.sourceReferenceEpochSec = sourceReferenceEpochSec;
        for (SatelliteVisibilityResult arc : calc.visibleSatellites) {
            arc.targetId = targetId;
            arc.targetName = targetName;
            arc.ballisticCsvPath = csvPath;
            arc.baseLaunchUTC = baseLaunchUtc;
            if (isBlank(arc.payloadType)) {
                arc.payloadType = calc.payloadType;
            }
            if (arc.visibilityConstraint == null) {
                arc.visibilityConstraint = calc.visibilityConstraint;
            }
            arc.launchUTC = calc.launchTimeUtc;
            arc.launchTimeJ2000Sec = calc.launchTimeJ2000Sec;
            arc.sourceReferenceEpochSec = sourceReferenceEpochSec;
        }
        calc.targets.clear();
        calc.targets.add(TargetVisibilitySummary.fromCalc(calc, phaseConfig));
    }

    /**
     * 对一次确定的发射偏移量，计算所有卫星对弹道目标的可见弧段。
     *
     * <p>samples已由准备阶段按请求间隔插值。每点绝对时刻为launchJ2000Sec + point.tSec，
     * 卫星位置提供器以该绝对时刻从各自根数历元外推；不依赖共享referenceEpochSec字段。
     * sourceReferenceEpochSec独立保留源文件历元，用于结果中的源轨迹时刻追溯。</p>
     *
     * <p>当 {@code computePhase} 为 {@code true} 时，除原几何可见性状态机外，同步维护独立的阶段与海拔约束状态机：
     * 原弧段仅由几何与载荷视场/距离/角速度/遮挡/太阳回避决定；阶段弧段在此基础上叠加目标飞行阶段相机允许规则与全过程最低海拔门槛。</p>
     *
     * <p>阶段约束状态机的采样点可见条件为“几何可见 且 当前飞行阶段允许该大类/角色相机观测 且 采样点 WGS84 海拔不低于
     * {@code minimumAltitudeM}”，三条同时满足才记为可见，任一不满足即结束当前阶段弧段。阶段划分以采样点相对发射时刻的
     * 秒数 {@code point.tSec} 为准：助推段/再入段/滑翔段等边界及允许的相机见 {@link TargetPhaseVisibility}。</p>
     *
     * <p>多目标请求中只要有一个目标配置了阶段参数，{@code computePhase} 即为 {@code true}；此时未配置阶段参数的目标
     * 仍会得到阶段结果，但因 {@code targetPhaseConfig == null} 而不做任何阶段或海拔过滤，其阶段弧段与原弧段逐点相同，
     * 仅缺少目标类型、海拔门槛与逐点阶段编码等元数据，供并列输出时保持各目标的结果位次一致。</p>
     *
     * @param computePhase 是否需要并列产出阶段约束结果；由调用方按“请求内是否存在配置了阶段参数的目标”决定
     * @param targetPhaseConfig 当前目标的阶段与最低海拔高度配置；为 null 表示该目标未配置，不做过滤
     * @param utcOffsetSec 请求局部时区偏移（STK06 缺陷3，2026-12-27）：显式传参替代读取
     *        OrbitCalculator.utcOffsetSec 全局可变字段，正常 UTC 流程为 0，数值逐位一致；
     *        方法体内同名简单名一律指本参数（遮蔽静态导入字段），卫星传播与太阳方向均使用它
     * @return 原结果与阶段结果对；{@code computePhase} 为 false 时阶段结果为 null
     */
    private static OffsetCalculationPair analyzeLaunchOffsetV2(double launchJ2000Sec, long offsetSec,
            String launchUtc, List<OrbitElements> satellites, List<BallisticPoint> samples, double sensorFovDeg,
            OrbitModel orbitModel, double sourceReferenceEpochSec, SensorVisibilityConfig sensorConfig,
            boolean includeTrajectoryPoints, boolean computePhase, TargetPhaseConfig targetPhaseConfig,
            SatellitePositionProvider satellitePositionProvider, double utcOffsetSec) {
        LaunchOffsetCalcResult calc = createBaseOffsetResult(launchJ2000Sec, offsetSec, launchUtc,
                sourceReferenceEpochSec, sensorConfig);
        LaunchOffsetCalcResult phaseCalc = computePhase
                ? createBaseOffsetResult(launchJ2000Sec, offsetSec, launchUtc, sourceReferenceEpochSec, sensorConfig)
                : null;

        // 卫星位置按平台传播一次；同一位置供该平台的所有载荷复用。
        List<List<SatellitePayloadConfig>> payloadsBySatellite =
                new ArrayList<List<SatellitePayloadConfig>>(satellites.size());
        // 标记保存原double秒的rawbits；不装箱，不按索引反查列表或累加时间。
        List<List<SampledStateRuns<Boolean>>> payloadRuns = new ArrayList<List<SampledStateRuns<Boolean>>>();
        int[][] payloadArcIndexes = new int[satellites.size()][];
        SatelliteVisibilityResult[][] payloadCurrent = new SatelliteVisibilityResult[satellites.size()][];

        List<List<SampledStateRuns<Boolean>>> phaseRuns = computePhase
                ? new ArrayList<List<SampledStateRuns<Boolean>>>() : null;
        int[][] phaseArcIndexes = computePhase ? new int[satellites.size()][] : null;
        SatelliteVisibilityResult[][] phaseCurrent = computePhase ? new SatelliteVisibilityResult[satellites.size()][] : null;
        boolean[][] groundFlags = computePhase ? new boolean[satellites.size()][] : null;
        CameraRole[][] cameraRoles = computePhase ? new CameraRole[satellites.size()][] : null;

        com.runisys.orbit.spacevisibility.domain.orbit.OrbitPropagationTool[] standardTools =
                new com.runisys.orbit.spacevisibility.domain.orbit.OrbitPropagationTool[satellites.size()];
        // 改动方案 A1/T33 速度来源矩阵（导弹行）：目标惯性速度按样本预计算——优先采用轨迹速度列
        // （ECEF 速度列经与位置同刻的 ECI 旋转并叠加地球自转 ω×r 项，保证与
        // ballisticPointToEciAtTime 的发射偏移重旋转严格同系同刻）；速度列缺失/全零时按相邻采样
        // 点差分（中心差分，端点单侧），并把来源标注到结果元数据 targetVelocitySource；
        // 单样本无参考点可差分时速度为 null，该样本按“速度缺失判不可见”处理。
        TargetVelocitySeries targetVelocities = targetVelocitySeries(samples, launchJ2000Sec);
        boolean standardRequest = hasStandardPayloads(satellites);

        for (int i = 0; i < satellites.size(); i++) {
            List<SatellitePayloadConfig> payloads = resolveSatellitePayloads(
                    satellites.get(i), sensorConfig, sensorFovDeg, i + 1);
            payloadsBySatellite.add(payloads);
            List<SampledStateRuns<Boolean>> runs = new ArrayList<SampledStateRuns<Boolean>>();
            for (int p = 0; p < payloads.size(); p++) {
                runs.add(new SampledStateRuns<Boolean>(null, 0L));
            }
            payloadRuns.add(runs);
            payloadArcIndexes[i] = new int[payloads.size()];
            payloadCurrent[i] = new SatelliteVisibilityResult[payloads.size()];

            if (computePhase) {
                List<SampledStateRuns<Boolean>> pRuns = new ArrayList<SampledStateRuns<Boolean>>();
                groundFlags[i] = new boolean[payloads.size()];
                cameraRoles[i] = new CameraRole[payloads.size()];
                for (int p = 0; p < payloads.size(); p++) {
                    pRuns.add(new SampledStateRuns<Boolean>(null, 0L));
                    SensorVisibilityConfig pConfig = payloads.get(p).sensorConfig;
                    groundFlags[i][p] = TargetPhaseVisibility.isGroundPayload(pConfig);
                    cameraRoles[i][p] = TargetPhaseVisibility.resolveCameraRole(pConfig);
                }
                phaseRuns.add(pRuns);
                phaseArcIndexes[i] = new int[payloads.size()];
                phaseCurrent[i] = new SatelliteVisibilityResult[payloads.size()];
            }

            for (SatellitePayloadConfig payload : payloads) {
                if (payload.sensorConfig.standardConstraint != null && standardTools[i] == null) {
                    OrbitElements e = satellites.get(i);
                    standardTools[i] = BallisticOrbitPropagation.bind(new OrbitDefinition.Elements(
                            OrbitDefinition.Model.valueOf(orbitModel.name()), e.semiMajorAxisM, e.eccentricity,
                            e.inclinationDeg, e.raanDeg, e.argumentOfPerigeeDeg, e.meanAnomalyDeg,
                            OrbitTime.legacyJ2000(e.epochSec, utcOffsetSec), 0.0));
                }
            }
        }

        if (standardRequest) {
            calc.visibilityConstraint = VisibilityConstraintSummary.fromConfig(payloadsBySatellite.get(0).get(0).sensorConfig);
            calc.payloadType = calc.visibilityConstraint.payloadType;
            // 速度来源标注随标准载荷结果输出，弹道载荷判定链可追溯目标速度出处（A1/T33）。
            calc.targetVelocitySource = targetVelocities.sourceLabel();
            if (phaseCalc != null) {
                phaseCalc.visibilityConstraint = calc.visibilityConstraint;
                phaseCalc.payloadType = calc.payloadType;
                phaseCalc.targetVelocitySource = calc.targetVelocitySource;
            }
        }

        for (int sampleIndex = 0; sampleIndex < samples.size(); sampleIndex++) {
            BallisticPoint point = samples.get(sampleIndex);
            double absoluteTime = launchJ2000Sec + point.tSec;
            Vector3 target = ballisticPointToEciAtTime(point, absoluteTime);
            com.runisys.orbit.spacevisibility.domain.geometry.Vector3 targetVelocity =
                    targetVelocities.velocities[sampleIndex];
            double[] cachedGeo = null;
            FlightPhase currentPhase = (computePhase && targetPhaseConfig != null)
                    ? TargetPhaseVisibility.classifyPhase(targetPhaseConfig, point.tSec)
                    : null;

            for (int i = 0; i < satellites.size(); i++) {
                OrbitElements elements = satellites.get(i);
                Vector3 satellite = satellitePositionProvider.position(i, elements, absoluteTime, orbitModel);
                List<SatellitePayloadConfig> payloads = payloadsBySatellite.get(i);
                com.runisys.orbit.spacevisibility.domain.geometry.Vector3 standardVelocity = standardTools[i] == null ? null
                        : standardTools[i].velocityAt(OrbitTime.legacyJ2000(absoluteTime, utcOffsetSec), OrbitDefinition.Frame.J2000);
                for (int payloadIndex = 0; payloadIndex < payloads.size(); payloadIndex++) {
                    SatellitePayloadConfig payload = payloads.get(payloadIndex);
                    SensorVisibilityConfig payloadConfig = payload.sensorConfig;
                    SampledStateRuns<Boolean> run = payloadRuns.get(i).get(payloadIndex);
                    boolean wasVisible = run.getState() != null;
                    boolean visible = payloadConfig.standardConstraint == null
                            ? isTargetObservableFromSatelliteStable(satellite, target, payloadConfig, absoluteTime,
                                    wasVisible, utcOffsetSec)
                            : isStandardTargetObservable(satellite, standardVelocity, target, targetVelocity,
                                    payloadConfig.standardConstraint, absoluteTime, utcOffsetSec);
                    SampledStateRuns.Segment<Boolean> completed = run.accept(
                            visible ? Boolean.TRUE : null, Double.doubleToRawLongBits(point.tSec));

                    if (visible && !wasVisible) {
                        payloadArcIndexes[i][payloadIndex]++;
                        payloadCurrent[i][payloadIndex] = createArc(elements, i + 1,
                                payloadArcIndexes[i][payloadIndex], payload, payloadConfig, calc, null);
                    }

                    if (visible) {
                        if (cachedGeo == null) {
                            Vector3 rEcef = eciToEcefPos(target, absoluteTime);
                            cachedGeo = ecefToGeodetic(rEcef);
                        }
                        recordVisiblePoint(
                                payloadCurrent[i][payloadIndex],
                                cachedGeo[1],
                                cachedGeo[0],
                                cachedGeo[2],
                                absoluteTime,
                                point.tSec,
                                includeTrajectoryPoints,
                                null);
                        // metadata来自共用段记录，轨迹关闭时仍有原点数及首末double时间。
                        SatelliteVisibilityResult arc = payloadCurrent[i][payloadIndex];
                        arc.startRelativeTimeSec = Double.longBitsToDouble(run.getStart());
                        arc.endRelativeTimeSec = Double.longBitsToDouble(run.getLast());
                        arc.visiblePointCount = run.getPointCount();
                    }

                    if (completed != null) {
                        calc.visibleSatellites.add(payloadCurrent[i][payloadIndex]);
                        payloadCurrent[i][payloadIndex] = null;
                    }

                    if (computePhase) {
                        SampledStateRuns<Boolean> phaseRun = phaseRuns.get(i).get(payloadIndex);
                        boolean phaseWasVisible = phaseRun.getState() != null;
                        boolean phaseAllowed = targetPhaseConfig == null
                                || TargetPhaseVisibility.isCameraAllowedInPhase(
                                        targetPhaseConfig.targetType,
                                        currentPhase,
                                        groundFlags[i][payloadIndex],
                                        cameraRoles[i][payloadIndex]);
                        boolean phaseVisible = false;
                        if (phaseAllowed) {
                            // 几何可见性是否可直接复用本点原判定，取决于两套状态机的“上一采样是否可见”是否一致：
                            // 1) 标准载荷的 isStandardTargetObservable 只依赖本点位置、卫星速度与相邻视线差分，
                            //    不含“已进入弧段”的滞回状态，任何情况下都可直接复用 visible；
                            // 2) 旧圆锥载荷带退出滞回（已可见时边界容差更宽）。两状态一致时原判定与本状态机应得同值，
                            //    直接复用；不一致时（例如阶段切换或海拔跌破门槛使阶段弧段先于原弧段结束，或阶段重新允许
                            //    而原弧段仍在继续）必须按 phaseWasVisible 重算，保证阶段弧段按“进入”门槛重新判定、
                            //    不会借用了原弧段的“保持”容差而多出边界点。
                            boolean geomForPhase = (payloadConfig.standardConstraint != null || phaseWasVisible == wasVisible)
                                    ? visible
                                    : isTargetObservableFromSatelliteStable(
                                            satellite, target, payloadConfig, absoluteTime, phaseWasVisible,
                                            utcOffsetSec);
                            if (geomForPhase) {
                                // 海拔门槛与相机阶段规则是“与”关系：几何可见后再比较 WGS84 海拔与 minimumAltitudeM。
                                if (cachedGeo == null) {
                                    Vector3 rEcef = eciToEcefPos(target, absoluteTime);
                                    cachedGeo = ecefToGeodetic(rEcef);
                                }
                                phaseVisible = TargetPhaseVisibility.isAltitudeAllowed(cachedGeo[2], targetPhaseConfig);
                            }
                        }
                        SampledStateRuns.Segment<Boolean> phaseCompleted = phaseRun.accept(
                                phaseVisible ? Boolean.TRUE : null, Double.doubleToRawLongBits(point.tSec));

                        if (phaseVisible && !phaseWasVisible) {
                            phaseArcIndexes[i][payloadIndex]++;
                            phaseCurrent[i][payloadIndex] = createArc(elements, i + 1,
                                    phaseArcIndexes[i][payloadIndex], payload, payloadConfig, phaseCalc,
                                    cameraRoles[i][payloadIndex].name());
                        }

                        if (phaseVisible) {
                            recordVisiblePoint(
                                    phaseCurrent[i][payloadIndex],
                                    cachedGeo[1],
                                    cachedGeo[0],
                                    cachedGeo[2],
                                    absoluteTime,
                                    point.tSec,
                                    includeTrajectoryPoints,
                                    currentPhase == null ? null : currentPhase.name());
                            SatelliteVisibilityResult phaseArc = phaseCurrent[i][payloadIndex];
                            phaseArc.startRelativeTimeSec = Double.longBitsToDouble(phaseRun.getStart());
                            phaseArc.endRelativeTimeSec = Double.longBitsToDouble(phaseRun.getLast());
                            phaseArc.visiblePointCount = phaseRun.getPointCount();
                        }

                        if (phaseCompleted != null) {
                            phaseCalc.visibleSatellites.add(phaseCurrent[i][payloadIndex]);
                            phaseCurrent[i][payloadIndex] = null;
                        }
                    }
                }
            }
        }

        flushOpenArcs(satellites.size(), payloadRuns, payloadCurrent, calc);
        if (computePhase) {
            flushOpenArcs(satellites.size(), phaseRuns, phaseCurrent, phaseCalc);
        }
        return new OffsetCalculationPair(calc, phaseCalc);
    }

    /** 一次发射偏移的目标惯性速度序列：逐样本速度与来源统计（改动方案 A1/T33 速度来源矩阵）。 */
    private static final class TargetVelocitySeries {
        /** 逐样本目标 ECI 惯性速度；无速度列且无参考点可差分的样本为 null（该样本判不可见）。 */
        private final com.runisys.orbit.spacevisibility.domain.geometry.Vector3[] velocities;
        private final boolean anyFromColumns;
        private final boolean anyFromDifference;
        private final boolean anyMissing;

        private TargetVelocitySeries(com.runisys.orbit.spacevisibility.domain.geometry.Vector3[] velocities,
                                     boolean anyFromColumns, boolean anyFromDifference, boolean anyMissing) {
            this.velocities = velocities;
            this.anyFromColumns = anyFromColumns;
            this.anyFromDifference = anyFromDifference;
            this.anyMissing = anyMissing;
        }

        /** 结果元数据中的速度来源标注：区分轨迹速度列、相邻点差分与缺失样本。 */
        private String sourceLabel() {
            if (!anyFromColumns && !anyFromDifference) {
                return "速度缺失";
            }
            StringBuilder label = new StringBuilder();
            if (anyFromColumns) {
                label.append("轨迹速度列");
            }
            if (anyFromDifference) {
                if (label.length() > 0) {
                    label.append('+');
                }
                label.append("相邻点差分");
            }
            if (anyMissing) {
                label.append("(部分样本无速度参考)");
            }
            return label.toString();
        }
    }

    /**
     * 预计算一次发射偏移内全部样本的目标惯性速度（米/秒，EME2000 口径）。
     *
     * <p>逐样本规则：轨迹 ECEF 速度列有限且不全为零 → 采用速度列，经与位置同刻的 ECEF→ECI
     * 旋转并叠加地球自转 ω×r 项；否则该样本用相邻采样点差分（中心差分，端点单侧）；
     * 仅一个样本时无法差分，速度记 null。差分参考点位置与主循环完全一致——都按本次发射偏移
     * 的绝对时刻重旋转到 ECI，保证位置、速度同系同刻。</p>
     */
    private static TargetVelocitySeries targetVelocitySeries(List<BallisticPoint> samples, double launchJ2000Sec) {
        int count = samples.size();
        com.runisys.orbit.spacevisibility.domain.geometry.Vector3[] velocities =
                new com.runisys.orbit.spacevisibility.domain.geometry.Vector3[count];
        boolean anyColumns = false;
        boolean anyDifference = false;
        boolean anyMissing = false;
        for (int index = 0; index < count; index++) {
            BallisticPoint point = samples.get(index);
            double absoluteTime = launchJ2000Sec + point.tSec;
            com.runisys.orbit.spacevisibility.domain.geometry.Vector3 fromColumns =
                    velocityFromTrajectoryColumns(point, absoluteTime);
            if (fromColumns != null) {
                velocities[index] = fromColumns;
                anyColumns = true;
                continue;
            }
            com.runisys.orbit.spacevisibility.domain.geometry.Vector3 fromDifference =
                    differenceVelocity(samples, index, launchJ2000Sec);
            if (fromDifference != null) {
                velocities[index] = fromDifference;
                anyDifference = true;
            } else {
                velocities[index] = null;
                anyMissing = true;
            }
        }
        return new TargetVelocitySeries(velocities, anyColumns, anyDifference, anyMissing);
    }

    /**
     * 轨迹速度列来源：ECEF 速度三分量都有限且不全为零时，用与 {@code ballisticPointToEciAtTime}
     * 相同的 ecefToEci 旋转变换速度向量到 ECI，再叠加地球自转 ω_earth×r_eci 项。
     *
     * <p>速度列描述目标相对地固系的真实运动，发射偏移改变绝对时刻后位置已按新时刻重旋转，
     * 速度必须经同一时刻的旋转与自转项重映射：v_eci(t) = R(t)·v_ecef + ω×r_eci(t)。
     * 在零发射偏移处该结果与轨迹文件的 ECI 速度列物理等价；任何偏移下都与参与判定的位置
     * 严格同系同刻。速度列全零视为缺列，返回 null 走点差分。</p>
     */
    /** 包内可见：单时刻弹道状态查询（B1/T36 {@code BallisticInstantState}）复用同一速度列口径。 */
    static com.runisys.orbit.spacevisibility.domain.geometry.Vector3 velocityFromTrajectoryColumns(
            BallisticPoint point, double absoluteTime) {
        if (!Double.isFinite(point.ecefVx) || !Double.isFinite(point.ecefVy) || !Double.isFinite(point.ecefVz)
                || (point.ecefVx == 0.0 && point.ecefVy == 0.0 && point.ecefVz == 0.0)) {
            return null;
        }
        Vector3 rotated = ecefToEci(point.ecefVx, point.ecefVy, point.ecefVz, absoluteTime);
        Vector3 position = ballisticPointToEciAtTime(point, absoluteTime);
        return new com.runisys.orbit.spacevisibility.domain.geometry.Vector3(
                rotated.x - EARTH_ROTATION_RATE_RAD_S * position.y,
                rotated.y + EARTH_ROTATION_RATE_RAD_S * position.x,
                rotated.z);
    }

    /**
     * 相邻采样点差分速度（改动方案 A1 允许的缺列回退，来源标注为“相邻点差分”）：
     * 内部样本中心差分，首点前向、末点后向；差分窗口内的相邻样本时间跨度必须为正。
     */
    /** 包内可见：单时刻弹道状态查询（B1/T36 {@code BallisticInstantState}）复用同一差分口径。 */
    static com.runisys.orbit.spacevisibility.domain.geometry.Vector3 differenceVelocity(
            List<BallisticPoint> samples, int index, double launchJ2000Sec) {
        boolean hasPrevious = index > 0;
        boolean hasNext = index < samples.size() - 1;
        if (!hasPrevious && !hasNext) {
            return null;
        }
        BallisticPoint before = samples.get(hasPrevious ? index - 1 : index);
        BallisticPoint after = samples.get(hasNext ? index + 1 : index);
        double span = after.tSec - before.tSec;
        if (!(span > 0.0)) {
            return null;
        }
        Vector3 beforeEci = ballisticPointToEciAtTime(before, launchJ2000Sec + before.tSec);
        Vector3 afterEci = ballisticPointToEciAtTime(after, launchJ2000Sec + after.tSec);
        return new com.runisys.orbit.spacevisibility.domain.geometry.Vector3(
                (afterEci.x - beforeEci.x) / span,
                (afterEci.y - beforeEci.y) / span,
                (afterEci.z - beforeEci.z) / span);
    }

    /**
     * 创建一次发射偏移的结果骨架，仅填充与载荷可见性无关的身份、时刻与偏移字段。
     * 原结果与阶段结果各自独占一个实例，后续可见弧段分别写入，互不共享容器。
     *
     * @param sensorConfig 顶层载荷配置，仅用于生成初始约束摘要；显式标准载荷请求会在解析平台载荷后覆盖
     */
    private static LaunchOffsetCalcResult createBaseOffsetResult(double launchJ2000Sec, long offsetSec,
            String launchUtc, double sourceReferenceEpochSec, SensorVisibilityConfig sensorConfig) {
        LaunchOffsetCalcResult calc = new LaunchOffsetCalcResult();
        calc.targetId = "TGT-001";
        calc.targetName = "TGT-001";
        calc.launchTimeUtc = launchUtc;
        calc.launchTimeJ2000Sec = launchJ2000Sec;
        calc.sourceReferenceEpochSec = sourceReferenceEpochSec;
        calc.offsetSecond = offsetSec;
        calc.visibilityConstraint = VisibilityConstraintSummary.fromConfig(sensorConfig);
        calc.payloadType = calc.visibilityConstraint.payloadType;
        return calc;
    }

    /**
     * 开启一条新的可见弧段并填充身份、载荷约束与发射时刻；起止时间、点数和轨迹点随后由
     * {@link #recordVisiblePoint} 逐点写入。
     *
     * @param satelliteIndex 卫星序号，从 1 开始
     * @param arcIndex 该“卫星—载荷”在本偏移内的弧段序号，由各自状态机独立递增
     * @param calc 弧段所属的结果（原结果或阶段结果），提供目标身份与发射时刻
     * @param cameraRole 相机细分角色编码；原几何结果固定为 null，阶段结果写入实际参与判定的角色
     */
    private static SatelliteVisibilityResult createArc(OrbitElements elements, int satelliteIndex, int arcIndex,
            SatellitePayloadConfig payload, SensorVisibilityConfig payloadConfig, LaunchOffsetCalcResult calc,
            String cameraRole) {
        SatelliteVisibilityResult arc = new SatelliteVisibilityResult();
        arc.satelliteId = isBlank(elements.satelliteId) ? elements.name : elements.satelliteId;
        arc.satelliteName = elements.name;
        arc.satelliteIndex = satelliteIndex;
        arc.arcIndex = arcIndex;
        arc.payloadId = payload.payloadId;
        arc.payloadName = payload.payloadName;
        arc.targetId = calc.targetId;
        arc.targetName = calc.targetName;
        arc.payloadType = VisibilityConstraintSummary.fromConfig(payloadConfig).payloadType;
        arc.cameraRole = cameraRole;
        arc.visibilityConstraint = VisibilityConstraintSummary.fromConfig(payloadConfig);
        arc.launchUTC = calc.launchTimeUtc;
        arc.launchTimeJ2000Sec = calc.launchTimeJ2000Sec;
        arc.sourceReferenceEpochSec = calc.sourceReferenceEpochSec;
        return arc;
    }

    /**
     * 扫描结束后补收仍处于可见状态的未闭合弧段，并统一套用稳定弧段过滤。
     *
     * <p>稳定弧段规则：至少 {@link #MIN_STABLE_VISIBLE_POINT_COUNT} 个采样点且连续时长不小于
     * {@link #MIN_STABLE_VISIBLE_DURATION_SEC} 秒，用于剔除视场边界附近的单点抖动。
     * 该规则对原几何弧段与阶段约束弧段同等生效：阶段切换或海拔门槛把一条原弧段切分后，任一侧剩余不足两个
     * 采样点的碎片同样不作为稳定窗口输出，因此默认 1 秒采样下短于 1 秒的阶段片段不会出现在结果里。</p>
     *
     * @param runs 各卫星各载荷的采样状态记录，用于判断弧段是否仍处于可见状态
     * @param current 各卫星各载荷当前正在写入的弧段；已闭合的弧段已从结果中移除
     * @param calc 接收补收弧段并做稳定过滤的结果实例，方法内就地替换其 visibleSatellites
     */
    private static void flushOpenArcs(int satelliteCount, List<List<SampledStateRuns<Boolean>>> runs,
            SatelliteVisibilityResult[][] current, LaunchOffsetCalcResult calc) {
        for (int i = 0; i < satelliteCount; i++) {
            for (int payloadIndex = 0; payloadIndex < runs.get(i).size(); payloadIndex++) {
                SatelliteVisibilityResult arc = current[i][payloadIndex];
                if (runs.get(i).get(payloadIndex).getState() != null && arc != null && hasVisiblePoints(arc)) {
                    calc.visibleSatellites.add(arc);
                }
            }
        }
        List<SatelliteVisibilityResult> stableArcs = stableVisibleArcs(
                calc.visibleSatellites,
                MIN_STABLE_VISIBLE_POINT_COUNT,
                MIN_STABLE_VISIBLE_DURATION_SEC);
        calc.visibleSatellites.clear();
        calc.visibleSatellites.addAll(stableArcs);
    }

    /**
     * 解析平台有效载荷。未配置 payloads 时创建一个兼容旧调用的逻辑载荷；
     * 配置了 payloads 时，每个载荷均保留独立的可见性约束。
     */
    private static List<SatellitePayloadConfig> resolveSatellitePayloads(OrbitElements satellite,
            SensorVisibilityConfig fallbackConfig, double sensorFovDeg, int satelliteIndex) {
        List<SatellitePayloadConfig> resolved = new ArrayList<SatellitePayloadConfig>();
        List<SatellitePayloadConfig> configured = satellite == null ? null : satellite.payloads;
        if (configured == null || configured.isEmpty()) {
            SatellitePayloadConfig legacy = new SatellitePayloadConfig();
            legacy.payloadId = "LEGACY-" + satelliteIndex;
            legacy.sensorConfig = normalizeSensorConfig(fallbackConfig, sensorFovDeg);
            legacy.payloadName = legacy.sensorConfig.payloadType.displayName();
            resolved.add(legacy);
            return resolved;
        }

        for (int payloadIndex = 0; payloadIndex < configured.size(); payloadIndex++) {
            SatellitePayloadConfig source = configured.get(payloadIndex);
            if (source == null) {
                throw new IllegalArgumentException("卫星" + satelliteIndex + "的payloads[" + payloadIndex + "]不能为空。");
            }
            SatellitePayloadConfig payload = new SatellitePayloadConfig();
            payload.sensorConfig = normalizeSensorConfig(
                    source.sensorConfig == null ? fallbackConfig : source.sensorConfig,
                    sensorFovDeg);
            payload.payloadId = isBlank(source.payloadId)
                    ? (isBlank(satellite.name) ? "SAT-" + satelliteIndex : satellite.name)
                    + "-PAYLOAD-" + (payloadIndex + 1)
                    : source.payloadId.trim();
            payload.payloadName = isBlank(source.payloadName)
                    ? VisibilityConstraintSummary.fromConfig(payload.sensorConfig).payloadType
                    : source.payloadName.trim();
            resolved.add(payload);
        }
        return resolved;
    }

    private static void validateSearchInputsV2(long stepSizeSec, long numCalculations,
            List<OrbitElements> satellites, List<BallisticPoint> ballisticPoints, double sensorFovDeg) {
        if (stepSizeSec <= 0L) throw new IllegalArgumentException("发射偏移步长必须大于0秒。");
        if (numCalculations <= 0L) throw new IllegalArgumentException("计算次数必须大于0。");
        if (sensorFovDeg <= 0.0 || sensorFovDeg > 180.0)
            throw new IllegalArgumentException("传感器视场角应在0到180度之间。");
        if (ballisticPoints == null || ballisticPoints.isEmpty())
            throw new IllegalArgumentException("弹道点不能为空。");
        if (satellites == null || satellites.isEmpty())
            throw new IllegalArgumentException("请至少输入一颗卫星。");
        for (OrbitElements elements : satellites) validateOrbit(elements);
    }

    /** 是否显式使用标准载荷；旧纯中文请求保持原空结果及根摘要规则。 */
    private static boolean hasStandardPayloads(List<OrbitElements> satellites) {
        for (OrbitElements satellite : satellites) {
            if (satellite.payloads == null) continue;
            for (SatellitePayloadConfig payload : satellite.payloads) {
                if (payload != null && payload.sensorConfig != null && payload.sensorConfig.standardConstraint != null) return true;
            }
        }
        return false;
    }
}
