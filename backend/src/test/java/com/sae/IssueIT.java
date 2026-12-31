package com.sae;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.sae.support.TestApi;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.MethodOrderer;
import org.junit.jupiter.api.Order;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.TestMethodOrder;
import org.springframework.test.web.servlet.MvcResult;

/**
 * 问题单模块全流程集成测试（m5-spec §B1 + §C）：创建/抽取/部分补充/PATCH 冲突/区间人工选择/
 * 提交校验失败/确认幂等重放/作废后台账/复制清空/证据后补/时间轴/越权 404。
 */
@TestMethodOrder(MethodOrderer.OrderAnnotation.class)
class IssueIT extends IssueItSupport {

    private static final String PRESSURE_INPUT = "风机机舱里有两具灭火器好久没检查了，压力表超压了。";
    private static final String VAGUE_QTY_INPUT = "机舱灭火器压力表指针偏低，有几具没细数";

    private long projectId;
    private long clauseFire1;
    private long ruleFire1;
    private long clauseFire2;
    private long ruleFire2;

    private void initDemo() throws Exception {
        if (projectId > 0) {
            return;
        }
        TestApi admin = admin();
        projectId = importDemo(admin);
        clauseFire1 = clauseIdByNo("SYN-LXFD-04-001");
        ruleFire1 = ruleIdByCode("R-FIRE-001");
        clauseFire2 = clauseIdByNo("SYN-LXFD-04-002");
        ruleFire2 = ruleIdByCode("R-FIRE-002");
    }

    private long createIssue(TestApi api, String input) throws Exception {
        api.post("/api/issues", Map.of("projectId", String.valueOf(projectId), "inputText", input));
        if (api.response().getStatus() != 201) {
            throw new AssertionError("创建问题单失败 status=" + api.response().getStatus() + " body=" + api.body());
        }
        return Long.parseLong(JsonPath.read(api.body(), "$.issueId"));
    }

    @Test
    @Order(1)
    void 创建抽取与部分补充() throws Exception {
        initDemo();
        TestApi api = admin();
        long id = createIssue(api, PRESSURE_INPUT);
        assertThat((String) api.json("$.state")).isEqualTo("DRAFT");
        assertThat((String) api.json("$.inputText")).isEqualTo(PRESSURE_INPUT);
        assertThat((Integer) api.json("$.version")).isEqualTo(1);

        // 抽取：STUB 确定性——两具 → quantity=2/PER_ITEM；模糊时间 → 追问
        api.post("/api/issues/" + id + "/extract", null);
        assertThat(api.response().getStatus()).isEqualTo(200);
        assertThat((String) api.json("$.state")).isEqualTo("PENDING_FACTS"); // time 缺失
        assertThat(slotValue(api.body(), "quantity")).isEqualTo("2");
        assertThat(JsonPath.<List<String>>read(api.body(), "$.placeholders")).contains("【待补充：时间】");
        assertThat((String) api.json("$.normalizedText")).contains("【待补充：时间】").contains("共 2 具");
        List<Map<String, Object>> followups = JsonPath.read(api.body(), "$.followups[?(@.field=='time')]");
        assertThat(followups).hasSize(1);
        assertThat(followups.get(0).get("required")).isEqualTo(true);

        // 部分补充（另建一条数量缺失的问题单）：只答时间仍 PENDING_FACTS
        long vagueId = createIssue(api, VAGUE_QTY_INPUT);
        api.post("/api/issues/" + vagueId + "/extract", null);
        assertThat((String) api.json("$.state")).isEqualTo("PENDING_FACTS");
        // saveAsDraft：先只答数量存草稿（时间仍缺）→ 不自动推进，仍 PENDING_FACTS
        api.post("/api/issues/" + vagueId + "/supplement",
                Map.of("answers", List.of(Map.of("field", "quantity", "value", "2", "unit", "具")),
                        "saveAsDraft", true));
        assertThat((String) api.json("$.state")).isEqualTo("PENDING_FACTS");
        assertThat(api.body()).contains("FOLLOW_UP");
        // 不带 saveAsDraft 补齐时间 → required 全齐 → AI_GENERATED；时间追问已移除
        api.post("/api/issues/" + vagueId + "/supplement",
                Map.of("answers", List.of(Map.of("field", "time", "value", "2026-06-01"))));
        assertThat((String) api.json("$.state")).isEqualTo("AI_GENERATED");
        assertThat(api.body()).doesNotContain("\"field\":\"time\"");
    }

    @Test
    @Order(2)
    void patch挂用规则计分与区间人工核定() throws Exception {
        initDemo();
        TestApi api = admin();
        // FIXED：R-FIRE-001 2 具 → 2 分（上限截断可追溯）
        long fixedId = createIssue(api, PRESSURE_INPUT);
        api.post("/api/issues/" + fixedId + "/extract", null);
        int version = ((Number) JsonPath.read(api.body(), "$.version")).intValue();
        // 错误 If-Match → 409 SAE-ISSUE-2003 + currentVersion
        api.patch("/api/issues/" + fixedId,
                Map.of("clauseId", String.valueOf(clauseFire1), "ruleId", String.valueOf(ruleFire1),
                        "quantity", 2, "unit", "具"),
                version + 5);
        assertProblem(api, 409, "SAE-ISSUE-2003");
        assertThat(((Number) JsonPath.read(api.body(), "$.currentVersion")).intValue()).isEqualTo(version);
        // 正确 If-Match → CALCULATED 2 分
        api.patch("/api/issues/" + fixedId,
                Map.of("clauseId", String.valueOf(clauseFire1), "ruleId", String.valueOf(ruleFire1),
                        "quantity", 2, "unit", "具"),
                version);
        assertThat(api.response().getStatus()).isEqualTo(200);
        assertThat((String) api.json("$.pointsState")).isEqualTo("CALCULATED");
        assertThat(((Number) api.json("$.points")).doubleValue()).isEqualTo(2.0);
        assertThat((String) api.json("$.calculation")).contains("1 分/具 × 2 具 = 2 分").contains("单条上限 2 分");
        assertThat((String) api.json("$.clause.clauseNo")).isEqualTo("SYN-LXFD-04-001");
        assertThat((String) api.json("$.rule.ruleCode")).isEqualTo("R-FIRE-001");
        assertThat(((Number) JsonPath.read(api.body(), "$.version")).intValue()).isEqualTo(version + 1);

        // RANGE：2 具 → 2–4 分（PENDING_MANUAL，不出具体分）
        long rangeId = createIssue(api, PRESSURE_INPUT);
        api.post("/api/issues/" + rangeId + "/extract", null);
        int rangeVersion = ((Number) JsonPath.read(api.body(), "$.version")).intValue();
        api.patch("/api/issues/" + rangeId,
                Map.of("clauseId", String.valueOf(clauseFire2), "ruleId", String.valueOf(ruleFire2),
                        "quantity", 2, "unit", "具"),
                rangeVersion);
        assertThat((String) api.json("$.pointsState")).isEqualTo("PENDING_MANUAL");
        assertThat(api.body()).contains("\"points\":null");
        assertThat((String) api.json("$.calculation")).contains("2–4 分").contains("人工");
        // 区间外选择 → 400；区间内 → MANUAL_ADJUSTED
        api.post("/api/issues/" + rangeId + "/score/manual",
                Map.of("selectedPoints", 5, "reason", "现场复核"));
        assertProblem(api, 400, "SAE-ISSUE-1001");
        api.post("/api/issues/" + rangeId + "/score/manual",
                Map.of("selectedPoints", 3, "reason", "现场复核取中值"));
        assertThat((String) api.json("$.pointsState")).isEqualTo("MANUAL_ADJUSTED");
        assertThat(((Number) api.json("$.points")).doubleValue()).isEqualTo(3.0);
        assertThat((String) api.json("$.calculation")).contains("人工核定 3 分");
    }

    @Test
    @Order(3)
    void 提交复核校验与确认幂等作废台账() throws Exception {
        initDemo();
        TestApi api = admin();
        long id = createIssue(api, PRESSURE_INPUT);
        api.post("/api/issues/" + id + "/extract", null);
        // 缺条款 → 409
        api.post("/api/issues/" + id + "/submit-review", null);
        assertProblem(api, 409, "SAE-ISSUE-2002");
        assertThat((String) JsonPath.read(api.body(), "$.detail")).contains("未匹配到已发布条款");
        // 补齐时间（关键事实）后再挂用条款+规则+数量
        api.post("/api/issues/" + id + "/supplement",
                Map.of("answers", List.of(Map.of("field", "time", "value", "2026-06-01"))));
        int v = ((Number) api.json("$.version")).intValue();
        api.patch("/api/issues/" + id,
                Map.of("clauseId", String.valueOf(clauseFire1), "ruleId", String.valueOf(ruleFire1),
                        "quantity", 2, "unit", "具"), v);
        assertThat((String) api.json("$.pointsState")).isEqualTo("CALCULATED");
        api.post("/api/issues/" + id + "/submit-review", null);
        assertThat((String) api.json("$.state")).isEqualTo("PENDING_REVIEW");

        // 确认（幂等键）：证据为空 → PENDING_EVIDENCE + 待补清单
        String key = UUID.randomUUID().toString();
        String confirmUrl = "/api/issues/" + id + "/confirm";
        postWithHeader(api, confirmUrl, null, "Idempotency-Key", key);
        assertThat(api.response().getStatus()).isEqualTo(200);
        assertThat((String) api.json("$.state")).isEqualTo("CONFIRMED");
        assertThat((Object) api.json("$.replayed")).isEqualTo(false);
        String ledgerId = api.json("$.ledgerId");
        assertThat(ledgerId).isNotBlank();
        assertThat(JsonPath.<List<String>>read(api.body(), "$.pendingEvidence")).isNotEmpty();
        assertThat((String) api.json("$.evidenceStatus")).isEqualTo("PENDING_EVIDENCE");
        Long ledgerIssueState = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM issue_ledger WHERE id = ? AND issue_state = 'CONFIRMED'",
                Long.class, Long.valueOf(ledgerId));
        assertThat(ledgerIssueState).isEqualTo(1L);
        long confirmAudits = count("SELECT count(*) FROM audit_event WHERE target_type='issue' AND target_id=?"
                + " AND event_type='ISSUE_CONFIRMED'", String.valueOf(id));

        // 同 key 重试 → 幂等重放（不重复审计）
        postWithHeader(api, confirmUrl, null, "Idempotency-Key", key);
        assertThat(api.response().getStatus()).isEqualTo(200);
        assertThat(api.response().getHeader("Idempotent-Replay")).isEqualTo("true");
        assertThat((Object) api.json("$.replayed")).isEqualTo(true);
        assertThat((String) api.json("$.ledgerId")).isEqualTo(ledgerId);
        assertThat(count("SELECT count(*) FROM audit_event WHERE target_type='issue' AND target_id=?"
                + " AND event_type='ISSUE_CONFIRMED'", String.valueOf(id))).isEqualTo(confirmAudits);
        // 无幂等键的重复确认 → 状态机 409
        api.post(confirmUrl, null);
        assertProblem(api, 409, "SAE-ISSUE-2002");

        // 后补证据 → COMPLETE
        api.post("/api/issues/" + id + "/evidence",
                Map.of("items", List.of(Map.of("description", "机舱灭火器现场照片"),
                        Map.of("description", "最近一次检查记录"),
                        Map.of("description", "设备清单编号 F-001"))));
        assertThat((String) api.json("$.evidenceStatus")).isEqualTo("COMPLETE");
        assertThat(JsonPath.<List<String>>read(api.body(), "$.pendingEvidence")).isEmpty();

        // 作废 → VOIDED + 台账同步
        api.post("/api/issues/" + id + "/void", Map.of("reason", "重复录入"));
        assertThat((String) api.json("$.state")).isEqualTo("VOIDED");
        assertThat((String) api.json("$.voidReason")).isEqualTo("重复录入");
        assertThat(jdbcTemplate.queryForObject(
                "SELECT issue_state FROM issue_ledger WHERE id = ?", String.class, Long.valueOf(ledgerId)))
                .isEqualTo("VOIDED");
        // 作废后不可再操作
        api.post("/api/issues/" + id + "/void", Map.of("reason", "again"));
        assertProblem(api, 409, "SAE-ISSUE-2002");
    }

    @Test
    @Order(4)
    void 驳回与复制清空变化字段() throws Exception {
        TestApi api = admin();
        initDemo();
        // 准备一条已确认单
        long sourceId = createIssue(api, PRESSURE_INPUT);
        api.post("/api/issues/" + sourceId + "/extract", null);
        api.post("/api/issues/" + sourceId + "/supplement",
                Map.of("answers", List.of(Map.of("field", "time", "value", "2026-06-01"))));
        api.patch("/api/issues/" + sourceId,
                Map.of("clauseId", String.valueOf(clauseFire1), "ruleId", String.valueOf(ruleFire1),
                        "quantity", 2, "unit", "具"), 3);
        api.post("/api/issues/" + sourceId + "/submit-review", null);
        // 驳回路径：REJECTED（不入台账）
        api.post("/api/issues/" + sourceId + "/reject", Map.of("reason", "条款挂用有误，请重新核对"));
        assertThat((String) api.json("$.state")).isEqualTo("REJECTED");
        assertThat(count("SELECT count(*) FROM issue_ledger WHERE issue_id = ?", sourceId)).isZero();

        // 从 REJECTED 复制 → 新 DRAFT：time/quantity/location/object 清空，条款/规则引用保留
        String copyKey = UUID.randomUUID().toString();
        postWithHeader(api, "/api/issues/" + sourceId + "/copy", null, "Idempotency-Key", copyKey);
        assertThat(api.response().getStatus()).isEqualTo(201);
        assertThat((String) api.json("$.state")).isEqualTo("DRAFT");
        assertThat(slotValue(api.body(), "time")).isNull();
        assertThat(slotValue(api.body(), "quantity")).isNull();
        assertThat(slotValue(api.body(), "location")).isNull();
        assertThat(slotValue(api.body(), "object")).isNull();
        assertThat(slotValue(api.body(), "defect")).isNotNull();
        assertThat(api.body()).contains("\"points\":null");
        assertThat((String) api.json("$.pointsState")).isEqualTo("PENDING_SUPPLEMENT");
        assertThat((String) api.json("$.sourceIssueId")).isEqualTo(String.valueOf(sourceId));
        assertThat((String) api.json("$.clause.clauseNo")).isEqualTo("SYN-LXFD-04-001");
        assertThat((String) api.json("$.rule.ruleCode")).isEqualTo("R-FIRE-001");
        assertThat((String) api.json("$.normalizedText")).contains("【待补充：时间】");
        assertThat(JsonPath.<List<Map<String, Object>>>read(api.body(), "$.followups[?(@.field=='time')]"))
                .isNotEmpty();
    }

    @Test
    @Order(5)
    void 时间轴聚合审计() throws Exception {
        TestApi api = admin();
        initDemo();
        long id = createIssue(api, PRESSURE_INPUT);
        api.post("/api/issues/" + id + "/extract", null);
        api.get("/api/issues/" + id + "/timeline");
        List<String> types = JsonPath.read(api.body(), "$[*].type");
        assertThat(types).contains("ISSUE_CREATED", "ISSUE_EXTRACTED");
        // 倒序：第一项应为最新事件（抽取）
        assertThat(types.get(0)).isEqualTo("ISSUE_EXTRACTED");
        assertThat(((String) JsonPath.read(api.body(), "$[0].at"))).isNotBlank();
        assertThat((Object) JsonPath.read(api.body(), "$[0].actor")).isEqualTo(ADMIN_USERNAME);
    }

    @Test
    @Order(6)
    void 越权404与列表mine强制() throws Exception {
        initDemo();
        TestApi assessor1 = assessor();
        long id = createIssue(assessor1, PRESSURE_INPUT);
        // 评估员自己可见；ADMIN 可见
        assessor1.get("/api/issues/" + id);
        assertThat(assessor1.response().getStatus()).isEqualTo(200);
        TestApi adminApi = admin();
        adminApi.get("/api/issues/" + id);
        assertThat(adminApi.response().getStatus()).isEqualTo(200);

        // 另一个评估员 → 404（读/PATCH/操作一致）
        long otherId = insertUser("assessor2", encodePassword("Str0ngPass!9x"), "评估员乙", "ASSESSOR", false);
        assertThat(otherId).isPositive();
        TestApi assessor2 = newApi();
        assessor2.login("assessor2", "Str0ngPass!9x");
        assessor2.get("/api/issues/" + id);
        assertProblem(assessor2, 404, "SAE-ISSUE-2001");
        assessor2.patch("/api/issues/" + id, Map.of("normalizedText", "篡改"), 1);
        assertProblem(assessor2, 404, "SAE-ISSUE-2001");
        assessor2.post("/api/issues/" + id + "/extract", null);
        assertProblem(assessor2, 404, "SAE-ISSUE-2001");

        // 列表：非 ADMIN 强制 mine=true；q 模糊匹配
        assessor1.get("/api/issues?pageSize=50");
        int mineTotal = ((Number) assessor1.json("$.total")).intValue();
        assertThat(mineTotal).isGreaterThanOrEqualTo(1);
        assessor2.get("/api/issues?q=" + PRESSURE_INPUT.substring(0, 4) + "&pageSize=50");
        assertThat(((Number) assessor2.json("$.total")).intValue()).isZero();
        adminApi.get("/api/issues?pageSize=50");
        assertThat(((Number) adminApi.json("$.total")).intValue()).isGreaterThanOrEqualTo(mineTotal);
    }

    /** 从响应 JSON 里按槽位键取值（树解析，避免 JsonPath 对 null 值返回空数组的怪癖）。 */
    private String slotValue(String body, String key) throws Exception {
        for (var slot : objectMapper.readTree(body).path("slots")) {
            if (key.equals(slot.path("key").asString("")) ) {
                return slot.path("value").isString() ? slot.path("value").asString() : null;
            }
        }
        return null;
    }

    private long count(String sql, Object... args) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, args);
        return value == null ? 0L : value;
    }
}
