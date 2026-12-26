package com.runisys.orbit.spacevisibility.domain.ballistic.propagation;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import org.orekit.frames.FramesFactory;
import org.orekit.orbits.CartesianOrbit;
import org.orekit.propagation.SpacecraftState;
import org.orekit.propagation.analytical.KeplerianPropagator;
import org.orekit.time.AbsoluteDate;
import org.orekit.utils.PVCoordinates;

import java.util.Locale;

/**
 * 拟合区间外二体外推档位（D04 底座统一）：Orekit {@link KeplerianPropagator} 解析开普勒传播，
 * 替换目标轨迹拟合器（TargetTrajectoryFitter）区间外原先调用的
 * {@link BallisticCartesianPropagation} 自研二体 RK4 引擎（1 秒步长上限）。
 * 与 D02 的 {@link TwoBodyKeplerStateProvider} 同属弹道域 Orekit 解析开普勒底座，区别仅在
 * 输入形态：本档位以直角坐标状态（位置+速度）为锚按相对 dt 外推，供拟合器的输出重建使用。
 *
 * <p>对照基准与判据：test-data/baseline/ballistic-propagation/fitter-state.csv 的 26 条
 * T10 原版工具 RK4 位模式（覆盖 1e-5 秒不传播阈值两侧、1 秒节点、重复/反向/非整步，
 * 最大 |dt|=125.375 秒）为旧引擎冻结参考。同一 μ 下解析开普勒与 RK4 步进数学等价，
 * 差异仅来自 RK4 步进截断误差与浮点取整路径（D02 同类对照实测相对差 7.829e-14；
 * D04 在上述 26 条冻结样例上的实测值见等价对照用例）。精度级判据"完整弹道、
 * 发射/落地时刻、ECI/ECEF 精度不劣于冻结基准"由解析解取代数值步进直接满足。</p>
 *
 * <p>口径保持弹道域原版：μ = 3.986004418e14（决策点 3.1，单源引用
 * {@link BallisticOrbitPropagation#EARTH_GRAVITATIONAL_PARAMETER}，与
 * {@link BallisticCartesianPropagation} 的 EARTH_MU 同值）；坐标为原 J2000 惯性系（与
 * EME2000 同为地心 J2000 惯性系，直接以 EME2000 实例承载，输出不做帧变换）。
 * 解析二体与绝对历元原点无关：积分起点取 Orekit 的 {@link AbsoluteDate#J2000_EPOCH}、
 * 目标点按 dt 平移，纯 dt 语义，不依赖时标数据文件（D02 同口径）。</p>
 *
 * <p>输入输出合同与 {@link BallisticCartesianPropagation#propagateRelative} 完全一致——只换
 * 积分引擎，不换合同：非有限 dt 与空/非法初始状态按原次序、原错误文本报错；|dt| ≤ 1e-5 秒
 * 短间隔原样返回初始对象（不传播）；末态沿用原中间态同一校验口径（原 RK4 逐步校验，
 * 解析解无中间步，以同一 stage 文本校验末态，保持失败合同）。状态载体复用
 * {@link BallisticCartesianPropagation.State}，拟合器两侧向量转换零改动。</p>
 *
 * <p>线程模型：无共享可变状态；每次调用按锚状态独立构建轻量解析传播器实例，
 * 跨线程/跨实例对同一（状态, dt）输入逐位一致。</p>
 */
public final class TwoBodyKeplerExtrapolation {

    /** 弹道域原版 μ（决策点 3.1：保留原版常数；与 BallisticCartesianPropagation.EARTH_MU 同值）。 */
    static final double MU = BallisticOrbitPropagation.EARTH_GRAVITATIONAL_PARAMETER;

    /** 与原引擎一致的短间隔不传播阈值（1e-5 秒两侧不传播、原样返回初始对象）。 */
    private static final double TIME_UNIQUE_EPS_SEC = 1e-5;

    private TwoBodyKeplerExtrapolation() {
    }

    /**
     * 以直角坐标初始状态为锚、按相对 dt 解析外推（自治二体不依赖绝对时刻）。
     * 校验次序、错误文本与短间隔阈值沿用原 RK4 引擎合同，使拟合器只换引擎、不换错误行为。
     *
     * @param initial 区间端点锚状态（原 J2000 位置米 / 速度米每秒）
     * @param dt      相对锚点的传播间隔秒（正负双向均可，原值语义不取整、不经大历元加减）
     * @return 外推后的状态；|dt| 不超过 1e-5 秒时返回入参对象本身
     */
    public static BallisticCartesianPropagation.State propagateRelative(BallisticCartesianPropagation.State initial, double dt) {
        if (!isFinite(dt)) {
            throw new IllegalArgumentException("二体RK4外推时间间隔无效，dt=" + formatDebugDouble(dt) + " 秒。");
        }
        validateState(initial, "二体RK4外推初始状态", dt);
        if (Math.abs(dt) <= TIME_UNIQUE_EPS_SEC) {
            return initial;
        }
        // 解析开普勒与绝对历元原点无关：J2000_EPOCH 锚点 + 纯 dt 平移（与 TwoBodyKeplerStateProvider 同口径）。
        CartesianOrbit initialOrbit = new CartesianOrbit(
                new PVCoordinates(
                        new org.hipparchus.geometry.euclidean.threed.Vector3D(
                                initial.r.getX(), initial.r.getY(), initial.r.getZ()),
                        new org.hipparchus.geometry.euclidean.threed.Vector3D(
                                initial.v.getX(), initial.v.getY(), initial.v.getZ())),
                FramesFactory.getEME2000(),
                AbsoluteDate.J2000_EPOCH,
                MU);
        SpacecraftState state = new KeplerianPropagator(initialOrbit)
                .propagate(AbsoluteDate.J2000_EPOCH.shiftedBy(dt));
        PVCoordinates pv = state.getPVCoordinates();
        BallisticCartesianPropagation.State result = new BallisticCartesianPropagation.State(
                new Vector3(pv.getPosition().getX(), pv.getPosition().getY(), pv.getPosition().getZ()),
                new Vector3(pv.getVelocity().getX(), pv.getVelocity().getY(), pv.getVelocity().getZ()));
        // 原 RK4 对每个中间态（含末步）校验；解析解无中间步，按同一 stage 文本校验末态，保持失败合同。
        validateState(result, "二体RK4外推中间状态", dt);
        return result;
    }

    /** 原失败文本及半径检查，原样保留单位和小数格式（与 BallisticCartesianPropagation 逐字一致）。 */
    private static void validateState(BallisticCartesianPropagation.State state, String stage, double dt) {
        if (state == null || state.r == null || state.v == null) {
            throw new IllegalStateException(stage + "为空，无法继续弹道外推。dt="
                    + formatDebugDouble(dt) + " 秒。");
        }
        if (!isFinite(state.r.getX()) || !isFinite(state.r.getY()) || !isFinite(state.r.getZ())
                || !isFinite(state.v.getX()) || !isFinite(state.v.getY()) || !isFinite(state.v.getZ())) {
            throw new IllegalStateException(stage + "数值无效，无法继续弹道外推。dt="
                    + formatDebugDouble(dt)
                    + " 秒，位置=("
                    + formatDebugDouble(state.r.getX()) + ", "
                    + formatDebugDouble(state.r.getY()) + ", "
                    + formatDebugDouble(state.r.getZ()) + ")，速度=("
                    + formatDebugDouble(state.v.getX()) + ", "
                    + formatDebugDouble(state.v.getY()) + ", "
                    + formatDebugDouble(state.v.getZ()) + ")。");
        }
        if (state.r.norm() <= 1.0) {
            throw new IllegalStateException(stage + "位置半径过小，无法继续弹道外推。dt="
                    + formatDebugDouble(dt)
                    + " 秒，位置半径=" + formatDebugDouble(state.r.norm()) + " m。");
        }
    }

    /** 原有限数判断。 */
    private static boolean isFinite(double value) {
        return !Double.isNaN(value) && !Double.isInfinite(value);
    }

    /** 原调试数字格式，保留NaN/Infinity和六位小数。 */
    private static String formatDebugDouble(double value) {
        if (Double.isNaN(value)) {
            return "NaN";
        }
        if (Double.isInfinite(value)) {
            return value > 0.0 ? "Infinity" : "-Infinity";
        }
        return String.format(Locale.US, "%.6f", value);
    }
}
