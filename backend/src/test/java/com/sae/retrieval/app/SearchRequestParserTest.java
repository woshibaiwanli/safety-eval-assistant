package com.sae.retrieval.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;
import com.sae.retrieval.api.dto.SearchRequest;
import com.sae.retrieval.infra.RetrievalProperties;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 检索入参严格解析纯单测（不依赖 Spring）：校验错误统一 SAE-RET-1001 + fieldErrors。 */
class SearchRequestParserTest {

    private static final RetrievalProperties PROPS = new RetrievalProperties(
            40, 40, 60, 5, 8, 8, 0.6, 0.4, 0.45, 0.5, "classpath:retrieval/glossary.txt");

    private static Map<String, Object> body(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    private static ApiException rejected(Map<String, Object> body) {
        assertThatThrownBy(() -> SearchRequestParser.parse(body, PROPS)).isInstanceOf(ApiException.class);
        try {
            SearchRequestParser.parse(body, PROPS);
        } catch (ApiException ex) {
            return ex;
        }
        throw new AssertionError("应当抛出 ApiException");
    }

    @Test
    void parsesMinimalRequestWithContractDefaults() {
        SearchRequest req = SearchRequestParser.parse(body("query", "  风机机舱灭火器压力异常  "), PROPS);
        assertThat(req.query()).isEqualTo("风机机舱灭火器压力异常");
        assertThat(req.topK()).isEqualTo(5);
        assertThat(req.libraryIds()).isNull();
        assertThat(req.projectId()).isNull();
        assertThat(req.industry()).isNull();
        assertThat(req.domain()).isNull();
        assertThat(req.mandatoryOnly()).isFalse();
        assertThat(req.includeHistory()).isFalse();
        // 契约裁决：自定义标准默认参与检索
        assertThat(req.includeCustomUnverified()).isTrue();
    }

    @Test
    void parsesFullRequestWithFiltersAndIds() {
        Map<String, Object> filters = body(
                "industry", " WIND_POWER ",
                "domain", " 消防与应急 ",
                "mandatoryOnly", true,
                "includeHistory", true,
                "includeCustomUnverified", false);
        SearchRequest req = SearchRequestParser.parse(body(
                "query", "灭火器检查", "libraryIds", List.of("1", "2", "1"), "projectId", "7", "topK", 8,
                "filters", filters), PROPS);
        assertThat(req.libraryIds()).containsExactly(1L, 2L);
        assertThat(req.projectId()).isEqualTo(7L);
        assertThat(req.topK()).isEqualTo(8);
        assertThat(req.industry()).isEqualTo("WIND_POWER");
        assertThat(req.domain()).isEqualTo("消防与应急");
        assertThat(req.mandatoryOnly()).isTrue();
        assertThat(req.includeHistory()).isTrue();
        assertThat(req.includeCustomUnverified()).isFalse();

        // 数字型 projectId 也接受
        assertThat(SearchRequestParser.parse(body("query", "灭火器", "projectId", 12), PROPS).projectId()).isEqualTo(12L);
    }

    @Test
    void rejectsQueryMissingBlankTooShortOrTooLong() {
        assertField(rejected(null), "query");
        assertField(rejected(body("query", "  ")), "query");
        assertField(rejected(body("query", "a")), "query");
        assertField(rejected(body("query", "a".repeat(501))), "query");
        assertField(rejected(body("query", 123)), "query");
        // 恰好 2 与 500 合法
        assertThat(SearchRequestParser.parse(body("query", "ab"), PROPS).query()).isEqualTo("ab");
        assertThat(SearchRequestParser.parse(body("query", "a".repeat(500)), PROPS).query()).hasSize(500);
    }

    @Test
    void rejectsTopKOutOfRangeOrNonInteger() {
        assertField(rejected(body("query", "灭火器", "topK", 9)), "topK");
        assertField(rejected(body("query", "灭火器", "topK", 0)), "topK");
        assertField(rejected(body("query", "灭火器", "topK", -1)), "topK");
        assertField(rejected(body("query", "灭火器", "topK", 5.5)), "topK");
        assertField(rejected(body("query", "灭火器", "topK", "5")), "topK");
        assertThat(SearchRequestParser.parse(body("query", "灭火器", "topK", 1), PROPS).topK()).isEqualTo(1);
        assertThat(SearchRequestParser.parse(body("query", "灭火器", "topK", null), PROPS).topK()).isEqualTo(5);
    }

    @Test
    void rejectsEmptyOrInvalidLibraryIds() {
        ApiException empty = rejected(body("query", "灭火器", "libraryIds", List.of()));
        assertField(empty, "libraryIds");
        assertThat(empty.fieldErrors().get(0).reason()).isEqualTo("libraryIds 不能为空数组；检索全部标准请省略该字段");
        assertField(rejected(body("query", "灭火器", "libraryIds", List.of("abc"))), "libraryIds");
        assertField(rejected(body("query", "灭火器", "libraryIds", List.of("1", "x"))), "libraryIds");
        assertField(rejected(body("query", "灭火器", "libraryIds", List.of(1))), "libraryIds");
        assertField(rejected(body("query", "灭火器", "libraryIds", "1")), "libraryIds");
        // null 视为缺省（全部库）
        assertThat(SearchRequestParser.parse(body("query", "灭火器", "libraryIds", null), PROPS).libraryIds()).isNull();
    }

    @Test
    void rejectsInvalidProjectIdAndFilters() {
        assertField(rejected(body("query", "灭火器", "projectId", "abc")), "projectId");
        assertField(rejected(body("query", "灭火器", "projectId", -3)), "projectId");
        assertField(rejected(body("query", "灭火器", "filters", "x")), "filters");
        assertField(rejected(body("query", "灭火器", "filters", body("industry", 1))), "filters.industry");
        assertField(rejected(body("query", "灭火器", "filters", body("domain", "d".repeat(65)))), "filters.domain");
        assertField(rejected(body("query", "灭火器", "filters", body("mandatoryOnly", "true"))), "filters.mandatoryOnly");
        assertField(rejected(body("query", "灭火器", "filters", body("includeHistory", 1))), "filters.includeHistory");
        assertField(rejected(body("query", "灭火器", "filters", body("includeCustomUnverified", "no"))),
                "filters.includeCustomUnverified");
        // filters 为 null 视为缺省
        SearchRequest req = SearchRequestParser.parse(body("query", "灭火器", "filters", null), PROPS);
        assertThat(req.includeCustomUnverified()).isTrue();
        assertThat(req.includeHistory()).isFalse();
    }

    @Test
    void collectsAllFieldErrorsAtOnceWithRet1001() {
        ApiException ex = rejected(body("query", "a", "topK", 9, "libraryIds", List.of()));
        assertThat(ex.errorCode()).isEqualTo(ErrorCode.RET_1001);
        assertThat(ex.errorCode().httpStatus()).isEqualTo(400);
        assertThat(ex.fieldErrors()).extracting(FieldErrorItem::field).containsExactly("query", "topK", "libraryIds");
    }

    private static void assertField(ApiException ex, String field) {
        assertThat(ex.errorCode()).isEqualTo(ErrorCode.RET_1001);
        assertThat(ex.errorCode().httpStatus()).isEqualTo(400);
        assertThat(ex.fieldErrors()).extracting(FieldErrorItem::field).contains(field);
    }
}
