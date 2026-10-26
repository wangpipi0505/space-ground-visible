package com.runisys.orbit.spacevisibility.application.space.catalog.parser;

import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogFileParser.*;
import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.*;
import java.math.BigDecimal;
import java.time.*;
import java.util.*;
import org.orekit.propagation.analytical.tle.TLE;

/** 两行或名称加两行输入；保持原文，不生成业务名称、归属或开普勒根数。 */
public final class TleCatalogReader {
    private TleCatalogReader() {}

    public static void read(Reader source, ObjectMapper mapper, List<Row> rows) throws IOException {
        BufferedReader reader = new BufferedReader(source);
        int line = 0, start = 0;
        String name = null, first = null, text;
        while ((text = line(reader)) != null) {
            line++;
            if (text.trim().isEmpty()) continue;
            if (text.startsWith("1 ")) {
                // 等待第二行时又遇到第一行，先结束坏记录；当前行属于下一条，不能作为坏第二行消费。
                if (first != null) {
                    incomplete(start, name, first, mapper, rows);
                    name = null;
                    start = line;
                } else if (name == null) start = line;
                first = text;
                continue;
            }
            if (!text.startsWith("2 ")) {
                // 非轨道行是下一条三行记录的名称。前一条缺行也不能吞掉其名称和后续轨道组。
                if (first != null || name != null) incomplete(start, name, first, mapper, rows);
                start = line;
                name = text;
                first = null;
                continue;
            }
            if (first == null) {
                ObjectNode raw = mapper.createObjectNode().put("secondOrbit", text);
                if (name != null) raw.put("name", name);
                Row row = newRow(name == null ? line : start, raw, mapper);
                row.getIssues().add(error("firstOrbit", "TLE_PAIR_REQUIRED", "缺少TLE第一行"));
                addRow(rows, row);
                name = null;
                continue;
            }
            ObjectNode raw =
                    mapper.createObjectNode().put("firstOrbit", first).put("secondOrbit", text);
            if (name != null) raw.put("name", name);
            Row row = newRow(start, raw, mapper);
            try {
                raw.setAll(orbit(mapper, first, text));
            } catch (IllegalArgumentException e) {
                row.getIssues().add(error("firstOrbit", "INVALID_TLE", e.getMessage()));
            }
            addRow(rows, row);
            first = null;
            name = null;
        }
        if (first != null || name != null) incomplete(start, name, first, mapper, rows);
    }

    /** 输出当前不完整记录并交给主循环重新同步；不伪造第二行，raw保留已有名称及第一行。 */
    private static void incomplete(
            int start, String name, String first, ObjectMapper mapper, List<Row> rows) {
        ObjectNode raw = mapper.createObjectNode();
        if (first != null) raw.put("firstOrbit", first);
        if (name != null) raw.put("name", name);
        Row row = newRow(start, raw, mapper);
        row.getIssues().add(error("firstOrbit", "TLE_PAIR_REQUIRED", "TLE记录不完整"));
        addRow(rows, row);
    }

    private static String line(Reader reader) throws IOException {
        StringBuilder b = new StringBuilder();
        int c;
        while ((c = reader.read()) != -1) {
            if (c == '\n') break;
            b.append((char) c);
            checkCell(b.length());
        }
        if (c == -1 && b.length() == 0) return null;
        if (b.length() > 0 && b.charAt(b.length() - 1) == '\r') b.setLength(b.length() - 1);
        return b.toString();
    }
    /** 不加载Orekit外部数据或传播器，格式校验和历元计算都不触碰数值模型。 */
    public static ObjectNode orbit(ObjectMapper mapper, String first, String second) {
        try {
            if (first.length() != 69 || second.length() != 69 || !TLE.isFormatOK(first, second))
                throw new IllegalArgumentException();
            String id = first.substring(2, 7).trim();
            if (!id.matches("[0-9]+")
                    || !id.equals(second.substring(2, 7).trim())
                    || Long.parseLong(id) <= 0) throw new IllegalArgumentException();
            BigDecimal motion = new BigDecimal(second.substring(52, 63).trim()),
                    e = new BigDecimal("0." + second.substring(26, 33));
            if (motion.signum() <= 0 || e.signum() < 0 || e.compareTo(BigDecimal.ONE) >= 0)
                throw new IllegalArgumentException();
            int year = Integer.parseInt(first.substring(18, 20));
            year += year >= 57 ? 1900 : 2000;
            BigDecimal day = new BigDecimal(first.substring(20, 32));
            int whole = day.intValue();
            if (whole < 1 || day.compareTo(new BigDecimal(Year.of(year).length() + 1)) >= 0)
                throw new IllegalArgumentException();
            long nanos =
                    day.subtract(new BigDecimal(whole))
                            .multiply(new BigDecimal("86400000000000"))
                            .longValueExact();
            Instant epoch =
                    LocalDate.ofYearDay(year, whole)
                            .atStartOfDay(ZoneOffset.UTC)
                            .toInstant()
                            .plusNanos(nanos);
            return mapper.createObjectNode()
                    .put("noradCatId", Long.parseLong(id))
                    .put("modelType", "TLE_SGP4")
                    .put("epochTime", epoch.toString());
        } catch (RuntimeException ex) {
            throw new IllegalArgumentException("TLE格式、校验和、编号、历元或平均运动无效");
        }
    }
}
