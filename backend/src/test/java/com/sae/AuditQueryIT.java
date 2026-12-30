package com.sae;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.support.IntegrationTestBase;
import com.sae.support.TestApi;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 审计查询（仅 ADMIN）：过滤、分页、detail 为 JSON 对象、日期范围按 Asia/Shanghai 自然日闭区间。 */
class AuditQueryIT extends IntegrationTestBase {

    private static final ZoneId SHANGHAI = ZoneId.of("Asia/Shanghai");

    @Test
    void adminQueriesAuditEventsWithFiltersAndPagination() throws Exception {
        TestApi admin = newApi();
        admin.login(ADMIN_USERNAME, ADMIN_PASSWORD);

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "审计测试项目");
        body.put("code", "WF-AUDIT-1");
        body.put("industry", "陆上风电");
        body.put("scopeNote", "");
        admin.post("/api/projects", body);
        assertThat(admin.response().getStatus()).isEqualTo(201);
        String projectId = admin.json("$.id");

        admin.get("/api/audit-events");
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((Integer) admin.json("$.total")).isEqualTo(2);
        // 按时间倒序：最新的是项目创建
        assertThat((String) admin.json("$.items[0].eventType")).isEqualTo("PROJECT_CREATED");
        assertThat((String) admin.json("$.items[0].eventCategory")).isEqualTo("BUSINESS");
        assertThat((String) admin.json("$.items[0].targetType")).isEqualTo("PROJECT");
        assertThat((String) admin.json("$.items[0].targetId")).isEqualTo(projectId);
        assertThat((String) admin.json("$.items[0].actorUsername")).isEqualTo("admin");
        assertThat((String) admin.json("$.items[0].detail.code")).isEqualTo("WF-AUDIT-1");
        assertThat((String) admin.json("$.items[0].traceId")).isNotBlank();
        assertThat((String) admin.json("$.items[1].eventType")).isEqualTo("AUTH_LOGIN_SUCCESS");

        // 分类过滤
        admin.get("/api/audit-events?category=SECURITY");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        assertThat((String) admin.json("$.items[0].eventType")).isEqualTo("AUTH_LOGIN_SUCCESS");

        // 类型过滤 + 对象过滤
        admin.get("/api/audit-events?eventType=PROJECT_CREATED");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        admin.get("/api/audit-events?targetType=PROJECT&targetId=" + projectId);
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        admin.get("/api/audit-events?eventType=NOT_EXISTS");
        assertThat((Integer) admin.json("$.total")).isEqualTo(0);
        assertThat((List<Object>) admin.json("$.items")).isEmpty();

        // 分页
        admin.get("/api/audit-events?page=1&pageSize=1");
        assertThat((Integer) admin.json("$.total")).isEqualTo(2);
        assertThat((Integer) admin.json("$.totalPages")).isEqualTo(2);
        assertThat((List<Object>) admin.json("$.items")).hasSize(1);

        // 日期范围（Asia/Shanghai 自然日，含端点）
        String today = LocalDate.now(SHANGHAI).toString();
        admin.get("/api/audit-events?from=" + today + "&to=" + today);
        assertThat((Integer) admin.json("$.total")).isEqualTo(2);
        String tomorrow = LocalDate.now(SHANGHAI).plusDays(1).toString();
        admin.get("/api/audit-events?from=" + tomorrow);
        assertThat((Integer) admin.json("$.total")).isEqualTo(0);
        admin.get("/api/audit-events?to=" + LocalDate.now(SHANGHAI).minusDays(1));
        assertThat((Integer) admin.json("$.total")).isEqualTo(0);

        // 非法枚举/日期 → 400
        admin.get("/api/audit-events?category=WHATEVER");
        assertProblem(admin, 400, "SAE-SYS-1002");
        admin.get("/api/audit-events?from=not-a-date");
        assertProblem(admin, 400, "SAE-SYS-1002");
        admin.get("/api/audit-events?pageSize=51");
        assertProblem(admin, 400, "SAE-SYS-1001");
    }

    @Test
    void securityAndBusinessEventsAreRecordedForAuthAndUserManagement() throws Exception {
        TestApi admin = newApi();
        admin.login(ADMIN_USERNAME, ADMIN_PASSWORD);

        // 新建用户 → BUSINESS/USER_CREATED
        admin.post("/api/admin/users", Map.of(
                "username", "audituser", "displayName", "审计用户", "roles", List.of("ASSESSOR"),
                "initialPassword", "Temp#Pass2026"));
        assertThat(admin.response().getStatus()).isEqualTo(201);

        // 一次失败登录 → SECURITY/AUTH_LOGIN_FAILED（不含密码）
        TestApi bad = newApi();
        bad.refreshCsrf();
        bad.post("/api/auth/login", Map.of("username", "audituser", "password", "Wrong#Password9"));
        assertProblem(bad, 401, "SAE-AUTH-3005");

        admin.get("/api/audit-events?eventType=AUTH_LOGIN_FAILED");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        assertThat((String) admin.json("$.items[0].eventCategory")).isEqualTo("SECURITY");
        assertThat(admin.body()).doesNotContain("Wrong#Password9").doesNotContain("Temp#Pass2026");

        admin.get("/api/audit-events?eventType=USER_CREATED");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        assertThat((String) admin.json("$.items[0].targetType")).isEqualTo("USER");
    }

    @Test
    void assessorCannotQueryAuditEvents() throws Exception {
        TestApi assessor = newApi();
        assessor.login(ASSESSOR_USERNAME, ASSESSOR_PASSWORD);
        assessor.get("/api/audit-events");
        assertProblem(assessor, 403, "SAE-AUTH-3003");
    }
}
