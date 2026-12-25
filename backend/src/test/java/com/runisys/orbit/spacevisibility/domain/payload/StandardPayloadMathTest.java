package com.runisys.orbit.spacevisibility.domain.payload;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

/** 独立手算几何：R=+X、T=+Y、N=+Z，直角与距离边界不由被测实现生成期望。 */
class StandardPayloadMathTest {
    private final Vector3 observer = new Vector3(8388608, 0, 0);
    private final Vector3 velocity = new Vector3(0, 7500, 0);

    private PayloadConstraint constraint(String type, Double azMin, Double azMax,
            Double elMin, Double elMax, double rate, double sun, Double startup) {
        return StandardPayloads.create(PayloadType.valueOf(type), 1000.0, 2000.0,
                azMin, azMax, elMin, elMax, rate, sun, startup);
    }

    @Test void 方位四象限和俯仰正负及径向退化() {
        Vector3[] directions = {new Vector3(0,1,0), new Vector3(0,0,1),
                new Vector3(0,-1,0), new Vector3(0,0,-1)};
        for (int i=0;i<4;i++) {
            PayloadConstraintMath.LvlhAngles angles = PayloadConstraintMath.lvlhAngles(observer, velocity, directions[i]);
            assertEquals(i*90.0, angles.azimuthDeg, 1e-12);
            assertEquals(0, angles.elevationDeg, 1e-12);
        }
        assertEquals(90, PayloadConstraintMath.lvlhAngles(observer, velocity, new Vector3(1,0,0)).elevationDeg);
        assertEquals(-90, PayloadConstraintMath.lvlhAngles(observer, velocity, new Vector3(-1,0,0)).elevationDeg);
        assertNull(PayloadConstraintMath.lvlhAngles(observer, new Vector3(1,0,0), directions[0]));
        PayloadConstraint open = constraint("SPACE",null,null,null,null,0,0,null);
        assertTrue(PayloadConstraintMath.insideAttitudeWindow(null,open));
        assertFalse(PayloadConstraintMath.insideAttitudeWindow(null,constraint("GROUND",0.0,90.0,null,null,0,0,null)));
    }

    @Test void 距离闭边界与差分对照及矢量角速度闭边界() {
        PayloadConstraint c = constraint("SPACE",null,null,null,null,44,0,null);
        assertTrue(PayloadConstraintMath.insideRange(1000,c));
        assertTrue(PayloadConstraintMath.insideRange(2000,c));
        assertFalse(PayloadConstraintMath.insideRange(999,c));
        assertFalse(PayloadConstraintMath.insideRange(2001,c));
        // 已退役的差分对照工具仍复现旧口径：90°/2s = 45°/s，首点/无效间隔返回0。
        Vector3 previous = new Vector3(0,1000,0), current = new Vector3(0,0,1000);
        assertEquals(45,PayloadConstraintMath.lineOfSightRate(current,previous,2));
        assertEquals(0,PayloadConstraintMath.lineOfSightRate(current,null,2));
        assertEquals(0,PayloadConstraintMath.lineOfSightRate(current,previous,0));
        // 矢量判定边界：45 > 44 拒绝；不再依赖上一采样与间隔。
        assertFalse(PayloadConstraintMath.insideRate(45,c));
        // A6/T34 边界严格性对齐文档 ω＜L：角速度恰等于上限改为拒绝。
        // 旧断言（A6 前，闭边界 45 ≤ 45 放行）：assertTrue(insideRate(45, L=45))。
        assertFalse(PayloadConstraintMath.insideRate(45,constraint("SPACE",null,null,null,null,45,0,null)));
        // 严格低于上限仍放行（A6 后正例，等号已收紧）。
        assertTrue(PayloadConstraintMath.insideRate(44.999,constraint("SPACE",null,null,null,null,45,0,null)));
        assertFalse(PayloadConstraintMath.insideRate(45,constraint("GROUND",null,null,null,null,0,0,null)));
    }

    @Test void 矢量法角速度手算与哨兵语义() {
        // r=(0,1000,0)、v_rel=(1000,0,0)：|r×v|=1e6，ω=1e6/1e6=1 rad/s=180/π 度/秒，非负模长。
        Vector3 relativePosition = new Vector3(0,1000,0), relativeVelocity = new Vector3(1000,0,0);
        assertEquals(180/Math.PI, PayloadConstraintMath.lineOfSightAngularRateDegPerSec(
                relativePosition, relativeVelocity), 1e-12);
        // 相对速度=目标惯性速度−观测星惯性速度（A1 唯一相对口径）。
        assertEquals(1000, PayloadConstraintMath.relativeVelocity(
                new Vector3(2000,0,0), new Vector3(1000,0,0)).getX(), 0);
        // 速度哨兵：null/NaN/Infinity 不可用，零向量有限可用（由调用方判不可见或零速率）。
        assertFalse(PayloadConstraintMath.hasFiniteVelocity(null));
        assertFalse(PayloadConstraintMath.hasFiniteVelocity(new Vector3(Double.NaN,0,0)));
        assertFalse(PayloadConstraintMath.hasFiniteVelocity(new Vector3(1,Double.POSITIVE_INFINITY,0)));
        assertTrue(PayloadConstraintMath.hasFiniteVelocity(new Vector3(0,0,0)));
    }

    /**
     * V6（A5/T34）方位窗口统一公式全覆盖：普通区间、跨 0° 环绕区间与边界等号
     * （min 处不可见、max 处可见、0 与 360 等价且均可见）。
     * 直测 {@code PayloadConstraintMath.insideAzimuthWindow}（全文唯一公式实现），
     * 绕开 LVLH 几何往返引入的 1e-13 度级浮点噪声，等号语义用精确 double 断言。
     */
    @Test void 方位左开右闭普通区间环绕区间与边界等号() {
        // 普通区间 (30,150]：min 开、max 闭，窗口内外与两侧等号逐一断言。
        PayloadConstraint normal = constraint("SPACE",30.0,150.0,null,null,0,0,null);
        assertFalse(PayloadConstraintMath.insideAzimuthWindow(30.0,normal),"min 处左开不可见");
        assertTrue(PayloadConstraintMath.insideAzimuthWindow(30.0+1e-9,normal));
        assertTrue(PayloadConstraintMath.insideAzimuthWindow(90.0,normal));
        assertTrue(PayloadConstraintMath.insideAzimuthWindow(150.0,normal),"max 处右闭可见");
        assertFalse(PayloadConstraintMath.insideAzimuthWindow(150.0+1e-9,normal));
        assertFalse(PayloadConstraintMath.insideAzimuthWindow(29.999,normal));
        // 环绕区间 (330,30]：跨 0° 分为 (330,360] 与 (0,30] 两段，同一公式一体适用。
        PayloadConstraint wrap = constraint("SPACE",330.0,30.0,null,null,0,0,null);
        assertFalse(PayloadConstraintMath.insideAzimuthWindow(330.0,wrap),"环绕下限处左开不可见");
        assertTrue(PayloadConstraintMath.insideAzimuthWindow(331.0,wrap));
        assertFalse(PayloadConstraintMath.insideAzimuthWindow(329.999,wrap));
        assertTrue(PayloadConstraintMath.insideAzimuthWindow(0.0,wrap),"0≡360 等价可见");
        assertTrue(PayloadConstraintMath.insideAzimuthWindow(360.0,wrap),"360≡0 等价可见");
        assertTrue(PayloadConstraintMath.insideAzimuthWindow(15.0,wrap));
        assertTrue(PayloadConstraintMath.insideAzimuthWindow(30.0,wrap),"环绕上限处右闭可见");
        assertFalse(PayloadConstraintMath.insideAzimuthWindow(30.0+1e-9,wrap));
        assertFalse(PayloadConstraintMath.insideAzimuthWindow(180.0,wrap));
        // 360 归一化为 0（构造期规范化）：360→10 等同于 0→10，0 处不可见、上限 10 处可见。
        PayloadConstraint normalized = constraint("SPACE",360.0,10.0,null,null,0,0,null);
        assertEquals(0.0,normalized.getAzimuthMinDeg(),0);
        assertEquals(10.0,normalized.getAzimuthMaxDeg(),0);
        assertFalse(PayloadConstraintMath.insideAzimuthWindow(0.0,normalized));
        assertTrue(PayloadConstraintMath.insideAzimuthWindow(5.0,normalized));
        assertTrue(PayloadConstraintMath.insideAzimuthWindow(10.0,normalized));
        assertFalse(PayloadConstraintMath.insideAzimuthWindow(10.0+1e-9,normalized));
        // 全链路冒烟：LOS +N（方位 90°，窗口中点、远离端点）经 LVLH 几何与 isVisible 判定可见；
        // 边界等号不走向几何链路（浮点噪声会淹没开闭语义），以公式级直测为准。
        PayloadConstraint midSmoke = constraint("SPACE",30.0,150.0,null,null,Double.MAX_VALUE,0,null);
        Vector3 losMid = new Vector3(0,0,1000);
        assertTrue(PayloadConstraintMath.isVisible(observer,velocity,observer.add(losMid),velocity,
                midSmoke,true,new Vector3(0,1,0),true));
        // min==max 拒绝在构造期强制：直接相等与 360/0 归一化后相等（零宽/全周歧义）都拒绝。
        assertThrows(IllegalArgumentException.class,
                () -> constraint("SPACE",50.0,50.0,null,null,0,0,null));
        assertThrows(IllegalArgumentException.class,
                () -> constraint("SPACE",360.0,0.0,null,null,0,0,null));
        // 俯仰窗口闭区间不变（A5 仅改方位语义）。下限等号用可精确构造的样本：LOS ⊥ R 时
        // losUnit·R = 0.0 精确、asin(0) = 0.0 精确，恰等于下限 0 仍可见（与方位下限开形成对照）；
        // 上限等号经 sin/asin 往返存在 1ulp 噪声无法精确构造，改用远离端点的内部点与越界点界定。
        PayloadConstraint elevation = constraint("SPACE",null,null,0.0,60.0,0,0,null);
        PayloadConstraintMath.LvlhAngles atLower = PayloadConstraintMath.lvlhAngles(observer, velocity,
                new Vector3(0,1000,0));
        assertTrue(PayloadConstraintMath.insideAttitudeWindow(atLower,elevation),"俯仰下限 0 等号闭区间可见");
        PayloadConstraintMath.LvlhAngles interior = PayloadConstraintMath.lvlhAngles(observer, velocity,
                new Vector3(Math.sin(Math.toRadians(30)),0,Math.cos(Math.toRadians(30))));
        assertTrue(PayloadConstraintMath.insideAttitudeWindow(interior,elevation),"俯仰窗口内部可见");
        PayloadConstraintMath.LvlhAngles aboveUpper = PayloadConstraintMath.lvlhAngles(observer, velocity,
                new Vector3(Math.sin(Math.toRadians(60.1)),0,Math.cos(Math.toRadians(60.1))));
        assertFalse(PayloadConstraintMath.insideAttitudeWindow(aboveUpper,elevation),"俯仰超上限不可见");
        PayloadConstraintMath.LvlhAngles belowLower = PayloadConstraintMath.lvlhAngles(observer, velocity,
                new Vector3(Math.sin(Math.toRadians(-1)),0,Math.cos(Math.toRadians(-1))));
        assertFalse(PayloadConstraintMath.insideAttitudeWindow(belowLower,elevation),"俯仰低于下限不可见");
    }

    @Test void 太阳严格边界关闭和两种光照政策及启动元数据() {
        // 太阳夹角构造：LOS +Y 与太阳 +Z 夹角 90°（不涉及方位窗口）。
        Vector3 los = new Vector3(0,1000,0), sun = new Vector3(0,0,1);
        // A6/T34 边界严格性对齐文档 θ＞G：视线与太阳夹角恰等于半角（90° vs 90°）改为拒绝。
        // 旧断言（A6 前，θ < G 才拒绝）：assertTrue(outsideSunAvoidance(..., 半角 90, ...))。
        assertFalse(PayloadConstraintMath.outsideSunAvoidance(los,sun,constraint("SPACE",null,null,null,null,0,90,null),true));
        // 严格大于半角仍放行（A6 后正例：夹角 90° > 半角 89.5°，等号已收紧）。
        assertTrue(PayloadConstraintMath.outsideSunAvoidance(los,sun,constraint("SPACE",null,null,null,null,0,89.5,null),true));
        PayloadConstraint reject = constraint("SPACE",null,null,null,null,0,91,null);
        assertFalse(PayloadConstraintMath.outsideSunAvoidance(los,sun,reject,true));
        assertTrue(PayloadConstraintMath.outsideSunAvoidance(los,sun,reject,false));
        assertTrue(PayloadConstraintMath.outsideSunAvoidance(los,los,constraint("SPACE",null,null,null,null,0,0,null),true));
        // 姿态窗口构造：LOS +N（方位 90，恰为 (0,90] 上限——右闭可见）；
        // 旧用例的 LOS +Y 方位为 0 恰等于下限，A5 左开后不可见，已不满足“仅由几何/太阳决定”的前提。
        Vector3 windowLos = new Vector3(0,0,1000);
        for (Double startup : new Double[]{null,-1.0,0.0,1.0,1000.0}) {
            // A6/T34 前本循环 rate=0（GROUND 真零上限）依赖旧闭边界 0 ≤ 0 放行 ω=0 同速样本；
            // 严格化后 ω ≥ L 即拒绝、零上限恒不可见，故改用正上限 1 度/秒表达“速率不参与本用例”。
            PayloadConstraint c = constraint("GROUND",0.0,90.0,-91.0,0.0,1,0,startup);
            // 矢量法 isVisible（A1/T33）：目标与观测星同速（相对速度零、角速度零）时仅由几何/太阳决定。
            assertTrue(PayloadConstraintMath.isVisible(observer,velocity,observer.add(windowLos),velocity,c,true,sun,true));
            assertFalse(PayloadConstraintMath.isVisible(observer,velocity,observer.add(windowLos.scale(-1)),velocity,c,true,sun,true));
            assertFalse(PayloadConstraintMath.isVisible(observer,velocity,observer.add(windowLos),velocity,c,false,sun,true));
            // 目标速度缺失直接判不可见（速度哨兵规则），不做除零放行。
            assertFalse(PayloadConstraintMath.isVisible(observer,velocity,observer.add(windowLos),null,c,true,sun,true));
        }
        // A6/T34 严格性的独立断言：GROUND 0 是真实零上限，ω=0 同速样本也因 ω ≥ L 被拒绝；
        // 旧断言（A6 前）：isVisible(..., rate=0, ...) 为 true（0 ≤ 0 放行）。
        PayloadConstraint zeroRate = constraint("GROUND",0.0,90.0,-91.0,0.0,0,0,null);
        assertFalse(PayloadConstraintMath.isVisible(observer,velocity,observer.add(windowLos),velocity,zeroRate,true,sun,true));
    }
}
