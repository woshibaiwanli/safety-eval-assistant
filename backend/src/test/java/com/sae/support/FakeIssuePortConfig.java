package com.sae.support;

import com.sae.issue.api.IssueReadPort;
import java.math.BigDecimal;
import java.util.List;
import java.util.Map;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 测试专用：{@link IssueReadPort} 的 fake 实现（@Primary 覆盖）。
 *
 * <p>背景：M5 第二批 issue 模块并行开发中，{@code IssueReadPortImpl} 尚未提供；
 * remediation 的集成测试用本 fake（直接 JdbcClient 读 issue 表 + 从 rule_snapshot/slots JSON
 * 取条款与规则信息）替代真实实现，仅被显式 @Import 本类的测试类加载，不污染共享上下文。
 * 当 backend-issue 合入后，@Primary 会让真实实现让位，测试依旧可运行。</p>
 */
@TestConfiguration(proxyBeanMethods = false)
public class FakeIssuePortConfig {

    @Bean
    @Primary
    public IssueReadPort fakeIssueReadPort(JdbcTemplate jdbcTemplate, ObjectMapper objectMapper) {
        return issueId -> {
            List<Map<String, Object>> rows = jdbcTemplate.queryForList("""
                    SELECT project_id, state, evidence_status, normalized_text, clause_id, rule_code,
                           rule_snapshot, quantity, unit, points, points_state, slots, created_by, version
                    FROM issue WHERE id = ? AND deleted_at IS NULL
                    """, issueId);
            if (rows.isEmpty()) {
                return null; // 与真实契约一致：不存在/已软删除 → null
            }
            Map<String, Object> row = rows.get(0);
            JsonNode snapshot = tree(objectMapper, row.get("rule_snapshot"));
            JsonNode slots = tree(objectMapper, row.get("slots"));
            Long clauseId = asLong(row.get("clause_id"));
            return new IssueReadPort.IssueFacts(
                    issueId,
                    asLong(row.get("project_id")),
                    (String) row.get("state"),
                    (String) row.get("evidence_status"),
                    (String) row.get("normalized_text"),
                    clauseId,
                    str(snapshot, "clauseNo"),
                    str(snapshot, "clauseTitle"),
                    str(snapshot, "clauseExcerpt"),
                    (String) row.get("rule_code"),
                    str(snapshot, "ruleLevel"),
                    str(snapshot, "ruleSummary"),
                    asDecimal(row.get("points")),
                    (String) row.get("points_state"),
                    str(slots, "defect"),
                    str(slots, "location"),
                    str(slots, "object"),
                    quantityText(row.get("quantity"), (String) row.get("unit")),
                    asLong(row.get("created_by")),
                    asInt(row.get("version")));
        };
    }

    private static JsonNode tree(ObjectMapper om, Object raw) {
        if (raw == null) {
            return om.readTree("{}");
        }
        return om.readTree(raw.toString());
    }

    private static String str(JsonNode node, String field) {
        JsonNode value = node.path(field);
        // 槽位 JSON 形如 {"defect":{"value":"…","source":"…"}}；普通字符串直接取
        if (value.isObject() && value.path("value").isString()) {
            return value.path("value").asString();
        }
        return value.isString() ? value.asString() : null;
    }

    /** 数量描述：“2 具”风格（单位按 PER_* 映射中文量词，映射不到用原文）。 */
    private static String quantityText(Object quantity, String unit) {
        BigDecimal value = asDecimal(quantity);
        if (value == null) {
            return null;
        }
        String unitText = switch (unit == null ? "" : unit) {
            case "PER_ITEM" -> "具";
            case "PER_PLACE" -> "处";
            case "PER_TIME" -> "次";
            case "PER_PERSON" -> "人";
            default -> unit == null ? "" : unit;
        };
        return value.stripTrailingZeros().toPlainString() + (unitText.isBlank() ? "" : " " + unitText);
    }

    private static Long asLong(Object value) {
        return value == null ? null : ((Number) value).longValue();
    }

    private static int asInt(Object value) {
        return value == null ? 0 : ((Number) value).intValue();
    }

    private static BigDecimal asDecimal(Object value) {
        if (value == null) {
            return null;
        }
        return value instanceof BigDecimal d ? d : new BigDecimal(value.toString());
    }
}
