package com.runisys.orbit.spacevisibility.application.space.catalog;

import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;
import static org.assertj.core.api.Assertions.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

/** C08 真实浏览器保留段与有限未知字段探针的回归：拒绝不可往返键并限制诊断对象放大。 */
class CatalogResourceBoundaryTest {
    private final CatalogFileParser parser = new CatalogFileParser(new ObjectMapper());

    /** 合法窄表头不能给数据行放宽列预算；公式/错误及稀疏远列均须在诊断构造前文件级拒绝。 */
    @org.junit.jupiter.params.ParameterizedTest
    @org.junit.jupiter.params.provider.ValueSource(
            strings = {"values", "formula", "error", "sparse"})
    void xlsxDataRowsRejectOutOfBudgetColumnsBeforeDiagnostics(String kind) throws Exception {
        try (org.apache.poi.xssf.usermodel.XSSFWorkbook book =
                new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
            org.apache.poi.ss.usermodel.Sheet sheet = book.createSheet();
            sheet.createRow(0).createCell(0).setCellValue("catalogKey");
            org.apache.poi.ss.usermodel.Row row = sheet.createRow(1);
            row.createCell(0).setCellValue("C08-data-columns");
            if (!"sparse".equals(kind))
                for (int i = 1; i < 64; i++) row.createCell(i).setCellValue("x");
            org.apache.poi.ss.usermodel.Cell last =
                    row.createCell("sparse".equals(kind) ? 16383 : 64);
            if ("formula".equals(kind)) last.setCellFormula("1+1");
            else if ("error".equals(kind))
                last.setCellErrorValue(org.apache.poi.ss.usermodel.FormulaError.DIV0.getCode());
            else last.setCellValue("x");
            java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
            book.write(out);
            assertThatThrownBy(
                            () ->
                                    parser.parse(
                                            new ByteArrayInputStream(out.toByteArray()),
                                            "c08.xlsx",
                                            CatalogType.STATION,
                                            FileFormat.EXCEL,
                                            ImportMode.UPSERT,
                                            null))
                    .isInstanceOf(CatalogException.class)
                    .extracting(e -> ((CatalogException) e).getCode())
                    .isEqualTo("FIELD_LIMIT");
        }
    }

    private ParsedFile parse(String text, FileFormat format) {
        return parser.parse(
                new ByteArrayInputStream(text.getBytes(StandardCharsets.UTF_8)),
                "c08." + format.name().toLowerCase(),
                CatalogType.STATION,
                format,
                ImportMode.UPSERT,
                null);
    }

    @Test
    void reservedUrlSegmentsCannotBecomeStableKeys() {
        for (String key : new String[] {".", ".."}) {
            ParsedFile file = parse("catalogKey\n" + key + "\n", FileFormat.CSV);
            assertThat(file.getRows().get(0).getIssues())
                    .anyMatch(i -> i.getCode().equals("INVALID_KEY"));
        }
        assertThat(
                        parse("catalogKey\nC08.valid:1-2_3\n", FileFormat.CSV)
                                .getRows()
                                .get(0)
                                .getIssues())
                .isEmpty();
    }

    @Test
    void excessiveCsvColumnsFailBeforeBuildingRowsOrDiagnostics() {
        StringBuilder csv = new StringBuilder("catalogKey");
        for (int i = 0; i < 64; i++) csv.append(",future").append(i);
        csv.append("\nC08-many");
        for (int i = 0; i < 64; i++) csv.append(",x");
        assertThatThrownBy(() -> parse(csv.toString(), FileFormat.CSV))
                .isInstanceOf(CatalogException.class)
                .extracting(e -> ((CatalogException) e).getCode())
                .isEqualTo("FIELD_LIMIT");
    }

    @Test
    void unknownJsonFieldsHaveAWholeFileDiagnosticBudget() {
        StringBuilder json =
                new StringBuilder(
                        "{\"schemaVersion\":\"1.0\",\"catalogType\":\"STATION\",\"items\":[");
        for (int row = 0; row < 1001; row++) {
            if (row > 0) json.append(',');
            json.append("{\"catalogKey\":\"C08-").append(row).append('"');
            for (int col = 0; col < 20; col++)
                json.append(",\"future").append(col).append("\":null");
            json.append('}');
        }
        json.append("]}");
        assertThatThrownBy(() -> parse(json.toString(), FileFormat.JSON))
                .isInstanceOf(CatalogException.class)
                .extracting(e -> ((CatalogException) e).getCode())
                .isEqualTo("ISSUE_LIMIT");
    }

    /** 一个长未知表头会在每行raw/诊断重复保存，必须先于行构造拒绝；JSON名称沿用相同边界。 */
    @Test
    void csvAndJsonFieldNamesCannotAmplifyEveryRow() {
        String name = String.join("", java.util.Collections.nCopies(129, "x"));
        assertThatThrownBy(() -> parse("catalogKey," + name + "\nC08-long,x\n", FileFormat.CSV))
                .isInstanceOf(CatalogException.class)
                .extracting(e -> ((CatalogException) e).getCode())
                .isEqualTo("FIELD_NAME_LIMIT");
        assertThatThrownBy(
                        () ->
                                parse(
                                        "{\"schemaVersion\":\"1.0\",\"catalogType\":\"STATION\",\"items\":[{\"catalogKey\":\"C08-long\",\""
                                                + name
                                                + "\":null}]}",
                                        FileFormat.JSON))
                .isInstanceOf(CatalogException.class)
                .extracting(e -> ((CatalogException) e).getCode())
                .isEqualTo("FIELD_NAME_LIMIT");
    }

    /** Excel共用表头守卫，真实OOXML不能绕过列数/字段名限额。 */
    @Test
    void xlsxHeadersUseTheSameFieldBounds() throws Exception {
        for (boolean longName : new boolean[] {false, true}) {
            try (org.apache.poi.xssf.usermodel.XSSFWorkbook book =
                    new org.apache.poi.xssf.usermodel.XSSFWorkbook()) {
                org.apache.poi.ss.usermodel.Row h = book.createSheet().createRow(0);
                h.createCell(0).setCellValue("catalogKey");
                int count = longName ? 2 : 65;
                for (int i = 1; i < count; i++)
                    h.createCell(i)
                            .setCellValue(
                                    longName
                                            ? String.join(
                                                    "", java.util.Collections.nCopies(129, "x"))
                                            : "future" + i);
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                book.write(out);
                assertThatThrownBy(
                                () ->
                                        parser.parse(
                                                new ByteArrayInputStream(out.toByteArray()),
                                                "c08.xlsx",
                                                CatalogType.STATION,
                                                FileFormat.EXCEL,
                                                ImportMode.UPSERT,
                                                null))
                        .isInstanceOf(CatalogException.class)
                        .extracting(e -> ((CatalogException) e).getCode())
                        .isEqualTo(longName ? "FIELD_NAME_LIMIT" : "FIELD_LIMIT");
            }
        }
    }

    @Test
    void csvUnknownFieldsUseWholeFileBudgetBeforeRowConstruction() {
        StringBuilder csv = new StringBuilder("catalogKey");
        for (int i = 0; i < 20; i++) csv.append(",future").append(i);
        csv.append('\n');
        for (int row = 0; row < 1001; row++) {
            csv.append("C08-").append(row);
            for (int i = 0; i < 20; i++) csv.append(",x");
            csv.append('\n');
        }
        assertThatThrownBy(() -> parse(csv.toString(), FileFormat.CSV))
                .isInstanceOf(CatalogException.class)
                .extracting(e -> ((CatalogException) e).getCode())
                .isEqualTo("ISSUE_LIMIT");
    }
}
