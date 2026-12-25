package com.runisys.orbit.spacevisibility.domain.space.illumination;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.space.orbit.OrekitDataInitializer;
import com.runisys.orbit.spacevisibility.domain.space.orbit.SpaceTimeFrames;
import java.time.Instant;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.orekit.bodies.CelestialBody;
import org.orekit.bodies.CelestialBodyFactory;
import org.orekit.bodies.JPLEphemeridesLoader;
import org.orekit.frames.Frame;
import org.orekit.frames.FramesFactory;
import org.orekit.time.AbsoluteDate;
import org.orekit.time.TimeScalesFactory;
import org.orekit.utils.PVCoordinates;

/**
 * WinTool 共用光照几何。
 *
 * <p>太阳方向口径已由用户确认并固定：来自 JPL DE405，空间/下传口径转换至与 SGP4 状态相同的
 * TEME；弹道口径（T31 起）由同一份 DE405 星历经 Orekit 帧链显式转换到 EME2000（即弹道所称
 * J2000）。</p>
 *
 * <p>地影判定自 A3/T35 起按用途分为两个互不混用的口径：</p>
 *
 * <ul>
 * <li><b>载荷判定域（空间目标观测与弹道判定的太阳回避豁免）——球面三态模型</b>：地球取
 * 半径 Re = {@link #ILLUMINATION_EARTH_RADIUS_M} 米的正球体，太阳取有限视半径
 * γ = {@link #SUN_ANGULAR_RADIUS_DEG} 度（16′，内部常量），按太阳视盘与地球视盘的重叠关系
 * 输出本影/半影/光照三态（分段定义见 {@link #illumination(Vector3, Vector3)}）；只有本影
 * UMBRA 才豁免太阳回避，半影与光照（含 β≤γ 的环食区，产品归类 SUNLIT）照常执行。
 * 原 WGS84 椭球射线求交自本项起<b>退役为测试对照实现</b>，不再参与载荷判定。</li>
 * <li><b>下传 WinTool 域——圆柱影二态模型</b>：地球为 WGS84 旋转椭球，太阳按无限远平行光
 * 处理，故地影为圆柱影、不计大气折射、不产生半影（现状 #6 经 WinTool 确认的语义，
 * 改动方案 A3 明确“与本模型无关、不修改”）。经带 {@link Instant} 的重载
 * {@link #illumination(Vector3, Instant)} 对外，只服务下传链路。</li>
 * </ul>
 *
 * <p>下传、空间目标观测和弹道判定都只能经本类得到太阳方向与光照状态，避免三条路径再次
 * 出现不同的星历、地球半径或阴影边界。</p>
 */
public final class SolarGeometry {

    /**
     * 历史重载的兼容常量。A3/T35 前圆柱影不使用太阳视半径，故固定为 0；A3/T35 后载荷判定
     * 的太阳视半径固定取内部常量 {@link #SUN_ANGULAR_RADIUS_DEG}，本常量仅保留名称以避免
     * 旧的工具构造器与既有调用在口径切换中失去二进制/源码兼容，任何生产与测试逻辑都不得
     * 再读取其值参与判定。
     */
    public static final double DEFAULT_SUN_ANGULAR_RADIUS_DEG = 0.0;

    /**
     * 球面三态地影模型的有限太阳视半径 γ = 16′ = 0.26666…度（改动方案 A3/T35）。
     *
     * <p>内部常量：生产载荷判定固定取本值，不通过配置或调用方参数传入；γ=0 的二态退化
     * 只用于向下兼容验证与一致性核对，经包内可见的
     * {@link #illuminationSpherical(Vector3, Vector3, double)} 显式传入，不作为生产口径。</p>
     */
    static final double SUN_ANGULAR_RADIUS_DEG = 16.0 / 60.0;

    /**
     * 球面三态地影模型使用的地球半径 Re = 6 378 137 米（WGS84 赤道半径，与文档球体口径一致）。
     *
     * <p>按改动方案 A3 要求，Re 同时记录于本元数据常量与相关结果/验证输出的元数据行，
     * 供核对球面三态判定所用地球口径；下传 WinTool 域的椭球圆柱影仍使用下方 WGS84 长/短
     * 半轴常量，两者数值上同源（Re 即 WGS84 赤道半径）但用途不同。</p>
     */
    public static final double ILLUMINATION_EARTH_RADIUS_M = 6_378_137.0;

    /** WGS84 长半轴，单位米。 */
    private static final double WGS84_EQUATORIAL_RADIUS_M = 6_378_137.0;
    /** WGS84 扁率。 */
    private static final double WGS84_FLATTENING = 1.0 / 298.257223563;
    /** WGS84 短半轴，单位米。 */
    private static final double WGS84_POLAR_RADIUS_M = WGS84_EQUATORIAL_RADIUS_M * (1.0 - WGS84_FLATTENING);
    private static final double WGS84_EQUATORIAL_RADIUS_SQUARED = WGS84_EQUATORIAL_RADIUS_M * WGS84_EQUATORIAL_RADIUS_M;
    private static final double WGS84_POLAR_RADIUS_SQUARED = WGS84_POLAR_RADIUS_M * WGS84_POLAR_RADIUS_M;

    /** 仅保留一个生产太阳源，避免 DE440、解析式或运行时配置回退被误认为是 WinTool 口径。 */
    public enum SunSource {
        JPL_DE405_TEME
    }

    /** 按 UTC 整秒缓存太阳方向；扫描细化到秒以下时仍复用同一秒的 DE405/TEME 方向。 */
    private static final Map<Long, Vector3> TEME_SUN_BY_UTC_SECOND = new ConcurrentHashMap<Long, Vector3>();
    /** 按 UTC 整秒缓存 DE405/EME2000 太阳方向，规则与 TEME 缓存一致，服务弹道口径。 */
    private static final Map<Long, Vector3> J2000_SUN_BY_UTC_SECOND = new ConcurrentHashMap<Long, Vector3>();
    /** 达到上限后整体清空，限制长时间服务的缓存占用（两条缓存共用同一上限）。 */
    private static final int SUN_CACHE_MAX_ENTRIES = 1 << 20;

    private static volatile CelestialBody de405Sun;
    private static volatile Frame temeFrame;
    private static volatile Frame eme2000Frame;

    private SolarGeometry() {
    }

    /** @return 唯一允许的生产太阳方向来源。 */
    public static SunSource currentSunSource() {
        return SunSource.JPL_DE405_TEME;
    }

    /**
     * 返回由 DE405 计算并转换至 TEME 的太阳单位方向。
     *
     * <p>方法名为兼容既有调用保留，但返回向量实际位于 TEME，正好与 TLE/SGP4 的卫星位置
     * 同参考系；调用方不能将其与 J2000/GCRF 位置混用。</p>
     */
    public static Vector3 sunDirectionEci(Instant instant) {
        return sunDirectionTeme(instant);
    }

    /**
     * 返回 DE405 在 TEME 中的地心指向太阳的单位方向。
     *
     * <p>缓存键取 UTC 整秒；本影边界的精选精度为秒级，秒内太阳视方向变化远小于 3 秒
     * 窗口验收阈值。卫星位置仍始终按真实采样时刻计算，因此缓存不改变轨道传播精度。</p>
     */
    public static Vector3 sunDirectionTeme(Instant instant) {
        long epochSecond = instant.getEpochSecond();
        Vector3 cached = TEME_SUN_BY_UTC_SECOND.get(epochSecond);
        if (cached != null) {
            return cached;
        }
        ensureDe405Handles();
        AbsoluteDate date = SpaceTimeFrames.utcToAbsoluteDate(instant, TimeScalesFactory.getUTC());
        PVCoordinates sunPv = de405Sun.getPVCoordinates(date, temeFrame);
        Vector3 direction = new Vector3(sunPv.getPosition().getX(), sunPv.getPosition().getY(),
                sunPv.getPosition().getZ()).normalize();
        if (TEME_SUN_BY_UTC_SECOND.size() >= SUN_CACHE_MAX_ENTRIES) {
            TEME_SUN_BY_UTC_SECOND.clear();
        }
        TEME_SUN_BY_UTC_SECOND.put(epochSecond, direction);
        return direction;
    }

    /**
     * 返回 DE405 在 EME2000（即弹道口径所称 J2000）中的地心指向太阳的单位方向。
     *
     * <p>与 {@link #sunDirectionTeme(Instant)} 同源同缓存规则：同一份 DE405 星历，帧由 Orekit
     * 帧链显式给出（EME2000 与 TEME 均为地心惯性系、原点平移为零，方向仅差岁差章动旋转）。
     * 弹道可见性的位置、视线位于 EME2000 口径——弹道与地固系互转链含 IAU1976 岁差、简化
     * IAU1980 章动与 GAST（{@code LegacyJ2000Frames}），因此太阳方向必须按本方法取用，
     * 禁止与 TEME 方向或 TEME 位置混用。</p>
     *
     * <p>历史背景：弹道原解析太阳公式（低精度当日分点黄经式）相对 EME2000 位置存在岁差级
     * （2026 年约 0.36°）帧错位；本方法是修正该错位后的唯一生产太阳方向，DE405 数据缺失时
     * 直接失败，不做解析式降级。</p>
     */
    public static Vector3 sunDirectionJ2000(Instant instant) {
        long epochSecond = instant.getEpochSecond();
        Vector3 cached = J2000_SUN_BY_UTC_SECOND.get(epochSecond);
        if (cached != null) {
            return cached;
        }
        ensureDe405Handles();
        AbsoluteDate date = SpaceTimeFrames.utcToAbsoluteDate(instant, TimeScalesFactory.getUTC());
        PVCoordinates sunPv = de405Sun.getPVCoordinates(date, eme2000Frame);
        Vector3 direction = new Vector3(sunPv.getPosition().getX(), sunPv.getPosition().getY(),
                sunPv.getPosition().getZ()).normalize();
        if (J2000_SUN_BY_UTC_SECOND.size() >= SUN_CACHE_MAX_ENTRIES) {
            J2000_SUN_BY_UTC_SECOND.clear();
        }
        J2000_SUN_BY_UTC_SECOND.put(epochSecond, direction);
        return direction;
    }

    /**
     * 使用当前时刻的 DE405/TEME 太阳方向判定下传 WinTool 域光照。
     *
     * <p>属<b>下传 WinTool 域</b>：WGS84 椭球圆柱影二态（现状 #6 经 WinTool 确认的语义，
     * 改动方案 A3 明确“与本模型无关、不修改”）。载荷判定域必须使用
     * {@link #illumination(Vector3, Vector3)} 的球面三态入口，两者不得混用。</p>
     */
    public static IlluminationState illumination(Vector3 objectPositionTeme, Instant instant) {
        return illuminationCylindricalWgs84(objectPositionTeme, sunDirectionTeme(instant));
    }

    /**
     * 球面三态地影判定——载荷太阳回避豁免的唯一判定模型（改动方案 A3/T35）。
     *
     * <p>输入为同一时刻、同一惯性系下的观测位置 {@code r} 与太阳方向单位向量 {@code ŝ}
     * （DE405）。中间量：地心方向单位向量 {@code n̂ = −r/|r|}；太阳方向与地心方向夹角
     * {@code α = arccos(clamp(ŝ·n̂, −1, 1)) ∈ [0°,180°]}；地球视半径角
     * {@code β = asin(min(1, Re/|r|))}，其中 Re = {@link #ILLUMINATION_EARTH_RADIUS_M}
     * 米（6 378 137 m，WGS84 赤道半径，与文档球体口径一致，同时记录于该元数据常量）。
     * 太阳视半径取内部常量 γ = {@link #SUN_ANGULAR_RADIUS_DEG} 度（16′）。</p>
     *
     * <p>三态分段表（完备、互斥、边界归属唯一；两端等号均归半影）：</p>
     *
     * <ul>
     * <li>γ&gt;0 且 β&gt;γ：本影 UMBRA 当 α &lt; β−γ；半影 PENUMBRA 当 β−γ ≤ α ≤ β+γ；
     *     光照 SUNLIT 当 α &gt; β+γ。</li>
     * <li>γ&gt;0 且 β≤γ：本影不成立；γ−β ≤ α ≤ β+γ 归半影 PENUMBRA；α &lt; γ−β 为无遮挡
     *     伪本影区（地球视盘面完全落在太阳视盘面内的环食区），仍可见太阳环直射，按产品
     *     归类输出 SUNLIT，但因状态不是 UMBRA，<b>仍必须执行太阳回避</b>；α &gt; β+γ 为
     *     光照 SUNLIT。</li>
     * <li>γ=0 二态退化（只用于向下兼容验证，经包内
     *     {@link #illuminationSpherical(Vector3, Vector3, double)} 显式指定）：α&lt;β 归本影、
     *     α≥β 归光照（α=β 归光照）。</li>
     * </ul>
     *
     * <p>帧一致性：球面模型只使用模长 |r| 与夹角 α，球对称使判定结果与地心惯性系的具体
     * 旋转无关；调用方只需保证位置与太阳方向同处一系（TEME 位置配 {@code sunDirectionTeme}，
     * EME2000 位置配 {@code sunDirectionJ2000}），α 即在同一系内计算。</p>
     *
     * <p>豁免接线（T32 落地、T35 自动扩展）：观测星状态为 UMBRA 才豁免太阳回避，
     * PENUMBRA/SUNLIT 一律照常执行。</p>
     */
    public static IlluminationState illumination(Vector3 objectPositionTeme, Vector3 sunDirectionTeme) {
        return illuminationSpherical(objectPositionTeme, sunDirectionTeme, SUN_ANGULAR_RADIUS_DEG);
    }

    /**
     * 兼容历史工具方法签名（下传 WinTool 域）。圆柱影二态不使用太阳视半径，任何传入值都
     * 不会改变结果；载荷判定域的太阳视半径自 A3/T35 起固定为内部常量 γ = 16′，同样不经
     * 形参传递；γ=0 的退化口径只能经包内 {@link #illuminationSpherical(Vector3, Vector3, double)}
     * 显式指定，用于向下兼容验证与一致性核对。
     */
    public static IlluminationState illumination(Vector3 objectPositionTeme,
                                                  Instant instant,
                                                  double ignoredSunAngularRadiusDeg) {
        return illumination(objectPositionTeme, instant);
    }

    /** 同上，兼容直接传入太阳方向的历史工具调用（载荷判定域，球面三态）。 */
    public static IlluminationState illumination(Vector3 objectPositionTeme,
                                                  Vector3 sunDirectionTeme,
                                                  double ignoredSunAngularRadiusDeg) {
        return illumination(objectPositionTeme, sunDirectionTeme);
    }

    /**
     * 球面三态分类核心（包内可见）：显式指定太阳视半径的验证钩子。
     *
     * <p>仅供同包单元测试与一致性核对使用：γ 取 {@link #SUN_ANGULAR_RADIUS_DEG} 时与生产
     * 入口 {@link #illumination(Vector3, Vector3)} 等价；γ=0 时按改动方案 A3 退化为二态
     * （α&lt;β 本影、α≥β 光照，α=β 归光照），只用于向下兼容验证。<b>生产判定禁止传入非
     * 内部常量的 γ</b>。分段表的边界开闭约定见 {@link #illumination(Vector3, Vector3)}。</p>
     *
     * @param objectPositionTeme 观测位置（任意地心惯性系，与太阳方向同系），模长必须大于 0
     * @param sunDirectionTeme 太阳方向向量（同系），取归一化后参与计算，模长必须大于 0
     * @param gammaDeg 太阳视半径，单位度；必须为非负有限值，0 表示二态退化
     * @return 本影/半影/光照三态之一（γ=0 时只会返回本影或光照）
     */
    static IlluminationState illuminationSpherical(Vector3 objectPositionTeme,
                                                   Vector3 sunDirectionTeme,
                                                   double gammaDeg) {
        if (objectPositionTeme == null || sunDirectionTeme == null
                || sunDirectionTeme.norm() == 0.0 || objectPositionTeme.norm() == 0.0) {
            throw new IllegalArgumentException("观测位置和太阳方向必须有效（模长大于 0）");
        }
        if (!Double.isFinite(gammaDeg) || gammaDeg < 0.0) {
            throw new IllegalArgumentException("太阳视半径必须为非负有限值");
        }
        double rangeM = objectPositionTeme.norm();
        // 地心方向单位向量 n̂ = −r/|r|；α = arccos(clamp(ŝ·n̂, −1, 1))，值域 [0°,180°]。
        Vector3 nadirUnit = objectPositionTeme.scale(-1.0).normalize();
        double cosAlpha = sunDirectionTeme.normalize().dot(nadirUnit);
        double alphaDeg = Math.toDegrees(Math.acos(Math.max(-1.0, Math.min(1.0, cosAlpha))));
        // β = asin(min(1, Re/|r|))；|r| < Re 时取 1（视半径角 90°，即位于球面以内）。
        double earthRadiusRatio = Math.min(1.0, ILLUMINATION_EARTH_RADIUS_M / rangeM);
        double betaDeg = Math.toDegrees(Math.asin(earthRadiusRatio));
        // γ=0 二态退化（只用于向下兼容验证）：α<β 本影，α≥β 光照（α=β 归光照）。
        if (gammaDeg == 0.0) {
            return alphaDeg < betaDeg ? IlluminationState.UMBRA : IlluminationState.SUNLIT;
        }
        if (betaDeg > gammaDeg) {
            // β>γ：本影 α<β−γ；半影 β−γ≤α≤β+γ（两端等号均归半影）；光照 α>β+γ。
            if (alphaDeg < betaDeg - gammaDeg) {
                return IlluminationState.UMBRA;
            }
            return alphaDeg <= betaDeg + gammaDeg
                    ? IlluminationState.PENUMBRA : IlluminationState.SUNLIT;
        }
        // β≤γ（含 β=γ）：本影不成立。α<γ−β 为环食区（地球视盘完全落入太阳视盘内的伪本影区），
        // 仍可见太阳环直射，按产品归类输出 SUNLIT；该样本状态不是 UMBRA，太阳回避照常执行。
        if (alphaDeg < gammaDeg - betaDeg) {
            return IlluminationState.SUNLIT;
        }
        // γ−β≤α≤β+γ（两端等号均归半影）归半影；α>β+γ 光照。
        return alphaDeg <= betaDeg + gammaDeg
                ? IlluminationState.PENUMBRA : IlluminationState.SUNLIT;
    }

    /**
     * 下传 WinTool 域光照判定：WGS84 椭球圆柱影二态。
     *
     * <p>从卫星位置沿“指向太阳”的正向射线求与 WGS84 椭球的交点：存在非负实根即表示
     * 地球挡住平行太阳光，状态为 {@link IlluminationState#UMBRA}；否则为
     * {@link IlluminationState#SUNLIT}。模型没有有限太阳盘，故绝不会产生半影。该语义经
     * WinTool 确认（现状 #6），改动方案 A3 明确“与本模型无关、不修改”——A3/T35 后本方法
     * 仅供下传链路使用；载荷判定域的 WGS84 椭球射线求交已退役为测试对照实现，不再参与
     * 生产判定。</p>
     */
    private static IlluminationState illuminationCylindricalWgs84(Vector3 objectPositionTeme,
                                                                  Vector3 sunDirectionTeme) {
        if (objectPositionTeme == null || sunDirectionTeme == null || sunDirectionTeme.norm() == 0.0) {
            throw new IllegalArgumentException("卫星位置和太阳方向必须有效");
        }
        return rayIntersectsWgs84Ellipsoid(objectPositionTeme, sunDirectionTeme.normalize())
                ? IlluminationState.UMBRA : IlluminationState.SUNLIT;
    }

    /**
     * 求射线 {@code p + λs, λ>=0} 与 WGS84 椭球的交点。
     *
     * <p>椭球在 TEME 中绕地轴旋转对称，因此与 ECEF 仅差绕 Z 轴的地球自转时，二次型不变；
     * 不需要将每个采样点额外转换到 ECEF。忽略极移和折射正是用户确认的计算口径。</p>
     *
     * <p>A3/T35 起本方法在载荷判定域<b>退役为测试对照实现</b>（对照测试/探针经
     * {@link #illumination(Vector3, Instant)} 的圆柱影二态语义可复现旧行为用于归因），
     * 唯一仍在生产中调用它的是下传 WinTool 域的
     * {@link #illuminationCylindricalWgs84}——该域语义经 WinTool 确认、改动方案 A3 明确
     * 不修改，与本模型的退役无关。</p>
     */
    private static boolean rayIntersectsWgs84Ellipsoid(Vector3 position, Vector3 direction) {
        double quadratic = (direction.getX() * direction.getX() + direction.getY() * direction.getY())
                / WGS84_EQUATORIAL_RADIUS_SQUARED
                + direction.getZ() * direction.getZ() / WGS84_POLAR_RADIUS_SQUARED;
        double linear = 2.0 * ((position.getX() * direction.getX() + position.getY() * direction.getY())
                / WGS84_EQUATORIAL_RADIUS_SQUARED
                + position.getZ() * direction.getZ() / WGS84_POLAR_RADIUS_SQUARED);
        double constant = (position.getX() * position.getX() + position.getY() * position.getY())
                / WGS84_EQUATORIAL_RADIUS_SQUARED
                + position.getZ() * position.getZ() / WGS84_POLAR_RADIUS_SQUARED - 1.0;
        double discriminant = linear * linear - 4.0 * quadratic * constant;
        if (discriminant < 0.0) {
            return false;
        }
        double root = Math.sqrt(Math.max(0.0, discriminant));
        double firstIntersection = (-linear - root) / (2.0 * quadratic);
        double secondIntersection = (-linear + root) / (2.0 * quadratic);
        return firstIntersection >= 0.0 || secondIntersection >= 0.0;
    }

    /**
     * 安装只匹配已校验 DE405 文件的 JPL 加载器，并显式清理 Orekit 默认加载器/缓存。
     *
     * <p>默认加载器会从数据目录自动挑选 DE440，本方法通过精确文件名注册太阳、太阳系质心和
     * 地月质心三类加载器，保证 Sun 的参考系链也完全来自同一份 DE405 文件。</p>
     *
     * <p>M1 起改为公开：高保真外推档位需要经 {@link CelestialBodyFactory#getSun()} 与
     * {@link CelestialBodyFactory#getMoon()} 取 DE405 日月第三体，必须先经本方法装载唯一
     * 星历句柄，避免 Orekit 默认 DE440 被误选。</p>
     */
    public static synchronized void ensureDe405Handles() {
        if (de405Sun != null && temeFrame != null) {
            return;
        }
        OrekitDataInitializer.initialize();
        String de405FileName = OrekitDataInitializer.requireDe405FileName();
        CelestialBodyFactory.clearCelestialBodyCache();
        CelestialBodyFactory.clearCelestialBodyLoaders();
        registerDe405Loader(CelestialBodyFactory.SOLAR_SYSTEM_BARYCENTER,
                JPLEphemeridesLoader.EphemerisType.SOLAR_SYSTEM_BARYCENTER, de405FileName);
        registerDe405Loader(CelestialBodyFactory.EARTH_MOON,
                JPLEphemeridesLoader.EphemerisType.EARTH_MOON, de405FileName);
        registerDe405Loader(CelestialBodyFactory.SUN, JPLEphemeridesLoader.EphemerisType.SUN, de405FileName);
        de405Sun = CelestialBodyFactory.getSun();
        temeFrame = FramesFactory.getTEME();
        eme2000Frame = FramesFactory.getEME2000();
    }

    private static void registerDe405Loader(String bodyName,
                                            JPLEphemeridesLoader.EphemerisType ephemerisType,
                                            String de405FileName) {
        CelestialBodyFactory.addCelestialBodyLoader(bodyName,
                new JPLEphemeridesLoader("^" + java.util.regex.Pattern.quote(de405FileName) + "$", ephemerisType));
    }
}
