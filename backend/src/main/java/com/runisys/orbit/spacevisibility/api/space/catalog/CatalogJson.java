package com.runisys.orbit.spacevisibility.api.space.catalog;

import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import com.fasterxml.jackson.databind.*;
import com.fasterxml.jackson.databind.node.*;
import com.runisys.orbit.spacevisibility.application.space.catalog.CatalogFileParser;
import com.runisys.orbit.spacevisibility.application.space.catalog.CatalogModels.CatalogException;
import java.math.BigInteger;
import java.util.*;

/** 仅新管理HTTP使用的精确JSON边界：入站小数不经double，出站复制节点并将精确小数及JS不安全整数变成文本。 */
final class CatalogJson {
    private static final ObjectMapper INPUT =
            new ObjectMapper()
                    .enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS)
                    .enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS);
    private static final BigInteger SAFE = new BigInteger("9007199254740991");

    private CatalogJson() {}

    static JsonNode exact(JsonNode node) {
        if (node.isFloatingPointNumber()) {
            java.math.BigDecimal value;
            try {
                value = node.decimalValue();
            } catch (NumberFormatException e) {
                throw CatalogFileParser.numberLimit();
            }
            // 历史raw也可能已有极端指数，不能因行校验失败就跳过出站资源防线。
            CatalogFileParser.checkNumber(value);
            return TextNode.valueOf(value.toPlainString());
        }
        if (node.isIntegralNumber() && node.bigIntegerValue().abs().compareTo(SAFE) > 0)
            return TextNode.valueOf(node.bigIntegerValue().toString());
        if (node.isObject()) {
            ObjectNode copy = JsonNodeFactory.instance.objectNode();
            node.fields().forEachRemaining(e -> copy.set(e.getKey(), exact(e.getValue())));
            return copy;
        }
        if (node.isArray()) {
            ArrayNode copy = JsonNodeFactory.instance.arrayNode();
            node.forEach(n -> copy.add(exact(n)));
            return copy;
        }
        return node.deepCopy();
    }

    static ObjectNode body(String text, String... fields) {
        try {
            // HTTP补丁在建树前复用数值token守卫；不改变正常科学记数及精确文本合同。
            try (JsonParser parser = INPUT.getFactory().createParser(text)) {
                JsonToken token;
                while ((token = parser.nextToken()) != null)
                    if (token == JsonToken.VALUE_NUMBER_INT
                            || token == JsonToken.VALUE_NUMBER_FLOAT)
                        CatalogFileParser.checkNumberToken(parser.getText());
            }
            JsonNode node = INPUT.readTree(text);
            if (node == null || !node.isObject()) throw invalid();
            Set<String> allowed = new HashSet<>(Arrays.asList(fields));
            Iterator<String> names = node.fieldNames();
            while (names.hasNext()) if (!allowed.contains(names.next())) throw invalid();
            return (ObjectNode) node;
        } catch (java.io.IOException e) {
            throw invalid();
        }
    }

    static String text(ObjectNode n, String key) {
        JsonNode v = n.get(key);
        if (v == null || v.isNull()) return null;
        if (!v.isTextual()) throw invalid();
        return v.textValue();
    }

    static Boolean bool(ObjectNode n, String key) {
        JsonNode v = n.get(key);
        if (v == null || v.isNull()) return null;
        if (!v.isBoolean()) throw invalid();
        return v.booleanValue();
    }

    static Long version(ObjectNode n, String key) {
        JsonNode v = n.get(key);
        if (v == null || v.isNull()) return null;
        if (!(v.isIntegralNumber() || v.isTextual()) || !v.asText().matches("[0-9]+"))
            throw invalid();
        try {
            return Long.valueOf(v.asText());
        } catch (NumberFormatException e) {
            throw invalid();
        }
    }

    static CatalogException invalid() {
        return new CatalogException("INVALID_PARAMETER", "请求参数或JSON字段无效", 400);
    }
}
