package com.runisys.orbit.spacevisibility.api.space.catalog;

import static org.assertj.core.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

import com.runisys.orbit.spacevisibility.application.space.catalog.*;
import com.runisys.orbit.spacevisibility.infrastructure.space.catalog.CatalogFileStorage;
import java.nio.file.*;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.test.context.*;
import org.springframework.test.web.servlet.MockMvc;

/** 关闭模式从真实Spring启动开始就没有目录存储/线程；能力查询及拒绝上传均无新增资源。 */
@SpringBootTest(
        properties = {
            "space.catalog.import.enabled=false",
            "space.catalog.demo-allow-anonymous-write=true"
        })
@ActiveProfiles("demo")
@AutoConfigureMockMvc
class CatalogDisabledHttpTest {
    @TempDir static Path root;

    @DynamicPropertySource
    static void isolated(DynamicPropertyRegistry p) {
        String db =
                "jdbc:h2:mem:c06_disabled_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
        p.add("spring.datasource.url", () -> db);
        p.add("spring.datasource.driver-class-name", () -> "org.h2.Driver");
        p.add("spring.datasource.username", () -> "sa");
        p.add("spring.datasource.password", () -> "");
        p.add("ballistic.files.root", () -> root.resolve("ballistic").toString());
        p.add("space.catalog.import.storage-root", () -> root.resolve("catalog").toString());
    }

    @Autowired ApplicationContext context;
    @Autowired MockMvc http;

    @Test
    void disabledRoutesAndCapabilityNeverCreateCatalogResources() throws Exception {
        assertThat(context.getBeansOfType(CatalogImportService.class)).isEmpty();
        assertThat(context.getBeansOfType(CatalogFileStorage.class)).isEmpty();
        assertThat(context.containsBean("catalogImportExecutor")).isFalse();
        for (int i = 0; i < 2; i++) {
            http.perform(get(CatalogController.BASE + "/capabilities"))
                    .andExpect(status().isOk())
                    .andExpect(jsonPath("$.enabled").value(false))
                    .andExpect(jsonPath("$.readAllowed").value(false))
                    .andExpect(jsonPath("$.writeAllowed").value(false))
                    .andExpect(jsonPath("$.legacyPayloadWriteAllowed").value(true));
            http.perform(post(CatalogController.BASE + "/imports"))
                    .andExpect(status().isNotFound());
            http.perform(get(CatalogController.BASE + "/items/stations"))
                    .andExpect(status().isNotFound());
        }
        assertThat(Files.exists(root.resolve("catalog"))).isFalse();
    }
}
