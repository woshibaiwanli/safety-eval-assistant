package com.sae;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import com.sae.support.IntegrationTestBase;
import com.sae.support.TestApi;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 管理员用户管理：新建（临时密码）、重名、弱密码、停用自己、停用/重置后旧会话失效、列表分页。 */
class AdminUserIT extends IntegrationTestBase {

    private long auditCount(String type) {
        Long count = jdbcTemplate.queryForObject("SELECT count(*) FROM audit_event WHERE event_type = ?", Long.class, type);
        return count == null ? 0 : count;
    }

    private String createUser(TestApi admin, String username, String password) throws Exception {
        Map<String, Object> body = Map.of(
                "username", username,
                "displayName", "测试用户 " + username,
                "roles", List.of("ASSESSOR"),
                "initialPassword", password);
        admin.post("/api/admin/users", body);
        assertThat(admin.response().getStatus()).isEqualTo(201);
        return admin.json("$.id");
    }

    @Test
    void adminCreatesUserWhoMustChangePasswordOnFirstLogin() throws Exception {
        TestApi admin = newApi();
        admin.login(ADMIN_USERNAME, ADMIN_PASSWORD);

        String userId = createUser(admin, "lisi", "Temp#Pass2026");
        assertThat((String) admin.json("$.username")).isEqualTo("lisi");
        assertThat((List<String>) admin.json("$.roles")).containsExactly("ASSESSOR");
        assertThat((String) admin.json("$.status")).isEqualTo("ACTIVE");
        assertThat((Boolean) admin.json("$.mustChangePassword")).isTrue();
        // 响应绝不回显密码或哈希
        assertThat(admin.body()).doesNotContain("Temp#Pass2026").doesNotContain("$2a$");
        assertThat(auditCount("USER_CREATED")).isEqualTo(1);

        TestApi newbie = newApi();
        newbie.login("lisi", "Temp#Pass2026");
        assertThat(newbie.response().getStatus()).isEqualTo(200);
        assertThat((String) newbie.json("$.userId")).isEqualTo(userId);
        assertThat((Boolean) newbie.json("$.mustChangePassword")).isTrue();
    }

    @Test
    void duplicateUsernameReturns409() throws Exception {
        TestApi admin = newApi();
        admin.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        createUser(admin, "lisi", "Temp#Pass2026");

        admin.post("/api/admin/users", Map.of(
                "username", "lisi", "displayName", "重复", "roles", List.of("ASSESSOR"),
                "initialPassword", "Temp#Pass2026"));
        assertProblem(admin, 409, "SAE-AUTH-2004");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("username");
    }

    @Test
    void weakInitialPasswordIsRejectedWithPolicyCode() throws Exception {
        TestApi admin = newApi();
        admin.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        admin.post("/api/admin/users", Map.of(
                "username", "wangwu", "displayName", "王五", "roles", List.of("ASSESSOR"),
                "initialPassword", "123456"));
        assertProblem(admin, 400, "SAE-AUTH-1002");
        assertThat((List<String>) admin.json("$.fieldErrors[*].field")).containsOnly("initialPassword");
        assertThat(auditCount("USER_CREATED")).isZero();
    }

    @Test
    void invalidRoleOrUsernameIs400() throws Exception {
        TestApi admin = newApi();
        admin.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        admin.post("/api/admin/users", Map.of(
                "username", "bad name", "displayName", "x", "roles", List.of("ADMIN"),
                "initialPassword", "Temp#Pass2026"));
        assertProblem(admin, 400, "SAE-AUTH-1001");
        assertThat((List<String>) admin.json("$.fieldErrors[*].field")).contains("username");

        admin.post("/api/admin/users", Map.of(
                "username", "validname", "displayName", "x", "roles", List.of("ADMIN", "ASSESSOR"),
                "initialPassword", "Temp#Pass2026"));
        assertProblem(admin, 400, "SAE-AUTH-1001");
        assertThat((List<String>) admin.json("$.fieldErrors[*].field")).contains("roles");
    }

    @Test
    void adminCannotDisableOrDemoteSelf() throws Exception {
        TestApi admin = newApi();
        admin.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        String adminId = String.valueOf(jdbcTemplate.queryForObject(
                "SELECT id FROM app_user WHERE username = 'admin'", Long.class));

        admin.patch("/api/admin/users/" + adminId, Map.of("status", "DISABLED"), null);
        assertProblem(admin, 409, "SAE-AUTH-2003");

        admin.patch("/api/admin/users/" + adminId, Map.of("roles", List.of("ASSESSOR")), null);
        assertProblem(admin, 409, "SAE-AUTH-2003");

        // 改自己的显示名是允许的
        admin.patch("/api/admin/users/" + adminId, Map.of("displayName", "总管理员"), null);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.displayName")).isEqualTo("总管理员");
        assertThat((String) admin.json("$.status")).isEqualTo("ACTIVE");
    }

    @Test
    void disablingUserInvalidatesOldSessionAndBlocksLogin() throws Exception {
        TestApi admin = newApi();
        admin.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        String userId = createUser(admin, "lisi", "Temp#Pass2026");

        TestApi lisi = newApi();
        lisi.login("lisi", "Temp#Pass2026");
        lisi.get("/api/auth/me");
        assertThat(lisi.response().getStatus()).isEqualTo(200);

        admin.patch("/api/admin/users/" + userId, Map.of("status", "DISABLED"), null);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.status")).isEqualTo("DISABLED");

        // 旧会话下一次请求即 401（session_epoch 已 +1）
        lisi.get("/api/auth/me");
        assertProblem(lisi, 401, "SAE-AUTH-3001");
        // 重新登录被拒：403 账号已停用
        TestApi retry = newApi();
        retry.refreshCsrf();
        retry.post("/api/auth/login", Map.of("username", "lisi", "password", "Temp#Pass2026"));
        assertProblem(retry, 403, "SAE-AUTH-2001");
        assertThat(auditCount("USER_UPDATED")).isEqualTo(1);
    }

    @Test
    void resetPasswordInvalidatesOldSessionAndForcesChangeOnNextLogin() throws Exception {
        TestApi admin = newApi();
        admin.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        String userId = createUser(admin, "lisi", "Temp#Pass2026");

        TestApi lisi = newApi();
        lisi.login("lisi", "Temp#Pass2026");
        lisi.get("/api/auth/me");
        assertThat(lisi.response().getStatus()).isEqualTo(200);

        admin.post("/api/admin/users/" + userId + "/reset-password", Map.of("newPassword", "Reset#Pass2026"));
        assertThat(admin.response().getStatus()).isEqualTo(204);
        assertThat(auditCount("USER_PASSWORD_RESET")).isEqualTo(1);

        // 旧会话立即失效
        lisi.get("/api/auth/me");
        assertProblem(lisi, 401, "SAE-AUTH-3001");

        // 旧密码不能登录，新密码可以但必须改密
        TestApi old = newApi();
        old.refreshCsrf();
        old.post("/api/auth/login", Map.of("username", "lisi", "password", "Temp#Pass2026"));
        assertProblem(old, 401, "SAE-AUTH-3005");

        TestApi fresh = newApi();
        fresh.login("lisi", "Reset#Pass2026");
        assertThat(fresh.response().getStatus()).isEqualTo(200);
        assertThat((Boolean) fresh.json("$.mustChangePassword")).isTrue();
    }

    @Test
    void resetPasswordAppliesPolicy() throws Exception {
        TestApi admin = newApi();
        admin.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        String userId = createUser(admin, "lisi", "Temp#Pass2026");
        admin.post("/api/admin/users/" + userId + "/reset-password", Map.of("newPassword", "lisi"));
        assertProblem(admin, 400, "SAE-AUTH-1002");
    }

    @Test
    void listUsersSupportsFilterAndPagination() throws Exception {
        TestApi admin = newApi();
        admin.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        createUser(admin, "lisi", "Temp#Pass2026");

        admin.get("/api/admin/users");
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((Integer) admin.json("$.total")).isEqualTo(3);
        // 响应绝不含密码哈希
        assertThat(admin.body()).doesNotContain("passwordHash").doesNotContain("$2a$");

        admin.get("/api/admin/users?keyword=lisi");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        assertThat((String) admin.json("$.items[0].username")).isEqualTo("lisi");

        admin.get("/api/admin/users?role=ADMIN");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);

        admin.get("/api/admin/users?page=2&pageSize=2");
        assertThat((Integer) admin.json("$.total")).isEqualTo(3);
        assertThat((Integer) admin.json("$.totalPages")).isEqualTo(2);
        assertThat((List<Object>) admin.json("$.items")).hasSize(1);

        admin.get("/api/admin/users?pageSize=51");
        assertProblem(admin, 400, "SAE-SYS-1001");
    }

    @Test
    void updatingUnknownUserReturns404() throws Exception {
        TestApi admin = newApi();
        admin.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        admin.patch("/api/admin/users/999999", Map.of("displayName", "无此人"), null);
        assertProblem(admin, 404, "SAE-AUTH-4001");
    }
}
