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
        // 矢量判定闭边界（A1/T33）：45 ≤ 45 放行、45 > 44 拒绝；不再依赖上一采样与间隔。
        assertFalse(PayloadConstraintMath.insideRate(45,c));
        assertTrue(PayloadConstraintMath.insideRate(45,constraint("SPACE",null,null,null,null,45,0,null)));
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

    @Test void 太阳严格边界关闭和两种光照政策及启动元数据() {
        Vector3 los = new Vector3(0,1000,0), sun = new Vector3(0,0,1);
        assertTrue(PayloadConstraintMath.outsideSunAvoidance(los,sun,constraint("SPACE",null,null,null,null,0,90,null),true));
        PayloadConstraint reject = constraint("SPACE",null,null,null,null,0,91,null);
        assertFalse(PayloadConstraintMath.outsideSunAvoidance(los,sun,reject,true));
        assertTrue(PayloadConstraintMath.outsideSunAvoidance(los,sun,reject,false));
        assertTrue(PayloadConstraintMath.outsideSunAvoidance(los,los,constraint("SPACE",null,null,null,null,0,0,null),true));
        for (Double startup : new Double[]{null,-1.0,0.0,1.0,1000.0}) {
            PayloadConstraint c = constraint("GROUND",0.0,90.0,-91.0,0.0,0,0,startup);
            // 矢量法 isVisible（A1/T33）：目标与观测星同速（相对速度零、角速度零）时仅由几何/太阳决定。
            assertTrue(PayloadConstraintMath.isVisible(observer,velocity,observer.add(los),velocity,c,true,sun,true));
            assertFalse(PayloadConstraintMath.isVisible(observer,velocity,observer.add(los.scale(-1)),velocity,c,true,sun,true));
            assertFalse(PayloadConstraintMath.isVisible(observer,velocity,observer.add(los),velocity,c,false,sun,true));
            // 目标速度缺失直接判不可见（速度哨兵规则），不做除零放行。
            assertFalse(PayloadConstraintMath.isVisible(observer,velocity,observer.add(los),null,c,true,sun,true));
        }
    }
}
