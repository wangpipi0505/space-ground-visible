package com.runisys.orbit.spacevisibility.application.space;

import com.runisys.orbit.spacevisibility.domain.ballistic.visibility.OrbitCalculator;
import org.junit.jupiter.api.Test;

import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * 2.5 单时刻验证服务的时间换算同源用例（B1/T36）：
 * {@code VisibilityCheckService.legacyJ2000Sec(Instant)} 必须与弹道域字符串解析
 * {@code OrbitCalculator.utcToJ2000Sec} 对同一 UTC 日历时刻产生同一 J2000 绝对秒，
 * 保证导弹目标的发射时间/仿真时刻与轨迹文件 tSec 处于同一双精度时间轴。
 */
class VisibilityCheckServiceLegacyTimeTest {

    /** 整秒、毫秒、亚毫秒样本：与字符串解析逐位一致（同一条 utcPartsToJ2000Sec 算术）。 */
    @Test
    void instant转旧J2000秒与弹道字符串解析逐位一致() {
        assertSameJ2000Sec("2026-07-01T07:57:00Z", "2026/07/01 07:57:00");
        assertSameJ2000Sec("2026-07-01T07:58:37.100Z", "2026/07/01 07:58:37.100");
        assertSameJ2000Sec("2000-01-01T12:00:00Z", "2000/01/01 12:00:00");
        assertSameJ2000Sec("2026-12-31T23:59:59.999Z", "2026/12/31 23:59:59.999");
        assertSameJ2000Sec("2026-02-28T00:00:00.000500Z", "2026/02/28 00:00:00.0005");
    }

    private static void assertSameJ2000Sec(String isoUtc, String legacyUtc) {
        Instant instant = Instant.parse(isoUtc);
        double fromInstant = VisibilityCheckService.legacyJ2000Sec(instant);
        double fromString = OrbitCalculator.utcToJ2000Sec(legacyUtc);
        assertEquals(fromString, fromInstant, 0.0, isoUtc + " vs " + legacyUtc);
    }
}
