package com.runisys.orbit.spacevisibility.application.space.contract;

import java.math.BigDecimal;
import java.util.List;

/** 独立空间搜索的目录或内联轨道输入。对象身份由请求保留，数值单位与弹道六根数一致。 */
public final class SpaceWindowInput {
    private SpaceWindowInput() { }

    public static class ObjectInput {
        /** 目录主键与 orbit 二选一。十进制绑定避免小数主键被截断。 */
        public BigDecimal catalogId;
        /** 内联对象的显示名称。目录对象省略时采用目录名称。 */
        public String name;
        public Orbit orbit;
    }

    public static final class Observer extends ObjectInput {
        /** 内联观测星的稳定字符串身份；目录对象省略时采用目录主键。 */
        public String satelliteId;
        /** 省略或空数组时使用目录 SPACE 配置，缺失时使用标准 SPACE 默认值。 */
        public List<Payload> payloads;
    }

    public static final class Target extends ObjectInput {
        /** 内联空间目标的稳定字符串身份；目录对象省略时采用目录主键。 */
        public String targetId;
    }

    /** 两种已支持的空间轨道表示。KEPLER_6 为米、度及 ISO UTC，TLE_SGP4 保留原两行。 */
    public static final class Orbit {
        public String modelType;
        public BigDecimal semiMajorAxisM;
        public BigDecimal eccentricity;
        public BigDecimal inclinationDeg;
        public BigDecimal raanDeg;
        public BigDecimal argumentOfPerigeeDeg;
        public BigDecimal meanAnomalyDeg;
        public String epochUtc;
        public String line1;
        public String line2;
    }

    /** 与弹道标准载荷同名的十个业务字段，另含可选显示身份。 */
    public static final class Payload extends SpacePlanningModels.PayloadProfileRequest {
        public String payloadId;
        public String payloadName;
    }
}
