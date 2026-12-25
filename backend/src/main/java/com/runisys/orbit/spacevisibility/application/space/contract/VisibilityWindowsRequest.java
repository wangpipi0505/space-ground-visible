package com.runisys.orbit.spacevisibility.application.space.contract;

import java.time.Instant;
import java.util.List;

/**
 * 2.1 目标可见窗口计算接口（POST /api/v1/space/visibility-windows，改动方案 B3/T38）的请求契约。
 *
 * <p>红/蓝方条目直接复用 2.5 单时刻验证接口的 {@link VisibilityCheckRequest.CheckSatellite} 与
 * {@link VisibilityCheckRequest.CheckTarget}：字段绑定、propMode 显式指定规则（红方缺省
 * {@code SIX_ELEMENTS}、蓝方缺省 {@code TLE}）、导弹轨迹文件引用与地面经纬高口径完全同源，
 * 不另立第二套输入模型——"并列新增"的实现基础是同一条输入解析与判定链。</p>
 *
 * <p>时间输入按文档 2.1"开始时间 + 结束时间/时长"：{@code startTimeUtc} 必填；
 * {@code endTimeUtc} 与 {@code durationSec}（秒）二选一，同时提供按歧义拒绝，都不提供按缺参拒绝；
 * 计算时段长度（两条输入路径统一）不得超过 7 天——窗口扫描按粗选步长逐样本外推，
 * 超长时段会把服务拖入事实上的无限计算，更长时段请分段请求。
 * 外推档位 {@code propagationMode} 为可选参数，缺省 {@code J2_RK4}（六根数 J2 RK4；TLE 口径恒为
 * SGP4/SDP4，与档位无关）；二体/高保真档位属独立里程碑 M1，当前未接入，显式传入按参数错误拒绝。
 * 粗选/精选扫描步长可选，缺省与既有空间搜索入口一致（60 秒 / 1 秒）。</p>
 */
public final class VisibilityWindowsRequest {
    private VisibilityWindowsRequest() {
    }

    /** 顶层请求：开始时间 + 结束时间/时长 + 外推档位 + 红方卫星数组 + 蓝方目标数组。 */
    public static final class WindowsRequest {
        /** 计算时段开始时刻（ISO-8601 UTC）；必填。 */
        public Instant startTimeUtc;
        /** 计算时段结束时刻（ISO-8601 UTC）；与 durationSec 二选一。 */
        public Instant endTimeUtc;
        /** 计算时长（秒，正数）；提供时结束时刻 = 开始时刻 + 时长，与 endTimeUtc 二选一。 */
        public Double durationSec;
        /** 外推档位：可选，缺省 J2_RK4；响应原样回显生效值（B4 元数据口径）。 */
        public String propagationMode;
        /** 粗选扫描步长（秒）；缺省 60，与既有空间搜索入口一致。 */
        public double coarseStepSec = 60.0;
        /** 精选边界步长（秒）；缺省 1，与既有空间搜索入口一致。 */
        public double fineStepSec = 1.0;
        /** 红方观测卫星数组；逐星可带多台载荷，缺省载荷为标准默认对空配置。 */
        public List<VisibilityCheckRequest.CheckSatellite> satellites;
        /** 蓝方目标数组；SATELLITE/MISSILE/GROUND 三类可任意混排。 */
        public List<VisibilityCheckRequest.CheckTarget> targets;
    }
}
