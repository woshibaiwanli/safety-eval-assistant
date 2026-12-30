package com.sae.project.infra;

import java.util.List;
import tools.jackson.databind.ObjectMapper;

/** jsonb 字符串数组列的读写（列默认 []，永不为 null）。 */
final class JsonLists {

    private JsonLists() {
    }

    static String toJson(ObjectMapper objectMapper, List<String> values) {
        return objectMapper.writeValueAsString(values == null ? List.of() : values);
    }

    static List<String> fromJson(ObjectMapper objectMapper, String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        String[] values = objectMapper.readValue(json, String[].class);
        return List.of(values);
    }
}
