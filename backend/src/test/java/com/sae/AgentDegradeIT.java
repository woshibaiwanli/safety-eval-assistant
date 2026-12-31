package com.sae;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.retrieval.support.RetrievalItBase;
import com.sae.support.TestApi;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

/**
 * Agent 降级集成测试（REAL 模式但未配置 Key/BaseUrl、模型名非空 → AI_NOT_CONFIGURED）：
 * POST /api/agent/chat 仍返回 202（不返回 5xx），异步运行最终 FAILED、errorCode=SAE-AI-4005、errorMessage 非空、
 * 仅一条 ERROR 步骤、无 ASSISTANT 消息；轮询 GET /api/agent/runs/{runId} 始终 200；ai_call_log 留 FAILED 记录。
 */
class AgentDegradeIT extends RetrievalItBase {

    /** 与 InterpretDegradeIT 同款：REAL 模式 + 空 Key/BaseUrl + 非空模型名 → resolveProfile.partial → AI_NOT_CONFIGURED。 */
    @DynamicPropertySource
    static void realModeWithoutCredentials(DynamicPropertyRegistry registry) {
        registry.add("sae.ai.mode", () -> "REAL");
        registry.add("sae.ai.api-key", () -> "");
        registry.add("sae.ai.base-url", () -> "");
        registry.add("sae.ai.chat-model", () -> "stub-chat-v0");
        registry.add("sae.ai.embedding-model", () -> "stub-embed-v1");
    }

    @Test
    void chatWithoutRealModelFailsRunWithAi4005Without5xx() throws Exception {
        TestApi assessor = assessor();

        assessor.post("/api/agent/chat", Map.of("message", "现在台账扣分合计是多少？"));
        assertThat(assessor.response().getStatus()).isEqualTo(202);
        assertThat(assessor.response().getContentType()).contains("application/json");
        assertThat(assessor.body()).doesNotContain("problem+json").doesNotContain("SAE-AI-4005");
        String runId = assessor.json("$.runId");
        String sessionId = assessor.json("$.sessionId");

        String state = "PENDING";
        long deadline = System.currentTimeMillis() + 30_000L;
        while (System.currentTimeMillis() < deadline) {
            assessor.get("/api/agent/runs/" + runId);
            assertThat(assessor.response().getStatus()).isEqualTo(200);
            state = assessor.json("$.state");
            if ("FAILED".equals(state) || "SUCCEEDED".equals(state)) {
                break;
            }
            Thread.sleep(250L);
        }
        assertThat(state).isEqualTo("FAILED");
        assertThat((String) assessor.json("$.errorCode")).isEqualTo("SAE-AI-4005");
        String errorMessage = assessor.json("$.errorMessage");
        assertThat(errorMessage).isNotBlank().contains("未配置真实模型").contains("AI_NOT_CONFIGURED");
        assertThat((Object) assessor.json("$.answer")).isNull();
        assertThat((String) assessor.json("$.modelId")).isNotBlank();
        assertThat((String) assessor.json("$.promptVersion")).isEqualTo("agent-react@v1");

        List<Map<String, Object>> steps = assessor.json("$.steps");
        assertThat(steps).hasSize(1);
        assertThat(steps.get(0).get("action")).isEqualTo("ERROR");
        assertThat((String) steps.get(0).get("errorMessage")).isNotBlank().contains("未配置真实模型");
        assertThat(steps.get(0).get("toolName")).isNull();
        assertThat(steps.get(0).get("toolSuccess")).isNull();

        // GET 运行详情始终 200（不出现 5xx / problem+json）
        assertThat(assessor.body()).doesNotContain("problem+json").doesNotContain("SAE-SYS-5000");

        // DB：运行 FAILED + SAE-AI-4005；无 ASSISTANT 消息；ai_call_log 有 FAILED 的 AGENT_CHAT 记录
        long runIdNum = Long.parseLong(runId);
        Map<String, Object> runRow = jdbcTemplate.queryForMap("SELECT * FROM agent_run WHERE id = ?", runIdNum);
        assertThat(runRow.get("state")).isEqualTo("FAILED");
        assertThat(runRow.get("error_code")).isEqualTo("SAE-AI-4005");
        assertThat((String) runRow.get("error_message")).isNotBlank();
        assertThat(runRow.get("finished_at")).isNotNull();
        assertThat(count("SELECT count(*) FROM agent_message WHERE session_id = ? AND role = 'ASSISTANT'",
                Long.parseLong(sessionId))).isZero();
        assertThat(count("SELECT count(*) FROM agent_message WHERE session_id = ? AND role = 'USER'",
                Long.parseLong(sessionId))).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM ai_call_log WHERE purpose = 'AGENT_CHAT' AND ref_type = 'AGENT_RUN' "
                + "AND ref_id = ? AND status = 'FAILED'", runId)).isGreaterThanOrEqualTo(1);
        assertThat(count("SELECT count(*) FROM ai_call_log WHERE purpose = 'AGENT_CHAT' AND ref_id = ? "
                + "AND status = 'SUCCEEDED'", runId)).isZero();
        assertThat(count("SELECT count(*) FROM audit_event WHERE event_type = 'AGENT_RUN_FINISHED' "
                + "AND target_id = ? AND detail->>'state' = 'FAILED' AND detail->>'errorCode' = 'SAE-AI-4005'",
                runId)).isEqualTo(1);
    }
}
