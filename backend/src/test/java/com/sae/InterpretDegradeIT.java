package com.sae;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.retrieval.support.RetrievalItBase;
import com.sae.support.TestApi;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * F2 解读降级集成测试（m4-spec §7）：REAL 模式但未配置 Key/BaseUrl（模型名非空）→
 * 解析仍 200、aiStatus=NOT_GENERATED、degradeReason=AI_NOT_CONFIGURED、interpretation=null、
 * citations=[]、warnings 含 DEGRADED、suggestedActions 含 RETRY；响应不含 problem+json 与 SAE-AI-* 错误码文本。
 */
class InterpretDegradeIT extends RetrievalItBase {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    /** 与 RetrievalItBase 的阈值覆盖叠加：REAL 模式 + 空 Key/BaseUrl + 非空模型名 → AI_NOT_CONFIGURED。 */
    @DynamicPropertySource
    static void realModeWithoutCredentials(DynamicPropertyRegistry registry) {
        registry.add("sae.ai.mode", () -> "REAL");
        registry.add("sae.ai.api-key", () -> "");
        registry.add("sae.ai.base-url", () -> "");
        registry.add("sae.ai.chat-model", () -> "stub-chat-v0");
        registry.add("sae.ai.embedding-model", () -> "stub-embed-v1");
    }

    @Test
    void interpretWithoutRealModelDegradesToNotGenerated() throws Exception {
        TestApi admin = admin();
        importDemo(admin);
        Long clauseId = jdbcTemplate.queryForObject("""
                SELECT k.id FROM kb_clause k
                JOIN standard_document d ON d.id = k.document_id
                WHERE k.clause_no = 'SYN-LXFD-04-001' AND d.standard_no = ? AND k.deleted_at IS NULL LIMIT 1
                """, Long.class, DEMO_STANDARD_NO);

        admin.post("/api/ai/clause-interpret", Map.of("clauseId", String.valueOf(clauseId),
                "projectId", String.valueOf(demoProjectIdRequired())));
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat(admin.response().getContentType()).contains("application/json");

        assertThat((String) admin.json("$.ai.aiStatus")).isEqualTo("NOT_GENERATED");
        assertThat((Boolean) admin.json("$.ai.degraded")).isTrue();
        assertThat((String) admin.json("$.ai.degradeReason")).isEqualTo("AI_NOT_CONFIGURED");
        assertThat((Boolean) admin.json("$.genericVersion")).isFalse();
        assertThat((Object) admin.json("$.interpretation")).isNull();
        assertThat((List<?>) admin.json("$.ai.citations")).isEmpty();
        List<String> warningCodes = admin.json("$.ai.warnings[*].code");
        assertThat(warningCodes).contains("DEGRADED");
        List<String> actionCodes = admin.json("$.ai.suggestedActions[*].code");
        assertThat(actionCodes).contains("RETRY");
        assertThat((Object) admin.json("$.ai.generatedAt")).isNull();

        // 不出现 problem+json 与 SAE-AI-* 错误码文本（降级矩阵：F2 永不抛错）
        assertThat(admin.body()).doesNotContain("problem+json").doesNotContain("SAE-AI-")
                .doesNotContain("SAE-SYS-5000").doesNotContain("SAE-INT-");

        // ai_call_log 留了一条 FAILED 日志
        Long failedLogs = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM ai_call_log WHERE purpose = 'F2_INTERPRET' AND status = 'FAILED'", Long.class);
        assertThat(failedLogs).isGreaterThanOrEqualTo(1);
    }

    private String demoProjectIdRequired() {
        Long id = jdbcTemplate.queryForObject("SELECT id FROM project WHERE code = 'SYN-WIND-001' LIMIT 1", Long.class);
        if (id == null) {
            throw new AssertionError("演示项目不存在");
        }
        return String.valueOf(id);
    }
}
