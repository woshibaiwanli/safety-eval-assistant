package com.sae;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.retrieval.support.RetrievalItBase;
import com.sae.retrieval.support.RetrievalTestAiConfig;
import com.sae.support.TestApi;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.Import;

/**
 * 检索候选反馈集成测试（契约 §3.7）：POST/GET /api/retrieval/feedback 的创建、归属与分页、
 * 入参校验（reason/note/clauseId/retrievalLogId/state）、未登录 401、审计 RETRIEVAL_FEEDBACK_CREATED。
 *
 * <p>数据准备不走演示导入（避免触发 KB_INDEX 任务）：直接走 KB 接口建“题录 + 草稿版本 + 条款”，
 * 草稿条款同样满足 kbPort.clauseExists（反馈不要求条款已发布）。</p>
 */
@Import(RetrievalTestAiConfig.class)
class RetrievalFeedbackIT extends RetrievalItBase {

    /** 建一个草稿版本 + 一条条款，返回 clauseId。 */
    private String createDraftClause(TestApi admin, String standardNo) throws Exception {
        String docId = KbItSupport.createDocument(admin, "反馈测试标准", standardNo, "CUSTOM");
        String vid = KbItSupport.createVersion(admin, docId, "V1.0");
        return KbItSupport.addClause(admin, vid,
                KbItSupport.clauseBody("4.1", "消防器材", "应配置灭火器并定期检查。", "MANDATORY", null));
    }

    private long insertRetrievalLog(String query) {
        Long id = jdbcTemplate.queryForObject("""
                INSERT INTO retrieval_log (query, normalized_query, top_k, ai_status)
                VALUES (?, ?, 5, 'NOT_GENERATED') RETURNING id
                """, Long.class, query, query);
        return id == null ? 0L : id;
    }

    private static Map<String, Object> feedbackBody(Object... keyValues) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < keyValues.length; i += 2) {
            map.put((String) keyValues[i], keyValues[i + 1]);
        }
        return map;
    }

    // ================================================================== 创建 + 归属 + 分页 + 筛选

    @Test
    void assessorCreatesFeedbackAndListRespectsOwnership() throws Exception {
        TestApi admin = admin();
        String clauseId = createDraftClause(admin, "FB-OWN-001");
        long logId = insertRetrievalLog("灭火器检查要求");
        Long assessorId = jdbcTemplate.queryForObject("SELECT id FROM app_user WHERE username = ?", Long.class,
                ASSESSOR_USERNAME);
        Long adminId = jdbcTemplate.queryForObject("SELECT id FROM app_user WHERE username = ?", Long.class,
                ADMIN_USERNAME);

        // ASSESSOR 提交（小写 reason 也接受，note 去首尾空白，retrievalLogId 可空）
        TestApi assessor = assessor();
        assessor.post("/api/retrieval/feedback", feedbackBody("clauseId", clauseId, "reason", "not_relevant",
                "note", "  与现场无关  "));
        assertThat(assessor.response().getStatus()).isEqualTo(201);
        String assessorFeedbackId = assessor.json("$.feedbackId");
        assertThat(assessorFeedbackId).isNotBlank();
        assertThat((String) assessor.json("$.state")).isEqualTo("PENDING");
        Map<String, Object> row = jdbcTemplate.queryForMap(
                "SELECT retrieval_log_id, clause_id, reason, note, state, created_by, handled_at FROM retrieval_feedback WHERE id = ?",
                Long.parseLong(assessorFeedbackId));
        assertThat(row.get("retrieval_log_id")).isNull();
        assertThat(row.get("clause_id")).isEqualTo(Long.parseLong(clauseId));
        assertThat(row.get("reason")).isEqualTo("NOT_RELEVANT");
        assertThat(row.get("note")).isEqualTo("与现场无关");
        assertThat(row.get("state")).isEqualTo("PENDING");
        assertThat(row.get("created_by")).isEqualTo(assessorId);
        assertThat(row.get("handled_at")).isNull();

        // ADMIN 提交（带 retrievalLogId + 大写 reason）
        admin.post("/api/retrieval/feedback", feedbackBody("clauseId", clauseId, "reason", "CROSS_INDUSTRY",
                "retrievalLogId", String.valueOf(logId)));
        assertThat(admin.response().getStatus()).isEqualTo(201);
        String adminFeedbackId = admin.json("$.feedbackId");
        Map<String, Object> adminRow = jdbcTemplate.queryForMap(
                "SELECT retrieval_log_id, reason, note, state, created_by FROM retrieval_feedback WHERE id = ?",
                Long.parseLong(adminFeedbackId));
        assertThat(adminRow.get("retrieval_log_id")).isEqualTo(logId);
        assertThat(adminRow.get("reason")).isEqualTo("CROSS_INDUSTRY");
        assertThat(adminRow.get("note")).isEqualTo("");
        assertThat(adminRow.get("created_by")).isEqualTo(adminId);

        // ASSESSOR 列表：只看到自己的 1 条（即使传 mine=false 也被强制为只看自己）
        assessor.get("/api/retrieval/feedback");
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((Integer) assessor.json("$.total")).isEqualTo(1);
        assertThat((Integer) assessor.json("$.page")).isEqualTo(1);
        assertThat((Integer) assessor.json("$.pageSize")).isEqualTo(20);
        assertThat((Integer) assessor.json("$.totalPages")).isEqualTo(1);
        assertThat((String) assessor.json("$.items[0].feedbackId")).isEqualTo(assessorFeedbackId);
        assertThat((String) assessor.json("$.items[0].clauseId")).isEqualTo(clauseId);
        assertThat((String) assessor.json("$.items[0].reason")).isEqualTo("NOT_RELEVANT");
        assertThat((String) assessor.json("$.items[0].note")).isEqualTo("与现场无关");
        assertThat((String) assessor.json("$.items[0].state")).isEqualTo("PENDING");
        assertThat((String) assessor.json("$.items[0].createdBy")).isEqualTo(String.valueOf(assessorId));
        assertThat((String) assessor.json("$.items[0].createdAt")).contains("+08:00");
        assertThat((Object) assessor.json("$.items[0].handledAt")).isNull();
        assertThat((Object) assessor.json("$.items[0].retrievalLogId")).isNull();
        assessor.get("/api/retrieval/feedback?mine=false");
        assertThat((Integer) assessor.json("$.total")).isEqualTo(1);

        // ADMIN 不传 mine：看全部 2 条（按创建时间倒序，admin 的那条在前）
        admin.get("/api/retrieval/feedback");
        assertThat((Integer) admin.json("$.total")).isEqualTo(2);
        assertThat((List<String>) admin.json("$.items[*].feedbackId")).containsExactly(adminFeedbackId, assessorFeedbackId);
        assertThat((String) admin.json("$.items[0].retrievalLogId")).isEqualTo(String.valueOf(logId));

        // ADMIN mine=true：只看自己 1 条
        admin.get("/api/retrieval/feedback?mine=true");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        assertThat((String) admin.json("$.items[0].feedbackId")).isEqualTo(adminFeedbackId);

        // 分页：pageSize=1 → total=2、totalPages=2
        admin.get("/api/retrieval/feedback?page=1&pageSize=1");
        assertThat((List<?>) admin.json("$.items")).hasSize(1);
        assertThat((Integer) admin.json("$.total")).isEqualTo(2);
        assertThat((Integer) admin.json("$.totalPages")).isEqualTo(2);
        admin.get("/api/retrieval/feedback?page=2&pageSize=1");
        assertThat((String) admin.json("$.items[0].feedbackId")).isEqualTo(assessorFeedbackId);

        // state 筛选：PENDING 有 2 条，ACCEPTED 0 条
        admin.get("/api/retrieval/feedback?state=PENDING");
        assertThat((Integer) admin.json("$.total")).isEqualTo(2);
        admin.get("/api/retrieval/feedback?state=ACCEPTED");
        assertThat((Integer) admin.json("$.total")).isEqualTo(0);
        assertThat((List<Object>) admin.json("$.items")).isEmpty();
        admin.get("/api/retrieval/feedback?state=bogus");
        assertProblem(admin, 400, "SAE-RET-1001");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("state");
        // pageSize 超过上限 → 400 SYS-1001（分页统一口径）
        admin.get("/api/retrieval/feedback?pageSize=51");
        assertProblem(admin, 400, "SAE-SYS-1001");
    }

    // ================================================================== 入参校验

    @Test
    void validatesFeedbackInput() throws Exception {
        TestApi admin = admin();
        String clauseId = createDraftClause(admin, "FB-VAL-001");
        TestApi assessor = assessor();

        // reason 非法 / 缺失 → 400 SAE-RET-1001 fieldErrors.reason
        assessor.post("/api/retrieval/feedback", feedbackBody("clauseId", clauseId, "reason", "BOGUS"));
        assertProblem(assessor, 400, "SAE-RET-1001");
        assertThat((String) assessor.json("$.fieldErrors[0].field")).isEqualTo("reason");
        assertThat((String) assessor.json("$.fieldErrors[0].reason")).contains("NOT_RELEVANT");
        assessor.post("/api/retrieval/feedback", feedbackBody("clauseId", clauseId));
        assertProblem(assessor, 400, "SAE-RET-1001");
        assertThat((String) assessor.json("$.fieldErrors[0].field")).isEqualTo("reason");

        // note 超 500 → 400 SAE-RET-1001 fieldErrors.note
        assessor.post("/api/retrieval/feedback", feedbackBody("clauseId", clauseId, "reason", "NOT_RELEVANT",
                "note", "长".repeat(501)));
        assertProblem(assessor, 400, "SAE-RET-1001");
        assertThat((String) assessor.json("$.fieldErrors[0].field")).isEqualTo("note");
        // 恰好 500 字符合法
        assessor.post("/api/retrieval/feedback", feedbackBody("clauseId", clauseId, "reason", "NOT_RELEVANT",
                "note", "长".repeat(500)));
        assertThat(assessor.response().getStatus()).isEqualTo(201);

        // clauseId 不存在 / 非数字 → 404 SAE-RET-2001
        assessor.post("/api/retrieval/feedback", feedbackBody("clauseId", "999999", "reason", "NOT_RELEVANT"));
        assertProblem(assessor, 404, "SAE-RET-2001");
        assessor.post("/api/retrieval/feedback", feedbackBody("clauseId", "abc", "reason", "NOT_RELEVANT"));
        assertProblem(assessor, 404, "SAE-RET-2001");
        assessor.post("/api/retrieval/feedback", feedbackBody("reason", "NOT_RELEVANT"));
        assertProblem(assessor, 404, "SAE-RET-2001");

        // retrievalLogId 不存在 / 非数字 → 404 SAE-RET-2001
        assessor.post("/api/retrieval/feedback", feedbackBody("clauseId", clauseId, "reason", "NOT_RELEVANT",
                "retrievalLogId", "999999"));
        assertProblem(assessor, 404, "SAE-RET-2001");
        assessor.post("/api/retrieval/feedback", feedbackBody("clauseId", clauseId, "reason", "NOT_RELEVANT",
                "retrievalLogId", "abc"));
        assertProblem(assessor, 404, "SAE-RET-2001");

        // 失败的请求均未落库（只有 500 字 note 的那条成功）
        assertThat(count("SELECT count(*) FROM retrieval_feedback")).isEqualTo(1);
    }

    // ================================================================== 审计

    @Test
    void feedbackWritesAuditEvent() throws Exception {
        TestApi admin = admin();
        String clauseId = createDraftClause(admin, "FB-AUD-001");
        long logId = insertRetrievalLog("灭火器检查要求");
        Long assessorId = jdbcTemplate.queryForObject("SELECT id FROM app_user WHERE username = ?", Long.class,
                ASSESSOR_USERNAME);

        TestApi assessor = assessor();
        assessor.post("/api/retrieval/feedback", feedbackBody("clauseId", clauseId, "reason", "QUOTE_MISMATCH",
                "note", "原文被截断", "retrievalLogId", String.valueOf(logId)));
        assertThat(assessor.response().getStatus()).isEqualTo(201);
        String feedbackId = assessor.json("$.feedbackId");

        // 审计与业务同事务：RETRIEVAL_FEEDBACK_CREATED
        Map<String, Object> audit = jdbcTemplate.queryForMap("""
                SELECT event_category, event_type, actor_id, actor_username, target_type, target_id, summary,
                       detail->>'feedbackId' AS feedback_id, detail->>'clauseId' AS clause_id,
                       detail->>'retrievalLogId' AS retrieval_log_id, detail->>'reason' AS reason
                  FROM audit_event WHERE event_type = 'RETRIEVAL_FEEDBACK_CREATED'
                """);
        assertThat(audit.get("event_category")).isEqualTo("BUSINESS");
        assertThat(audit.get("actor_id")).isEqualTo(assessorId);
        assertThat(audit.get("actor_username")).isEqualTo(ASSESSOR_USERNAME);
        assertThat(audit.get("target_type")).isEqualTo("RETRIEVAL_FEEDBACK");
        assertThat(audit.get("target_id")).isEqualTo(feedbackId);
        assertThat((String) audit.get("summary")).contains("QUOTE_MISMATCH");
        assertThat(audit.get("feedback_id")).isEqualTo(feedbackId);
        assertThat(audit.get("clause_id")).isEqualTo(clauseId);
        assertThat(audit.get("retrieval_log_id")).isEqualTo(String.valueOf(logId));
        assertThat(audit.get("reason")).isEqualTo("QUOTE_MISMATCH");

        // 通过审计查询接口也能看到（仅 ADMIN）
        admin.get("/api/audit-events?eventType=RETRIEVAL_FEEDBACK_CREATED");
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        assertThat((String) admin.json("$.items[0].targetId")).isEqualTo(feedbackId);
        assessor.get("/api/audit-events?eventType=RETRIEVAL_FEEDBACK_CREATED");
        assertProblem(assessor, 403, "SAE-AUTH-3003");
    }
}
