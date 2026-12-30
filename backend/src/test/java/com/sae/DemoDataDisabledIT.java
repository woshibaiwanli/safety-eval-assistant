package com.sae;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.demo.app.DemoDataService;
import com.sae.support.IntegrationTestBase;
import com.sae.support.TestApi;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 演示数据导入开关关闭时的行为（{@code sae.demo.enabled=false}，生产/受限环境口径）。
 *
 * <p>测试基类默认关闭该开关，本类不做任何覆盖，因此走的是真实的“关闭”配置：即使 ADMIN 调用
 * {@code POST /api/admin/demo/import} 也应返回 403 SAE-AUTH-3003，detail 明确提示已关闭，且不得写入任何数据或审计。</p>
 */
class DemoDataDisabledIT extends IntegrationTestBase {

    @Autowired
    private DemoDataService demoDataService;

    /**
     * 不依赖测试执行顺序：同上下文里若有别的测试把演示开关临时打开过，这里显式复位为关闭（与基类属性一致）。
     * 同理 DemoDataIT / RuleIT 在 @AfterEach 里复位，双向兜底。
     */
    @BeforeEach
    void ensureDemoImportDisabled() {
        ReflectionTestUtils.setField(demoDataService, "enabled", false);
    }

    private long count(String sql) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class);
        return value == null ? 0 : value;
    }

    @Test
    void adminImportIsRejectedWhenDemoDisabled() throws Exception {
        TestApi admin = newApi();
        admin.login(ADMIN_USERNAME, ADMIN_PASSWORD);

        admin.post("/api/admin/demo/import", null);
        assertProblem(admin, 403, "SAE-AUTH-3003");
        assertThat((String) admin.json("$.detail")).isEqualTo("演示数据导入已在当前环境关闭");

        assertThat(count("SELECT count(*) FROM standard_document")).isZero();
        assertThat(count("SELECT count(*) FROM kb_clause")).isZero();
        assertThat(count("SELECT count(*) FROM kb_chunk")).isZero();
        assertThat(count("SELECT count(*) FROM scoring_rule")).isZero();
        assertThat(count("SELECT count(*) FROM project")).isZero();
        assertThat(count("SELECT count(*) FROM enterprise_profile")).isZero();
        assertThat(count("SELECT count(*) FROM audit_event WHERE event_type = 'DEMO_DATA_IMPORTED'")).isZero();
    }
}
