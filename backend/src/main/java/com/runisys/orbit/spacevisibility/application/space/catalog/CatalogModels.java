package com.runisys.orbit.spacevisibility.application.space.catalog;

import com.fasterxml.jackson.databind.node.ObjectNode;
import java.util.List;

/** 文件解析的纯传输模型；不承载数据库动作推导或数据库对象。 */
public final class CatalogModels {
    private CatalogModels() {}

    public enum CatalogType {
        SATELLITE,
        TARGET,
        STATION
    }

    public enum FileFormat {
        TLE,
        CSV,
        JSON,
        EXCEL
    }

    public enum ImportMode {
        UPSERT,
        UPDATE_ONLY
    }

    public enum Level {
        ERROR,
        WARN,
        INFO
    }

    /** 文件级或行级提示；field为官方字段名，文件整体问题可为null，code供后续报告稳定定位。 */
    public static final class Issue {
        private final Level level;
        private final String field;
        private final String code;
        private final String message;

        public Issue(Level level, String field, String code, String message) {
            this.level = level;
            this.field = field;
            this.code = code;
            this.message = message;
        }

        public Level getLevel() {
            return level;
        }

        public String getField() {
            return field;
        }

        public String getCode() {
            return code;
        }

        public String getMessage() {
            return message;
        }
    }

    /**
     * 单条文件记录。rowNo是CSV/TLE记录起始物理行、XLSX行号或JSON的items索引加一。
     * raw保留输入值；normalized只包含补丁：无键表示保留，null表示清空，非null表示设置。
     * 行内ERROR不终止后续记录，后续导入服务必须先排除ERROR后才可生成数据库动作。
     */
    public static final class Row {
        private final int rowNo;
        private final ObjectNode raw;
        private final ObjectNode normalized;
        private final List<Issue> issues;

        public Row(int rowNo, ObjectNode raw, ObjectNode normalized, List<Issue> issues) {
            this.rowNo = rowNo;
            this.raw = raw;
            this.normalized = normalized;
            this.issues = issues;
        }

        public int getRowNo() {
            return rowNo;
        }

        public ObjectNode getRaw() {
            return raw;
        }

        public ObjectNode getNormalized() {
            return normalized;
        }

        public List<Issue> getIssues() {
            return issues;
        }
    }

    /** 纯解析结果；bytesRead为压缩前上传流实际消耗字节，不赋版本、数据库动作或库内校验结论。 */
    public static final class ParsedFile {
        private final List<Row> rows;
        private final List<Issue> issues;
        private final long bytesRead;

        public ParsedFile(List<Row> rows, List<Issue> issues, long bytesRead) {
            this.rows = rows;
            this.issues = issues;
            this.bytesRead = bytesRead;
        }

        public List<Row> getRows() {
            return rows;
        }

        public List<Issue> getIssues() {
            return issues;
        }

        public long getBytesRead() {
            return bytesRead;
        }
    }

    /** 文件无法继续解析时的异常；格式/参数错误为400，字节、行数或展开资源超限为413。 */
    public static final class CatalogException extends IllegalArgumentException {
        private final String code;
        private final int httpStatus;
        private final java.util.List<String> conflictKeys;

        public CatalogException(String code, String message) {
            this(code, message, 400);
        }

        public CatalogException(String code, String message, int httpStatus) {
            this(code, message, httpStatus, java.util.Collections.emptyList());
        }

        public CatalogException(
                String code, String message, int httpStatus, java.util.List<String> keys) {
            super(message);
            this.code = code;
            this.httpStatus = httpStatus;
            this.conflictKeys =
                    java.util.Collections.unmodifiableList(
                            new java.util.ArrayList<>(keys.subList(0, Math.min(20, keys.size()))));
        }

        public String getCode() {
            return code;
        }

        public java.util.List<String> getConflictKeys() {
            return conflictKeys;
        }

        public int getHttpStatus() {
            return httpStatus;
        }
    }
}
