package com.runisys.orbit.spacevisibility.api.space.catalog;

import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.DecimalNode;
import com.runisys.orbit.spacevisibility.application.space.catalog.*;
import com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;
import java.io.*;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** C08实际负指数raw放大回归：OOM候选只在独立128MiB子进程，主测试/预览服务不承受该输入。 */
class CatalogNumericResourceTest {
    @TempDir Path temp;

    private ParsedFile parse(String value, FileFormat format) {
        return new CatalogFileParser(new ObjectMapper())
                .parse(
                        new ByteArrayInputStream(value.getBytes(StandardCharsets.UTF_8)),
                        "c08." + format.name().toLowerCase(),
                        CatalogType.TARGET,
                        format,
                        ImportMode.UPSERT,
                        null);
    }

    private String json(String value) {
        return "{\"schemaVersion\":\"1.0\",\"catalogType\":\"TARGET\",\"items\":[{\"catalogKey\":\"C08-NUMERIC\",\"weightKg\":"
                + value
                + "}]}";
    }

    @Test
    void jsonNumberTokensRejectHugePositiveAndNegativeExponentsBeforeRawTrees() {
        for (String value : new String[] {"1e1000000000", "1e-1000000000"})
            assertThatThrownBy(() -> parse(json(value), FileFormat.JSON))
                    .isInstanceOf(CatalogException.class)
                    .extracting(e -> ((CatalogException) e).getCode())
                    .isEqualTo("NUMBER_LIMIT");
    }

    @Test
    void httpPatchNumbersUseTheSameResourceBoundary() {
        for (String value : new String[] {"1e1000000000", "1e-1000000000"})
            assertThatThrownBy(
                            () ->
                                    CatalogJson.body(
                                            "{\"patch\":{\"weightKg\":" + value + "}}", "patch"))
                    .isInstanceOf(CatalogException.class)
                    .extracting(e -> ((CatalogException) e).getCode())
                    .isEqualTo("NUMBER_LIMIT");
    }

    @Test
    void normalScientificNumbersRemainExactAndTextCsvExtremesRemainRowErrors() {
        assertThat(
                        parse(json("1e3"), FileFormat.JSON)
                                .getRows()
                                .get(0)
                                .getNormalized()
                                .get("weightKg")
                                .decimalValue())
                .isEqualByComparingTo("1000");
        assertThat(
                        parse(json("1e-3"), FileFormat.JSON)
                                .getRows()
                                .get(0)
                                .getNormalized()
                                .get("weightKg")
                                .decimalValue())
                .isEqualByComparingTo("0.001");
        for (String value : new String[] {"1e1000000000", "1e-1000000000"}) {
            assertThat(
                            parse(json("\"" + value + "\""), FileFormat.JSON)
                                    .getRows()
                                    .get(0)
                                    .getIssues())
                    .anyMatch(i -> i.getCode().equals("INVALID_NUMBER"));
            assertThat(
                            parse(
                                            "catalogKey,weightKg\nC08-NUMERIC," + value + "\n",
                                            FileFormat.CSV)
                                    .getRows()
                                    .get(0)
                                    .getIssues())
                    .anyMatch(i -> i.getCode().equals("INVALID_NUMBER"));
        }
    }

    @Test
    void historicalRawOutputRejectsHugeScaleInAnIsolatedSmallHeap() throws Exception {
        Path output = temp.resolve("isolated-number.txt");
        String cp =
                System.getProperty(
                        "surefire.test.class.path", System.getProperty("java.class.path"));
        Process child =
                new ProcessBuilder(
                                Paths.get(System.getProperty("java.home"), "bin", "java")
                                        .toString(),
                                "-Xmx128m",
                                "-cp",
                                cp,
                                getClass().getName(),
                                "probe")
                        .redirectErrorStream(true)
                        .redirectOutput(output.toFile())
                        .start();
        boolean finished = child.waitFor(10, TimeUnit.SECONDS);
        if (!finished) child.destroyForcibly();
        assertThat(finished).isTrue();
        assertThat(child.exitValue())
                .as(new String(Files.readAllBytes(output), StandardCharsets.UTF_8))
                .isZero();
    }
    /** 子进程入口仅验证历史raw防线；退出23明确代表真实OOM，不伪装为正常校验错误。 */
    public static void main(String[] args) {
        try {
            CatalogJson.exact(DecimalNode.valueOf(new BigDecimal("1e-1000000000")));
            System.out.println("UNEXPECTED_NO_REJECTION");
            System.exit(2);
        } catch (CatalogException e) {
            System.out.println("EXPLICIT_RESOURCE_REJECTION " + e.getCode());
            System.exit("NUMBER_LIMIT".equals(e.getCode()) ? 0 : 3);
        } catch (OutOfMemoryError e) {
            System.out.println("ISOLATED_OOM");
            System.exit(23);
        }
    }
}
