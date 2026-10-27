package com.runisys.orbit.spacevisibility.application.space.catalog.parser;

import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogFileParser.*;
import static com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.*;

import com.fasterxml.jackson.core.*;
import com.fasterxml.jackson.core.util.JsonParserDelegate;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.runisys.orbit.spacevisibility.application.space.catalog.CatalogRowNormalizer;
import java.io.*;
import java.util.*;

/** 信封流式读取，单次只将一个items对象构造成树；严格拒绝重复键和第二个根对象。 */
public final class JsonCatalogReader {
    private JsonCatalogReader() {}

    public static void read(
            Reader reader,
            ObjectMapper mapper,
            CatalogType type,
            List<Row> rows,
            List<Issue> issues)
            throws IOException {
        ObjectMapper exact =
                mapper.copy().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);
        try (JsonParser p = new GuardedParser(exact.getFactory().createParser(reader))) {
            p.enable(JsonParser.Feature.STRICT_DUPLICATE_DETECTION);
            if (p.nextToken() != JsonToken.START_OBJECT) throw invalid();
            String version = null, catalogType = null;
            boolean hasItems = false;
            while (p.nextToken() != JsonToken.END_OBJECT) {
                if (p.currentToken() != JsonToken.FIELD_NAME) throw invalid();
                String name = p.currentName();
                JsonToken token = p.nextToken();
                if (name.equals("schemaVersion") || name.equals("catalogType")) {
                    if (token != JsonToken.VALUE_STRING) throw invalid();
                    if (name.equals("schemaVersion")) version = p.getText();
                    else catalogType = p.getText();
                } else if (name.equals("items")) {
                    if (token != JsonToken.START_ARRAY) throw invalid();
                    hasItems = true;
                    while (p.nextToken() != JsonToken.END_ARRAY) {
                        if (p.currentToken() == null) throw invalid();
                        JsonNode value = exact.readTree(p);
                        Row row =
                                newRow(
                                        rows.size() + 1,
                                        value != null && value.isObject()
                                                ? (ObjectNode) value
                                                : mapper.createObjectNode(),
                                        mapper);
                        if (value == null || !value.isObject())
                            row.getIssues().add(error(null, "INVALID_ROW", "items条目必须是对象"));
                        addRow(rows, row);
                    }
                } else {
                    p.skipChildren();
                    issues.add(new Issue(Level.WARN, name, "UNKNOWN_FIELD", "未知信封字段"));
                    if (issues.size() > MAX_UNKNOWN_FIELDS)
                        throw new CatalogException("ISSUE_LIMIT", "全文件未知字段最多20000个", 413);
                }
            }
            if (!"1.0".equals(version)
                    || !type.name().equals(catalogType)
                    || !hasItems
                    || rows.isEmpty()) throw invalid();
            if (p.nextToken() != null) throw new CatalogException("INVALID_JSON", "JSON根对象后存在额外内容");
        }
    }

    private static CatalogException invalid() {
        return new CatalogException("INVALID_JSON", "需要schemaVersion=1.0、匹配的catalogType及非空items数组");
    }

    /**
     * 树读取和未知信封字段跳过必须经过同一token守卫。深度从根对象计1，最多64层； 字符串和字段名完成JSON转义解码后拒绝NUL，并施加65536字符上限。
     * 不调用delegate.skipChildren，避免底层直接跳过而绕开nextToken的边界检查。
     */
    private static final class GuardedParser extends JsonParserDelegate {
        private int depth;
        private final int[] fieldCounts = new int[64];
        private int tokens;
        private int unknownFields;

        private GuardedParser(JsonParser delegate) {
            super(delegate);
        }

        @Override
        public JsonToken nextToken() throws IOException {
            JsonToken token = super.nextToken();
            // 20MiB仍可容纳大量微小节点；限定token总数，先于readTree构造对象触发413。
            if (token != null && ++tokens > 2000000)
                throw new CatalogException("JSON_TOKEN_LIMIT", "JSON最多2000000个token", 413);
            if (token == JsonToken.VALUE_NUMBER_INT || token == JsonToken.VALUE_NUMBER_FLOAT)
                checkNumberToken(getText());
            if (token == JsonToken.START_OBJECT || token == JsonToken.START_ARRAY) {
                if (++depth > 64)
                    throw new CatalogException("JSON_DEPTH_LIMIT", "JSON嵌套不能超过64层", 413);
                fieldCounts[depth - 1] = 0;
            } else if (token == JsonToken.END_OBJECT || token == JsonToken.END_ARRAY) depth--;
            if (token == JsonToken.FIELD_NAME) {
                checkFields(++fieldCounts[depth - 1]);
                String name = getText();
                checkFieldName(name);
                if (!CatalogRowNormalizer.isOfficial(name)
                        && !Arrays.asList("schemaVersion", "catalogType", "items").contains(name)
                        && ++unknownFields > MAX_UNKNOWN_FIELDS)
                    throw new CatalogException("ISSUE_LIMIT", "全文件未知字段最多20000个", 413);
            }
            if (token == JsonToken.VALUE_STRING || token == JsonToken.FIELD_NAME) {
                String text = getText();
                checkCell(text.length());
                if (text.indexOf('\0') >= 0)
                    throw new CatalogException("NUL_CHARACTER", "JSON解码后的字符串或字段名含NUL");
            }
            return token;
        }

        @Override
        public JsonParser skipChildren() throws IOException {
            if (currentToken() == JsonToken.START_OBJECT
                    || currentToken() == JsonToken.START_ARRAY) {
                int initialDepth = depth;
                while (nextToken() != null && depth >= initialDepth) {
                    /* 每个token均通过资源和字符守卫。 */
                }
            }
            return this;
        }
    }
}
