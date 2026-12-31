package com.sae.retrieval.app;

import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;
import com.sae.retrieval.api.dto.SearchRequest;
import com.sae.retrieval.infra.RetrievalProperties;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * 检索入参严格解析与校验（POST /search 与 /test 共用；从原始 JSON Map 解析，所有校验错误统一 SAE-RET-1001 + fieldErrors）：
 *
 * <ul>
 *   <li>query：去空白后长度 2..500（field=query）；</li>
 *   <li>topK：可空；非空必须为整数 1..max-top-k（field=topK）；非整数（如 5.5、"5"）一律拒绝；</li>
 *   <li>libraryIds：可空；出现且为 null 视为缺省；空数组 → 拒绝（"libraryIds 不能为空数组；检索全部标准请省略该字段"）；
 *       元素必须是数字字符串（field=libraryIds）；</li>
 *   <li>projectId：可空；数字字符串或整数（field=projectId）；</li>
 *   <li>filters：可空对象；industry/domain 字符串 ≤64；mandatoryOnly/includeHistory/includeCustomUnverified 必须为 JSON 布尔
 *       （非布尔 → field=filters.xxx）；缺省值：false/false/true。</li>
 * </ul>
 */
public final class SearchRequestParser {

    public static final int QUERY_MIN = 2;
    public static final int QUERY_MAX = 500;
    public static final int FILTER_TEXT_MAX = 64;

    private SearchRequestParser() {
    }

    public static SearchRequest parse(Map<String, Object> body, RetrievalProperties properties) {
        Map<String, Object> map = body == null ? Map.of() : body;
        List<FieldErrorItem> errors = new ArrayList<>();

        // ---- query
        String query = null;
        Object rawQuery = map.get("query");
        if (rawQuery == null) {
            errors.add(new FieldErrorItem("query", null, "query 不能为空，去空白后长度须为 2–500 个字符"));
        } else if (!(rawQuery instanceof String queryText)) {
            errors.add(new FieldErrorItem("query", String.valueOf(rawQuery), "query 必须为字符串"));
        } else {
            String trimmed = queryText.trim();
            if (trimmed.length() < QUERY_MIN || trimmed.length() > QUERY_MAX) {
                errors.add(new FieldErrorItem("query", queryText, "query 去空白后长度须为 2–500 个字符"));
            } else {
                query = trimmed;
            }
        }

        // ---- topK
        int topK = properties.defaultTopK();
        Object rawTopK = map.get("topK");
        if (rawTopK != null) {
            if (rawTopK instanceof Integer || rawTopK instanceof Long || rawTopK instanceof Short
                    || rawTopK instanceof Byte || rawTopK instanceof java.math.BigInteger) {
                long value = ((Number) rawTopK).longValue();
                if (value < 1 || value > properties.maxTopK()) {
                    errors.add(new FieldErrorItem("topK", rawTopK, "topK 取值范围为 1–" + properties.maxTopK()));
                } else {
                    topK = (int) value;
                }
            } else {
                errors.add(new FieldErrorItem("topK", rawTopK,
                        "topK 必须为 1–" + properties.maxTopK() + " 的整数"));
            }
        }

        // ---- libraryIds
        List<Long> libraryIds = null;
        Object rawLibraryIds = map.get("libraryIds");
        if (rawLibraryIds != null) {
            if (!(rawLibraryIds instanceof List<?> list)) {
                errors.add(new FieldErrorItem("libraryIds", rawLibraryIds, "libraryIds 必须为数字字符串数组"));
            } else if (list.isEmpty()) {
                errors.add(new FieldErrorItem("libraryIds", list,
                        "libraryIds 不能为空数组；检索全部标准请省略该字段"));
            } else {
                List<Long> ids = new ArrayList<>();
                boolean valid = true;
                for (Object element : list) {
                    Long parsed = element instanceof String text ? parseDigitsId(text) : null;
                    if (parsed == null) {
                        errors.add(new FieldErrorItem("libraryIds", element, "libraryIds 元素必须为数字字符串"));
                        valid = false;
                        break;
                    }
                    if (!ids.contains(parsed)) {
                        ids.add(parsed);
                    }
                }
                if (valid) {
                    libraryIds = List.copyOf(ids);
                }
            }
        }

        // ---- projectId
        Long projectId = null;
        Object rawProjectId = map.get("projectId");
        if (rawProjectId != null) {
            Long parsed = null;
            if (rawProjectId instanceof String text) {
                parsed = parseDigitsId(text);
            } else if (rawProjectId instanceof Integer || rawProjectId instanceof Long
                    || rawProjectId instanceof Short || rawProjectId instanceof Byte
                    || rawProjectId instanceof java.math.BigInteger) {
                long value = ((Number) rawProjectId).longValue();
                parsed = value >= 0 ? value : null;
            }
            if (parsed == null) {
                errors.add(new FieldErrorItem("projectId", rawProjectId, "projectId 必须为数字字符串"));
            } else {
                projectId = parsed;
            }
        }

        // ---- filters
        String industry = null;
        String domain = null;
        boolean mandatoryOnly = false;
        boolean includeHistory = false;
        boolean includeCustomUnverified = true;
        Object rawFilters = map.get("filters");
        if (rawFilters != null) {
            if (!(rawFilters instanceof Map<?, ?> filters)) {
                errors.add(new FieldErrorItem("filters", rawFilters, "filters 必须为对象"));
            } else {
                Object rawIndustry = filters.get("industry");
                if (rawIndustry != null) {
                    if (!(rawIndustry instanceof String text)) {
                        errors.add(new FieldErrorItem("filters.industry", rawIndustry, "filters.industry 必须为字符串"));
                    } else if (text.trim().length() > FILTER_TEXT_MAX) {
                        errors.add(new FieldErrorItem("filters.industry", text,
                                "filters.industry 长度不能超过 " + FILTER_TEXT_MAX));
                    } else if (!text.trim().isEmpty()) {
                        industry = text.trim();
                    }
                }
                Object rawDomain = filters.get("domain");
                if (rawDomain != null) {
                    if (!(rawDomain instanceof String text)) {
                        errors.add(new FieldErrorItem("filters.domain", rawDomain, "filters.domain 必须为字符串"));
                    } else if (text.trim().length() > FILTER_TEXT_MAX) {
                        errors.add(new FieldErrorItem("filters.domain", text,
                                "filters.domain 长度不能超过 " + FILTER_TEXT_MAX));
                    } else if (!text.trim().isEmpty()) {
                        domain = text.trim();
                    }
                }
                Boolean parsedMandatoryOnly = readBoolean(filters, "mandatoryOnly", errors);
                if (parsedMandatoryOnly != null) {
                    mandatoryOnly = parsedMandatoryOnly;
                }
                Boolean parsedIncludeHistory = readBoolean(filters, "includeHistory", errors);
                if (parsedIncludeHistory != null) {
                    includeHistory = parsedIncludeHistory;
                }
                Boolean parsedIncludeCustom = readBoolean(filters, "includeCustomUnverified", errors);
                if (parsedIncludeCustom != null) {
                    includeCustomUnverified = parsedIncludeCustom;
                }
            }
        }

        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.RET_1001, "检索入参校验失败", errors);
        }
        return new SearchRequest(query, libraryIds, projectId, topK, industry, domain, mandatoryOnly, includeHistory,
                includeCustomUnverified);
    }

    /** 只接受 JSON 布尔；非布尔记 fieldErrors（filters.xxx）；缺省/null 返回 null（由调用方取默认值）。 */
    private static Boolean readBoolean(Map<?, ?> filters, String key, List<FieldErrorItem> errors) {
        Object value = filters.get(key);
        if (value == null) {
            return null;
        }
        if (value instanceof Boolean bool) {
            return bool;
        }
        errors.add(new FieldErrorItem("filters." + key, value, "filters." + key + " 必须为布尔值 true/false"));
        return null;
    }

    /** 纯数字字符串 → long（最多 18 位，非负）；不合法返回 null。 */
    static Long parseDigitsId(String text) {
        if (text == null) {
            return null;
        }
        String trimmed = text.trim();
        if (trimmed.isEmpty() || trimmed.length() > 18) {
            return null;
        }
        for (int i = 0; i < trimmed.length(); i++) {
            char ch = trimmed.charAt(i);
            if (ch < '0' || ch > '9') {
                return null;
            }
        }
        try {
            return Long.parseLong(trimmed);
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
