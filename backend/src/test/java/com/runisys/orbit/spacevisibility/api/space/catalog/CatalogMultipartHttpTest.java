package com.runisys.orbit.spacevisibility.api.space.catalog;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.JsonNode;
import java.nio.file.*;
import java.util.UUID;
import org.junit.jupiter.api.*;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.http.*;
import org.springframework.test.context.*;
import org.springframework.util.*;

/** 随机端口真实Servlet验证匹配Controller前的multipart异常，沿用全局唯一multipart配置。 */
@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
            "space.catalog.import.enabled=true",
            "space.catalog.demo-allow-anonymous-write=true",
            "ballistic.files.max-bytes=16",
            "space.visibility.runtime.tomcat-protocol=org.apache.coyote.http11.Http11Nio2Protocol"
        })
@ActiveProfiles("demo")
class CatalogMultipartHttpTest {
    @TempDir static Path root;

    @DynamicPropertySource
    static void isolated(DynamicPropertyRegistry p) {
        String db =
                "jdbc:h2:mem:c06_multipart_" + UUID.randomUUID() + ";MODE=MySQL;DB_CLOSE_DELAY=-1";
        p.add("spring.datasource.url", () -> db);
        p.add("spring.datasource.driver-class-name", () -> "org.h2.Driver");
        p.add("spring.datasource.username", () -> "sa");
        p.add("spring.datasource.password", () -> "");
        p.add("ballistic.files.root", () -> root.resolve("ballistic").toString());
        p.add("space.catalog.import.storage-root", () -> root.resolve("catalog").toString());
    }

    @Autowired TestRestTemplate http;

    @Test
    void actualContainerLimitAndMalformedMultipartUseNewSafeError() {
        MultiValueMap<String, Object> body = new LinkedMultiValueMap<>();
        body.add(
                "file",
                new ByteArrayResource(new byte[17]) {
                    @Override
                    public String getFilename() {
                        return "a.csv";
                    }
                });
        body.add("catalogType", "STATION");
        body.add("format", "CSV");
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.MULTIPART_FORM_DATA);
        ResponseEntity<JsonNode> response =
                http.postForEntity(
                        CatalogController.BASE + "/imports",
                        new HttpEntity<>(body, headers),
                        JsonNode.class);
        assertThat(response.getStatusCodeValue()).isEqualTo(413);
        assertThat(response.getBody().path("code").asText()).isEqualTo("FILE_TOO_LARGE");
        assertThat(response.getBody().path("requestId").asText()).isNotBlank();
        response =
                http.postForEntity(
                        CatalogController.BASE + "/imports",
                        new HttpEntity<>("malformed", headers),
                        JsonNode.class);
        assertThat(response.getStatusCodeValue()).isEqualTo(400);
        assertThat(response.getBody().path("requestId").asText()).isNotBlank();
    }
}
