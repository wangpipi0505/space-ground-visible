package com.runisys.orbit.spacevisibility.application.space.catalog;

import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;

import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.runisys.orbit.spacevisibility.infrastructure.space.catalog.CatalogRepository;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;

/** 无客户端路径的报告/模板输出。RFC4180逐单元格转义，CSV中和只作用于下载，不改变存储原值。 */
public class CatalogReportWriter {
    private final ObjectMapper mapper;

    public CatalogReportWriter(ObjectMapper mapper) {
        this.mapper = mapper;
    }
    /** 所有文件问题及每条行问题完整导出，保留物理行号和原单元格，不截断为首屏20条。 */
    public void errors(CatalogRepository repository, String id, OutputStream output)
            throws IOException {
        ObjectNode batch = repository.batch(id);
        Writer writer = new OutputStreamWriter(output, StandardCharsets.UTF_8);
        csv(
                writer,
                "batchId",
                "fileName",
                "rowNo",
                "catalogKey",
                "name",
                "level",
                "field",
                "code",
                "message",
                "value",
                "raw");
        for (JsonNode issue : batch.path("issues")) writeIssue(writer, batch, null, issue);
        try {
            repository.eachRow(
                    id,
                    row -> {
                        for (JsonNode issue : row.path("errors"))
                            try {
                                writeIssue(writer, batch, row, issue);
                            } catch (IOException e) {
                                throw new UncheckedIOException(e);
                            }
                    });
        } catch (UncheckedIOException e) {
            throw e.getCause();
        }
        writer.flush();
    }

    private void writeIssue(Writer writer, ObjectNode batch, ObjectNode row, JsonNode issue)
            throws IOException {
        String field = issue.path("field").asText("");
        JsonNode raw = row == null ? mapper.createObjectNode() : row.path("raw");
        csv(
                writer,
                batch.path("batchId").asText(),
                batch.path("fileName").asText(),
                row == null ? "" : row.path("rowNo").asText(),
                row == null ? "" : row.path("catalogKey").asText(),
                raw.path("name").asText(""),
                issue.path("level").asText(),
                field,
                issue.path("code").asText(),
                issue.path("message").asText(),
                raw.path(field).asText(""),
                row == null ? "" : raw.toString());
    }
    /** 空模板仅表头；填入数据后可交C02读取。TLE没有伪造轨道示例，模板只接受CSV或EXCEL。 */
    public void template(CatalogType type, FileFormat format, OutputStream output)
            throws IOException {
        if (type == null || format != FileFormat.CSV && format != FileFormat.EXCEL)
            throw new CatalogException("INVALID_FORMAT", "模板仅支持CSV/XLSX");
        List<String> headers = new ArrayList<>(CatalogRepository.fields(type).keySet());
        headers.removeAll(Arrays.asList("id", "rowVersion", "deleted", "scid", "payload"));
        headers.replaceAll(f -> f.equals("semiMajorAxisM") ? "semiMajorAxisKm" : f);
        headers.add(0, "action");
        if (format == FileFormat.CSV) {
            Writer writer = new OutputStreamWriter(output, StandardCharsets.UTF_8);
            csv(writer, headers.toArray(new String[0]));
            writer.flush();
        } else
            try (XSSFWorkbook workbook = new XSSFWorkbook()) {
                org.apache.poi.ss.usermodel.Row row = workbook.createSheet("目录模板").createRow(0);
                for (int i = 0; i < headers.size(); i++)
                    row.createCell(i).setCellValue(headers.get(i));
                workbook.write(output);
            }
    }

    private void csv(Writer writer, String... cells) throws IOException {
        for (int i = 0; i < cells.length; i++) {
            if (i > 0) writer.write(',');
            String value = neutralize(cells[i]);
            writer.write('"');
            writer.write(value.replace("\"", "\"\""));
            writer.write('"');
        }
        writer.write("\r\n");
    }
    /** 公式符号或任何控制/空白前缀均加单引号，覆盖Excel对制表符/回车前缀的处理。 */
    public static String neutralize(String cell) {
        if (cell == null || cell.isEmpty()) return cell == null ? "" : cell;
        char c = cell.charAt(0);
        return c == '='
                        || c == '+'
                        || c == '-'
                        || c == '@'
                        || Character.isISOControl(c)
                        || Character.isWhitespace(c)
                ? "'" + cell
                : cell;
    }
}
