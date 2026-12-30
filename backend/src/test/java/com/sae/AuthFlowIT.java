package com.sae;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.sae.support.IntegrationTestBase;
import com.sae.support.TestApi;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.test.web.servlet.MvcResult;

/** 认证链路集成测试：401/CSRF/登录/限速/停用/首登强制改密/改密即踢旧会话/RBAC。 */
class AuthFlowIT extends IntegrationTestBase {

    private long auditCount(String type) {
        Long count = jdbcTemplate.queryForObject("SELECT count(*) FROM audit_event WHERE event_type = ?", Long.class, type);
        return count == null ? 0 : count;
    }

    @Test
    void unauthenticatedApiReturns401ProblemDetails() throws Exception {
        TestApi api = newApi();
        api.get("/api/projects");
        assertProblem(api, 401, "SAE-AUTH-3001");
        assertThat((String) api.json("$.instance")).isEqualTo("/api/projects");
        assertThat(api.body()).doesNotContain("fieldErrors");
    }

    @Test
    void publicEndpointsAreAccessibleWithoutLogin() throws Exception {
        TestApi api = newApi();
        api.get("/api/system/ai-config");
        assertThat(api.response().getStatus()).isEqualTo(200);
        assertThat((String) api.json("$.aiMode")).isEqualTo("STUB");

        api.get("/api/meta/dictionaries");
        assertThat(api.response().getStatus()).isEqualTo(200);
        assertThat((List<String>) api.json("$.issueStates[*].code")).containsExactly(
                "DRAFT", "PENDING_FACTS", "AI_GENERATED", "PENDING_REVIEW", "CONFIRMED", "REJECTED", "VOIDED");
        assertThat((List<String>) api.json("$.degradeReasons[*].code")).hasSize(8);
        assertThat((List<String>) api.json("$.suggestedActions[*].code")).hasSize(6);
    }

    @Test
    void csrfTokenIssuedAndWriteWithoutItIs403() throws Exception {
        TestApi api = newApi();
        api.refreshCsrf();
        assertThat((String) api.json("$.headerName")).isEqualTo("X-XSRF-TOKEN");
        assertThat((String) api.json("$.cookieName")).isEqualTo("XSRF-TOKEN");
        assertThat((String) api.json("$.token")).isNotBlank();

        // 关键一致性：响应体 token 必须等于 Set-Cookie 里的 XSRF-TOKEN 值
        // （前端实际是把 cookie 值原样放进 X-XSRF-TOKEN 头；若两者不一致，真实浏览器写请求必 403）
        String setCookie = api.response().getHeaders("Set-Cookie").stream()
                .filter(h -> h.startsWith("XSRF-TOKEN="))
                .findFirst().orElseThrow(() -> new AssertionError("缺少 XSRF-TOKEN Set-Cookie"));
        String cookieValue = java.net.URLDecoder.decode(
                setCookie.substring("XSRF-TOKEN=".length(), setCookie.indexOf(';')), java.nio.charset.StandardCharsets.UTF_8);
        assertThat(cookieValue).isEqualTo(api.json("$.token"));

        // 不带 CSRF 头的登录 → 403 SAE-AUTH-3002，且不会泄露"用户名密码对不对"
        MvcResult result = api.writeWithoutCsrf(post("/api/auth/login"),
                Map.of("username", ADMIN_USERNAME, "password", ADMIN_PASSWORD)).result();
        assertProblem(result, 403, "SAE-AUTH-3002");
    }

    @Test
    void loginMeAndLogoutFlow() throws Exception {
        TestApi api = newApi();
        api.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        assertThat(api.response().getStatus()).isEqualTo(200);
        assertThat((String) api.json("$.username")).isEqualTo("admin");
        assertThat((String) api.json("$.displayName")).isEqualTo("系统管理员");
        assertThat((List<String>) api.json("$.roles")).containsExactly("ADMIN");
        assertThat((Boolean) api.json("$.mustChangePassword")).isFalse();
        assertThat((String) api.json("$.userId")).isNotBlank();
        // 登录成功必须清掉旧 XSRF-TOKEN（前端接下来要重取 /api/auth/csrf）
        assertThat(api.response().getHeaders("Set-Cookie"))
                .anyMatch(header -> header.contains("XSRF-TOKEN=") && header.contains("Max-Age=0"));
        assertThat(api.session()).isNotNull();

        api.get("/api/auth/me");
        assertThat(api.response().getStatus()).isEqualTo(200);
        assertThat((String) api.json("$.username")).isEqualTo("admin");
        assertThat((Integer) api.json("$.sessionEpoch")).isEqualTo(0);

        api.get("/api/projects");
        assertThat(api.response().getStatus()).isEqualTo(200);

        api.post("/api/auth/logout", Map.of());
        assertThat(api.response().getStatus()).isEqualTo(204);
        assertThat(auditCount("AUTH_LOGOUT")).isEqualTo(1);

        api.get("/api/auth/me");
        assertProblem(api, 401, "SAE-AUTH-3001");
    }

    @Test
    void wrongPasswordReturns401AndWritesAudit() throws Exception {
        TestApi api = newApi();
        api.refreshCsrf();
        api.post("/api/auth/login", Map.of("username", ADMIN_USERNAME, "password", "Wrong#Password123"));
        assertProblem(api, 401, "SAE-AUTH-3005");
        // 不泄露"用户名是否存在"：不存在的用户名同样 401 同一错误码
        api.post("/api/auth/login", Map.of("username", "nobody", "password", "Wrong#Password123"));
        assertProblem(api, 401, "SAE-AUTH-3005");
        assertThat(auditCount("AUTH_LOGIN_FAILED")).isEqualTo(2);
    }

    @Test
    void blankUsernameIs400WithFieldErrors() throws Exception {
        TestApi api = newApi();
        api.refreshCsrf();
        api.post("/api/auth/login", Map.of("username", " ", "password", "x"));
        assertProblem(api, 400, "SAE-AUTH-1001");
        assertThat((List<String>) api.json("$.fieldErrors[*].field")).contains("username");
    }

    @Test
    void disabledAccountLoginIs403() throws Exception {
        jdbcTemplate.update("UPDATE app_user SET status = 'DISABLED' WHERE username = ?", ASSESSOR_USERNAME);
        TestApi api = newApi();
        api.refreshCsrf();
        api.post("/api/auth/login", Map.of("username", ASSESSOR_USERNAME, "password", ASSESSOR_PASSWORD));
        assertProblem(api, 403, "SAE-AUTH-2001");
    }

    @Test
    void sixAttemptsAfterFiveFailuresAreThrottled429() throws Exception {
        TestApi api = newApi();
        api.refreshCsrf();
        for (int i = 0; i < 5; i++) {
            api.post("/api/auth/login", Map.of("username", ADMIN_USERNAME, "password", "Wrong#Password123"));
            assertProblem(api, 401, "SAE-AUTH-3005");
        }
        // 第 6 次即使密码正确也被限速拦截（不查库不比对哈希）
        api.post("/api/auth/login", Map.of("username", ADMIN_USERNAME, "password", ADMIN_PASSWORD));
        assertProblem(api, 429, "SAE-AUTH-3004");
        assertThat(auditCount("AUTH_LOGIN_BLOCKED")).isEqualTo(1);
    }

    @Test
    void firstLoginMustChangePasswordBeforeUsingOtherApis() throws Exception {
        insertUser("newbie", encodePassword(ASSESSOR_PASSWORD), "新评估员", "ASSESSOR", true);

        TestApi api = newApi();
        api.login("newbie", ASSESSOR_PASSWORD);
        assertThat(api.response().getStatus()).isEqualTo(200);
        assertThat((Boolean) api.json("$.mustChangePassword")).isTrue();

        // 只放行 me / csrf / change-password / logout，其余 403 SAE-AUTH-2002
        api.get("/api/auth/me");
        assertThat(api.response().getStatus()).isEqualTo(200);
        api.get("/api/projects");
        assertProblem(api, 403, "SAE-AUTH-2002");

        // 原密码错 → 400 AUTH-1003
        api.post("/api/auth/change-password",
                Map.of("oldPassword", "Wrong#Old2026", "newPassword", STRONG_NEW_PASSWORD));
        assertProblem(api, 400, "SAE-AUTH-1003");

        // 新密码不合策略 → 400 AUTH-1002（字段定位到 newPassword）
        api.post("/api/auth/change-password", Map.of("oldPassword", ASSESSOR_PASSWORD, "newPassword", "short"));
        assertProblem(api, 400, "SAE-AUTH-1002");
        assertThat((List<String>) api.json("$.fieldErrors[*].field")).containsOnly("newPassword");

        // 合法改密 → 204，当前会话继续可用且 mustChangePassword=false
        api.post("/api/auth/change-password",
                Map.of("oldPassword", ASSESSOR_PASSWORD, "newPassword", STRONG_NEW_PASSWORD));
        assertThat(api.response().getStatus()).isEqualTo(204);
        assertThat(sessionEpochOf("newbie")).isEqualTo(1);
        api.get("/api/auth/me");
        assertThat((Boolean) api.json("$.mustChangePassword")).isFalse();
        assertThat((Integer) api.json("$.sessionEpoch")).isEqualTo(1);
        api.get("/api/projects");
        assertThat(api.response().getStatus()).isEqualTo(200);
        assertThat(auditCount("AUTH_PASSWORD_CHANGED")).isEqualTo(1);

        // 旧密码不再能登录
        TestApi other = newApi();
        other.refreshCsrf();
        other.post("/api/auth/login", Map.of("username", "newbie", "password", ASSESSOR_PASSWORD));
        assertProblem(other, 401, "SAE-AUTH-3005");
    }

    @Test
    void sessionEpochChangeInvalidatesExistingSessionImmediately() throws Exception {
        TestApi api = newApi();
        api.login(ASSESSOR_USERNAME, ASSESSOR_PASSWORD);
        api.get("/api/auth/me");
        assertThat(api.response().getStatus()).isEqualTo(200);

        // 模拟管理员重置密码/停用/改角色导致 session_epoch+1
        jdbcTemplate.update("UPDATE app_user SET session_epoch = session_epoch + 1 WHERE username = ?",
                ASSESSOR_USERNAME);

        api.get("/api/auth/me");
        assertProblem(api, 401, "SAE-AUTH-3001");
        api.get("/api/projects");
        assertProblem(api, 401, "SAE-AUTH-3001");
    }

    @Test
    void roleMatrixAdminOnlyEndpointsRejectAssessor() throws Exception {
        TestApi assessor = newApi();
        assessor.login(ASSESSOR_USERNAME, ASSESSOR_PASSWORD);
        assessor.get("/api/admin/users");
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assessor.get("/api/audit-events");
        assertProblem(assessor, 403, "SAE-AUTH-3003");

        TestApi admin = newApi();
        admin.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        admin.get("/api/admin/users");
        assertThat(admin.response().getStatus()).isEqualTo(200);
        admin.get("/api/audit-events");
        assertThat(admin.response().getStatus()).isEqualTo(200);
    }

    @Test
    void authenticatedWriteWithoutCsrfIs403() throws Exception {
        TestApi api = newApi();
        api.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        MockHttpSession session = api.session();
        MvcResult result = api.writeWithoutCsrf(post("/api/projects"),
                Map.of("name", "x", "code", "X-1", "industry", "陆上风电")).result();
        assertProblem(result, 403, "SAE-AUTH-3002");
        assertThat(session).isNotNull();
    }
}
