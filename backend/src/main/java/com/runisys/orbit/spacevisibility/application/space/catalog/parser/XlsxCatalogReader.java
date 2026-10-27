package com.runisys.orbit.spacevisibility.application.space.catalog.parser;

import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogFileParser.*;
import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.*;
import java.nio.file.*;
import java.time.*;
import java.util.*;
import java.util.zip.*;
import javax.xml.XMLConstants;
import javax.xml.parsers.SAXParserFactory;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackageAccess;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.openxml4j.opc.PackageRelationship;
import org.apache.poi.openxml4j.opc.PackageRelationshipCollection;
import org.apache.poi.openxml4j.opc.PackageRelationshipTypes;
import org.apache.poi.openxml4j.opc.TargetMode;
import org.apache.poi.ss.usermodel.DateUtil;
import org.apache.poi.ss.util.CellReference;
import org.apache.poi.xssf.eventusermodel.XSSFReader;
import org.apache.poi.xssf.model.SharedStrings;
import org.apache.poi.xssf.model.StylesTable;
import org.apache.poi.xssf.usermodel.XSSFCellStyle;
import org.xml.sax.*;
import org.xml.sax.helpers.DefaultHandler;

/**
 * XLSX先保存受20MiB原始流限额保护的临时压缩包，再逐entry计数预检，最后SAX处理首sheet。
 * 不创建XSSFWorkbook、不计算公式；32MiB单entry、64MiB总展开量和65536字符单元格同时生效。
 * 临时文件位于操作系统临时目录，结束后删除；既不写部署storage，也不以文件名构造路径。
 */
public final class XlsxCatalogReader {
    private static final long ENTRY_LIMIT = 32L * 1024 * 1024, TOTAL_LIMIT = 64L * 1024 * 1024;
    private static final String WORKBOOK_TYPE =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml";

    private XlsxCatalogReader() {}

    public static void read(
            InputStream input, ObjectMapper mapper, List<Row> rows, List<Issue> issues)
            throws Exception {
        Path temp = Files.createTempFile("catalog-c02-", ".xlsx");
        try {
            try (OutputStream out = Files.newOutputStream(temp)) {
                byte[] buffer = new byte[8192];
                int n;
                while ((n = input.read(buffer)) != -1) out.write(buffer, 0, n);
            }
            inspectZip(temp);
            try (OPCPackage pkg = OPCPackage.open(temp.toFile(), PackageAccess.READ)) {
                validateWorkbookPart(pkg);
                XSSFReader reader = new XSSFReader(pkg);
                reader.setUseReadOnlySharedStringsTable(true);
                final boolean[] date1904 = {false};
                try (InputStream workbook = reader.getWorkbookData()) {
                    xml(
                            workbook,
                            new DefaultHandler() {
                                @Override
                                public void startElement(
                                        String uri, String local, String q, Attributes a) {
                                    if (local.equals("workbookPr"))
                                        date1904[0] =
                                                "1".equals(a.getValue("date1904"))
                                                        || "true".equals(a.getValue("date1904"));
                                }
                            });
                }
                StylesTable styles = reader.getStylesTable();
                SharedStrings strings = reader.getSharedStringsTable();
                Iterator<InputStream> sheets = reader.getSheetsData();
                if (!sheets.hasNext()) throw new CatalogException("INVALID_XLSX", "工作簿没有sheet");
                try (InputStream sheet = sheets.next()) {
                    xml(
                            sheet,
                            new SheetHandler(mapper, rows, issues, styles, strings, date1904[0]));
                }
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
    /** 对所有entry（包括未使用sheet及任意附件）实际解压计数，不能只相信ZIP中央目录的size。 */
    private static void inspectZip(Path path) throws Exception {
        long total = 0;
        int count = 0;
        boolean contentTypes = false;
        Set<String> names = new HashSet<>();
        try (ZipFile zip = new ZipFile(path.toFile())) {
            Enumeration<? extends ZipEntry> entries = zip.entries();
            byte[] buffer = new byte[8192];
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                String name = e.getName();
                String lower = name.toLowerCase(Locale.ROOT);
                if (++count > 1000 || !names.add(name))
                    throw new CatalogException("ZIP_LIMIT", "压缩包entry过多或重复", 413);
                if (lower.contains("vba") || lower.endsWith(".bin") && lower.contains("macro"))
                    throw new CatalogException("MACRO_NOT_ALLOWED", "禁止包含宏的工作簿");
                long expanded = 0;
                try (InputStream in = zip.getInputStream(e)) {
                    int n;
                    while ((n = in.read(buffer)) != -1) {
                        expanded += n;
                        total += n;
                        if (expanded > ENTRY_LIMIT || total > TOTAL_LIMIT)
                            throw new CatalogException(
                                    "ZIP_LIMIT", "ZIP单entry超过32MiB或总展开超过64MiB", 413);
                    }
                }
                if (name.equals("[Content_Types].xml")) {
                    contentTypes = true;
                    // ContentType属性必须按XML语义解码，字符引用和项目改名不能绕过宏类型检查。
                    // 使用同一个安全SAX入口；不改POI进程级安全开关，也不信任任意dummy声明。
                    try (InputStream types = zip.getInputStream(e)) {
                        xml(
                                types,
                                new DefaultHandler() {
                                    @Override
                                    public void startElement(
                                            String uri, String local, String q, Attributes a) {
                                        String type = a.getValue("ContentType");
                                        if (type != null) {
                                            String lowerType = type.toLowerCase(Locale.ROOT);
                                            if (lowerType.contains("macroenabled")
                                                    || lowerType.contains("vbaproject"))
                                                throw new CatalogException(
                                                        "MACRO_NOT_ALLOWED", "禁止宏类型工作簿或VBA项目");
                                        }
                                    }
                                });
                    }
                }
            }
        }
        if (!contentTypes) throw new CatalogException("INVALID_XLSX", "工作簿缺少内容类型声明");
    }

    /** 从包级officeDocument关系定位实际主工作簿；其他part的普通xlsx类型不能替代它。 */
    private static void validateWorkbookPart(OPCPackage pkg) {
        PackageRelationshipCollection relations =
                pkg.getRelationshipsByType(PackageRelationshipTypes.CORE_DOCUMENT);
        if (relations.size() == 0)
            relations = pkg.getRelationshipsByType(PackageRelationshipTypes.STRICT_CORE_DOCUMENT);
        if (relations.size() != 1) throw new CatalogException("INVALID_XLSX", "必须恰好包含一个主工作簿关系");
        PackageRelationship relation = relations.getRelationship(0);
        if (relation.getTargetMode() == TargetMode.EXTERNAL)
            throw new CatalogException("INVALID_XLSX", "主工作簿不能引用外部目标");
        PackagePart workbook = pkg.getPart(relation);
        if (workbook == null || !WORKBOOK_TYPE.equals(workbook.getContentType()))
            throw new CatalogException("INVALID_XLSX", "实际主工作簿必须声明为无宏XLSX类型");
    }
    /** SAX安全特性均显式开启；任何DOCTYPE、外部DTD或外部实体都拒绝，不做网络/本地实体读取。 */
    private static void xml(InputStream source, DefaultHandler handler) throws Exception {
        SAXParserFactory f = SAXParserFactory.newInstance();
        f.setNamespaceAware(true);
        f.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        f.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
        f.setFeature("http://xml.org/sax/features/external-general-entities", false);
        f.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
        XMLReader r = f.newSAXParser().getXMLReader();
        r.setProperty(XMLConstants.ACCESS_EXTERNAL_DTD, "");
        r.setProperty(XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        r.setEntityResolver(
                (publicId, systemId) -> {
                    throw new SAXException("禁止外部实体");
                });
        r.setContentHandler(handler);
        r.setErrorHandler(handler);
        r.parse(new InputSource(source));
    }

    private static final class SheetHandler extends DefaultHandler {
        private final ObjectMapper mapper;
        private final List<Row> rows;
        private final List<Issue> issues;
        private final StylesTable styles;
        private final SharedStrings strings;
        private final boolean date1904;
        private final SortedMap<Integer, String> cells = new TreeMap<>();
        private final Set<Integer> formulas = new HashSet<>(), errors = new HashSet<>();
        private final List<Issue> dateIssues = new ArrayList<>();
        private final StringBuilder value = new StringBuilder();
        private final StringBuilder inline = new StringBuilder();
        private List<String> headers;
        private int rowNo, col, style;
        private String type;
        private boolean collectingValue, collectingText, formula, merged;

        SheetHandler(
                ObjectMapper mapper,
                List<Row> rows,
                List<Issue> issues,
                StylesTable styles,
                SharedStrings strings,
                boolean date1904) {
            this.mapper = mapper;
            this.rows = rows;
            this.issues = issues;
            this.styles = styles;
            this.strings = strings;
            this.date1904 = date1904;
        }

        @Override
        public void startElement(String uri, String local, String q, Attributes a) {
            if (local.equals("row")) {
                rowNo = Integer.parseInt(a.getValue("r"));
                cells.clear();
                formulas.clear();
                errors.clear();
                dateIssues.clear();
            }
            if (local.equals("c")) {
                String ref = a.getValue("r");
                col = ref == null ? cells.size() : new CellReference(ref).getCol();
                if (col < 0 || col >= 16384) throw new CatalogException("INVALID_XLSX", "单元格列号超界");
                // 表头和数据行共用列预算，稀疏远列也计入宽度；先拒绝，再读取值/构造公式错误诊断。
                checkFields(col + 1);
                checkFields(cells.size() + 1);
                type = a.getValue("t");
                style = a.getValue("s") == null ? -1 : Integer.parseInt(a.getValue("s"));
                value.setLength(0);
                inline.setLength(0);
                formula = false;
            }
            if (local.equals("f")) formula = true;
            if (local.equals("v")) collectingValue = true;
            if (local.equals("t")) collectingText = true;
            if (local.equals("mergeCell") && !merged) {
                issues.add(new Issue(Level.WARN, null, "MERGED_CELLS", "首sheet含合并单元格；只有左上角单元格提供值"));
                merged = true;
            }
        }

        @Override
        public void characters(char[] ch, int start, int length) {
            if (collectingValue) {
                value.append(ch, start, length);
                checkCell(value.length());
            }
            if (collectingText) {
                inline.append(ch, start, length);
                checkCell(inline.length());
            }
        }

        @Override
        public void endElement(String uri, String local, String q) {
            if (local.equals("v")) collectingValue = false;
            if (local.equals("t")) collectingText = false;
            if (local.equals("c")) {
                String text = value.toString();
                if (formula) {
                    formulas.add(col);
                    text = null;
                } else if ("s".equals(type)) {
                    if (strings == null) throw new CatalogException("INVALID_XLSX", "共享字符串不存在");
                    text = strings.getItemAt(Integer.parseInt(text)).getString();
                } else if ("inlineStr".equals(type)) text = inline.toString();
                else if ("e".equals(type)) {
                    errors.add(col);
                    text = null;
                } else if ("b".equals(type)) {
                    errors.add(col);
                } else if (!text.isEmpty() && style >= 0 && styles != null) {
                    XSSFCellStyle cellStyle = styles.getStyleAt(style);
                    if (DateUtil.isADateFormat(
                            cellStyle.getDataFormat(), cellStyle.getDataFormatString())) {
                        String field =
                                headers != null && col < headers.size() ? headers.get(col) : null;
                        text = dateValue(text, field);
                    }
                }
                if (text != null) checkCell(text.length());
                if (cells.put(col, text) != null)
                    throw new CatalogException("INVALID_XLSX", "同一行包含重复列单元格");
            }
            if (local.equals("row")) finishRow();
            if (local.equals("worksheet") && headers == null)
                throw new CatalogException("INVALID_HEADER", "首sheet首行必须为表头");
        }

        /** 非法日期是单元格数据错误；保留原序列文本以定位，不能使后续有效数据行丢失。 */
        private String dateValue(String text, String field) {
            try {
                double serial = Double.parseDouble(text);
                if (!Double.isFinite(serial) || !DateUtil.isValidExcelDate(serial))
                    throw new IllegalArgumentException("日期序列值无效");
                LocalDateTime date = DateUtil.getLocalDateTime(serial, date1904);
                if (date == null || date.getYear() > 9999)
                    throw new IllegalArgumentException("日期超出Excel有效范围");
                return "launchDate".equals(field)
                        ? date.toLocalDate().toString()
                        : date.toInstant(ZoneOffset.UTC).toString();
            } catch (RuntimeException ex) {
                dateIssues.add(
                        com.runisys.orbit.spacevisibility.application.space.catalog
                                .CatalogFileParser.error(
                                field,
                                "epochTime".equals(field) ? "INVALID_TIME" : "INVALID_DATE",
                                "日期序列值无效"));
                return text;
            }
        }

        private void finishRow() {
            if (headers == null) {
                if (rowNo != 1 || cells.isEmpty() || !formulas.isEmpty())
                    throw new CatalogException("INVALID_HEADER", "首sheet首行必须为无公式表头");
                headers = new ArrayList<>();
                for (int i = 0; i <= cells.lastKey(); i++) headers.add(cells.get(i));
                validateHeaders(headers);
                return;
            }
            if (cells.isEmpty()) return;
            checkUnknownFields(headers, rows.size() + 1);
            ObjectNode raw = mapper.createObjectNode();
            for (int i = 0; i < headers.size(); i++) {
                String text = cells.get(i);
                if (text == null || text.trim().isEmpty()) raw.putNull(headers.get(i));
                else raw.put(headers.get(i), text);
            }
            Row row = newRow(rowNo, raw, mapper);
            row.getIssues().addAll(dateIssues);
            if (cells.lastKey() >= headers.size())
                row.getIssues()
                        .add(
                                com.runisys.orbit.spacevisibility.application.space.catalog
                                        .CatalogFileParser.error(null, "COLUMN_COUNT", "数据列超出表头"));
            for (int c : formulas)
                row.getIssues()
                        .add(
                                com.runisys.orbit.spacevisibility.application.space.catalog
                                        .CatalogFileParser.error(
                                        c < headers.size() ? headers.get(c) : null,
                                        "FORMULA_NOT_ALLOWED",
                                        "禁止公式；缓存结果未作为数据"));
            for (int c : errors)
                row.getIssues()
                        .add(
                                com.runisys.orbit.spacevisibility.application.space.catalog
                                        .CatalogFileParser.error(
                                        c < headers.size() ? headers.get(c) : null,
                                        "INVALID_CELL_TYPE",
                                        "错误值或布尔单元格不能作为目录字段"));
            addRow(rows, row);
        }
    }
}
