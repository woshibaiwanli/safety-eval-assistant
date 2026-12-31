package com.sae.support;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.testcontainers.containers.PostgreSQLContainer;
import tools.jackson.databind.ObjectMapper;

/**
 * 集成测试基类：Testcontainers 启动 pgvector/pgvector:pg16（与生产/部署同镜像），Flyway 迁移真实执行。
 *
 * <p>每个用例前清空业务表并写入固定的两个账号：admin（ADMIN）、assessor（ASSESSOR），
 * 密码哈希在类加载时算一次（BCrypt strength 12 较慢），用例之间互不影响。</p>
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
@TestPropertySource(properties = {
        "sae.auth.admin-username=admin",
        "sae.auth.admin-initial-password=Admin#Init2026",
        "sae.security.login-max-failures=5",
        "sae.security.lock-minutes=15"
})
public abstract class IntegrationTestBase {

    protected static final String ADMIN_USERNAME = "admin";
    protected static final String ASSESSOR_USERNAME = "assessor";
    protected static final String ADMIN_PASSWORD = "Admin#Init2026";
    protected static final String ASSESSOR_PASSWORD = "Assessor#2026";
    protected static final String STRONG_NEW_PASSWORD = "Strong#New2026";

    private static final BCryptPasswordEncoder ENCODER = new BCryptPasswordEncoder(12);
    private static final String ADMIN_HASH = ENCODER.encode(ADMIN_PASSWORD);
    private static final String ASSESSOR_HASH = ENCODER.encode(ASSESSOR_PASSWORD);

    @SuppressWarnings("resource")
    static final PostgreSQLContainer<?> POSTGRES = new PostgreSQLContainer<>("pgvector/pgvector:pg16")
            .withDatabaseName("sae_test")
            .withUsername("sae")
            .withPassword("sae");

    /** 测试用上传目录：所有集成测试共用（每次 Maven 运行新建一个临时目录，进程退出后由系统清理）。 */
    private static final java.nio.file.Path TEST_UPLOAD_DIR;

    static {
        POSTGRES.start();
        try {
            TEST_UPLOAD_DIR = java.nio.file.Files.createTempDirectory("sae-test-uploads-");
        } catch (java.io.IOException ex) {
            throw new ExceptionInInitializerError(ex);
        }
    }

    @DynamicPropertySource
    static void datasourceProperties(DynamicPropertyRegistry registry) {
        registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
        registry.add("spring.datasource.username", POSTGRES::getUsername);
        registry.add("spring.datasource.password", POSTGRES::getPassword);
        registry.add("sae.file.storage-root", TEST_UPLOAD_DIR::toString);
        registry.add("sae.demo.enabled", () -> "false");
        // 测试机（本机 C: 盘与 CI 虚拟机）磁盘水位可能高于 90%：测试放宽水位阈值，避免“磁盘不足”误伤上传用例；
        // 生产默认仍为 0.9（application.yml）。需要验证水位拦截的用例自行用类级 @TestPropertySource 覆盖。
        registry.add("sae.file.disk-watermark", () -> "0.999");
        // 测试里把轮询/回收间隔缩短，任务用例不用等 30 秒
        registry.add("sae.job.poll-interval-ms", () -> "100");
        registry.add("sae.job.recovery-interval-ms", () -> "500");
    }

    @Autowired
    protected MockMvc mockMvc;

    @Autowired
    protected ObjectMapper objectMapper;

    @Autowired
    protected JdbcTemplate jdbcTemplate;

    @Autowired
    private com.sae.auth.app.LoginThrottle loginThrottle;

    @BeforeEach
    void resetDatabase() {
        truncateAllWithRetry();
        insertUser(ADMIN_USERNAME, ADMIN_HASH, "系统管理员", "ADMIN", false);
        insertUser(ASSESSOR_USERNAME, ASSESSOR_HASH, "演示评估员", "ASSESSOR", false);
        // 登录限速是进程内单例（生产语义），测试之间必须清空，否则互相污染
        loginThrottle.clear();
    }

    /**
     * 清空全部业务表。后台任务 worker 可能仍在执行上一用例提交的任务（如演示导入/发布自动提交的 KB_INDEX、KB_PARSE），
     * 此时 TRUNCATE 需要 AccessExclusiveLock，会与 worker 的行锁互相等待而报死锁/锁超时；
     * 因此失败时短暂退避重试（worker 任务都很短，通常 1–2 次重试即可通过）。
     */
    private void truncateAllWithRetry() {
        String sql = "TRUNCATE TABLE audit_event, project, enterprise_profile, app_user,"
                + " file_object, standard_document, standard_version, kb_clause, kb_chunk, kb_chunk_embedding,"
                + " scoring_rule, job, job_item, ai_call_log, retrieval_log, retrieval_feedback, interpret_note,"
                + " issue, issue_ledger, remediation, remediation_version, idempotency_record,"
                + " agent_step, agent_run, agent_message, agent_session"
                + " RESTART IDENTITY CASCADE";
        org.springframework.dao.DataAccessException last = null;
        for (int attempt = 1; attempt <= 8; attempt++) {
            try {
                jdbcTemplate.execute(sql);
                return;
            } catch (org.springframework.dao.DataAccessException ex) {
                last = ex;
                try {
                    Thread.sleep(150L * attempt);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw ex;
                }
            }
        }
        throw last;
    }

    /** 轮询任务直到终态（SUCCEEDED/PARTIAL/FAILED/CANCELLED）；超时抛 AssertionError。 */
    protected String awaitJob(TestApi api, String jobId, long timeoutMs) throws Exception {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            api.get("/api/jobs/" + jobId);
            String state = api.json("$.state");
            if (java.util.Set.of("SUCCEEDED", "PARTIAL", "FAILED", "CANCELLED").contains(state)) {
                return state;
            }
            Thread.sleep(100);
        }
        throw new AssertionError("任务 " + jobId + " 在 " + timeoutMs + "ms 内未结束");
    }

    protected long insertUser(String username, String passwordHash, String displayName, String role,
                              boolean mustChangePassword) {
        return jdbcTemplate.queryForObject("""
                INSERT INTO app_user (username, password_hash, display_name, role, status, must_change_password)
                VALUES (?, ?, ?, ?, 'ACTIVE', ?)
                RETURNING id
                """, Long.class, username, passwordHash, displayName, role, mustChangePassword);
    }

    protected TestApi newApi() {
        return new TestApi(mockMvc, objectMapper);
    }

    protected static String encodePassword(String rawPassword) {
        return ENCODER.encode(rawPassword);
    }

    /** 断言 Problem Details：HTTP 状态、Content-Type、code、traceId、X-Trace-Id 全部对齐。 */
    protected void assertProblem(MvcResult result, int expectedStatus, String expectedCode) {
        MockHttpServletResponse response = result.getResponse();
        assertThat(response.getStatus()).as("HTTP 状态").isEqualTo(expectedStatus);
        assertThat(response.getContentType()).as("Content-Type").startsWith("application/problem+json");
        String body = new String(response.getContentAsByteArray(), StandardCharsets.UTF_8);
        assertThat((String) JsonPath.read(body, "$.code")).as("Problem code").isEqualTo(expectedCode);
        assertThat((String) JsonPath.read(body, "$.traceId")).as("traceId").isNotBlank();
        assertThat(response.getHeader("X-Trace-Id")).as("X-Trace-Id 响应头").isNotBlank();
        assertThat(((Number) JsonPath.read(body, "$.status")).intValue()).isEqualTo(expectedStatus);
    }

    protected void assertProblem(TestApi api, int expectedStatus, String expectedCode) {
        assertProblem(api.result(), expectedStatus, expectedCode);
    }

    /** 当前库里某个用户名的 session_epoch（验证改密/重置后旧会话失效的数据库侧证据）。 */
    protected int sessionEpochOf(String username) {
        Integer epoch = jdbcTemplate.queryForObject("SELECT session_epoch FROM app_user WHERE username = ?",
                Integer.class, username);
        return epoch == null ? 0 : epoch;
    }
}
