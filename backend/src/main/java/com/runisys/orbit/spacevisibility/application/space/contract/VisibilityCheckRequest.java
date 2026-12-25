package com.runisys.orbit.spacevisibility.application.space.contract;

import java.time.Instant;
import java.util.List;

/**
 * 2.5 单时刻可见性验证接口（POST /api/v1/space/visibility-check，改动方案 B1/T36）的请求契约。
 *
 * <p>字段绑定沿用既有空间搜索入口的风格：时间为 ISO-8601 UTC Instant，六根数为 BigDecimal
 * 十进制绑定（避免小数被静默截断），载荷字段直接复用 {@link SpaceWindowInput.Payload}
 * （公里距离 + 度窗口 + 度/秒速率，与弹道标准载荷同名十字段）。模型显式指定规则（消除
 * 默认歧义）：红方卫星 {@code propMode} 缺省 {@code SIX_ELEMENTS}、传 TLE 才用 TLE；蓝方
 * 卫星 {@code propMode} 缺省 {@code TLE}、传六根数才用六根数；缺省值仅为兼容写法。</p>
 */
public final class VisibilityCheckRequest {
    private VisibilityCheckRequest() {
    }

    /** 顶层请求：仿真时刻 + 红方卫星数组 + 蓝方目标数组，两侧均须至少一个对象。 */
    public static final class CheckRequest {
        /** 仿真时刻（ISO-8601 UTC）；单时刻直查，不扫描。 */
        public Instant simulationTimeUtc;
        /** 红方观测卫星数组；逐星可带多台载荷。 */
        public List<CheckSatellite> satellites;
        /** 蓝方目标数组；三类目标可任意混排。 */
        public List<CheckTarget> targets;
    }

    /** 红方观测卫星输入：propMode 显式选择六根数或 TLE 表示，可带多台载荷。 */
    public static final class CheckSatellite {
        /** 红方卫星的稳定字符串身份；同一次请求内不得重复。 */
        public String satelliteId;
        /** 显示名称；缺省时输出用身份字段回填。 */
        public String name;
        /** 模型显式指定：SIX_ELEMENTS（缺省）或 TLE；缺省值仅为兼容写法，另一表示被忽略。 */
        public String propMode;
        /** propMode=SIX_ELEMENTS 时的六根数与历元；复用既有内联轨道字段（米、度、ISO UTC）。 */
        public SpaceWindowInput.Orbit elements;
        /** propMode=TLE 时的两行根数原文；其余内联轨道字段在此表示下不使用。 */
        public SpaceWindowInput.Orbit tle;
        /** 红方卫星载荷；缺省（null 或空数组）时使用标准默认对空载荷。 */
        public List<SpaceWindowInput.Payload> payloads;
    }

    /** 蓝方目标：type 三选一，其余字段按类型提供。 */
    public static final class CheckTarget {
        /** 蓝方目标的稳定字符串身份；同一次请求内不得重复。 */
        public String targetId;
        /** 显示名称；缺省时输出用身份字段回填。 */
        public String name;
        /** 目标类型：SATELLITE 空间目标 / MISSILE 弹道导弹 / GROUND 地面建筑。 */
        public String type;
        /** SATELLITE 专用：模型显式指定，缺省 TLE、传六根数才用六根数。 */
        public String propMode;
        /** SATELLITE propMode=SIX_ELEMENTS 时的六根数与历元。 */
        public SpaceWindowInput.Orbit elements;
        /** SATELLITE propMode=TLE 时的两行根数原文。 */
        public SpaceWindowInput.Orbit tle;
        /** MISSILE 专用：弹道轨迹文件位置（服务器路径或 http(s)/minio 直链，与弹道窗口接口同机制）。 */
        public String trajectoryPath;
        /** MISSILE 专用：发射时间（ISO-8601 UTC），轨迹点相对秒以该时刻为零点。 */
        public Instant launchTimeUtc;
        /** GROUND 专用：WGS84 经度（度）。 */
        public Double longitudeDeg;
        /** GROUND 专用：WGS84 纬度（度）。 */
        public Double latitudeDeg;
        /** GROUND 专用：椭球高（米）。 */
        public Double heightM;
    }
}
