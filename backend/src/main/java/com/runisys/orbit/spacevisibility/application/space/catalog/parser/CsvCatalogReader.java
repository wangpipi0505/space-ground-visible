package com.runisys.orbit.spacevisibility.application.space.catalog.parser;

import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogFileParser.*;
import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.*;
import java.util.*;

/** 按字符状态机读取CSV逻辑记录；引号内换行不截断记录，rowNo始终指向起始物理行。 */
public final class CsvCatalogReader {
    private CsvCatalogReader() {}

    public static void read(Reader source, ObjectMapper mapper, List<Row> rows) throws IOException {
        PushbackReader reader = new PushbackReader(source, 1);
        List<String> headers = null, cells = new ArrayList<>();
        StringBuilder value = new StringBuilder();
        int line = 1, start = 1;
        boolean quoted = false, afterQuote = false, started = false, comment = false;
        int c;
        while ((c = reader.read()) != -1) {
            boolean newline = c == '\r' || c == '\n';
            String ending = String.valueOf((char) c);
            if (c == '\r') {
                int next = reader.read();
                if (next == '\n') ending = "\r\n";
                else if (next != -1) reader.unread(next);
            }
            if (newline) line++;
            if (comment) {
                if (newline) {
                    comment = false;
                    start = line;
                    started = false;
                }
                continue;
            }
            if (!started && cells.isEmpty() && value.length() == 0 && c == '#') {
                comment = true;
                continue;
            }
            if (quoted) {
                if (c == '"') {
                    quoted = false;
                    afterQuote = true;
                } else {
                    value.append(ending);
                    checkCell(value.length());
                }
                started = true;
                continue;
            }
            if (afterQuote && c == '"') {
                value.append('"');
                quoted = true;
                afterQuote = false;
                checkCell(value.length());
                continue;
            }
            if (c == ',' || newline) {
                if (newline && !started && cells.isEmpty() && value.length() == 0) {
                    start = line;
                    continue;
                }
                cells.add(value.toString());
                checkFields(cells.size());
                value.setLength(0);
                afterQuote = false;
                started = true;
                if (c == ',') continue;
                headers = record(headers, cells, start, mapper, rows);
                cells = new ArrayList<>();
                start = line;
                started = false;
                continue;
            }
            if (afterQuote) throw new CatalogException("INVALID_CSV", "引号结束后只能是分隔符或换行");
            if (c == '"') {
                if (value.length() != 0) throw new CatalogException("INVALID_CSV", "引号只能位于字段开头");
                quoted = true;
                started = true;
                continue;
            }
            value.append((char) c);
            checkCell(value.length());
            started = true;
        }
        if (quoted) throw new CatalogException("INVALID_CSV", "引号未闭合");
        if (!comment && (started || !cells.isEmpty() || value.length() > 0)) {
            cells.add(value.toString());
            checkFields(cells.size());
            record(headers, cells, start, mapper, rows);
        }
    }

    private static List<String> record(
            List<String> headers, List<String> cells, int no, ObjectMapper mapper, List<Row> rows) {
        if (headers == null) {
            validateHeaders(cells);
            return new ArrayList<>(cells);
        }
        ObjectNode raw = mapper.createObjectNode();
        checkUnknownFields(headers, rows.size() + 1);
        for (int i = 0; i < headers.size(); i++) {
            String v = i < cells.size() ? cells.get(i) : "";
            if (v.trim().isEmpty()) raw.putNull(headers.get(i));
            else raw.put(headers.get(i), v);
        }
        Row row = newRow(no, raw, mapper);
        if (cells.size() > headers.size())
            row.getIssues().add(error(null, "COLUMN_COUNT", "数据列多于表头"));
        addRow(rows, row);
        return headers;
    }
}
