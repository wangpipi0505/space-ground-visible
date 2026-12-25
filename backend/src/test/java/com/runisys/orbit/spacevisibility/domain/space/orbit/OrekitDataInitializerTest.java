package com.runisys.orbit.spacevisibility.domain.space.orbit;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * T31（2026-12-25）太阳方向统一口径的缺失场景验收：DE405 数据缺失必须快速失败，
 * 不做解析式或 DE440 降级。{@link OrekitDataInitializer#requireDe405In(File)} 为纯查找
 * 入口，测试可在任意临时目录上运行而不污染生产静态缓存。
 */
class OrekitDataInitializerTest {

    @Test
    void nullDataDirectoryFailsFast() {
        assertThatThrownBy(() -> OrekitDataInitializer.requireDe405In(null))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("未找到 Orekit 数据目录");
    }

    @Test
    void directoryWithoutDe405FileFailsFast() throws IOException {
        File emptyDir = Files.createTempDirectory("orekit-de405-missing").toFile();
        emptyDir.deleteOnExit();
        assertThatThrownBy(() -> OrekitDataInitializer.requireDe405In(emptyDir))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("未找到 JPL DE405 原生 .405 星历")
                .hasMessageContaining(emptyDir.getAbsolutePath());
    }

    @Test
    void matchedDe405FileNameReturnsMetadataWithoutStaticPollution() throws IOException {
        File dir = Files.createTempDirectory("orekit-de405-dummy").toFile();
        dir.deleteOnExit();
        File dummy = new File(dir, "unxp2001.405");
        assertThat(dummy.createNewFile()).isTrue();
        // 纯查找入口命中文件名模式即返回元数据；不触发星历装载，也不写入生产静态缓存
        OrekitDataInitializer.De405Metadata metadata = OrekitDataInitializer.requireDe405In(dir);
        assertThat(metadata.getFileName()).isEqualTo("unxp2001.405");
        assertThat(metadata.getSizeBytes()).isEqualTo(0L);
        assertThat(metadata.getSha256()).hasSize(64);
    }

    @Test
    void nonMatchingFilesAreIgnored() throws IOException {
        File dir = Files.createTempDirectory("orekit-de405-nonmatch").toFile();
        dir.deleteOnExit();
        // DE440 命名与 SPICE bsp 均不得替代 DE405（WinTool 确认口径）
        assertThat(new File(dir, "unxp2001.440").createNewFile()).isTrue();
        assertThat(new File(dir, "de405.bsp").createNewFile()).isTrue();
        assertThatThrownBy(() -> OrekitDataInitializer.requireDe405In(dir))
                .isInstanceOf(IllegalStateException.class)
                .hasMessageContaining("未找到 JPL DE405 原生 .405 星历");
    }
}
