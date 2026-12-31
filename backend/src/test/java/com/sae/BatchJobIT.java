package com.sae;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sae.auth.api.CurrentUser;
import com.sae.batch.api.JobContext;
import com.sae.batch.api.JobDto;
import com.sae.batch.api.JobHandler;
import com.sae.batch.api.JobPermanentException;
import com.sae.batch.api.JobService;
import com.sae.batch.api.JobTypes;
import com.sae.batch.app.JobWorker;
import com.sae.batch.infra.JobProperties;
import com.sae.batch.infra.JobRepository;
import com.sae.batch.infra.JobRepository.RecoveryResult;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.support.IntegrationTestBase;
import com.sae.support.TestApi;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.TestPropertySource;

/**
 * batch 模块集成测试（真实 Spring 上下文 + Testcontainers + 常驻 worker 线程）。
 *
 * <p>用测试专用 JobHandler（jobType=EMBEDDING_BACKFILL）按 payload 模拟：步进/休眠、第 k 次前失败、
 * 永久失败、闸门阻塞（用于稳定构造 PENDING/RUNNING 状态与占满并发）。每个用例开始前（resetDatabase 之后）
 * 重置 handler 静态计数；每个用例结束前都把提交的任务等到终态，避免后台线程碰到下一个用例已 TRUNCATE 的表。</p>
 */
@TestPropertySource(properties = {
        "sae.job.poll-interval-ms=80",
        // 定时回收拉长到 10 分钟：回收语义由用例显式调用 jobWorker.recoverNow() 触发，时序确定不 flaky
        "sae.job.recovery-interval-ms=600000"
})
class BatchJobIT extends IntegrationTestBase {

    /** resetDatabase 固定重建 admin(id=1)/assessor(id=2)；直接调 JobService 时用手工构造的 actor。 */
    private static final CurrentUser ADMIN_ACTOR = new CurrentUser("1", "admin", "系统管理员", List.of("ADMIN"), false, 0);
    private static final CurrentUser ASSESSOR_ACTOR = new CurrentUser("2", "assessor", "演示评估员", List.of("ASSESSOR"), false, 0);

    @Autowired
    JobService jobService;
    @Autowired
    JobRepository jobRepository;
    @Autowired
    JobWorker jobWorker;
    @Autowired
    JobProperties jobProperties;

    @TestConfiguration
    static class ScriptedJobConfig {
        @Bean
        JobHandler scriptedJobHandler() {
            return new ScriptedJobHandler();
        }
    }

    /** 测试用任务处理器：行为完全由 payload 控制（见 handle 内注释）。 */
    static class ScriptedJobHandler implements JobHandler {

        static final AtomicInteger totalCalls = new AtomicInteger();
        static final Map<Long, AtomicInteger> callsByJob = new ConcurrentHashMap<>();
        static volatile CountDownLatch startedLatch = new CountDownLatch(0);
        static volatile CountDownLatch gate = new CountDownLatch(0);

        static void reset() {
            totalCalls.set(0);
            callsByJob.clear();
            startedLatch = new CountDownLatch(0);
            gate = new CountDownLatch(0);
        }

        /** 下一次 handle 进入时倒计数；armStarted(1) 后可 await 确认任务已真正开始执行。 */
        static void armStarted(int parties) {
            startedLatch = new CountDownLatch(parties);
        }

        /** 给带 gated=true 的 payload 装闸门：handler 阻塞在 gate.await，直到 openGate()。 */
        static void armGate() {
            gate = new CountDownLatch(1);
        }

        static void openGate() {
            gate.countDown();
        }

        static int callsOf(long jobId) {
            AtomicInteger count = callsByJob.get(jobId);
            return count == null ? 0 : count.get();
        }

        @Override
        public String jobType() {
            return JobTypes.EMBEDDING_BACKFILL;
        }

        @Override
        public void handle(JobContext ctx) throws Exception {
            totalCalls.incrementAndGet();
            int callNo = callsByJob.computeIfAbsent(ctx.jobId(), k -> new AtomicInteger()).incrementAndGet();
            startedLatch.countDown();
            Map<String, Object> payload = ctx.payload();
            if (Boolean.TRUE.equals(payload.get("gated"))) {
                // 阻塞直到测试放行：用来把任务稳定停在 RUNNING，或占满 worker 并发
                if (!gate.await(15, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("测试闸门等待超时");
                }
            }
            if (Boolean.TRUE.equals(payload.get("permanent"))) {
                throw new JobPermanentException("SAE-KB-2004", "模拟永久失败");
            }
            int failTimes = intOf(payload.get("failTimes"), 0);
            if (callNo <= failTimes) {
                // 前 failTimes 次调用抛普通异常 → 触发重试
                throw new IllegalStateException("模拟失败 #" + callNo);
            }
            int steps = intOf(payload.get("steps"), 1);
            long sleepMs = longOf(payload.get("sleepMs"), 0L);
            ctx.progressTotal(steps);
            for (int i = 1; i <= steps; i++) {
                if (ctx.cancelRequested()) {
                    // 约定：handler 检测到取消直接 return，由 worker 写 CANCELLED
                    return;
                }
                if (sleepMs > 0) {
                    Thread.sleep(sleepMs);
                }
                ctx.advance(1);
                if (i % 5 == 0) {
                    ctx.heartbeat();
                }
            }
            ctx.putResult("steps", steps);
            ctx.putResult("tag", payload.get("tag"));
        }

        private static int intOf(Object value, int fallback) {
            return value instanceof Number number ? number.intValue() : fallback;
        }

        private static long longOf(Object value, long fallback) {
            return value instanceof Number number ? number.longValue() : fallback;
        }
    }

    @BeforeEach
    void resetHandler() {
        // 父类 @BeforeEach 先执行（TRUNCATE + 重建用户），随后清理 handler 静态状态
        ScriptedJobHandler.reset();
    }

    // ------------------------------------------------------------------ 辅助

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

    private String submitEmbedding(Map<String, Object> payload) {
        return jobService.submit(JobTypes.EMBEDDING_BACKFILL, payload, null, ADMIN_ACTOR).jobId();
    }

    private String jobState(long jobId) {
        return jdbcTemplate.queryForObject("SELECT state FROM job WHERE id = ?", String.class, jobId);
    }

    private int runningCount() {
        Integer count = jdbcTemplate.queryForObject("SELECT count(*) FROM job WHERE state = 'RUNNING'", Integer.class);
        return count == null ? 0 : count;
    }

    private void awaitRunningCount(int expected, long timeoutMs) throws InterruptedException {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (System.currentTimeMillis() < deadline) {
            if (runningCount() >= expected) {
                return;
            }
            Thread.sleep(20);
        }
        throw new AssertionError("等待 " + expected + " 个任务进入 RUNNING 超时（当前 " + runningCount() + "）");
    }

    // ------------------------------------------------------------------ 成功 / 幂等 / 类型

    @Test
    void submittedJobRunsToSuccessWithProgressAndResult() throws Exception {
        TestApi admin = admin();
        JobDto submitted = jobService.submit(JobTypes.EMBEDDING_BACKFILL,
                Map.of("steps", 3, "sleepMs", 5, "tag", "ok"), null, ADMIN_ACTOR);
        assertThat(submitted.jobId()).isNotBlank();
        assertThat(submitted.type()).isEqualTo(JobTypes.EMBEDDING_BACKFILL);
        assertThat(submitted.maxAttempts()).isEqualTo(3);
        assertThat(submitted.createdAt()).isNotNull();
        assertThat(submitted.createdAt().getOffset().getTotalSeconds()).isEqualTo(8 * 3600);

        assertThat(awaitJob(admin, submitted.jobId(), 10_000)).isEqualTo("SUCCEEDED");
        assertThat((String) admin.json("$.jobId")).isEqualTo(submitted.jobId());
        assertThat((String) admin.json("$.type")).isEqualTo(JobTypes.EMBEDDING_BACKFILL);
        assertThat((Integer) admin.json("$.attempt")).isEqualTo(1);
        assertThat((Integer) admin.json("$.progressDone")).isEqualTo(3);
        assertThat((Integer) admin.json("$.progressTotal")).isEqualTo(3);
        assertThat((Integer) admin.json("$.result.steps")).isEqualTo(3);
        assertThat((String) admin.json("$.result.tag")).isEqualTo("ok");
        assertThat((Object) admin.json("$.errorCode")).isNull();
        assertThat((Boolean) admin.json("$.cancelRequested")).isFalse();
        assertThat((String) admin.json("$.startedAt")).isNotNull();
        assertThat((String) admin.json("$.finishedAt")).contains("+08:00");
        assertThat(ScriptedJobHandler.callsOf(Long.parseLong(submitted.jobId()))).isEqualTo(1);
    }

    @Test
    void submitWithSameIdempotencyKeyReturnsSameJob() throws Exception {
        TestApi admin = admin();
        JobDto first = jobService.submit(JobTypes.EMBEDDING_BACKFILL, Map.of("steps", 1, "tag", "first"),
                "  idem-key-1  ", ADMIN_ACTOR);
        JobDto second = jobService.submit(JobTypes.EMBEDDING_BACKFILL, Map.of("steps", 9, "tag", "second"),
                "idem-key-1", ADMIN_ACTOR);
        assertThat(second.jobId()).isEqualTo(first.jobId());

        Long rows = jdbcTemplate.queryForObject("SELECT count(*) FROM job WHERE idempotency_key = 'idem-key-1'",
                Long.class);
        assertThat(rows).isEqualTo(1);

        // 底层并发冲突路径：ON CONFLICT DO NOTHING → 插入返回空，不抛异常（不污染事务），由服务层重查
        assertThat(jobRepository.insert(JobTypes.EMBEDDING_BACKFILL, "{}", "idem-key-1", 3, 1L, "admin")).isEmpty();

        assertThat(awaitJob(admin, first.jobId(), 10_000)).isEqualTo("SUCCEEDED");
        // 任务结束后再带同 key 提交：仍返回同一任务（不回退到第二份 payload）
        JobDto third = jobService.submit(JobTypes.EMBEDDING_BACKFILL, Map.of("steps", 9), "idem-key-1", ADMIN_ACTOR);
        assertThat(third.jobId()).isEqualTo(first.jobId());
        assertThat(third.state()).isEqualTo("SUCCEEDED");
        admin.get("/api/jobs/" + first.jobId());
        assertThat((String) admin.json("$.result.tag")).isEqualTo("first");
    }

    @Test
    void unknownJobTypeIsRejectedAndPermanentFailurePathPreserved() throws Exception {
        assertThatThrownBy(() -> jobService.submit("NOT_A_TYPE", Map.of(), null, ADMIN_ACTOR))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(ErrorCode.SYS_1001);
                    assertThat(ex.getMessage()).contains("未知任务类型");
                });

        TestApi admin = admin();
        // M6 起 REMEDIATION_BATCH 已注册真实处理器（RemediationBatchJobHandler），原“未注册 handler 失败”
        // 样例不再成立；JobPermanentException 的“直接 FAILED 不重试”语义由已注册 handler 的永久失败路径
        // 覆盖（ScriptedJobHandler.permanent=true，另见 permanentFailureIsNotRetried 与 KbIndexJobHandler 草稿版本 409 语义）。
        String jobId = submitEmbedding(Map.of("permanent", true));
        assertThat(awaitJob(admin, jobId, 10_000)).isEqualTo("FAILED");
        assertThat((String) admin.json("$.errorCode")).isEqualTo("SAE-KB-2004");
        assertThat((Integer) admin.json("$.attempt")).isEqualTo(1);
        assertThat((String) admin.json("$.finishedAt")).isNotNull();
        Thread.sleep(300);
        admin.get("/api/jobs/" + jobId);
        assertThat((String) admin.json("$.state")).isEqualTo("FAILED");
        assertThat((Integer) admin.json("$.attempt")).isEqualTo(1); // 不重试
    }

    // ------------------------------------------------------------------ 重试 / 永久失败 / 耗尽

    @Test
    void transientFailureIsRetriedThenSucceeds() throws Exception {
        TestApi admin = admin();
        String jobId = submitEmbedding(Map.of("steps", 2, "failTimes", 1, "tag", "retry-ok"));
        assertThat(awaitJob(admin, jobId, 15_000)).isEqualTo("SUCCEEDED");
        assertThat((Integer) admin.json("$.attempt")).isEqualTo(2);
        assertThat((Object) admin.json("$.errorCode")).isNull();
        assertThat((Object) admin.json("$.errorMessage")).isNull();
        assertThat((Integer) admin.json("$.progressDone")).isEqualTo(2);
        assertThat((String) admin.json("$.result.tag")).isEqualTo("retry-ok");
        assertThat(ScriptedJobHandler.callsOf(Long.parseLong(jobId))).isEqualTo(2);
    }

    @Test
    void permanentFailureIsNotRetried() throws Exception {
        TestApi admin = admin();
        String jobId = submitEmbedding(Map.of("permanent", true));
        assertThat(awaitJob(admin, jobId, 10_000)).isEqualTo("FAILED");
        assertThat((String) admin.json("$.errorCode")).isEqualTo("SAE-KB-2004");
        assertThat((String) admin.json("$.errorMessage")).isEqualTo("模拟永久失败");
        assertThat((Integer) admin.json("$.attempt")).isEqualTo(1);
        assertThat((String) admin.json("$.finishedAt")).isNotNull();
        // 再等一会也不应被重试
        Thread.sleep(300);
        admin.get("/api/jobs/" + jobId);
        assertThat((String) admin.json("$.state")).isEqualTo("FAILED");
        assertThat((Integer) admin.json("$.attempt")).isEqualTo(1);
        assertThat(ScriptedJobHandler.callsOf(Long.parseLong(jobId))).isEqualTo(1);
    }

    @Test
    void retriesExhaustedEndAsFailedWithJobErrorCode() throws Exception {
        TestApi admin = admin();
        String jobId = submitEmbedding(Map.of("steps", 1, "failTimes", 99));
        assertThat(awaitJob(admin, jobId, 20_000)).isEqualTo("FAILED");
        assertThat((Integer) admin.json("$.attempt")).isEqualTo(3);
        assertThat((Integer) admin.json("$.maxAttempts")).isEqualTo(3);
        assertThat((String) admin.json("$.errorCode")).isEqualTo("SAE-JOB-4001");
        assertThat((String) admin.json("$.errorMessage")).contains("模拟失败 #3");
        assertThat(ScriptedJobHandler.callsOf(Long.parseLong(jobId))).isEqualTo(3);
    }

    // ------------------------------------------------------------------ 取消

    @Test
    void cancelPendingJobIsImmediateAndTerminalCancelReturns409() throws Exception {
        TestApi admin = admin();
        try {
            ScriptedJobHandler.armGate();
            // 占满 worker 并发（pool-max 个 gated 任务一直停在 RUNNING），第 pool-max+1 个任务只能留在 PENDING
            List<String> blockers = new ArrayList<>();
            for (int i = 0; i < jobProperties.poolMax(); i++) {
                blockers.add(submitEmbedding(Map.of("gated", true, "steps", 1)));
            }
            awaitRunningCount(jobProperties.poolMax(), 10_000);

            String pendingId = submitEmbedding(Map.of("steps", 1));
            Thread.sleep(300);
            assertThat(jobState(Long.parseLong(pendingId))).isEqualTo("PENDING");

            admin.post("/api/jobs/" + pendingId + "/cancel", Map.of("reason", "测试取消排队任务"));
            assertThat(admin.response().getStatus()).isEqualTo(200);
            assertThat((String) admin.json("$.state")).isEqualTo("CANCELLED");
            assertThat((Boolean) admin.json("$.cancelRequested")).isTrue();
            assertThat((String) admin.json("$.finishedAt")).isNotNull();
            // 立即取消同时写审计
            Long audit = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM audit_event WHERE event_type = 'JOB_CANCELLED' AND target_id = ?",
                    Long.class, pendingId);
            assertThat(audit).isEqualTo(1);

            // 终态再取消 → 409 SAE-JOB-2003
            admin.post("/api/jobs/" + pendingId + "/cancel", Map.of());
            assertProblem(admin, 409, "SAE-JOB-2003");

            // 放行占位任务，等它们全部成功，避免后台线程残留
            ScriptedJobHandler.openGate();
            for (String id : blockers) {
                assertThat(awaitJob(admin, id, 15_000)).isEqualTo("SUCCEEDED");
            }
        } finally {
            ScriptedJobHandler.openGate();
        }
    }

    @Test
    void cancelRunningGatedJobMarksRequestThenWorkerMarksCancelled() throws Exception {
        TestApi admin = admin();
        String jobId;
        try {
            ScriptedJobHandler.armGate();
            jobId = submitEmbedding(Map.of("gated", true, "steps", 1, "tag", "never"));
            awaitRunningCount(1, 10_000);

            // 第一次取消：RUNNING → 置取消标记，立即返回当前任务（仍 RUNNING，cancelRequested=true）
            admin.post("/api/jobs/" + jobId + "/cancel", Map.of("reason", "用户取消"));
            assertThat(admin.response().getStatus()).isEqualTo(200);
            assertThat((String) admin.json("$.state")).isEqualTo("RUNNING");
            assertThat((Boolean) admin.json("$.cancelRequested")).isTrue();
            assertThat((Object) admin.json("$.finishedAt")).isNull();

            // 幂等：已请求取消时再次取消直接返回当前任务，不报 409
            admin.post("/api/jobs/" + jobId + "/cancel", null);
            assertThat(admin.response().getStatus()).isEqualTo(200);
            assertThat((String) admin.json("$.jobId")).isEqualTo(jobId);
            assertThat((Boolean) admin.json("$.cancelRequested")).isTrue();

            // 放行 handler：它检测到取消直接 return，worker 写 CANCELLED
            ScriptedJobHandler.openGate();
            assertThat(awaitJob(admin, jobId, 10_000)).isEqualTo("CANCELLED");
            assertThat((Boolean) admin.json("$.cancelRequested")).isTrue();
            assertThat((String) admin.json("$.finishedAt")).isNotNull();
            assertThat((Integer) admin.json("$.attempt")).isEqualTo(1);
            assertThat(ScriptedJobHandler.callsOf(Long.parseLong(jobId))).isEqualTo(1);
            // worker 收尾写 SYSTEM 审计
            Long audit = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM audit_event WHERE event_type = 'JOB_CANCELLED' AND target_id = ?",
                    Long.class, jobId);
            assertThat(audit).isEqualTo(1);

            // 终态再取消 → 409 SAE-JOB-2003
            admin.post("/api/jobs/" + jobId + "/cancel", Map.of());
            assertProblem(admin, 409, "SAE-JOB-2003");
        } finally {
            ScriptedJobHandler.openGate();
        }
    }

    @Test
    void cancelRunningLoopingJobStopsAtSafePoint() throws Exception {
        TestApi admin = admin();
        ScriptedJobHandler.armStarted(1);
        String jobId = submitEmbedding(Map.of("steps", 500, "sleepMs", 20, "tag", "loop"));
        assertThat(ScriptedJobHandler.startedLatch.await(10, TimeUnit.SECONDS)).isTrue();

        admin.post("/api/jobs/" + jobId + "/cancel", Map.of("reason", "中途取消"));
        assertThat(admin.response().getStatus()).isEqualTo(200);
        long startedAt = System.currentTimeMillis();
        assertThat(awaitJob(admin, jobId, 15_000)).isEqualTo("CANCELLED");
        long elapsed = System.currentTimeMillis() - startedAt;
        // 500 步 × 20ms 需要 10s；取消在安全点生效，应远快于自然结束
        assertThat(elapsed).isLessThan(8_000);
        assertThat((Integer) admin.json("$.progressDone")).isLessThan(500);
        assertThat(ScriptedJobHandler.callsOf(Long.parseLong(jobId))).isEqualTo(1);
    }

    // ------------------------------------------------------------------ 权限 / 列表 / 分页

    @Test
    void assessorOnlySeesOwnJobsAndGets404ForOthers() throws Exception {
        TestApi admin = admin();
        TestApi assessor = assessor();
        String adminJobId = submitEmbedding(Map.of("steps", 1));
        assertThat(awaitJob(admin, adminJobId, 10_000)).isEqualTo("SUCCEEDED");

        // 越权与不存在统一 404 SAE-JOB-2002
        assessor.get("/api/jobs/" + adminJobId);
        assertProblem(assessor, 404, "SAE-JOB-2002");
        assessor.post("/api/jobs/" + adminJobId + "/cancel", Map.of());
        assertProblem(assessor, 404, "SAE-JOB-2002");
        assessor.get("/api/jobs");
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((Integer) assessor.json("$.total")).isEqualTo(0);

        // 评估员自己的任务：本人可见；ADMIN 也能看全部
        JobDto own = jobService.submit(JobTypes.EMBEDDING_BACKFILL, Map.of("steps", 1), null, ASSESSOR_ACTOR);
        assertThat(awaitJob(admin, own.jobId(), 10_000)).isEqualTo("SUCCEEDED");
        assessor.get("/api/jobs/" + own.jobId());
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((String) assessor.json("$.jobId")).isEqualTo(own.jobId());
        assessor.get("/api/jobs");
        assertThat((Integer) assessor.json("$.total")).isEqualTo(1);
        assertThat((String) assessor.json("$.items[0].jobId")).isEqualTo(own.jobId());

        admin.get("/api/jobs");
        assertThat((Integer) admin.json("$.total")).isEqualTo(2);
        admin.get("/api/jobs/" + own.jobId());
        assertThat(admin.response().getStatus()).isEqualTo(200);

        admin.get("/api/jobs/999999");
        assertProblem(admin, 404, "SAE-JOB-2002");
        // 未登录 → 401
        TestApi anonymous = newApi();
        anonymous.get("/api/jobs");
        assertProblem(anonymous, 401, "SAE-AUTH-3001");
    }

    @Test
    void listFiltersByStateAndTypeAndValidatesPagination() throws Exception {
        TestApi admin = admin();
        String okId = submitEmbedding(Map.of("steps", 1));
        // 已注册 handler 的永久失败路径（JobPermanentException，M6 后不再有“未注册 handler”的样例任务类型）→ FAILED，用于 state 过滤
        JobDto failing = jobService.submit(JobTypes.EMBEDDING_BACKFILL, Map.of("permanent", true), null, ADMIN_ACTOR);
        assertThat(awaitJob(admin, okId, 10_000)).isEqualTo("SUCCEEDED");
        assertThat(awaitJob(admin, failing.jobId(), 10_000)).isEqualTo("FAILED");

        admin.get("/api/jobs?type=EMBEDDING_BACKFILL");
        // 两个任务同为 EMBEDDING_BACKFILL（成功 + 永久失败），类型过滤都能命中
        assertThat((Integer) admin.json("$.total")).isEqualTo(2);
        assertThat((String) admin.json("$.items[0].jobId")).isEqualTo(failing.jobId()); // created_at DESC, id DESC

        admin.get("/api/jobs?state=FAILED");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        assertThat((String) admin.json("$.items[0].jobId")).isEqualTo(failing.jobId());

        admin.get("/api/jobs?state=SUCCEEDED&type=EMBEDDING_BACKFILL&page=1&pageSize=1");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        assertThat((Integer) admin.json("$.pageSize")).isEqualTo(1);
        assertThat((Integer) admin.json("$.totalPages")).isEqualTo(1);

        admin.get("/api/jobs?state=NO_SUCH_STATE");
        assertThat((Integer) admin.json("$.total")).isEqualTo(0);
        assertThat((List<?>) admin.json("$.items")).isEmpty();

        admin.get("/api/jobs?pageSize=100");
        assertProblem(admin, 400, "SAE-SYS-1001");
        admin.get("/api/jobs?page=0");
        assertProblem(admin, 400, "SAE-SYS-1001");
    }

    // ------------------------------------------------------------------ 租约回收 / attempt fencing

    @Test
    void expiredLeaseIsRequeuedOrFailedByRecovery() throws Exception {
        TestApi admin = admin();
        // ① 过期租约、attempt < max_attempts → 退回 PENDING，随后被 worker 重新领取（attempt=2）并执行成功
        Long requeueId = jdbcTemplate.queryForObject("""
                INSERT INTO job (job_type, state, attempt, max_attempts, lease_until, heartbeat_at, payload,
                                 created_by, created_by_username, started_at, created_at)
                VALUES ('EMBEDDING_BACKFILL', 'RUNNING', 1, 3,
                        now() - interval '5 minutes', now() - interval '5 minutes',
                        CAST('{"steps":1,"tag":"recovered"}' AS jsonb), 1, 'admin',
                        now() - interval '10 minutes', now() - interval '10 minutes')
                RETURNING id
                """, Long.class);
        // ② 过期租约、attempt >= max_attempts → 直接 FAILED（SAE-JOB-4001）
        Long failedId = jdbcTemplate.queryForObject("""
                INSERT INTO job (job_type, state, attempt, max_attempts, lease_until, heartbeat_at, payload,
                                 created_by, created_by_username, started_at, created_at)
                VALUES ('EMBEDDING_BACKFILL', 'RUNNING', 3, 3,
                        now() - interval '5 minutes', now() - interval '5 minutes',
                        CAST('{}' AS jsonb), 1, 'admin',
                        now() - interval '10 minutes', now() - interval '10 minutes')
                RETURNING id
                """, Long.class);
        // ③ PENDING 且已请求取消 → 直接 CANCELLED
        Long cancelledId = jdbcTemplate.queryForObject("""
                INSERT INTO job (job_type, state, attempt, max_attempts, payload, cancel_requested_at,
                                 created_by, created_by_username)
                VALUES ('EMBEDDING_BACKFILL', 'PENDING', 0, 3, CAST('{}' AS jsonb), now(), 1, 'admin')
                RETURNING id
                """, Long.class);

        RecoveryResult recovered = jobWorker.recoverNow();
        assertThat(recovered.requeued()).isEqualTo(1);
        assertThat(recovered.failed()).isEqualTo(1);
        assertThat(recovered.cancelledPending()).isEqualTo(1);

        admin.get("/api/jobs/" + failedId);
        assertThat((String) admin.json("$.state")).isEqualTo("FAILED");
        assertThat((String) admin.json("$.errorCode")).isEqualTo("SAE-JOB-4001");
        assertThat((String) admin.json("$.errorMessage")).isEqualTo("任务租约过期且超过最大重试次数");
        assertThat((String) admin.json("$.finishedAt")).isNotNull();

        admin.get("/api/jobs/" + cancelledId);
        assertThat((String) admin.json("$.state")).isEqualTo("CANCELLED");
        assertThat((String) admin.json("$.finishedAt")).isNotNull();

        // 退回 PENDING 的任务被 worker 重新领取并成功
        assertThat(awaitJob(admin, String.valueOf(requeueId), 10_000)).isEqualTo("SUCCEEDED");
        assertThat((Integer) admin.json("$.attempt")).isEqualTo(2);
        assertThat((String) admin.json("$.result.tag")).isEqualTo("recovered");

        // 再次回收不会重复计数（幂等）
        RecoveryResult again = jobWorker.recoverNow();
        assertThat(again.total()).isZero();
    }

    @Test
    void staleAttemptCannotHeartbeatOrWriteTerminalState() throws Exception {
        TestApi admin = admin();
        String jobId;
        try {
            ScriptedJobHandler.armGate();
            jobId = submitEmbedding(Map.of("gated", true, "steps", 1));
            long id = Long.parseLong(jobId);
            awaitRunningCount(1, 10_000);

            // 旧 attempt（99）的心跳/进度/终态写入全部被 fencing 拒绝
            assertThat(jobRepository.heartbeat(id, 99, 60)).isFalse();
            assertThat(jobRepository.updateProgress(id, 99, 1, 1)).isFalse();
            assertThat(jobRepository.requeue(id, 99, "SAE-JOB-4001", "stale")).isEmpty();
            assertThat(jobRepository.finishSuccess(id, 99, "{}")).isEmpty();
            assertThat(jobRepository.finishFailed(id, 99, "SAE-JOB-4001", "stale", null)).isEmpty();
            assertThat(jobRepository.finishCancelled(id, 99, "{}")).isEmpty();
            assertThat(jobState(id)).isEqualTo("RUNNING");

            // 当前 attempt（1）的进度更新有效
            assertThat(jobRepository.updateProgress(id, 1, 1, 2)).isTrue();
            admin.get("/api/jobs/" + jobId);
            assertThat((Integer) admin.json("$.progressTotal")).isEqualTo(2);
        } finally {
            ScriptedJobHandler.openGate();
        }
        assertThat(awaitJob(admin, jobId, 10_000)).isEqualTo("SUCCEEDED");
        assertThat((Integer) admin.json("$.attempt")).isEqualTo(1);
    }
}
