package com.runisys.orbit.spacevisibility.domain.space.orbit;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.orbit.OrbitStateProvider;
import java.time.Instant;
import org.orekit.propagation.analytical.tle.TLE;
import org.orekit.propagation.analytical.tle.TLEPropagator;
import org.orekit.time.AbsoluteDate;
import org.orekit.time.TimeScale;
import org.orekit.time.TimeScalesFactory;
import org.orekit.utils.PVCoordinates;

/**
 * 基于 Orekit SGP4/SDP4 传播器的 TLE 轨道状态提供器。
 *
 * <p>传播器通过 {@link ThreadLocal} 为每个计算线程独立创建，避免下传与目标观测批量并行时
 * 共享可变传播状态；对外输出 TEME 位置与 TEME 显式瞬时速度。速度自改动方案 A1/T33 起直接取自
 * SGP4 完整 PV（{@link TLEPropagator#getPVCoordinates}），不再由上层做相邻位置差分——SGP4 原生
 * 输出即为 TEME 系完整 PV，传播帧与接口输出帧相同，位置/速度天然同系，无需再经历帧变换；若未来
 * 消费方需要 EME2000 口径，须经 Orekit 完整 PV 变换（同时变换位置与速度，含帧旋转项）显式转换，
 * 禁止只旋转速度向量。</p>
 */
public final class TleOrbitStateProvider implements OrbitStateProvider {

    private final TLE tle;
    private final TimeScale utc;
    private final ThreadLocal<TLEPropagator> propagator;
    private final String firstOrbit;
    private final String secondOrbit;

    /** 将目录编号段的字母遮蔽为 0，保留数字对校验位的贡献及原传播参数。 */
    static String maskCatalog(String line) {
        if (line == null || line.length() < 7) {
            return line;
        }
        String catalog = line.substring(2, 7);
        boolean numeric = catalog.chars().allMatch(Character::isDigit);
        return numeric ? line : line.substring(0, 2) + catalog.replaceAll("[^0-9]", "0") + line.substring(7);
    }

    /** 校验两行根数并准备线程隔离的 Orekit 传播器。 */
    public TleOrbitStateProvider(String firstOrbit, String secondOrbit) {
        // 目录编号扩展表示兼容（Space-Track/CelesTrak 扩展）：编号 ≥100000 时第 3~7 列为
        // alpha-5（A0000=100000…）或十六进制表示，含字母。Orekit 按整数解析该列会失败，
        // 校验与构建前只遮蔽编号中的非数字字符；SGP4 轨道元素与编号无关，传播结果不变。
        this.firstOrbit = maskCatalog(firstOrbit);
        this.secondOrbit = maskCatalog(secondOrbit);
        if (!TLE.isFormatOK(this.firstOrbit, this.secondOrbit)) {
            throw new IllegalArgumentException("TLE 两行根数格式无效");
        }
        OrekitDataInitializer.initialize();
        this.utc = TimeScalesFactory.getUTC();
        this.tle = new TLE(this.firstOrbit, this.secondOrbit, utc);
        this.propagator = new ThreadLocal<TLEPropagator>() {
            @Override
            protected TLEPropagator initialValue() {
                return TLEPropagator.selectExtrapolator(tle);
            }
        };
    }

    /** 供应用层星历时效提示使用的 UTC 历元，传播仍使用 Orekit 内部的原始精度。 */
    public Instant epochUtc() {
        return tle.getDate().toDate(utc).toInstant();
    }

    @Override
    /** 将 UTC 时刻传播到 TEME 坐标位置（米）。 */
    public Vector3 positionAt(Instant instant) {
        return temePv(instant).position();
    }

    /**
     * 返回 UTC 时刻的 TEME 系显式瞬时速度（米/秒），直接取自 SGP4 完整 PV。
     *
     * <p>改动方案 A1/T33：旧实现未覆盖 velocityAt，静默回落接口默认中心差分
     * [position(t+1s)−position(t−1s)]/2；现改为读取传播器同一 PVCoordinates 的速度分量——
     * SGP4/SDP4 在 TEME 系原生给出位置与速度，二者出自同一外推状态，与 {@link #positionAt}
     * 天然同帧同时刻。中心差分口径保留在 {@code OrbitStateProvider.centralDifferenceVelocityAt}
     * 供测试对照，本方法不再使用差分。</p>
     */
    @Override
    public Vector3 velocityAt(Instant instant) {
        return temePv(instant).velocity();
    }

    /** 一次 SGP4 传播取回 TEME 完整 PV（位置米、速度米/秒），位置与速度共用同一外推状态。 */
    private TemePv temePv(Instant instant) {
        AbsoluteDate date = SpaceTimeFrames.utcToAbsoluteDate(instant, utc);
        PVCoordinates coordinates = propagator.get().getPVCoordinates(date);
        return new TemePv(
                new Vector3(
                        coordinates.getPosition().getX(),
                        coordinates.getPosition().getY(),
                        coordinates.getPosition().getZ()),
                new Vector3(
                        coordinates.getVelocity().getX(),
                        coordinates.getVelocity().getY(),
                        coordinates.getVelocity().getZ()));
    }

    /** TEME 系位置/速度对；仅供本类内部共用一次 PV 传播。 */
    private static final class TemePv {
        private final Vector3 position;
        private final Vector3 velocity;

        private TemePv(Vector3 position, Vector3 velocity) {
            this.position = position;
            this.velocity = velocity;
        }

        Vector3 position() {
            return position;
        }

        Vector3 velocity() {
            return velocity;
        }
    }
}
