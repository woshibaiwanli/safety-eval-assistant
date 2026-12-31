package com.sae.retrieval.support;

import com.sae.demo.app.DemoDataService;
import com.sae.support.IntegrationTestBase;
import com.sae.support.TestApi;
import jakarta.servlet.http.Cookie;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * 检索集成测试共用基类（不匹配 *Test / *IT 命名，不会被 Surefire 当测试类执行）。
 *
 * <p>做三件事：</p>
 * <ol>
 *   <li>演示开关：与 DemoDataIT 同款反射打开 {@code DemoDataService.enabled}，@AfterEach 复位（共享 Spring 上下文，
 *       单例字段不复位会污染其它测试）；</li>
 *   <li>假网关复位：@BeforeEach/@AfterEach 调 {@link FakeAiGateway#reset()}（共享上下文里故障开关必须复位）；</li>
 *   <li>阈值覆盖：把 {@code sae.retrieval.min-evidence-score} 设为 0.35（见下方说明）。</li>
 * </ol>
 *
 * <p><b>为什么覆盖 min-evidence-score=0.35</b>：application.yml 默认 0.45 是待主理人用黄金集校准的初值。按契约证据分公式
 * （wE=0.6, wK=0.4，关键词部分最高 0.4）：① 纯条款号查询只有一个 term 命中（keywordHits=1 → 关键词部分 0.2），
 * evidence ≈ 0.6*cos + 0.2 ≈ 0.40–0.46，默认 0.45 会把“条款号精确查询”误拒；② 向量通道不可用时（仅关键词）
 * evidence 上限 = 0.40 < 0.45，默认值会让“仅关键词降级”永远变成 LOW_EVIDENCE_SCORE 拒答，与降级契约
 * （候选照常返回 + NOT_GENERATED）冲突。0.35 下两类用例都稳定通过，而“库外问题”（无关键词命中且 cosine < 0.50）
 * 仍按 NO_KEYWORD_AND_LOW_SEMANTIC 拒答，不受阈值影响。默认值仍以 application.yml 为准，待主理人用黄金集校准后决定是否调整。</p>
 */
public abstract class RetrievalItBase extends IntegrationTestBase {

    protected static final String DEMO_STANDARD_NO = "SYN-LXFD-2026";
    protected static final String FIRE_QUERY = "风机机舱里的灭火器压力表看着不正常，平时也没人检查";
    /** 与演示库完全无关键词重合的库外问题（bigram 在 44 条条款正文中零命中）。 */
    protected static final String OUT_OF_LIBRARY_QUERY = "煤矿瓦斯抽采达标评判怎么做？";

    @Autowired
    protected DemoDataService demoDataService;

    /** 假网关（仅当 sae.test.fake-ai 非 false 时存在；用真实 Stub 复核时为 null）。 */
    @Autowired(required = false)
    protected FakeAiGateway fakeAiGateway;

    @DynamicPropertySource
    static void retrievalThreshold(DynamicPropertyRegistry registry) {
        registry.add("sae.retrieval.min-evidence-score", () -> "0.35");
    }

    @BeforeEach
    void openDemoAndResetFake() {
        ReflectionTestUtils.setField(demoDataService, "enabled", true);
        if (fakeAiGateway != null) {
            fakeAiGateway.reset();
        }
    }

    @AfterEach
    void closeDemoAndResetFake() {
        ReflectionTestUtils.setField(demoDataService, "enabled", false);
        if (fakeAiGateway != null) {
            fakeAiGateway.reset();
        }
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

    protected long count(String sql, Object... args) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, args);
        return value == null ? 0L : value;
    }

    /** 导入合成演示数据（POST /api/admin/demo/import，200），返回演示版本 id。 */
    protected String importDemo(TestApi admin) throws Exception {
        admin.post("/api/admin/demo/import", null);
        if (admin.response().getStatus() != 200) {
            throw new AssertionError("导入演示数据失败 status=" + admin.response().getStatus() + " body=" + admin.body());
        }
        Long versionId = jdbcTemplate.queryForObject("""
                SELECT v.id FROM standard_version v
                JOIN standard_document d ON d.id = v.document_id
                WHERE d.standard_no = ? AND v.is_current AND v.deleted_at IS NULL
                LIMIT 1
                """, Long.class, DEMO_STANDARD_NO);
        if (versionId == null) {
            throw new AssertionError("演示版本不存在");
        }
        return String.valueOf(versionId);
    }

    /** 导入演示数据并等待自动提交的 KB_INDEX 任务成功，返回演示版本 id。 */
    protected String importDemoAndAwaitIndex(TestApi admin) throws Exception {
        String vid = importDemo(admin);
        admin.get("/api/jobs?type=KB_INDEX&pageSize=1");
        if (admin.json("$.total") == null || ((Integer) admin.json("$.total")) < 1) {
            throw new AssertionError("演示导入后未产生 KB_INDEX 任务 body=" + admin.body());
        }
        String jobId = admin.json("$.items[0].jobId");
        String state = awaitJob(admin, jobId, 30_000);
        if (!"SUCCEEDED".equals(state)) {
            throw new AssertionError("演示库 KB_INDEX 任务未成功 state=" + state + " body=" + admin.body());
        }
        return vid;
    }

    /** 带自定义请求头的 POST（如 Idempotency-Key）：手工带 CSRF 双提交令牌后走 TestApi.writeWithoutCsrf。 */
    protected static TestApi postWithHeader(TestApi api, String url, Object body, String headerName, String headerValue)
            throws Exception {
        api.refreshCsrf();
        String token = api.json("$.token");
        MockHttpServletRequestBuilder builder = MockMvcRequestBuilders.post(url)
                .cookie(new Cookie("XSRF-TOKEN", token))
                .header("X-XSRF-TOKEN", token)
                .header(headerName, headerValue);
        return api.writeWithoutCsrf(builder, body);
    }

    protected static Map<String, Object> filters(boolean includeHistory, boolean includeCustomUnverified) {
        return Map.of("includeHistory", includeHistory, "includeCustomUnverified", includeCustomUnverified);
    }
}
