package com.runisys.orbit.spacevisibility.domain.payload;

import com.runisys.orbit.spacevisibility.domain.space.illumination.IlluminationState;
import com.runisys.orbit.spacevisibility.domain.space.illumination.SolarGeometry;
import com.runisys.orbit.spacevisibility.domain.space.visibility.PayloadVisibilityEvaluator;
import com.runisys.orbit.spacevisibility.domain.space.visibility.VisibilitySample;

import com.runisys.orbit.spacevisibility.domain.geometry.Vector3;
import com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator;
import org.junit.jupiter.api.Test;
import java.lang.reflect.Method;
import java.time.Instant;
import static org.junit.jupiter.api.Assertions.*;

/** 两个原物理上下文各自构造背日侧短LOS：不跨参考系比较或伪造共同太阳。 */
class StandardPayloadSolarContextTest {
    private PayloadConstraint constraint(double sun) {
        return StandardPayloads.create(PayloadType.SPACE,0.0,0.0,null,null,null,null,0.0,sun,null);
    }
    @Test void 空间本影豁免且弹道本影亦豁免太阳回避() throws Exception {
        Instant instant=Instant.parse("2026-07-01T10:00:00Z");
        Vector3 spaceSun=SolarGeometry.sunDirectionTeme(instant);
        Vector3 observer=spaceSun.scale(-7000000);
        Vector3 target=observer.add(spaceSun.scale(1000));
        Vector3 velocity=spaceSun.cross(new Vector3(0,0,1)).scale(7500);
        // A1/T33 矢量法：目标与观测星同速，相对速度零、视线角速度零，速率条件不参与本用例。
        VisibilitySample space=PayloadVisibilityEvaluator.evaluate(observer,velocity,target,velocity,constraint(10),instant);
        assertEquals(IlluminationState.UMBRA,space.getObserverIllumination());
        assertTrue(space.isGeometryVisible());

        // 反射读取弹道太阳入口（T31 起为 DE405/EME2000 方向），仅用于构造几何，不计算期望；同向夹角必为0。
        double time=OrbitCalculator.utcToJ2000Sec("2026/07/01 10:00:00.000");
        Method sunMethod=Class.forName("com.runisys.orbit.spacevisibility.domain.ballistic.visibility.BallisticVisibilityGeometry").getDeclaredMethod("sunDirectionEci",double.class);
        sunMethod.setAccessible(true);
        OrbitCalculator.Vector3 sun=(OrbitCalculator.Vector3)sunMethod.invoke(null,time);
        OrbitCalculator.Vector3 sat=sun.scale(-7000000), end=sat.add(sun.scale(1000));
        Vector3 v=new Vector3(sun.y,-sun.x,0).scale(7500);
        // A2 起（T32）：弹道口径同样按观测星本影豁免太阳回避——观测星位于 DE405/EME2000 背日侧
        // 本影（朝阳射线被 WGS84 椭球遮挡），视线虽在太阳回避锥内也不再拒绝；T32 前此处恒拒绝。
        // A1/T33 矢量法：目标速度与观测星相同（相对速度零），速率条件不参与本用例。
        assertTrue(OrbitCalculator.isStandardTargetObservable(sat,v,end,v,constraint(0),time));
        assertTrue(OrbitCalculator.isStandardTargetObservable(sat,v,end,v,constraint(10),time));
    }
}
