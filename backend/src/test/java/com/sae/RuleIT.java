package com.sae;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.sae.demo.app.DemoDataService;
import com.sae.support.IntegrationTestBase;
import com.sae.support.TestApi;
import jakarta.servlet.http.Cookie;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * 规则模块集成测试：CRUD、字段校验、状态机（发布/停用/新版本/删除）、If-Match 乐观锁、角色权限与过滤、审计留痕。
 *
 * <p>覆盖契约 §3 验收点 5（规则发布后不可原地改）与 §4.4 测试要求。</p>
 *
 * <p>说明：TestApi 未提供“带 If-Match 的 POST”（publish/disable 需要），测试内用 TestApi 的会话与 CSRF
 * 通过 MockMvc 直接发起 POST（不修改 TestApi 本身）。</p>
 */
class RuleIT extends IntegrationTestBase {

    @Autowired
    private DemoDataService demoDataService;

    /** 演示开关是共享上下文单例上的字段：本类有用例临时打开，用例后必须复位，避免污染其它测试类（依赖执行顺序）。 */
    @AfterEach
    void restoreDemoImportSwitch() {
        ReflectionTestUtils.setField(demoDataService, "enabled", false);
    }

    private TestApi admin() throws Exception {
        TestApi api = newApi();
        api.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        return api;
    }

    private TestApi assessor() throws Exception {
        TestApi api = newApi();
        api.login(ASSESSOR_USERNAME, ASSESSOR_PASSWORD);
        return api;
    }

    private long auditCount(String type) {
        Long count = jdbcTemplate.queryForObject("SELECT count(*) FROM audit_event WHERE event_type = ?", Long.class, type);
        return count == null ? 0 : count;
    }

    private static Map<String, Object> fixedBody(String code, String title) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ruleCode", code);
        body.put("title", title);
        body.put("ruleText", "每发现 1 具未按规定检查的灭火器计 1 分。");
        body.put("level", "GENERAL");
        body.put("issueType", "FIRE_EQUIPMENT");
        body.put("scoringUnit", "PER_ITEM");
        body.put("calcMode", "FIXED");
        body.put("unitPoints", 1);
        body.put("maxPoints", 2);
        body.put("stackable", false);
        body.put("effectiveFrom", "2026-01-01");
        body.put("effectiveTo", "2026-12-31");
        body.put("sourceNote", "测试规则");
        return body;
    }

    private String createRule(TestApi api, String code, String title) throws Exception {
        api.post("/api/rules", fixedBody(code, title));
        assertThat(api.response().getStatus()).isEqualTo(201);
        return api.json("$.ruleId");
    }

    /** 创建并发布（If-Match 0），返回 ruleId；发布后 version=1。 */
    private String createPublished(TestApi api, String code, String title) throws Exception {
        String id = createRule(api, code, title);
        Resp resp = postWithIfMatch(api, "/api/rules/" + id + "/publish", 0);
        assertThat(resp.status()).as(resp.body()).isEqualTo(200);
        return id;
    }

    private static double num(TestApi api, String path) {
        return ((Number) api.json(path)).doubleValue();
    }

    // ---------------- 带 If-Match 的 POST（publish / disable） ----------------

    private record Resp(int status, String body) {
        <T> T json(String path) {
            return JsonPath.read(body, path);
        }
    }

    private Resp postWithIfMatch(TestApi api, String url, Integer ifMatch) throws Exception {
        Object tokenObj = field(api, "csrfToken");
        if (tokenObj == null) {
            api.refreshCsrf();
            tokenObj = field(api, "csrfToken");
        }
        String token = (String) tokenObj;
        MockMvc mvc = (MockMvc) field(api, "mvc");
        var builder = MockMvcRequestBuilders.post(url)
                .cookie(new Cookie("XSRF-TOKEN", token))
                .header("X-XSRF-TOKEN", token);
        if (ifMatch != null) {
            builder.header("If-Match", String.valueOf(ifMatch));
        }
        if (api.session() != null) {
            builder.session(api.session());
        }
        MockHttpServletResponse response = mvc.perform(builder).andReturn().getResponse();
        return new Resp(response.getStatus(), new String(response.getContentAsByteArray(), StandardCharsets.UTF_8));
    }

    private static Object field(TestApi api, String name) throws Exception {
        Field f = TestApi.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(api);
    }

    // ---------------- 用例 ----------------

    @Test
    void createReadUpdatePublishFlowAndPublishedRuleIsImmutable() throws Exception {
        TestApi admin = admin();
        admin.post("/api/rules", fixedBody("R-FIRE-001", "灭火器未按要求检查"));
        assertThat(admin.response().getStatus()).isEqualTo(201);
        String id = admin.json("$.ruleId");
        assertThat((String) admin.json("$.ruleCode")).isEqualTo("R-FIRE-001");
        assertThat((Integer) admin.json("$.ruleVersion")).isEqualTo(1);
        assertThat((String) admin.json("$.title")).isEqualTo("灭火器未按要求检查");
        assertThat((String) admin.json("$.ruleText")).contains("灭火器");
        assertThat((String) admin.json("$.level")).isEqualTo("GENERAL");
        assertThat((String) admin.json("$.issueType")).isEqualTo("FIRE_EQUIPMENT");
        assertThat((Object) admin.json("$.standardVersionId")).isNull();
        assertThat((Object) admin.json("$.clauseId")).isNull();
        assertThat((String) admin.json("$.scoringUnit")).isEqualTo("PER_ITEM");
        assertThat((String) admin.json("$.calcMode")).isEqualTo("FIXED");
        assertThat(num(admin, "$.unitPoints")).isEqualTo(1.0);
        assertThat((Object) admin.json("$.rangeMin")).isNull();
        assertThat((Object) admin.json("$.rangeMax")).isNull();
        assertThat((Object) admin.json("$.stepTiers")).isNull();
        assertThat(num(admin, "$.maxPoints")).isEqualTo(2.0);
        assertThat((Boolean) admin.json("$.stackable")).isFalse();
        assertThat((String) admin.json("$.state")).isEqualTo("DRAFT");
        assertThat((Boolean) admin.json("$.isCurrent")).isFalse();
        assertThat((String) admin.json("$.effectiveFrom")).isEqualTo("2026-01-01");
        assertThat((String) admin.json("$.effectiveTo")).isEqualTo("2026-12-31");
        assertThat((String) admin.json("$.sourceNote")).isEqualTo("测试规则");
        assertThat((Object) admin.json("$.reviewedBy")).isNull();
        assertThat((Object) admin.json("$.reviewedAt")).isNull();
        assertThat((Object) admin.json("$.publishedBy")).isNull();
        assertThat((Object) admin.json("$.publishedAt")).isNull();
        assertThat((Integer) admin.json("$.version")).isEqualTo(0);
        assertThat((String) admin.json("$.createdAt")).contains("+08:00");
        assertThat((String) admin.json("$.updatedAt")).contains("+08:00");
        assertThat(auditCount("RULE_CREATED")).isEqualTo(1);

        // PATCH 草稿：只传改动字段（Map 语义），version 0 → 1
        Map<String, Object> patch = new LinkedHashMap<>();
        patch.put("title", "灭火器未按要求检查（修订）");
        patch.put("unitPoints", 1.5);
        admin.patch("/api/rules/" + id, patch, 0);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.title")).isEqualTo("灭火器未按要求检查（修订）");
        assertThat(num(admin, "$.unitPoints")).isEqualTo(1.5);
        assertThat((Integer) admin.json("$.version")).isEqualTo(1);
        assertThat(auditCount("RULE_UPDATED")).isEqualTo(1);

        // 旧版本再次提交 → 409 RULE-2002 + currentVersion
        admin.patch("/api/rules/" + id, patch, 0);
        assertProblem(admin, 409, "SAE-RULE-2002");
        assertThat((Integer) admin.json("$.currentVersion")).isEqualTo(1);

        // 发布时版本不匹配 → 409 RULE-2002 + currentVersion
        Resp stale = postWithIfMatch(admin, "/api/rules/" + id + "/publish", 0);
        assertThat(stale.status()).isEqualTo(409);
        assertThat((String) stale.json("$.code")).isEqualTo("SAE-RULE-2002");
        assertThat((Integer) stale.json("$.currentVersion")).isEqualTo(1);

        // 正确版本发布 → 200 PUBLISHED + isCurrent + 发布/复核审计字段
        Resp published = postWithIfMatch(admin, "/api/rules/" + id + "/publish", 1);
        assertThat(published.status()).as(published.body()).isEqualTo(200);
        assertThat((String) published.json("$.state")).isEqualTo("PUBLISHED");
        assertThat((Boolean) published.json("$.isCurrent")).isTrue();
        assertThat((String) published.json("$.publishedBy")).isEqualTo("1");
        assertThat((String) published.json("$.publishedAt")).contains("+08:00");
        assertThat((String) published.json("$.reviewedBy")).isEqualTo("1");
        assertThat((String) published.json("$.reviewedAt")).contains("+08:00");
        assertThat((Integer) published.json("$.version")).isEqualTo(2);
        assertThat(auditCount("RULE_PUBLISHED")).isEqualTo(1);

        // snapshot 已固化（供 M5 规则引擎与审计追溯）
        String snapshot = jdbcTemplate.queryForObject(
                "SELECT snapshot::text FROM scoring_rule WHERE id = ?", String.class, Long.parseLong(id));
        assertThat(snapshot).contains("\"ruleCode\"").contains("R-FIRE-001").contains("\"calcMode\"");

        // 已发布规则不可原地改/删/再发布（即使 If-Match 是旧版本，也先报 1003 而不是 2002）
        admin.patch("/api/rules/" + id, patch, 0);
        assertProblem(admin, 409, "SAE-RULE-1003");
        admin.patch("/api/rules/" + id, patch, 2);
        assertProblem(admin, 409, "SAE-RULE-1003");
        admin.delete("/api/rules/" + id, 2);
        assertProblem(admin, 409, "SAE-RULE-1003");
        Resp republish = postWithIfMatch(admin, "/api/rules/" + id + "/publish", 2);
        assertThat(republish.status()).isEqualTo(409);
        assertThat((String) republish.json("$.code")).isEqualTo("SAE-RULE-1003");

        // 停用 → 200 DISABLED / isCurrent=false / version+1；停用后同样不可原地改/删
        Resp disabled = postWithIfMatch(admin, "/api/rules/" + id + "/disable", 2);
        assertThat(disabled.status()).as(disabled.body()).isEqualTo(200);
        assertThat((String) disabled.json("$.state")).isEqualTo("DISABLED");
        assertThat((Boolean) disabled.json("$.isCurrent")).isFalse();
        assertThat((Integer) disabled.json("$.version")).isEqualTo(3);
        assertThat(auditCount("RULE_DISABLED")).isEqualTo(1);
        admin.patch("/api/rules/" + id, patch, 3);
        assertProblem(admin, 409, "SAE-RULE-1003");
        admin.delete("/api/rules/" + id, 3);
        assertProblem(admin, 409, "SAE-RULE-1003");
        Resp disableAgain = postWithIfMatch(admin, "/api/rules/" + id + "/disable", 3);
        assertThat(disableAgain.status()).isEqualTo(409);
        assertThat((String) disableAgain.json("$.code")).isEqualTo("SAE-RULE-1003");
    }

    @Test
    void createValidationErrorsReturn400WithFieldErrors() throws Exception {
        TestApi admin = admin();

        // 枚举取值非法（类型转换错误）→ 400 RULE-1001 + fieldErrors
        Map<String, Object> badEnum = fixedBody("R-VAL-001", "校验规则");
        badEnum.put("level", "UNKNOWN");
        admin.post("/api/rules", badEnum);
        assertProblem(admin, 400, "SAE-RULE-1001");
        assertThat((List<String>) admin.json("$.fieldErrors[*].field")).containsExactly("level");

        // 字段校验：ruleCode 格式、title 空、FIXED 缺 unitPoints、FIXED 带 rangeMin
        Map<String, Object> invalid = fixedBody("bad code!", " ");
        invalid.put("unitPoints", null);
        invalid.put("rangeMin", 1);
        admin.post("/api/rules", invalid);
        assertProblem(admin, 400, "SAE-RULE-1001");
        assertThat((List<String>) admin.json("$.fieldErrors[*].field"))
                .containsExactly("ruleCode", "title", "unitPoints", "rangeMin");

        // 数值类型转换失败
        Map<String, Object> badNumber = fixedBody("R-VAL-002", "数值非法");
        badNumber.put("unitPoints", "abc");
        admin.post("/api/rules", badNumber);
        assertProblem(admin, 400, "SAE-RULE-1001");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("unitPoints");
        assertThat((String) admin.json("$.fieldErrors[0].reason")).isEqualTo("单位分值必须是数字");

        // RANGE min > max
        Map<String, Object> badRange = fixedBody("R-VAL-003", "区间非法");
        badRange.put("calcMode", "RANGE");
        badRange.put("unitPoints", null);
        badRange.put("rangeMin", 3);
        badRange.put("rangeMax", 2);
        admin.post("/api/rules", badRange);
        assertProblem(admin, 400, "SAE-RULE-1001");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("rangeMax");

        // 编码重复 → 400 RULE-1001（fieldErrors.ruleCode）
        admin.post("/api/rules", fixedBody("R-DUP-001", "第一条"));
        assertThat(admin.response().getStatus()).isEqualTo(201);
        admin.post("/api/rules", fixedBody("R-DUP-001", "第二条"));
        assertProblem(admin, 400, "SAE-RULE-1001");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("ruleCode");
        assertThat((String) admin.json("$.fieldErrors[0].reason")).contains("已存在");
        Long rows = jdbcTemplate.queryForObject("SELECT count(*) FROM scoring_rule WHERE rule_code = 'R-DUP-001'", Long.class);
        assertThat(rows).isEqualTo(1);
        assertThat(auditCount("RULE_CREATED")).isEqualTo(1);
    }

    @Test
    void assessorCannotWriteAndOnlySeesPublishedCurrent() throws Exception {
        TestApi admin = admin();
        String draftId = createRule(admin, "R-PERM-001", "草稿规则");
        String publishedId = createPublished(admin, "R-PERM-002", "已发布规则");

        TestApi assessor = assessor();
        // 写端点一律 403 SAE-AUTH-3003
        assessor.post("/api/rules", fixedBody("R-PERM-003", "越权创建"));
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assessor.patch("/api/rules/" + draftId, Map.of("title", "越权修改"), 0);
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assessor.delete("/api/rules/" + draftId, 0);
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assessor.post("/api/rules/" + draftId + "/new-version", null);
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assessor.post("/api/rules/" + draftId + "/publish", null);
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assessor.post("/api/rules/" + draftId + "/disable", null);
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assessor.post("/api/rules/import", Map.of("fileId", "1", "commit", false));
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assessor.get("/api/rules/import-template");
        assertProblem(assessor, 403, "SAE-AUTH-3003");

        // 列表只看到已发布当前版本（state 过滤对非 ADMIN 无效）
        assessor.get("/api/rules");
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((Integer) assessor.json("$.total")).isEqualTo(1);
        assertThat((String) assessor.json("$.items[0].ruleCode")).isEqualTo("R-PERM-002");
        assertThat((String) assessor.json("$.items[0].state")).isEqualTo("PUBLISHED");
        assertThat((Boolean) assessor.json("$.items[0].isCurrent")).isTrue();
        assessor.get("/api/rules?state=DRAFT");
        assertThat((Integer) assessor.json("$.total")).isEqualTo(1);
        assertThat((String) assessor.json("$.items[0].ruleCode")).isEqualTo("R-PERM-002");

        // 草稿/不存在对 ASSESSOR 统一 404 SAE-RULE-2001；已发布当前版本可读
        assessor.get("/api/rules/" + draftId);
        assertProblem(assessor, 404, "SAE-RULE-2001");
        assessor.get("/api/rules/" + publishedId);
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((String) assessor.json("$.ruleCode")).isEqualTo("R-PERM-002");
        assessor.get("/api/rules/999999");
        assertProblem(assessor, 404, "SAE-RULE-2001");

        // ADMIN 可见全部
        admin.get("/api/rules");
        assertThat((Integer) admin.json("$.total")).isEqualTo(2);

        // 未登录 → 401
        TestApi anonymous = newApi();
        anonymous.get("/api/rules");
        assertProblem(anonymous, 401, "SAE-AUTH-3001");
    }

    @Test
    void newVersionAndPublishV2DisablesV1() throws Exception {
        TestApi admin = admin();
        String v1Id = createPublished(admin, "R-VER-001", "版本化规则");

        // new-version → 201 DRAFT v2（复制字段，不继承发布状态）
        admin.post("/api/rules/" + v1Id + "/new-version", null);
        assertThat(admin.response().getStatus()).isEqualTo(201);
        String v2Id = admin.json("$.ruleId");
        assertThat((Integer) admin.json("$.ruleVersion")).isEqualTo(2);
        assertThat((String) admin.json("$.state")).isEqualTo("DRAFT");
        assertThat((Boolean) admin.json("$.isCurrent")).isFalse();
        assertThat((Integer) admin.json("$.version")).isEqualTo(0);
        assertThat(num(admin, "$.unitPoints")).isEqualTo(1.0);
        assertThat((Object) admin.json("$.publishedAt")).isNull();
        assertThat((Object) admin.json("$.publishedBy")).isNull();
        assertThat(auditCount("RULE_VERSION_CREATED")).isEqualTo(1);

        // 已有草稿时不可再 new-version（无论基于 v1 还是 v2）→ 409 RULE-1003
        admin.post("/api/rules/" + v1Id + "/new-version", null);
        assertProblem(admin, 409, "SAE-RULE-1003");
        admin.post("/api/rules/" + v2Id + "/new-version", null);
        assertProblem(admin, 409, "SAE-RULE-1003");

        // 编辑 v2 草稿并发布
        admin.patch("/api/rules/" + v2Id, Map.of("unitPoints", 3), 0);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((Integer) admin.json("$.version")).isEqualTo(1);
        Resp published = postWithIfMatch(admin, "/api/rules/" + v2Id + "/publish", 1);
        assertThat(published.status()).as(published.body()).isEqualTo(200);
        assertThat((String) published.json("$.state")).isEqualTo("PUBLISHED");
        assertThat((Boolean) published.json("$.isCurrent")).isTrue();
        assertThat((Integer) published.json("$.ruleVersion")).isEqualTo(2);
        assertThat((Integer) published.json("$.version")).isEqualTo(2);

        // v1 变为 DISABLED、isCurrent=false，且 version 与 snapshot 保持不变
        admin.get("/api/rules/" + v1Id);
        assertThat((String) admin.json("$.state")).isEqualTo("DISABLED");
        assertThat((Boolean) admin.json("$.isCurrent")).isFalse();
        assertThat((Integer) admin.json("$.version")).isEqualTo(1);
        assertThat(num(admin, "$.unitPoints")).isEqualTo(1.0);
        String v1Snapshot = jdbcTemplate.queryForObject(
                "SELECT snapshot::text FROM scoring_rule WHERE id = ?", String.class, Long.parseLong(v1Id));
        assertThat(v1Snapshot).contains("R-VER-001");

        // 同一编码仅一个当前生效版本
        Long currentCount = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM scoring_rule WHERE rule_code = 'R-VER-001' AND state = 'PUBLISHED' AND is_current",
                Long.class);
        assertThat(currentCount).isEqualTo(1);
        Long totalRows = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM scoring_rule WHERE rule_code = 'R-VER-001'", Long.class);
        assertThat(totalRows).isEqualTo(2);

        // ASSESSOR 只看到 v2；读 v1 为 404
        TestApi assessor = assessor();
        assessor.get("/api/rules");
        assertThat((Integer) assessor.json("$.total")).isEqualTo(1);
        assertThat((Integer) assessor.json("$.items[0].ruleVersion")).isEqualTo(2);
        assessor.get("/api/rules/" + v1Id);
        assertProblem(assessor, 404, "SAE-RULE-2001");

        // ADMIN 列表：全量 2 条；按状态过滤各 1 条
        admin.get("/api/rules");
        assertThat((Integer) admin.json("$.total")).isEqualTo(2);
        admin.get("/api/rules?state=PUBLISHED");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        admin.get("/api/rules?state=DISABLED");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);

        // 对已停用的 v1 再次停用 → 409 RULE-1003
        Resp disableV1 = postWithIfMatch(admin, "/api/rules/" + v1Id + "/disable", 1);
        assertThat(disableV1.status()).isEqualTo(409);
        assertThat((String) disableV1.json("$.code")).isEqualTo("SAE-RULE-1003");
    }

    @Test
    void disableCurrentRuleAndDraftCannotBeDisabled() throws Exception {
        TestApi admin = admin();
        String id = createPublished(admin, "R-DIS-001", "待停用规则");

        // 版本不匹配 → 409 RULE-2002 + currentVersion
        Resp stale = postWithIfMatch(admin, "/api/rules/" + id + "/disable", 0);
        assertThat(stale.status()).isEqualTo(409);
        assertThat((String) stale.json("$.code")).isEqualTo("SAE-RULE-2002");
        assertThat((Integer) stale.json("$.currentVersion")).isEqualTo(1);

        // 停用成功
        Resp disabled = postWithIfMatch(admin, "/api/rules/" + id + "/disable", 1);
        assertThat(disabled.status()).as(disabled.body()).isEqualTo(200);
        assertThat((String) disabled.json("$.state")).isEqualTo("DISABLED");
        assertThat((Boolean) disabled.json("$.isCurrent")).isFalse();
        assertThat((Integer) disabled.json("$.version")).isEqualTo(2);

        // 停用后 ASSESSOR 列表为空、详情 404
        TestApi assessor = assessor();
        assessor.get("/api/rules");
        assertThat((Integer) assessor.json("$.total")).isZero();
        assessor.get("/api/rules/" + id);
        assertProblem(assessor, 404, "SAE-RULE-2001");

        // 草稿不可停用 → 409 RULE-1003
        String draftId = createRule(admin, "R-DIS-002", "草稿规则");
        Resp disableDraft = postWithIfMatch(admin, "/api/rules/" + draftId + "/disable", 0);
        assertThat(disableDraft.status()).isEqualTo(409);
        assertThat((String) disableDraft.json("$.code")).isEqualTo("SAE-RULE-1003");
        assertThat(auditCount("RULE_DISABLED")).isEqualTo(1);
    }

    @Test
    void deleteDraftAndReuseCode() throws Exception {
        TestApi admin = admin();
        String id = createRule(admin, "R-DEL-001", "待删除草稿");

        // 版本冲突 → 409 RULE-2002 + currentVersion
        admin.delete("/api/rules/" + id, 5);
        assertProblem(admin, 409, "SAE-RULE-2002");
        assertThat((Integer) admin.json("$.currentVersion")).isEqualTo(0);

        // 删除草稿 → 204；之后 404
        admin.delete("/api/rules/" + id, 0);
        assertThat(admin.response().getStatus()).isEqualTo(204);
        admin.get("/api/rules/" + id);
        assertProblem(admin, 404, "SAE-RULE-2001");
        admin.delete("/api/rules/" + id, 0);
        assertProblem(admin, 404, "SAE-RULE-2001");
        assertThat(auditCount("RULE_DELETED")).isEqualTo(1);

        // 软删后同一编码可重新创建（版本号从 1 开始）
        admin.post("/api/rules", fixedBody("R-DEL-001", "重建规则"));
        assertThat(admin.response().getStatus()).isEqualTo(201);
        assertThat((Integer) admin.json("$.ruleVersion")).isEqualTo(1);
        assertThat((String) admin.json("$.ruleId")).isNotEqualTo(id);
    }

    @Test
    void patchMergeSemanticsForRangeStepAndForeignKeys() throws Exception {
        TestApi admin = admin();

        // 创建 RANGE 规则
        Map<String, Object> range = fixedBody("R-RANGE-001", "区间分规则");
        range.put("calcMode", "RANGE");
        range.put("unitPoints", null);
        range.put("rangeMin", 1);
        range.put("rangeMax", 2);
        admin.post("/api/rules", range);
        assertThat(admin.response().getStatus()).isEqualTo(201);
        String id = admin.json("$.ruleId");
        assertThat(num(admin, "$.rangeMin")).isEqualTo(1.0);
        assertThat(num(admin, "$.rangeMax")).isEqualTo(2.0);
        assertThat((Object) admin.json("$.unitPoints")).isNull();

        // PATCH：切到 STEP，显式传 null 清空区间字段（Map 语义）
        Map<String, Object> toStep = new LinkedHashMap<>();
        toStep.put("calcMode", "STEP");
        toStep.put("stepTiers", List.of(
                Map.of("from", 1, "to", 2, "points", 2),
                Map.of("from", 3, "points", 4)));
        toStep.put("rangeMin", null);
        toStep.put("rangeMax", null);
        toStep.put("maxPoints", 4);
        admin.patch("/api/rules/" + id, toStep, 0);
        assertThat(admin.response().getStatus()).as(admin.body()).isEqualTo(200);
        assertThat((String) admin.json("$.calcMode")).isEqualTo("STEP");
        assertThat((List<Map<String, Object>>) admin.json("$.stepTiers")).hasSize(2);
        assertThat((Object) admin.json("$.stepTiers[1].to")).isNull();
        assertThat(num(admin, "$.stepTiers[1].points")).isEqualTo(4.0);
        assertThat((Object) admin.json("$.rangeMin")).isNull();
        assertThat((Object) admin.json("$.rangeMax")).isNull();
        assertThat((Object) admin.json("$.unitPoints")).isNull();
        assertThat(num(admin, "$.maxPoints")).isEqualTo(4.0);
        assertThat((Integer) admin.json("$.version")).isEqualTo(1);

        // 显式清空 title → 400 RULE-1001（校验失败）
        Map<String, Object> clearTitle = new LinkedHashMap<>();
        clearTitle.put("title", null);
        admin.patch("/api/rules/" + id, clearTitle, 1);
        assertProblem(admin, 400, "SAE-RULE-1001");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("title");

        // 阶梯重叠 → 400 RULE-1001（field=stepTiers）
        admin.patch("/api/rules/" + id, Map.of("stepTiers", List.of(
                Map.of("from", 1, "to", 3, "points", 2),
                Map.of("from", 3, "to", 5, "points", 4))), 1);
        assertProblem(admin, 400, "SAE-RULE-1001");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("stepTiers");

        // 数值类型错误 → 400 RULE-1001
        admin.patch("/api/rules/" + id, Map.of("unitPoints", "abc"), 1);
        assertProblem(admin, 400, "SAE-RULE-1001");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("unitPoints");

        // ruleCode 不可修改
        admin.patch("/api/rules/" + id, Map.of("ruleCode", "R-OTHER-001"), 1);
        assertProblem(admin, 400, "SAE-RULE-1001");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("ruleCode");
        // 传相同 ruleCode 忽略
        admin.patch("/api/rules/" + id, Map.of("ruleCode", "R-RANGE-001", "sourceNote", "改备注"), 1);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((Integer) admin.json("$.version")).isEqualTo(2);

        // 外键不存在（clauseId）→ 400 RULE-1001 而不是 500
        admin.patch("/api/rules/" + id, Map.of("clauseId", "999999"), 2);
        assertProblem(admin, 400, "SAE-RULE-1001");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("clauseId");

        // 日期字符串兼容 yyyy/M/d；未传字段保持不变
        Map<String, Object> dates = new LinkedHashMap<>();
        dates.put("effectiveFrom", "2026/1/5");
        dates.put("effectiveTo", "2026-02-01");
        admin.patch("/api/rules/" + id, dates, 2);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.effectiveFrom")).isEqualTo("2026-01-05");
        assertThat((String) admin.json("$.effectiveTo")).isEqualTo("2026-02-01");
        assertThat((Integer) admin.json("$.version")).isEqualTo(3);

        // 只传 effectiveFrom 与已存 effectiveTo 合并后倒置 → 400（field=effectiveTo）
        admin.patch("/api/rules/" + id, Map.of("effectiveFrom", "2026-03-01"), 3);
        assertProblem(admin, 400, "SAE-RULE-1001");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("effectiveTo");
    }

    @Test
    void listFiltersPagingAndParamValidation() throws Exception {
        TestApi admin = admin();
        Map<String, Object> serious = fixedBody("R-L-002", "严重规则");
        serious.put("level", "SERIOUS");
        admin.post("/api/rules", fixedBody("R-L-001", "一般规则一"));
        assertThat(admin.response().getStatus()).isEqualTo(201);
        admin.post("/api/rules", serious);
        assertThat(admin.response().getStatus()).isEqualTo(201);
        String seriousId = admin.json("$.ruleId");
        admin.post("/api/rules", fixedBody("R-L-003", "一般规则三"));
        assertThat(admin.response().getStatus()).isEqualTo(201);
        Resp published = postWithIfMatch(admin, "/api/rules/" + seriousId + "/publish", 0);
        assertThat(published.status()).isEqualTo(200);

        admin.get("/api/rules");
        assertThat((Integer) admin.json("$.total")).isEqualTo(3);
        assertThat((Integer) admin.json("$.page")).isEqualTo(1);
        assertThat((Integer) admin.json("$.pageSize")).isEqualTo(20);
        assertThat((Integer) admin.json("$.totalPages")).isEqualTo(1);
        assertThat((List<Object>) admin.json("$.items")).hasSize(3);

        admin.get("/api/rules?state=DRAFT");
        assertThat((Integer) admin.json("$.total")).isEqualTo(2);
        admin.get("/api/rules?state=PUBLISHED");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        admin.get("/api/rules?state=DISABLED");
        assertThat((Integer) admin.json("$.total")).isZero();

        admin.get("/api/rules?level=GENERAL");
        assertThat((Integer) admin.json("$.total")).isEqualTo(2);
        admin.get("/api/rules?level=SERIOUS");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        admin.get("/api/rules?level=严重");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        admin.get("/api/rules?state=DRAFT&level=GENERAL");
        assertThat((Integer) admin.json("$.total")).isEqualTo(2);

        admin.get("/api/rules?keyword=R-L-003");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        assertThat((String) admin.json("$.items[0].ruleCode")).isEqualTo("R-L-003");
        admin.get("/api/rules?keyword=严重");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        admin.get("/api/rules?keyword=不存在的关键字");
        assertThat((Integer) admin.json("$.total")).isZero();
        assertThat((List<Object>) admin.json("$.items")).isEmpty();

        admin.get("/api/rules?page=1&pageSize=2");
        assertThat((Integer) admin.json("$.total")).isEqualTo(3);
        assertThat((Integer) admin.json("$.totalPages")).isEqualTo(2);
        assertThat((List<Object>) admin.json("$.items")).hasSize(2);

        admin.get("/api/rules?state=BOGUS");
        assertProblem(admin, 400, "SAE-SYS-1001");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("state");
        admin.get("/api/rules?level=BOGUS");
        assertProblem(admin, 400, "SAE-SYS-1001");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("level");
        admin.get("/api/rules?pageSize=51");
        assertProblem(admin, 400, "SAE-SYS-1001");
        admin.get("/api/rules?page=0");
        assertProblem(admin, 400, "SAE-SYS-1001");
    }

    @Test
    void demoRulesAreReadableWithStepTiersAndVisibleToAssessor() throws Exception {
        // 测试基类默认关闭演示导入（sae.demo.enabled=false），这里与 DemoDataIT 同法临时打开
        ReflectionTestUtils.setField(demoDataService, "enabled", true);
        TestApi admin = admin();
        admin.post("/api/admin/demo/import", null);
        assertThat(admin.response().getStatus()).isEqualTo(200);

        // 演示数据 3 条均为 PUBLISHED + isCurrent，step_tiers/关联条款 ID 读回正常
        admin.get("/api/rules?keyword=R-STEP-001");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        assertThat((String) admin.json("$.items[0].calcMode")).isEqualTo("STEP");
        assertThat((String) admin.json("$.items[0].state")).isEqualTo("PUBLISHED");
        assertThat((Boolean) admin.json("$.items[0].isCurrent")).isTrue();
        assertThat((List<Map<String, Object>>) admin.json("$.items[0].stepTiers")).hasSize(2);
        assertThat((Object) admin.json("$.items[0].stepTiers[1].to")).isNull();
        assertThat(num(admin, "$.items[0].stepTiers[1].points")).isEqualTo(4.0);
        assertThat((String) admin.json("$.items[0].clauseId")).isNotBlank();
        assertThat((String) admin.json("$.items[0].standardVersionId")).isNotBlank();
        assertThat((Object) admin.json("$.items[0].unitPoints")).isNull();
        assertThat((Object) admin.json("$.items[0].rangeMin")).isNull();

        admin.get("/api/rules?keyword=R-FIRE-002");
        assertThat((String) admin.json("$.items[0].calcMode")).isEqualTo("RANGE");
        assertThat(num(admin, "$.items[0].rangeMin")).isEqualTo(1.0);
        assertThat(num(admin, "$.items[0].rangeMax")).isEqualTo(2.0);
        assertThat((Object) admin.json("$.items[0].stepTiers")).isNull();

        TestApi assessor = assessor();
        assessor.get("/api/rules");
        assertThat((Integer) assessor.json("$.total")).isEqualTo(3);
        assertThat((List<String>) assessor.json("$.items[*].ruleCode"))
                .containsExactlyInAnyOrder("R-FIRE-001", "R-FIRE-002", "R-STEP-001");
    }

    @Test
    void missingIfMatchAndUnknownRuleReturnProperErrors() throws Exception {
        TestApi admin = admin();
        String id = createRule(admin, "R-HDR-001", "请求头校验");

        // 缺 If-Match → 400 SYS-1001
        admin.patch("/api/rules/" + id, Map.of("title", "x"), null);
        assertProblem(admin, 400, "SAE-SYS-1001");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("If-Match");
        admin.delete("/api/rules/" + id, null);
        assertProblem(admin, 400, "SAE-SYS-1001");
        admin.post("/api/rules/" + id + "/publish", null);
        assertProblem(admin, 400, "SAE-SYS-1001");
        admin.post("/api/rules/" + id + "/disable", null);
        assertProblem(admin, 400, "SAE-SYS-1001");

        // 不存在 → 404 RULE-2001（各写操作）
        admin.patch("/api/rules/999999", Map.of("title", "x"), 0);
        assertProblem(admin, 404, "SAE-RULE-2001");
        admin.delete("/api/rules/999999", 0);
        assertProblem(admin, 404, "SAE-RULE-2001");
        admin.post("/api/rules/999999/new-version", null);
        assertProblem(admin, 404, "SAE-RULE-2001");
        admin.post("/api/rules/999999/publish", null);
        assertProblem(admin, 400, "SAE-SYS-1001"); // 先校验 If-Match 缺失
        Resp publishMissing = postWithIfMatch(admin, "/api/rules/999999/publish", 0);
        assertThat(publishMissing.status()).isEqualTo(404);
        assertThat((String) publishMissing.json("$.code")).isEqualTo("SAE-RULE-2001");
        Resp disableMissing = postWithIfMatch(admin, "/api/rules/999999/disable", 0);
        assertThat(disableMissing.status()).isEqualTo(404);
        assertThat((String) disableMissing.json("$.code")).isEqualTo("SAE-RULE-2001");
        admin.get("/api/rules/999999");
        assertProblem(admin, 404, "SAE-RULE-2001");

        // 路径参数类型错误
        admin.get("/api/rules/not-a-number");
        assertProblem(admin, 400, "SAE-SYS-1002");
    }
}
