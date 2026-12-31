package com.sae;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.agent.app.AgentRunExecutor;
import com.sae.auth.domain.Role;
import com.sae.auth.domain.SaePrincipal;
import com.sae.retrieval.support.RetrievalItBase;
import com.sae.support.TestApi;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Agent 核心模块集成测试（m8-spec §6 backend-agent 1–9；真实 PostgreSQL + 真实 STUB 模型/检索/解读/台账服务）：
 *
 * <ol>
 *   <li>工具目录：4 个工具且 schema 完整（按 name 排序）；</li>
 *   <li>知识库检索路径：chat 202 → 轮询 SUCCEEDED → 步骤含 kb_search(成功，tool_result 有 items) 与 FINAL，
 *       answer 含条款号与复核提示；DB 断言 agent_run / agent_step / agent_message / ai_call_log / audit_event；</li>
 *   <li>会话详情与同一会话追问（"规则/扣分"路径 → rule_lookup；answer 含规则编码或计分口径）；</li>
 *   <li>条款解读路径：kb_search 后 clause_interpret，answer 含「解读」与「复核」；</li>
 *   <li>台账路径：ledger_stats，answer 含「扣分合计」；</li>
 *   <li>库外问题：kb_search 观察 INSUFFICIENT_EVIDENCE → final 如实说明未检索到依据 → SUCCEEDED；</li>
 *   <li>取消与启动恢复：PENDING run 取消 → CANCELLED；终态再次取消 409；RUNNING run → recoverInterrupted → FAILED SAE-AGENT-4004；</li>
 *   <li>入参校验与权限：400 AGENT_1001 + fieldErrors / 404 AGENT_2001 / 匿名 401 / ASSESSOR 越权 404 / 列表只看自己。</li>
 * </ol>
 *
 * <p>MAX_STEPS 见 {@link AgentMaxStepsIT}（独立上下文 sae.agent.max-steps=1）；AI 降级见 {@link AgentDegradeIT}。</p>
 */
class AgentIT extends RetrievalItBase {

    private static final String FIRE_QUESTION = "风机机舱里的灭火器压力表不正常，平时也没人检查，该怎么处理？";
    private static final String RULE_FOLLOW_UP = "那它关联什么评分规则，扣分怎么算？";
    private static final String RULE_QUESTION = "SYN-LXFD-04-001 的分值是多少？";
    private static final String INTERPRET_QUESTION = "解读 SYN-LXFD-04-001 的要求";
    private static final String LEDGER_QUESTION = "现在台账扣分合计是多少？";
    private static final String OUT_OF_LIBRARY_QUESTION = "煤矿瓦斯抽采达标评判怎么做？";
    private static final Set<String> TERMINAL_STATES = Set.of("SUCCEEDED", "FAILED", "CANCELLED", "MAX_STEPS");

    @Autowired
    private AgentRunExecutor agentRunExecutor;

    // ================================================================== 辅助

    /** 轮询运行直到终态（250ms 间隔，最长 30s）；返回时 api 的上次响应即 GET /api/agent/runs/{runId} 的结果。 */
    private String awaitRun(TestApi api, String runId) throws Exception {
        long deadline = System.currentTimeMillis() + 30_000L;
        String state = "PENDING";
        while (System.currentTimeMillis() < deadline) {
            api.get("/api/agent/runs/" + runId);
            assertThat(api.response().getStatus()).as("GET 运行详情应 200，body=%s", api.body()).isEqualTo(200);
            state = api.json("$.state");
            if (TERMINAL_STATES.contains(state)) {
                return state;
            }
            Thread.sleep(250L);
        }
        throw new AssertionError("等待 Agent 运行结束超时 runId=" + runId + " state=" + state + " body=" + api.body());
    }

    /** 发起对话并断言 202（返回时 api 的上次响应即 202 响应体）。 */
    private void chat(TestApi api, Map<String, Object> body) throws Exception {
        api.post("/api/agent/chat", body);
        assertThat(api.response().getStatus()).as("chat 应 202，body=%s", api.body()).isEqualTo(202);
        assertThat(api.response().getContentType()).contains("application/json");
    }

    private Long adminId() {
        return jdbcTemplate.queryForObject("SELECT id FROM app_user WHERE username = 'admin'", Long.class);
    }

    private Long assessorId() {
        return jdbcTemplate.queryForObject("SELECT id FROM app_user WHERE username = 'assessor'", Long.class);
    }

    private static Map<String, Object> body(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    @SuppressWarnings("unchecked")
    private static List<Map<String, Object>> asMapList(Object value) {
        assertThat(value).isInstanceOf(List.class);
        return (List<Map<String, Object>>) value;
    }

    private static Map<String, Object> stepByTool(List<Map<String, Object>> steps, String toolName) {
        return steps.stream().filter(s -> toolName.equals(s.get("toolName"))).findFirst()
                .orElseThrow(() -> new AssertionError("步骤中缺少工具 " + toolName + "，steps=" + steps));
    }

    // ================================================================== 1. 工具目录

    @Test
    void toolsListReturnsFourToolsWithCompleteSchema() throws Exception {
        TestApi assessor = assessor();

        assessor.get("/api/agent/tools");

        assertThat(assessor.response().getStatus()).isEqualTo(200);
        List<String> names = assessor.json("$.items[*].name");
        assertThat(names).containsExactly("clause_interpret", "kb_search", "ledger_stats", "rule_lookup");
        List<String> descriptions = assessor.json("$.items[*].description");
        assertThat(descriptions).hasSize(4).allSatisfy(d -> assertThat((String) d).isNotBlank());

        // kb_search：query(STRING 必填) + topK(INTEGER 可选)
        assertThat((List<?>) assessor.json("$.items[1].parameters")).hasSize(2);
        assertThat((String) assessor.json("$.items[1].parameters[0].name")).isEqualTo("query");
        assertThat((String) assessor.json("$.items[1].parameters[0].type")).isEqualTo("STRING");
        assertThat((Boolean) assessor.json("$.items[1].parameters[0].required")).isTrue();
        assertThat((String) assessor.json("$.items[1].parameters[0].description")).isNotBlank();
        assertThat((Object) assessor.json("$.items[1].parameters[0].enumValues")).isNull();
        assertThat((String) assessor.json("$.items[1].parameters[1].name")).isEqualTo("topK");
        assertThat((String) assessor.json("$.items[1].parameters[1].type")).isEqualTo("INTEGER");
        assertThat((Boolean) assessor.json("$.items[1].parameters[1].required")).isFalse();

        // clause_interpret：clauseId(必填) + projectId(可选) + supplement(可选)
        List<String> interpretParamNames = assessor.json("$.items[0].parameters[*].name");
        assertThat(interpretParamNames).containsExactly("clauseId", "projectId", "supplement");
        List<Boolean> interpretParamRequired = assessor.json("$.items[0].parameters[*].required");
        assertThat(interpretParamRequired).containsExactly(true, false, false);

        // ledger_stats：projectId(可选)；rule_lookup：clauseId(必填)
        List<String> ledgerParamNames = assessor.json("$.items[2].parameters[*].name");
        assertThat(ledgerParamNames).containsExactly("projectId");
        List<String> ruleParamNames = assessor.json("$.items[3].parameters[*].name");
        assertThat(ruleParamNames).containsExactly("clauseId");
        assertThat((Boolean) assessor.json("$.items[3].parameters[0].required")).isTrue();
    }

    // ================================================================== 2. 检索路径 + 全链路落库

    @Test
    void kbSearchChatSucceedsAndPersistsRunStepsMessagesAndAudit() throws Exception {
        TestApi admin = admin();
        Long adminId = adminId();
        importDemoAndAwaitIndex(admin);

        chat(admin, body("message", FIRE_QUESTION));
        String sessionId = admin.json("$.sessionId");
        String runId = admin.json("$.runId");
        assertThat((String) admin.json("$.state")).isEqualTo("PENDING");
        assertThat(sessionId).matches("\\d+");
        assertThat(runId).matches("\\d+");

        assertThat(awaitRun(admin, runId)).isEqualTo("SUCCEEDED");

        // 运行详情
        String answer = admin.json("$.answer");
        List<Map<String, Object>> steps = asMapList(admin.json("$.steps"));
        assertThat(steps).hasSizeGreaterThanOrEqualTo(2);
        assertThat((String) admin.json("$.sessionId")).isEqualTo(sessionId);
        assertThat((String) admin.json("$.input")).isEqualTo(FIRE_QUESTION);
        assertThat((String) admin.json("$.errorCode")).isNull();
        assertThat((String) admin.json("$.errorMessage")).isNull();
        assertThat((String) admin.json("$.modelId")).isEqualTo("stub-chat-v0");
        assertThat((String) admin.json("$.promptVersion")).isEqualTo("agent-react@v1");
        assertThat((Integer) admin.json("$.stepCount")).isEqualTo(steps.size());
        int totalTokens = admin.json("$.totalTokens");
        assertThat(totalTokens).isPositive();
        assertThat((Boolean) admin.json("$.cancelRequested")).isFalse();
        assertThat((String) admin.json("$.createdAt")).endsWith("+08:00");
        assertThat((String) admin.json("$.startedAt")).endsWith("+08:00");
        assertThat((String) admin.json("$.finishedAt")).endsWith("+08:00");

        // 第 1 步：kb_search 成功，观察含检索到的条款
        Map<String, Object> first = steps.get(0);
        assertThat(first.get("action")).isEqualTo("TOOL_CALL");
        assertThat(first.get("toolName")).isEqualTo("kb_search");
        assertThat(first.get("toolSuccess")).isEqualTo(true);
        assertThat(first.get("thought")).isNotNull();
        assertThat((String) first.get("observationSummary")).isNotBlank();
        assertThat(((Number) first.get("durationMs")).longValue()).isGreaterThanOrEqualTo(0L);
        Map<String, Object> firstArgs = (Map<String, Object>) first.get("toolArguments");
        assertThat(firstArgs.get("query")).isEqualTo(FIRE_QUESTION);
        Map<String, Object> firstResult = (Map<String, Object>) first.get("toolResult");
        assertThat(firstResult.get("aiStatus")).isEqualTo("GENERATED_DRAFT");
        assertThat(firstResult.get("note")).isEqualTo("AI 匹配草案，需人工复核");
        List<Map<String, Object>> items = asMapList(firstResult.get("items"));
        assertThat(items).isNotEmpty();
        assertThat(items.get(0).get("clauseNo")).isEqualTo("SYN-LXFD-04-001");
        assertThat((String) items.get(0).get("quote")).isNotBlank();

        // 最后一步：FINAL
        Map<String, Object> last = steps.get(steps.size() - 1);
        assertThat(last.get("action")).isEqualTo("FINAL");
        assertThat(last.get("observationSummary")).isEqualTo(answer.substring(0, Math.min(120, answer.length())));

        // 最终答复：含条款号与复核提示
        assertThat(answer).contains("SYN-LXFD-04-001").contains("复核");

        // DB：agent_run
        long runIdNum = Long.parseLong(runId);
        Map<String, Object> runRow = jdbcTemplate.queryForMap("SELECT * FROM agent_run WHERE id = ?", runIdNum);
        assertThat(runRow.get("state")).isEqualTo("SUCCEEDED");
        assertThat(runRow.get("final_answer")).isEqualTo(answer);
        assertThat(((Number) runRow.get("step_count")).intValue()).isEqualTo(steps.size());
        assertThat(((Number) runRow.get("total_tokens")).intValue()).isEqualTo(totalTokens);
        assertThat(runRow.get("model_id")).isEqualTo("stub-chat-v0");
        assertThat(runRow.get("prompt_version")).isEqualTo("agent-react@v1");
        assertThat(runRow.get("error_code")).isNull();
        assertThat(runRow.get("error_message")).isNull();
        assertThat(runRow.get("answer_message_id")).isNotNull();
        assertThat(runRow.get("input_message_id")).isNotNull();
        assertThat(runRow.get("started_at")).isNotNull();
        assertThat(runRow.get("finished_at")).isNotNull();
        assertThat(((Number) runRow.get("created_by")).longValue()).isEqualTo(adminId);
        assertThat(runRow.get("cancel_requested")).isEqualTo(false);

        // DB：agent_step（≥2 行，首步 kb_search 成功且 tool_result 有 items）
        long sessionIdNum = Long.parseLong(sessionId);
        assertThat(count("SELECT count(*) FROM agent_step WHERE run_id = ?", runIdNum)).isEqualTo(steps.size());
        Map<String, Object> toolStep = jdbcTemplate.queryForMap(
                "SELECT seq, action, tool_name, tool_success, tool_arguments->>'query' AS q, "
                        + "tool_result->'items'->0->>'clauseNo' AS clause_no, observation_summary "
                        + "FROM agent_step WHERE run_id = ? AND seq = 1", runIdNum);
        assertThat(((Number) toolStep.get("seq")).intValue()).isEqualTo(1);
        assertThat(toolStep.get("action")).isEqualTo("TOOL_CALL");
        assertThat(toolStep.get("tool_name")).isEqualTo("kb_search");
        assertThat(toolStep.get("tool_success")).isEqualTo(true);
        assertThat(toolStep.get("q")).isEqualTo(FIRE_QUESTION);
        assertThat(toolStep.get("clause_no")).isEqualTo("SYN-LXFD-04-001");
        assertThat((String) toolStep.get("observation_summary")).isNotBlank();
        Map<String, Object> finalStep = jdbcTemplate.queryForMap(
                "SELECT action, tool_name, observation_summary FROM agent_step WHERE run_id = ? ORDER BY seq DESC LIMIT 1",
                runIdNum);
        assertThat(finalStep.get("action")).isEqualTo("FINAL");
        assertThat(finalStep.get("tool_name")).isNull();

        // DB：agent_message（USER + ASSISTANT；ASSISTANT 关联 run_id；USER 不关联）
        List<Map<String, Object>> messages = jdbcTemplate.queryForList(
                "SELECT id, role, content, run_id FROM agent_message WHERE session_id = ? ORDER BY id ASC",
                sessionIdNum);
        assertThat(messages).hasSize(2);
        assertThat(messages.get(0).get("role")).isEqualTo("USER");
        assertThat(messages.get(0).get("content")).isEqualTo(FIRE_QUESTION);
        assertThat(messages.get(0).get("run_id")).isNull();
        assertThat(messages.get(1).get("role")).isEqualTo("ASSISTANT");
        assertThat(messages.get(1).get("content")).isEqualTo(answer);
        assertThat(((Number) messages.get(1).get("run_id")).longValue()).isEqualTo(runIdNum);
        assertThat(((Number) runRow.get("answer_message_id")).longValue())
                .isEqualTo(((Number) messages.get(1).get("id")).longValue());
        assertThat(((Number) runRow.get("input_message_id")).longValue())
                .isEqualTo(((Number) messages.get(0).get("id")).longValue());
        Map<String, Object> sessionRow = jdbcTemplate.queryForMap("SELECT * FROM agent_session WHERE id = ?", sessionIdNum);
        assertThat(sessionRow.get("title")).isEqualTo(FIRE_QUESTION.substring(0, 30));
        assertThat(sessionRow.get("project_id")).isNull();
        assertThat(((Number) sessionRow.get("message_count")).intValue()).isEqualTo(2);
        assertThat(sessionRow.get("model_id")).isEqualTo("stub-chat-v0");

        // DB：ai_call_log（purpose=AGENT_CHAT、ref_type=AGENT_RUN、ref_id=runId；至少两轮：工具调用 + 收尾）
        assertThat(count("SELECT count(*) FROM ai_call_log WHERE purpose = 'AGENT_CHAT' AND ref_type = 'AGENT_RUN' "
                + "AND ref_id = ? AND status = 'SUCCEEDED' AND prompt_key = 'agent-react' "
                + "AND prompt_version = 'agent-react@v1' AND actor_id = ?", runId, adminId))
                .isGreaterThanOrEqualTo(2);
        assertThat(count("SELECT count(*) FROM ai_call_log WHERE purpose = 'AGENT_CHAT' AND ref_id = ?",
                runId)).isEqualTo(count("SELECT count(*) FROM ai_call_log WHERE purpose = 'AGENT_CHAT' AND ref_id = ? "
                + "AND status = 'SUCCEEDED'", runId));

        // DB：审计 AGENT_RUN_FINISHED（actor=run.createdBy，detail 含 state/stepCount/totalTokens）
        Map<String, Object> audit = jdbcTemplate.queryForMap(
                "SELECT actor_id, actor_username, target_type, target_id, summary, detail->>'state' AS state, "
                        + "detail->>'stepCount' AS step_count, detail->>'totalTokens' AS total_tokens, "
                        + "detail->>'sessionId' AS session_id "
                        + "FROM audit_event WHERE event_type = 'AGENT_RUN_FINISHED' AND target_id = ?",
                runId);
        assertThat(((Number) audit.get("actor_id")).longValue()).isEqualTo(adminId);
        assertThat(audit.get("actor_username")).isEqualTo("admin");
        assertThat(audit.get("target_type")).isEqualTo("AGENT_RUN");
        assertThat(audit.get("state")).isEqualTo("SUCCEEDED");
        assertThat(audit.get("step_count")).isEqualTo(String.valueOf(steps.size()));
        assertThat(audit.get("total_tokens")).isEqualTo(String.valueOf(totalTokens));
        assertThat(audit.get("session_id")).isEqualTo(sessionId);
    }

    // ================================================================== 3. 会话详情 + 追问（规则路径）

    @Test
    void sessionDetailAndFollowUpQuestionInSameSession() throws Exception {
        TestApi admin = admin();
        importDemoAndAwaitIndex(admin);
        TestApi assessor = assessor();
        Long assessorId = assessorId();

        chat(assessor, body("message", FIRE_QUESTION));
        String sessionId = assessor.json("$.sessionId");
        String runId1 = assessor.json("$.runId");
        assertThat(awaitRun(assessor, runId1)).isEqualTo("SUCCEEDED");
        String answer1 = assessor.json("$.answer");
        assertThat(answer1).contains("SYN-LXFD-04-001");

        // 同一会话追问：规则/扣分口径 → kb_search + rule_lookup
        chat(assessor, body("sessionId", sessionId, "message", RULE_FOLLOW_UP));
        assertThat((String) assessor.json("$.sessionId")).isEqualTo(sessionId);
        String runId2 = assessor.json("$.runId");
        assertThat(runId2).isNotEqualTo(runId1);
        assertThat(awaitRun(assessor, runId2)).isEqualTo("SUCCEEDED");

        String answer2 = assessor.json("$.answer");
        assertThat(answer2).contains("评分规则").contains("复核");
        List<Map<String, Object>> steps2 = asMapList(assessor.json("$.steps"));
        List<String> toolNames2 = assessor.json("$.steps[*].toolName");
        assertThat(toolNames2).contains("kb_search", "rule_lookup");
        Map<String, Object> ruleStep2 = stepByTool(steps2, "rule_lookup");
        assertThat(ruleStep2.get("toolSuccess")).isEqualTo(true);
        Map<String, Object> ruleArgs2 = (Map<String, Object>) ruleStep2.get("toolArguments");
        assertThat((String) ruleArgs2.get("clauseId")).matches("\\d+");
        Map<String, Object> ruleResult2 = (Map<String, Object>) ruleStep2.get("toolResult");
        assertThat(ruleResult2.get("rules")).isInstanceOf(List.class);
        assertThat((String) ruleResult2.get("note")).isNotBlank();
        assertThat(stepByTool(steps2, "kb_search").get("toolSuccess")).isEqualTo(true);

        // 明确指向演示条款的规则问题：kb_search 精确命中 SYN-LXFD-04-001 → rule_lookup 返回 R-FIRE-001（固定分口径）
        chat(assessor, body("sessionId", sessionId, "message", RULE_QUESTION));
        assertThat((String) assessor.json("$.sessionId")).isEqualTo(sessionId);
        String runId3 = assessor.json("$.runId");
        assertThat(runId3).isNotEqualTo(runId2);
        assertThat(awaitRun(assessor, runId3)).isEqualTo("SUCCEEDED");
        String answer3 = assessor.json("$.answer");
        assertThat(answer3).contains("R-FIRE-001").containsAnyOf("固定分", "计 1 分");
        List<Map<String, Object>> steps3 = asMapList(assessor.json("$.steps"));
        List<String> toolNames3 = assessor.json("$.steps[*].toolName");
        assertThat(toolNames3).contains("kb_search", "rule_lookup");
        Map<String, Object> kbStep3 = stepByTool(steps3, "kb_search");
        assertThat(kbStep3.get("toolSuccess")).isEqualTo(true);
        assertThat(String.valueOf(((Map<String, Object>) kbStep3.get("toolArguments")).get("query")))
                .contains("SYN-LXFD-04-001");
        Map<String, Object> ruleStep3 = stepByTool(steps3, "rule_lookup");
        assertThat(ruleStep3.get("toolSuccess")).isEqualTo(true);
        Map<String, Object> ruleResult3 = (Map<String, Object>) ruleStep3.get("toolResult");
        List<Map<String, Object>> rules3 = asMapList(ruleResult3.get("rules"));
        assertThat(rules3).isNotEmpty();
        assertThat(rules3.get(0).get("ruleCode")).isEqualTo("R-FIRE-001");
        assertThat(rules3.get(0).get("ruleVersion")).isEqualTo(1);
        assertThat((String) rules3.get(0).get("summary")).contains("固定分");
        assertThat(ruleResult3.get("note")).isEqualTo("规则仅展示，分值由规则引擎在问题单/台账中计算，本工具不产出分值");

        // 会话详情：6 条消息 + 3 条运行（id 倒序）
        assessor.get("/api/agent/sessions/" + sessionId);
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((String) assessor.json("$.session.sessionId")).isEqualTo(sessionId);
        assertThat((String) assessor.json("$.session.title")).isEqualTo(FIRE_QUESTION.substring(0, 30));
        assertThat((String) assessor.json("$.session.createdBy")).isEqualTo(String.valueOf(assessorId));
        assertThat((Integer) assessor.json("$.session.messageCount")).isEqualTo(6);

        List<Map<String, Object>> messages = asMapList(assessor.json("$.messages"));
        assertThat(messages).hasSize(6);
        List<String> messageRoles = assessor.json("$.messages[*].role");
        assertThat(messageRoles).containsExactly("USER", "ASSISTANT", "USER", "ASSISTANT", "USER", "ASSISTANT");
        List<String> messageContents = assessor.json("$.messages[*].content");
        assertThat(messageContents).containsExactly(FIRE_QUESTION, answer1, RULE_FOLLOW_UP, answer2,
                RULE_QUESTION, answer3);
        assertThat((Object) messages.get(0).get("runId")).isNull();
        assertThat(messages.get(1).get("runId")).isEqualTo(runId1);
        assertThat((Object) messages.get(2).get("runId")).isNull();
        assertThat(messages.get(3).get("runId")).isEqualTo(runId2);
        assertThat((Object) messages.get(4).get("runId")).isNull();
        assertThat(messages.get(5).get("runId")).isEqualTo(runId3);
        assertThat((String) messages.get(0).get("createdAt")).endsWith("+08:00");

        List<Map<String, Object>> runs = asMapList(assessor.json("$.runs"));
        assertThat(runs).hasSize(3);
        assertThat(runs.get(0).get("runId")).isEqualTo(runId3);
        assertThat(runs.get(0).get("state")).isEqualTo("SUCCEEDED");
        assertThat(runs.get(0).get("stepCount")).isEqualTo(steps3.size());
        assertThat((Object) runs.get(0).get("errorCode")).isNull();
        assertThat((String) runs.get(0).get("createdAt")).endsWith("+08:00");
        assertThat((String) runs.get(0).get("finishedAt")).endsWith("+08:00");
        assertThat(runs.get(1).get("runId")).isEqualTo(runId2);
        assertThat(runs.get(1).get("state")).isEqualTo("SUCCEEDED");
        assertThat(runs.get(1).get("stepCount")).isEqualTo(steps2.size());
        assertThat(runs.get(2).get("runId")).isEqualTo(runId1);
        assertThat(runs.get(2).get("state")).isEqualTo("SUCCEEDED");

        // DB：三条运行均 SUCCEEDED；会话 message_count=6；追问运行包含多轮 AGENT_CHAT 留痕
        assertThat(count("SELECT count(*) FROM agent_run WHERE session_id = ? AND state = 'SUCCEEDED'",
                Long.parseLong(sessionId))).isEqualTo(3);
        assertThat(count("SELECT count(*) FROM agent_message WHERE session_id = ?",
                Long.parseLong(sessionId))).isEqualTo(6);
        assertThat(count("SELECT count(*) FROM ai_call_log WHERE purpose = 'AGENT_CHAT' AND ref_id = ?", runId2))
                .isGreaterThanOrEqualTo(3);
        assertThat(count("SELECT count(*) FROM ai_call_log WHERE purpose = 'AGENT_CHAT' AND ref_id = ?", runId3))
                .isGreaterThanOrEqualTo(3);
        assertThat(count("SELECT count(*) FROM audit_event WHERE event_type = 'AGENT_RUN_FINISHED' "
                + "AND target_id IN (?, ?, ?)", runId1, runId2, runId3)).isEqualTo(3);
    }

    // ================================================================== 4. 条款解读路径

    @Test
    void clauseInterpretPathUsesKbSearchThenClauseInterpret() throws Exception {
        TestApi admin = admin();
        importDemoAndAwaitIndex(admin);

        chat(admin, body("message", INTERPRET_QUESTION));
        String runId = admin.json("$.runId");
        assertThat(awaitRun(admin, runId)).isEqualTo("SUCCEEDED");

        String answer = admin.json("$.answer");
        List<Map<String, Object>> steps = asMapList(admin.json("$.steps"));
        List<String> toolNames = admin.json("$.steps[*].toolName");
        assertThat(toolNames).contains("kb_search", "clause_interpret");

        Map<String, Object> kbStep = stepByTool(steps, "kb_search");
        assertThat(kbStep.get("toolSuccess")).isEqualTo(true);
        Map<String, Object> interpretStep = stepByTool(steps, "clause_interpret");
        assertThat(interpretStep.get("toolSuccess")).isEqualTo(true);
        assertThat(interpretStep.get("action")).isEqualTo("TOOL_CALL");
        Map<String, Object> interpretArgs = (Map<String, Object>) interpretStep.get("toolArguments");
        assertThat((String) interpretArgs.get("clauseId")).matches("\\d+");
        Map<String, Object> interpretResult = (Map<String, Object>) interpretStep.get("toolResult");
        assertThat(interpretResult.get("aiStatus")).isEqualTo("GENERATED_DRAFT");
        assertThat(interpretResult.get("genericVersion")).isEqualTo(true);
        assertThat((String) interpretResult.get("applicableScope")).isNotBlank();
        assertThat(asMapList(interpretResult.get("requirementPoints"))).isNotEmpty();
        assertThat(asMapList(interpretResult.get("checklist"))).isNotEmpty();
        assertThat(interpretResult.get("note")).isEqualTo("AI 解读草案，需人工复核");

        assertThat(answer).contains("解读").contains("复核");

        // DB：clause_interpret 步骤成功落库；F2 解读真实调用留痕
        Map<String, Object> stepRow = jdbcTemplate.queryForMap(
                "SELECT tool_name, tool_success, tool_result->>'aiStatus' AS ai_status, "
                        + "tool_result->'requirementPoints'->0->>'text' AS first_point "
                        + "FROM agent_step WHERE run_id = ? AND tool_name = 'clause_interpret'", Long.parseLong(runId));
        assertThat(stepRow.get("tool_success")).isEqualTo(true);
        assertThat(stepRow.get("ai_status")).isEqualTo("GENERATED_DRAFT");
        assertThat((String) stepRow.get("first_point")).isNotBlank();
        assertThat(count("SELECT count(*) FROM ai_call_log WHERE purpose = 'F2_INTERPRET' "
                + "AND status = 'SUCCEEDED'")).isGreaterThanOrEqualTo(1);
        assertThat(count("SELECT count(*) FROM ai_call_log WHERE purpose = 'AGENT_CHAT' AND ref_id = ?", runId))
                .isGreaterThanOrEqualTo(3);
    }

    // ================================================================== 5. 台账路径

    @Test
    void ledgerStatsPathAnswersWithLedgerTotals() throws Exception {
        TestApi admin = admin();

        chat(admin, body("message", LEDGER_QUESTION));
        String runId = admin.json("$.runId");
        assertThat(awaitRun(admin, runId)).isEqualTo("SUCCEEDED");

        String answer = admin.json("$.answer");
        assertThat(answer).contains("扣分合计");
        List<Map<String, Object>> steps = asMapList(admin.json("$.steps"));
        assertThat(steps).hasSize(2);
        Map<String, Object> first = steps.get(0);
        assertThat(first.get("action")).isEqualTo("TOOL_CALL");
        assertThat(first.get("toolName")).isEqualTo("ledger_stats");
        assertThat(first.get("toolSuccess")).isEqualTo(true);
        Map<String, Object> result = (Map<String, Object>) first.get("toolResult");
        assertThat(result.get("projectId")).isNull();
        assertThat(result.get("confirmedCount")).isEqualTo(0);
        assertThat(((Number) result.get("totalDeduction")).intValue()).isZero();
        assertThat(asMapList(result.get("byType"))).isEmpty();
        assertThat(steps.get(1).get("action")).isEqualTo("FINAL");

        // tool_arguments 落库为 JSONB 空对象
        Map<String, Object> stepRow = jdbcTemplate.queryForMap(
                "SELECT tool_arguments::text AS args, tool_result->>'confirmedCount' AS confirmed "
                        + "FROM agent_step WHERE run_id = ? AND seq = 1", Long.parseLong(runId));
        assertThat(stepRow.get("args")).isEqualTo("{}");
        assertThat(stepRow.get("confirmed")).isEqualTo("0");
    }

    // ================================================================== 6. 库外问题

    @Test
    void outOfLibraryQuestionReportsInsufficientEvidence() throws Exception {
        TestApi admin = admin();
        importDemoAndAwaitIndex(admin);

        chat(admin, body("message", OUT_OF_LIBRARY_QUESTION));
        String runId = admin.json("$.runId");
        assertThat(awaitRun(admin, runId)).isEqualTo("SUCCEEDED");

        String answer = admin.json("$.answer");
        assertThat(answer).contains("未在已发布标准库中检索到足够可靠的依据").contains("建议补充关键词");
        List<Map<String, Object>> steps = asMapList(admin.json("$.steps"));
        Map<String, Object> kbStep = steps.get(0);
        assertThat(kbStep.get("toolName")).isEqualTo("kb_search");
        assertThat(kbStep.get("toolSuccess")).isEqualTo(true);
        Map<String, Object> result = (Map<String, Object>) kbStep.get("toolResult");
        assertThat(result.get("aiStatus")).isEqualTo("INSUFFICIENT_EVIDENCE");
        assertThat((String) result.get("insufficientReason")).isNotBlank();
        assertThat(asMapList(result.get("items"))).isEmpty();
        assertThat(steps.get(steps.size() - 1).get("action")).isEqualTo("FINAL");

        Map<String, Object> stepRow = jdbcTemplate.queryForMap(
                "SELECT tool_result->>'aiStatus' AS ai_status, tool_result->>'insufficientReason' AS reason "
                        + "FROM agent_step WHERE run_id = ? AND seq = 1", Long.parseLong(runId));
        assertThat(stepRow.get("ai_status")).isEqualTo("INSUFFICIENT_EVIDENCE");
        assertThat((String) stepRow.get("reason")).isNotBlank();
    }

    // ================================================================== 7. 取消 + 启动恢复

    @Test
    void cancelPendingRunThenSubmitCompletesCancelledAndRecoveryMarksRunningFailed() throws Exception {
        TestApi admin = admin();
        Long adminId = adminId();

        // 构造 PENDING 运行（会话 + 用户消息 + 运行）
        Long sessionId = jdbcTemplate.queryForObject(
                "INSERT INTO agent_session (title, created_by) VALUES ('取消测试会话', ?) RETURNING id",
                Long.class, adminId);
        Long messageId = jdbcTemplate.queryForObject(
                "INSERT INTO agent_message (session_id, role, content) VALUES (?, 'USER', ?) RETURNING id",
                Long.class, sessionId, LEDGER_QUESTION);
        Long runId = jdbcTemplate.queryForObject(
                "INSERT INTO agent_run (session_id, state, input_message_id, created_by) "
                        + "VALUES (?, 'PENDING', ?, ?) RETURNING id",
                Long.class, sessionId, messageId, adminId);

        // 取消接口：PENDING → 200 {runId, state:"PENDING", cancelRequested:true}；重复调用幂等 200
        admin.post("/api/agent/runs/" + runId + "/cancel", Map.of());
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.runId")).isEqualTo(String.valueOf(runId));
        assertThat((String) admin.json("$.state")).isEqualTo("PENDING");
        assertThat((Boolean) admin.json("$.cancelRequested")).isTrue();
        admin.post("/api/agent/runs/" + runId + "/cancel", Map.of());
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((Boolean) admin.json("$.cancelRequested")).isTrue();
        assertThat(jdbcTemplate.queryForObject("SELECT cancel_requested FROM agent_run WHERE id = ?",
                Boolean.class, runId)).isTrue();

        // 以当前登录管理员身份提交执行：循环在首次模型调用前检测到取消 → CANCELLED
        int epoch = sessionEpochOf("admin");
        SaePrincipal principal = new SaePrincipal(adminId, "admin", "系统管理员", Role.ADMIN, false, epoch);
        SecurityContext context = SecurityContextHolder.createEmptyContext();
        context.setAuthentication(UsernamePasswordAuthenticationToken.authenticated(principal, null,
                List.of(new SimpleGrantedAuthority("ROLE_ADMIN"))));
        agentRunExecutor.submit(runId, context);

        assertThat(awaitRun(admin, String.valueOf(runId))).isEqualTo("CANCELLED");
        assertThat((String) admin.json("$.errorMessage")).isEqualTo("用户已取消");
        assertThat((Object) admin.json("$.errorCode")).isNull();
        assertThat((Object) admin.json("$.answer")).isNull();
        assertThat((List<?>) admin.json("$.steps")).isEmpty();
        assertThat((Boolean) admin.json("$.cancelRequested")).isTrue();
        Map<String, Object> cancelled = jdbcTemplate.queryForMap("SELECT * FROM agent_run WHERE id = ?", runId);
        assertThat(cancelled.get("state")).isEqualTo("CANCELLED");
        assertThat(cancelled.get("error_message")).isEqualTo("用户已取消");
        assertThat(cancelled.get("finished_at")).isNotNull();
        assertThat(count("SELECT count(*) FROM agent_message WHERE session_id = ? AND role = 'ASSISTANT'",
                sessionId)).isZero();
        assertThat(count("SELECT count(*) FROM audit_event WHERE event_type = 'AGENT_RUN_FINISHED' "
                + "AND target_id = ? AND detail->>'state' = 'CANCELLED'", String.valueOf(runId))).isEqualTo(1);

        // 终态再次取消 → 409 SAE-AGENT-2002
        admin.post("/api/agent/runs/" + runId + "/cancel", Map.of());
        assertProblem(admin, 409, "SAE-AGENT-2002");

        // 启动恢复：遗留 RUNNING 运行 → FAILED + SAE-AGENT-4004
        Long runningRunId = jdbcTemplate.queryForObject(
                "INSERT INTO agent_run (session_id, state, input_message_id, created_by, started_at) "
                        + "VALUES (?, 'RUNNING', ?, ?, now()) RETURNING id",
                Long.class, sessionId, messageId, adminId);
        int recovered = agentRunExecutor.recoverInterrupted();
        assertThat(recovered).isEqualTo(1);
        Map<String, Object> recoveredRow = jdbcTemplate.queryForMap("SELECT * FROM agent_run WHERE id = ?", runningRunId);
        assertThat(recoveredRow.get("state")).isEqualTo("FAILED");
        assertThat(recoveredRow.get("error_code")).isEqualTo("SAE-AGENT-4004");
        assertThat(recoveredRow.get("error_message")).isEqualTo("服务重启导致执行中断，请重新发起");
        assertThat(recoveredRow.get("finished_at")).isNotNull();

        admin.get("/api/agent/runs/" + runningRunId);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.state")).isEqualTo("FAILED");
        assertThat((String) admin.json("$.errorCode")).isEqualTo("SAE-AGENT-4004");
        assertThat((String) admin.json("$.errorMessage")).contains("服务重启");
    }

    // ================================================================== 8. 校验与权限

    @Test
    void validationAndPermissions() throws Exception {
        TestApi admin = admin();
        TestApi assessor = assessor();
        TestApi anon = newApi();
        Long adminId = adminId();
        Long assessorId = assessorId();

        // 匿名 → 401
        anon.get("/api/agent/tools");
        assertProblem(anon, 401, "SAE-AUTH-3001");
        anon.get("/api/agent/sessions");
        assertProblem(anon, 401, "SAE-AUTH-3001");
        anon.post("/api/agent/chat", Map.of("message", "你好"));
        assertProblem(anon, 401, "SAE-AUTH-3001");
        anon.post("/api/agent/sessions", Map.of());
        assertProblem(anon, 401, "SAE-AUTH-3001");

        // chat 入参校验 → 400 SAE-AGENT-1001 + fieldErrors
        assessor.post("/api/agent/chat", Map.of("message", "   "));
        assertProblem(assessor, 400, "SAE-AGENT-1001");
        List<String> fieldErrors = assessor.json("$.fieldErrors[*].field");
        assertThat(fieldErrors).contains("message");
        assessor.post("/api/agent/chat", Map.of("message", "长".repeat(2001)));
        assertProblem(assessor, 400, "SAE-AGENT-1001");
        fieldErrors = assessor.json("$.fieldErrors[*].field");
        assertThat(fieldErrors).contains("message");
        assessor.post("/api/agent/chat", Map.of("sessionId", "abc", "message", "你好"));
        assertProblem(assessor, 400, "SAE-AGENT-1001");
        fieldErrors = assessor.json("$.fieldErrors[*].field");
        assertThat(fieldErrors).contains("sessionId");
        assessor.post("/api/agent/chat", Map.of("message", "你好", "projectId", "abc"));
        assertProblem(assessor, 400, "SAE-AGENT-1001");
        fieldErrors = assessor.json("$.fieldErrors[*].field");
        assertThat(fieldErrors).contains("projectId");

        // chat 资源校验 → 404 SAE-AGENT-2001
        assessor.post("/api/agent/chat", Map.of("sessionId", "999999", "message", "你好"));
        assertProblem(assessor, 404, "SAE-AGENT-2001");
        assessor.post("/api/agent/chat", Map.of("message", "你好", "projectId", "999999"));
        assertProblem(assessor, 404, "SAE-AGENT-2001");

        // 会话创建/列表/路径参数校验
        assessor.post("/api/agent/sessions", Map.of("title", "标".repeat(201)));
        assertProblem(assessor, 400, "SAE-AGENT-1001");
        fieldErrors = assessor.json("$.fieldErrors[*].field");
        assertThat(fieldErrors).contains("title");
        assessor.post("/api/agent/sessions", Map.of("title", "标题", "projectId", "abc"));
        assertProblem(assessor, 400, "SAE-AGENT-1001");
        assessor.post("/api/agent/sessions", Map.of("projectId", "999999"));
        assertProblem(assessor, 404, "SAE-AGENT-2001");
        assessor.get("/api/agent/sessions?page=0");
        assertProblem(assessor, 400, "SAE-AGENT-1001");
        assessor.get("/api/agent/sessions?pageSize=51");
        assertProblem(assessor, 400, "SAE-AGENT-1001");
        assessor.get("/api/agent/sessions/abc");
        assertProblem(assessor, 400, "SAE-AGENT-1001");
        assessor.get("/api/agent/runs/abc");
        assertProblem(assessor, 400, "SAE-AGENT-1001");
        assessor.get("/api/agent/runs/999999");
        assertProblem(assessor, 404, "SAE-AGENT-2001");
        assessor.post("/api/agent/runs/999999/cancel", Map.of());
        assertProblem(assessor, 404, "SAE-AGENT-2001");

        // 新建会话：默认标题「新会话」、title 去空白、带项目 id、createdAt +08:00
        Long profileId = jdbcTemplate.queryForObject(
                "INSERT INTO enterprise_profile (company_name, industry) VALUES ('测试企业', '测试行业') RETURNING id",
                Long.class);
        Long projectId = jdbcTemplate.queryForObject(
                "INSERT INTO project (name, code, industry, enterprise_profile_id) "
                        + "VALUES ('测试项目', 'TEST-AGENT-001', '测试行业', ?) RETURNING id",
                Long.class, profileId);

        assessor.post("/api/agent/sessions", Map.of());
        assertThat(assessor.response().getStatus()).isEqualTo(201);
        String assessorSessionId = assessor.json("$.sessionId");
        assertThat((String) assessor.json("$.title")).isEqualTo("新会话");
        assertThat((Object) assessor.json("$.projectId")).isNull();
        assertThat((Object) assessor.json("$.modelId")).isNull();
        assertThat((Integer) assessor.json("$.messageCount")).isZero();
        assertThat((String) assessor.json("$.createdBy")).isEqualTo(String.valueOf(assessorId));
        assertThat((String) assessor.json("$.createdAt")).endsWith("+08:00");
        assertThat((String) assessor.json("$.updatedAt")).endsWith("+08:00");

        admin.post("/api/agent/sessions", Map.of("title", "  带项目会话  ", "projectId", String.valueOf(projectId)));
        assertThat(admin.response().getStatus()).isEqualTo(201);
        String adminSessionId = admin.json("$.sessionId");
        assertThat((String) admin.json("$.title")).isEqualTo("带项目会话");
        assertThat((String) admin.json("$.projectId")).isEqualTo(String.valueOf(projectId));
        assertThat((String) admin.json("$.createdBy")).isEqualTo(String.valueOf(adminId));

        // 管理员发一条真实对话（台账路径），用于越权校验
        chat(admin, body("sessionId", adminSessionId, "message", LEDGER_QUESTION, "projectId", String.valueOf(projectId)));
        String adminRunId = admin.json("$.runId");
        assertThat((String) admin.json("$.sessionId")).isEqualTo(adminSessionId);
        assertThat(awaitRun(admin, adminRunId)).isEqualTo("SUCCEEDED");
        assertThat((String) admin.json("$.answer")).contains("扣分合计");

        // ASSESSOR 越权访问 ADMIN 的会话/运行 → 统一 404 SAE-AGENT-2001
        assessor.get("/api/agent/sessions/" + adminSessionId);
        assertProblem(assessor, 404, "SAE-AGENT-2001");
        assessor.get("/api/agent/runs/" + adminRunId);
        assertProblem(assessor, 404, "SAE-AGENT-2001");
        assessor.post("/api/agent/runs/" + adminRunId + "/cancel", Map.of());
        assertProblem(assessor, 404, "SAE-AGENT-2001");
        assessor.post("/api/agent/chat", body("sessionId", adminSessionId, "message", "你好"));
        assertProblem(assessor, 404, "SAE-AGENT-2001");

        // ASSESSOR 只能看到自己的会话（mine=false 亦强制 mine）
        assessor.get("/api/agent/sessions?page=1&pageSize=50");
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((Integer) assessor.json("$.total")).isEqualTo(1);
        List<String> assessorSessionIds = assessor.json("$.items[*].sessionId");
        assertThat(assessorSessionIds).containsExactly(assessorSessionId);
        assessor.get("/api/agent/sessions?page=1&pageSize=50&mine=false");
        assertThat((Integer) assessor.json("$.total")).isEqualTo(1);
        List<String> assessorOwners = assessor.json("$.items[*].createdBy");
        assertThat(assessorOwners).containsExactly(String.valueOf(assessorId));

        // ASSESSOR 可访问自己的会话
        assessor.get("/api/agent/sessions/" + assessorSessionId);
        assertThat(assessor.response().getStatus()).isEqualTo(200);

        // ADMIN：缺省看全部（含他人会话）；mine=true 只看自己
        admin.get("/api/agent/sessions?page=1&pageSize=50");
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((Integer) admin.json("$.total")).isEqualTo(2);
        List<String> adminVisible = admin.json("$.items[*].sessionId");
        assertThat(adminVisible).containsExactlyInAnyOrder(adminSessionId, assessorSessionId);
        admin.get("/api/agent/sessions?page=1&pageSize=50&mine=true");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        List<String> mineSessionIds = admin.json("$.items[*].sessionId");
        assertThat(mineSessionIds).containsExactly(adminSessionId);

        // ADMIN 可访问他人会话/运行；会话运行摘要可见
        admin.get("/api/agent/sessions/" + assessorSessionId);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        admin.get("/api/agent/runs/" + adminRunId);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.answer")).contains("扣分合计");
    }
}
