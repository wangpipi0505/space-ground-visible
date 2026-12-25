package com.runisys.orbit.spacevisibility.api.ballistic;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.runisys.orbit.spacevisibility.application.space.PayloadConstraintFactory;
import com.runisys.orbit.spacevisibility.domain.payload.PayloadConstraint;
import org.junit.jupiter.api.Test;
import java.util.Map;
import static org.junit.jupiter.api.Assertions.*;

/** 新弹道输入和空间保存共用协议的边界测试；期望取自冻结字段约定，不生成数值黄金。 */
class StandardPayloadValidationTest {
    private VisibilityRequest.PayloadDef valid(String type) {
        VisibilityRequest.PayloadDef p = new VisibilityRequest.PayloadDef();
        p.setPayloadType(type); p.setMinDistanceKm(1.0); p.setMaxDistanceKm(2.0);
        p.setAngleRateDegPerSec(0.0); p.setSunAvoidHalfAngleDeg(0.0);
        return p;
    }

    @Test void 两侧共用单位哨兵与完整原值回显() {
        PayloadConstraintFactory factory = new PayloadConstraintFactory(new ObjectMapper());
        for (String type : new String[]{"SPACE","GROUND"}) {
            for (double rate : new double[]{0,1,180}) {
                for (Double startup : new Double[]{null,-1.0,0.0,1.0}) {
                    VisibilityRequest.PayloadDef p = valid(type);
                    p.setAngleRateDegPerSec(rate); p.setStartupAngleRateDegPerSec(startup);
                    p.setElevationMinDeg(type.equals("SPACE")?-90.0:-91.0); p.setElevationMaxDeg(90.0);
                    // A5/T34 前 azimuth [0,360] 合法表达全向窗口；定稿后归一化 [0,0] 属零宽歧义拒绝，
                    // 本用例只借方位窗口配置校验哨兵回显，故改用普通区间 (10,350]。
                    p.setAzimuthMinDeg(10.0); p.setAzimuthMaxDeg(350.0);
                    PayloadConstraint actual = p.toStandardConstraint();
                    String saved = type.equals("SPACE")
                            ? factory.createSpacePayloadJson(1000.0,2000.0,10.0,350.0,-90.0,90.0,rate,0.0,startup)
                            : factory.createGroundPayloadJson(1000.0,2000.0,10.0,350.0,-91.0,90.0,rate,0.0,startup);
                    PayloadConstraint space = factory.parse(saved);
                    assertEquals(1000,actual.getMinDetectRangeM()); assertEquals(2000,actual.getMaxDetectRangeM());
                    assertEquals(space.getAngleRateDegPerSec(),actual.getAngleRateDegPerSec());
                    assertEquals(space.getStartupAngleRateDegPerSec(),actual.getStartupAngleRateDegPerSec());
                    Map<String,Object> echo=p.standardConfiguration();
                    assertEquals(12,echo.size()); assertEquals(rate,echo.get("angleRateDegPerSec"));
                    assertEquals(startup,echo.get("startupAngleRateDegPerSec"));
                    assertEquals(type,echo.get("payloadType"));
                }
            }
        }
        VisibilityRequest.PayloadDef p=valid(" space "); p.setAngleRateDegPerSec(-1.0);
        assertEquals(Double.MAX_VALUE,p.toStandardConstraint().getAngleRateDegPerSec());
        assertEquals(-1.0,p.standardConfiguration().get("angleRateDegPerSec"));
        p.setMaxDistanceKm(0.0); assertEquals(0,p.toStandardConstraint().getMaxDetectRangeM());
    }

    @Test void 必填有限数和转换溢出均拒绝() {
        for (Double value : new Double[]{null,Double.NaN,Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY}) {
            VisibilityRequest.PayloadDef p=valid("SPACE"); p.setMinDistanceKm(value);
            assertThrows(IllegalArgumentException.class,p::toStandardConstraint);
            p=valid("SPACE"); p.setMaxDistanceKm(value); assertThrows(IllegalArgumentException.class,p::toStandardConstraint);
            p=valid("SPACE"); p.setAngleRateDegPerSec(value); assertThrows(IllegalArgumentException.class,p::toStandardConstraint);
            p=valid("SPACE"); p.setSunAvoidHalfAngleDeg(value); assertThrows(IllegalArgumentException.class,p::toStandardConstraint);
        }
        VisibilityRequest.PayloadDef p=valid("SPACE"); p.setMaxDistanceKm(Double.MAX_VALUE);
        assertThrows(IllegalArgumentException.class,p::toStandardConstraint);
    }

    @Test void 非法距离窗口太阳速率与元数据表() {
        for (double value : new double[]{-1,1,0.5}) {
            VisibilityRequest.PayloadDef p=valid("SPACE");p.setMaxDistanceKm(value);
            assertThrows(IllegalArgumentException.class,p::toStandardConstraint);
        }
        VisibilityRequest.PayloadDef p=valid("SPACE");p.setMinDistanceKm(-1.0);
        assertThrows(IllegalArgumentException.class,p::toStandardConstraint);
        for (Double[] pair : new Double[][]{{0.0,null},{null,360.0},{Double.NaN,360.0},
                {0.0,Double.POSITIVE_INFINITY},{-1.0,1.0},{1.0,1.0},{0.0,361.0}}) {
            p=valid("SPACE");p.setAzimuthMinDeg(pair[0]);p.setAzimuthMaxDeg(pair[1]);
            assertThrows(IllegalArgumentException.class,p::toStandardConstraint);
        }
        // A5/T34 校验放宽：{10.0,9.0}（下限大于上限）旧按“范围无效”拒绝，现表示跨 0° 环绕窗口合法。
        // 拒绝表保留 min==max（{1.0,1.0}，归一化后零宽歧义）与越界（{0.0,361.0}）两类方位非法项。
        p=valid("SPACE");p.setAzimuthMinDeg(330.0);p.setAzimuthMaxDeg(30.0);
        PayloadConstraint wrapAround=p.toStandardConstraint();
        assertEquals(330.0,wrapAround.getAzimuthMinDeg());
        assertEquals(30.0,wrapAround.getAzimuthMaxDeg());
        // 360 归一化为 0（A5 实现规范化）：360→10 等同于 0→10。
        p=valid("SPACE");p.setAzimuthMinDeg(360.0);p.setAzimuthMaxDeg(10.0);
        PayloadConstraint normalized=p.toStandardConstraint();
        assertEquals(0.0,normalized.getAzimuthMinDeg());
        assertEquals(10.0,normalized.getAzimuthMaxDeg());
        // 归一化后 min==max 同样拒绝：{360.0,0.0} 与 {0.0,360.0} 都表达零宽/全周歧义，全周只能双 null。
        p=valid("SPACE");p.setAzimuthMinDeg(360.0);p.setAzimuthMaxDeg(0.0);
        assertThrows(IllegalArgumentException.class,p::toStandardConstraint);
        for (Double[] pair : new Double[][]{{0.0,null},{null,90.0},{Double.NaN,90.0},
                {-90.0,Double.POSITIVE_INFINITY},{-91.0,90.0},{1.0,1.0},{10.0,9.0},{0.0,91.0}}) {
            p=valid("SPACE");p.setElevationMinDeg(pair[0]);p.setElevationMaxDeg(pair[1]);
            assertThrows(IllegalArgumentException.class,p::toStandardConstraint);
        }
        p=valid("GROUND");p.setElevationMinDeg(-91.1);p.setElevationMaxDeg(0.0);
        assertThrows(IllegalArgumentException.class,p::toStandardConstraint);
        p=valid("GROUND");p.setAngleRateDegPerSec(-1.0);assertThrows(IllegalArgumentException.class,p::toStandardConstraint);
        p=valid("SPACE");p.setAngleRateDegPerSec(-2.0);assertThrows(IllegalArgumentException.class,p::toStandardConstraint);
        for (double value : new double[]{-1,181}) {
            p=valid("SPACE");p.setSunAvoidHalfAngleDeg(value);assertThrows(IllegalArgumentException.class,p::toStandardConstraint);
        }
        for (double value : new double[]{-2,Double.NaN,Double.POSITIVE_INFINITY,Double.NEGATIVE_INFINITY}) {
            p=valid("SPACE");p.setStartupAngleRateDegPerSec(value);assertThrows(IllegalArgumentException.class,p::toStandardConstraint);
        }
    }
}
