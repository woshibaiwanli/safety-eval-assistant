package com.sae;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.retrieval.support.RetrievalItBase;
import com.sae.support.TestApi;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * MAX_STEPS 集成测试（独立上下文 sae.agent.max-steps=1，避免污染其它用例）：
 * 提问「多步测试：请连续搜索」→ 第 1 次 kb_search 用尽步数上限 → 强制收尾时 STUB 策略仍请求 kb_search →
 * run state=MAX_STEPS、errorMessage 含「最大步数」、第二步为 ERROR 步骤、无 ASSISTANT 消息、终态写审计。
 */
@TestPropertySource(properties = "sae.agent.max-steps=1")
class AgentMaxStepsIT extends RetrievalItBase {

    @Test
    void reachingMaxStepsEndsRunWithMaxStepsState() throws Exception {
        TestApi admin = admin();
        admin.post("/api/agent/chat", Map.of("message", "多步测试：请连续搜索"));
        assertThat(admin.response().getStatus()).isEqualTo(202);
        String sessionId = admin.json("$.sessionId");
        String runId = admin.json("$.runId");

        // 轮询至终态
        String state = "PENDING";
        long deadline = System.currentTimeMillis() + 30_000L;
        while (System.currentTimeMillis() < deadline) {
            admin.get("/api/agent/runs/" + runId);
            assertThat(admin.response().getStatus()).isEqualTo(200);
            state = admin.json("$.state");
            if ("MAX_STEPS".equals(state) || "SUCCEEDED".equals(state) || "FAILED".equals(state)) {
                break;
            }
            Thread.sleep(250L);
        }
        assertThat(state).isEqualTo("MAX_STEPS");

        assertThat((String) admin.json("$.errorMessage")).contains("最大步数").contains("（1）");
        assertThat((String) admin.json("$.errorCode")).isNull();
        assertThat((Object) admin.json("$.answer")).isNull();
        assertThat((String) admin.json("$.modelId")).isEqualTo("stub-chat-v0");
        assertThat((String) admin.json("$.promptVersion")).isEqualTo("agent-react@v1");

        List<Map<String, Object>> steps = admin.json("$.steps");
        assertThat(steps).hasSize(2);
        Map<String, Object> first = steps.get(0);
        assertThat(first.get("action")).isEqualTo("TOOL_CALL");
        assertThat(first.get("toolName")).isEqualTo("kb_search");
        // 空库检索不报错：观察为 INSUFFICIENT_EVIDENCE（工具调用本身成功）
        assertThat(first.get("toolSuccess")).isEqualTo(true);
        Map<String, Object> firstResult = (Map<String, Object>) first.get("toolResult");
        assertThat(firstResult.get("aiStatus")).isEqualTo("INSUFFICIENT_EVIDENCE");
        Map<String, Object> second = steps.get(1);
        assertThat(second.get("action")).isEqualTo("ERROR");
        assertThat(second.get("errorMessage")).isEqualTo("超过最大步数仍在请求工具调用");
        assertThat(second.get("toolSuccess")).isNull();
        assertThat(second.get("thought")).isNotNull();

        // DB：agent_run 终态 MAX_STEPS
        long runIdNum = Long.parseLong(runId);
        Map<String, Object> runRow = jdbcTemplate.queryForMap("SELECT * FROM agent_run WHERE id = ?", runIdNum);
        assertThat(runRow.get("state")).isEqualTo("MAX_STEPS");
        assertThat((String) runRow.get("error_message")).contains("最大步数");
        assertThat(runRow.get("error_code")).isNull();
        assertThat(runRow.get("final_answer")).isNull();
        assertThat(runRow.get("answer_message_id")).isNull();
        assertThat(((Number) runRow.get("step_count")).intValue()).isEqualTo(2);
        assertThat(runRow.get("finished_at")).isNotNull();
        assertThat(count("SELECT count(*) FROM agent_step WHERE run_id = ?", runIdNum)).isEqualTo(2);
        assertThat(count("SELECT count(*) FROM agent_step WHERE run_id = ? AND action = 'ERROR' "
                + "AND error_message = '超过最大步数仍在请求工具调用'", runIdNum)).isEqualTo(1);
        // 无 ASSISTANT 消息
        assertThat(count("SELECT count(*) FROM agent_message WHERE session_id = ? AND role = 'ASSISTANT'",
                Long.parseLong(sessionId))).isZero();
        // 终态审计
        assertThat(count("SELECT count(*) FROM audit_event WHERE event_type = 'AGENT_RUN_FINISHED' "
                + "AND target_id = ? AND detail->>'state' = 'MAX_STEPS'", runId)).isEqualTo(1);
    }
}
