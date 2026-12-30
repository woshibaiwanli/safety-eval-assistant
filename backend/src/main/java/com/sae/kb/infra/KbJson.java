package com.sae.kb.infra;

import com.sae.kb.domain.Anchor;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.ObjectMapper;

/**
 * kb 模块的 jsonb 列读写（domain_tags / anchors / snapshot）：统一用注入的 ObjectMapper，不自己 new。
 *
 * <p>列默认 `[]` / null，永不为 null 返回：空串或 null 一律读成空集合。</p>
 */
@Component
public class KbJson {

    private static final TypeReference<List<Anchor>> ANCHOR_LIST = new TypeReference<>() {
    };
    private static final TypeReference<LinkedHashMap<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final ObjectMapper objectMapper;

    public KbJson(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    public String toJsonStringList(List<String> values) {
        return objectMapper.writeValueAsString(values == null ? List.of() : values);
    }

    public List<String> fromJsonStringList(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        String[] values = objectMapper.readValue(json, String[].class);
        return values == null ? List.of() : List.of(values);
    }

    public String toJsonAnchors(List<Anchor> anchors) {
        return objectMapper.writeValueAsString(anchors == null ? List.of() : anchors);
    }

    public List<Anchor> fromJsonAnchors(String json) {
        if (json == null || json.isBlank()) {
            return List.of();
        }
        List<Anchor> anchors = objectMapper.readValue(json, ANCHOR_LIST);
        return anchors == null ? List.of() : List.copyOf(anchors);
    }

    public String toJsonObject(Object value) {
        return objectMapper.writeValueAsString(value);
    }

    public Map<String, Object> fromJsonMap(String json) {
        if (json == null || json.isBlank()) {
            return Map.of();
        }
        LinkedHashMap<String, Object> map = objectMapper.readValue(json, MAP_TYPE);
        return map == null ? Map.of() : map;
    }
}
