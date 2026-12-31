package com.sae;

import com.sae.demo.app.DemoDataService;
import com.sae.support.IntegrationTestBase;
import com.sae.support.TestApi;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * M5 问题单集成测试共用基座（命名不匹配 *Test/*IT，不被单独执行）：
 * 反射打开合成演示数据（DemoDataService.enabled，@AfterEach 复位，套路同 RetrievalItBase），
 * 并提供演示库定位助手（演示项目 / 条款号 → 条款 id / 规则编码 → 规则 id）与带自定义请求头的 POST。
 */
public abstract class IssueItSupport extends IntegrationTestBase {

    protected static final String DEMO_PROJECT_CODE = "SYN-WIND-001";

    @Autowired
    protected DemoDataService demoDataService;

    @BeforeEach
    void openDemoData() {
        ReflectionTestUtils.setField(demoDataService, "enabled", true);
    }

    @AfterEach
    void closeDemoData() {
        ReflectionTestUtils.setField(demoDataService, "enabled", false);
    }

    protected TestApi admin() throws Exception {
        TestApi api = newApi();
        api.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        return api;
    }

    protected TestApi assessor() throws Exception {
        TestApi api = newApi();
        api.login(ASSESSOR_USERNAME, ASSESSOR_PASSWORD);
        return api;
    }

    /** 导入合成演示数据（幂等），返回演示项目 id。 */
    protected long importDemo(TestApi admin) throws Exception {
        admin.post("/api/admin/demo/import", null);
        if (admin.response().getStatus() != 200) {
            throw new AssertionError("导入演示数据失败 status=" + admin.response().getStatus()
                    + " body=" + admin.body());
        }
        Long projectId = jdbcTemplate.queryForObject(
                "SELECT id FROM project WHERE code = ? AND deleted_at IS NULL LIMIT 1",
                Long.class, DEMO_PROJECT_CODE);
        if (projectId == null) {
            throw new AssertionError("演示项目不存在：" + DEMO_PROJECT_CODE);
        }
        return projectId;
    }

    protected long clauseIdByNo(String clauseNo) {
        Long id = jdbcTemplate.queryForObject("""
                SELECT c.id FROM kb_clause c
                WHERE c.clause_no = ? AND c.status = 'CURRENT' AND c.deleted_at IS NULL
                LIMIT 1
                """, Long.class, clauseNo);
        if (id == null) {
            throw new AssertionError("演示条款不存在：" + clauseNo);
        }
        return id;
    }

    protected long ruleIdByCode(String ruleCode) {
        Long id = jdbcTemplate.queryForObject("""
                SELECT id FROM scoring_rule
                WHERE rule_code = ? AND state = 'PUBLISHED' AND is_current AND deleted_at IS NULL
                LIMIT 1
                """, Long.class, ruleCode);
        if (id == null) {
            throw new AssertionError("演示规则不存在或未发布：" + ruleCode);
        }
        return id;
    }

    /** 带自定义请求头（如 Idempotency-Key）的 POST：手工带 CSRF 双提交令牌。 */
    protected static TestApi postWithHeader(TestApi api, String url, Object body,
                                            String headerName, String headerValue) throws Exception {
        api.refreshCsrf();
        String token = api.json("$.token");
        MockHttpServletRequestBuilder builder = MockMvcRequestBuilders.post(url)
                .cookie(new Cookie("XSRF-TOKEN", token))
                .header("X-XSRF-TOKEN", token)
                .header(headerName, headerValue);
        return api.writeWithoutCsrf(builder, body);
    }
}
