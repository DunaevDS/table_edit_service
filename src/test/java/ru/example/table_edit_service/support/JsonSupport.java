package ru.example.table_edit_service.support;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Predicate;
import tools.jackson.databind.JsonNode;

/** Помощники чтения JsonNode. */
public final class JsonSupport {
    private JsonSupport() {}

    public static Predicate<JsonNode> ofType(String type) {
        return node -> type.equals(text(node, "type"));
    }

    /** Возвращает текстовое поле сообщения. */
    public static String text(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isString() ? value.stringValue() : "";
    }

    /** Возвращает числовое поле сообщения. */
    public static long number(JsonNode node, String field) {
        JsonNode value = node.get(field);
        return value != null && value.isIntegralNumber() ? value.longValue() : 0L;
    }

    /** Возвращает массив строк как список. */
    public static List<String> strings(JsonNode array) {
        List<String> result = new ArrayList<>();
        if (array != null && array.isArray()) {
            for (JsonNode item : array) {
                result.add(item.isNull() ? null : item.stringValue());
            }
        }
        return result;
    }
}
