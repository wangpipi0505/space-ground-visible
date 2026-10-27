package com.runisys.orbit.spacevisibility.application.space.catalog;

import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.runisys.orbit.spacevisibility.application.space.catalog.parser.*;
import java.io.*;
import java.nio.charset.*;
import java.util.*;
import org.springframework.stereotype.Component;

/** 四格式纯解析入口。限额针对实际读取字节，不依赖 Content-Length 或 available。 */
@Component
public class CatalogFileParser {
    public static final int MAX_ROWS = 20000, MAX_CELL_CHARS = 65536;
    /** 官方字段不足32个；限制宽表及全文件未知字段诊断，避免小文件放大成海量issue。 */
    public static final int MAX_FIELDS = 64, MAX_UNKNOWN_FIELDS = 20000;

    public static final long MAX_BYTES = 20L * 1024 * 1024;
    private final ObjectMapper mapper;

    public CatalogFileParser(ObjectMapper mapper) {
        this.mapper = Objects.requireNonNull(mapper);
    }

    /**
     * 读取调用方提供的文件流并返回纯补丁。文件名仅校验，不参与路径构造。 mode只用于文件内动作约束；defaultBelong仅校验形态，留给C03在确认新建目标后使用。
     * 本层不判断键是否存在、不补业务必填值、不访问部署目录或数据库。
     *
     * @throws CatalogException 文件级语法、文件名、参数、编码或资源边界错误
     */
    public ParsedFile parse(
            InputStream input,
            String fileName,
            CatalogType type,
            FileFormat format,
            ImportMode mode,
            String defaultBelong) {
        if (input == null || type == null || format == null || mode == null)
            throw new CatalogException("INVALID_PARAMETER", "输入流、目录类型、格式及模式不能为空");
        if (defaultBelong != null
                && (defaultBelong.trim().isEmpty()
                        || defaultBelong.length() > 50
                        || defaultBelong.indexOf('\0') >= 0))
            throw new CatalogException("INVALID_PARAMETER", "默认归属必须为非空且不超过50字符的编码");
        validateName(fileName, format);
        if (format == FileFormat.TLE && type == CatalogType.STATION)
            throw new CatalogException("INVALID_FORMAT", "站点不支持TLE");
        CountingInputStream stream = new CountingInputStream(input);
        List<Row> rows = new ArrayList<>();
        List<Issue> issues = new ArrayList<>();
        try {
            switch (format) {
                case CSV:
                    CsvCatalogReader.read(textReader(stream), mapper, rows);
                    break;
                case JSON:
                    JsonCatalogReader.read(textReader(stream), mapper, type, rows, issues);
                    break;
                case TLE:
                    TleCatalogReader.read(textReader(stream), mapper, rows);
                    break;
                case EXCEL:
                    XlsxCatalogReader.read(stream, mapper, rows, issues);
                    break;
                default:
                    throw new CatalogException("INVALID_FORMAT", "不支持的格式");
            }
        } catch (CatalogException e) {
            throw e;
        } catch (Exception e) {
            for (Throwable c = e; c != null; c = c.getCause()) {
                if (c instanceof CatalogException) throw (CatalogException) c;
                if (c instanceof CharacterCodingException)
                    throw new CatalogException("INVALID_UTF8", "文本必须为合法UTF-8");
            }
            throw new CatalogException(
                    "INVALID_" + (format == FileFormat.EXCEL ? "XLSX" : format.name()),
                    "文件无法完整解析：" + e.getClass().getSimpleName());
        }
        if (rows.isEmpty()) throw new CatalogException("EMPTY_FILE", "文件没有数据记录");
        CatalogRowNormalizer normalizer = new CatalogRowNormalizer(mapper);
        int unknown = issues.size();
        for (Row row : rows) {
            checkFields(row.getRaw().size());
            Iterator<String> names = row.getRaw().fieldNames();
            while (names.hasNext()) {
                if (!CatalogRowNormalizer.isOfficial(names.next())
                        && ++unknown > MAX_UNKNOWN_FIELDS)
                    throw new CatalogException("ISSUE_LIMIT", "全文件未知字段最多20000个", 413);
            }
            normalizer.normalize(row, type, mode);
        }
        return new ParsedFile(rows, issues, stream.count);
    }

    /** 供上传入口复用同一文件名策略；名称绝不用于构造服务端路径。 */
    public static void validateName(String name, FileFormat format) {
        if (name == null
                || name.trim().isEmpty()
                || name.length() > 255
                || name.contains("/")
                || name.contains("\\")
                || name.contains("..")
                || name.indexOf('\0') >= 0
                || name.contains(":"))
            throw new CatalogException("INVALID_FILENAME", "文件名只能包含安全的单一文件名称");
        String lower = name.toLowerCase(Locale.ROOT);
        boolean ok =
                format == FileFormat.CSV
                        ? lower.endsWith(".csv")
                        : format == FileFormat.JSON
                                ? lower.endsWith(".json")
                                : format == FileFormat.EXCEL
                                        ? lower.endsWith(".xlsx")
                                        : lower.endsWith(".tle") || lower.endsWith(".txt");
        if (!ok) throw new CatalogException("INVALID_FILENAME", "文件后缀与声明格式不一致");
    }
    /** 共用严格解码，逐字符拒绝NUL；BOM只允许出现在文本开头。 */
    public static Reader textReader(InputStream input) {
        Reader decoded =
                new InputStreamReader(
                        input,
                        StandardCharsets.UTF_8
                                .newDecoder()
                                .onMalformedInput(CodingErrorAction.REPORT)
                                .onUnmappableCharacter(CodingErrorAction.REPORT));
        return new FilterReader(decoded) {
            boolean first = true;

            @Override
            public int read() throws IOException {
                int c = super.read();
                if (first) {
                    first = false;
                    if (c == 0xfeff) c = super.read();
                }
                if (c == 0) throw new CatalogException("NUL_CHARACTER", "文本含NUL字符");
                return c;
            }

            @Override
            public int read(char[] b, int off, int len) throws IOException {
                if (len == 0) return 0;
                int c = read();
                if (c < 0) return -1;
                b[off] = (char) c;
                int n = 1;
                while (n < len && super.ready()) {
                    c = read();
                    if (c < 0) break;
                    b[off + n++] = (char) c;
                }
                return n;
            }
        };
    }

    public static Row newRow(int no, ObjectNode raw, ObjectMapper mapper) {
        return new Row(no, raw, mapper.createObjectNode(), new ArrayList<Issue>());
    }

    public static void addRow(List<Row> rows, Row row) {
        if (rows.size() >= MAX_ROWS) throw new CatalogException("ROW_LIMIT", "数据记录最多20000条", 413);
        rows.add(row);
    }

    public static Issue error(String field, String code, String message) {
        return new Issue(Level.ERROR, field, code, message);
    }

    public static void checkCell(int length) {
        if (length > MAX_CELL_CHARS)
            throw new CatalogException("CELL_LIMIT", "单元格或文本行超过65536字符", 413);
    }

    /** JSON数值token先检查词法长度及precision/scale，避免原始树在输出普通十进制文本时放大。 */
    public static void checkNumberToken(String text) {
        if (text.length() > 1100) throw numberLimit();
        try {
            checkNumber(new java.math.BigDecimal(text));
        } catch (NumberFormatException e) {
            throw numberLimit();
        }
    }

    /** 与原归一化decimal守卫保持1000位/scale边界；必须在toPlainString或scale换算之前调用。 */
    public static void checkNumber(java.math.BigDecimal value) {
        if (value.precision() > 1000 || Math.abs((long) value.scale()) > 1000) throw numberLimit();
    }

    /** 统一资源超限码，出站历史raw与入站JSON均安全返回413，绝不尝试展开异常指数。 */
    public static CatalogException numberLimit() {
        return new CatalogException(
                "NUMBER_LIMIT", "数值有效位数或scale绝对值不能超过1000，JSON数值token不能超过1100字符", 413);
    }
    /** 在构造行对象/诊断前拒绝超宽记录；CSV、XLSX表头与JSON对象共用64字段合同。 */
    public static void checkFields(int count) {
        if (count > MAX_FIELDS) throw new CatalogException("FIELD_LIMIT", "每行或对象最多64个字段/列", 413);
    }
    /** 字段名会在每行raw及诊断中重复保存，128字符先于行构造检查。 */
    public static void checkFieldName(String name) {
        if (name != null && name.length() > 128)
            throw new CatalogException("FIELD_NAME_LIMIT", "字段名最多128字符", 413);
    }
    /** 表头固定的CSV/XLSX可在每行构造前计算全文件未知字段数量，不静默截断校验。 */
    public static void checkUnknownFields(List<String> headers, int rowCount) {
        long unknown = 0;
        for (String name : headers) if (!CatalogRowNormalizer.isOfficial(name)) unknown++;
        if (unknown * rowCount > MAX_UNKNOWN_FIELDS)
            throw new CatalogException("ISSUE_LIMIT", "全文件未知字段最多20000个", 413);
    }
    /** CSV和Excel表头必须至少包含一个官方字段；未知字段保留在raw并在规范化时告警。 */
    public static void validateHeaders(List<String> headers) {
        checkFields(headers.size());
        Set<String> names = new HashSet<>();
        boolean official = false;
        for (String h : headers) {
            checkFieldName(h);
            if (h == null || h.trim().isEmpty() || !names.add(h))
                throw new CatalogException("INVALID_HEADER", "表头为空或重复");
            official |= CatalogRowNormalizer.isOfficial(h);
        }
        if (!official) throw new CatalogException("INVALID_HEADER", "表头不包含任何官方字段");
    }

    private static final class CountingInputStream extends FilterInputStream {
        private long count;

        private CountingInputStream(InputStream in) {
            super(in);
        }

        private void consumed(int n) {
            if (n > 0 && (count += n) > MAX_BYTES)
                throw new CatalogException("FILE_LIMIT", "文件超过20MiB", 413);
        }

        @Override
        public int read() throws IOException {
            int c = in.read();
            if (c >= 0) consumed(1);
            return c;
        }

        @Override
        public int read(byte[] b, int off, int len) throws IOException {
            int n = in.read(b, off, (int) Math.min(len, MAX_BYTES - count + 1));
            consumed(n);
            return n;
        }
    }
}
