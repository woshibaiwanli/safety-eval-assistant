package com.sae.batch.infra;

import java.sql.Types;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * job 表的数据访问：所有状态迁移都用「单条原子 SQL + 状态/attempt 条件」完成（无长事务）。
 *
 * <p>并发语义：</p>
 * <ul>
 *   <li>领取：{@code UPDATE ... WHERE id = (SELECT ... FOR UPDATE SKIP LOCKED)}，多实例也不会领到同一任务；</li>
 *   <li>fencing：心跳、进度、收尾（成功/失败/取消/退回重试）都带 {@code state='RUNNING' AND attempt=:attempt}，
 *       旧 worker（租约被回收后）的迟到写入会被静默丢弃，不会覆盖新 attempt 的结果；</li>
 *   <li>回收：PENDING 且已请求取消 → CANCELLED；RUNNING 且租约过期 → 未超尝试次数退回 PENDING，否则 FAILED。</li>
 * </ul>
 */
@Repository
public class JobRepository {

    /** job 一行（payload/result 以 JSON 文本形式带出，由 app 层用注入的 ObjectMapper 解析）。 */
    public record JobRow(
            long id,
            String jobType,
            String state,
            int attempt,
            int maxAttempts,
            OffsetDateTime leaseUntil,
            OffsetDateTime heartbeatAt,
            String idempotencyKey,
            int progressDone,
            int progressTotal,
            String errorCode,
            String errorMessage,
            String payloadJson,
            String resultJson,
            OffsetDateTime cancelRequestedAt,
            OffsetDateTime startedAt,
            OffsetDateTime finishedAt,
            long createdBy,
            String createdByUsername,
            OffsetDateTime createdAt,
            OffsetDateTime updatedAt) {
    }

    /** 一次回收的结果计数（日志与测试断言用）。 */
    public record RecoveryResult(int cancelledPending, int requeued, int failed) {

        public int total() {
            return cancelledPending + requeued + failed;
        }
    }

    private static final String COLUMNS = "id, job_type, state, attempt, max_attempts, lease_until, heartbeat_at,"
            + " idempotency_key, progress_done, progress_total, error_code, error_message,"
            + " payload::text AS payload, result::text AS result,"
            + " cancel_requested_at, started_at, finished_at, created_by, created_by_username, created_at, updated_at";

    private static final RowMapper<JobRow> ROW_MAPPER = (rs, rowNum) -> new JobRow(
            rs.getLong("id"),
            rs.getString("job_type"),
            rs.getString("state"),
            rs.getInt("attempt"),
            rs.getInt("max_attempts"),
            rs.getObject("lease_until", OffsetDateTime.class),
            rs.getObject("heartbeat_at", OffsetDateTime.class),
            rs.getString("idempotency_key"),
            rs.getInt("progress_done"),
            rs.getInt("progress_total"),
            rs.getString("error_code"),
            rs.getString("error_message"),
            rs.getString("payload"),
            rs.getString("result"),
            rs.getObject("cancel_requested_at", OffsetDateTime.class),
            rs.getObject("started_at", OffsetDateTime.class),
            rs.getObject("finished_at", OffsetDateTime.class),
            rs.getLong("created_by"),
            rs.getString("created_by_username"),
            rs.getObject("created_at", OffsetDateTime.class),
            rs.getObject("updated_at", OffsetDateTime.class));

    private final JdbcClient jdbc;

    public JobRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * 插入 PENDING 任务。用 {@code ON CONFLICT (idempotency_key) ... DO NOTHING} 处理并发同 key：
     * 冲突时返回空（由服务层重查已有任务返回），不抛异常，避免把当前事务置为 aborted。
     */
    public Optional<JobRow> insert(String jobType, String payloadJson, String idempotencyKey, int maxAttempts,
                                   long createdBy, String username) {
        return jdbc.sql("""
                        INSERT INTO job (job_type, payload, idempotency_key, max_attempts, created_by, created_by_username)
                        VALUES (:jobType, CAST(:payload AS jsonb), :idempotencyKey, :maxAttempts, :createdBy, :username)
                        ON CONFLICT (idempotency_key) WHERE idempotency_key IS NOT NULL DO NOTHING
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("jobType", jobType)
                .param("payload", payloadJson)
                .param("idempotencyKey", idempotencyKey, Types.VARCHAR)
                .param("maxAttempts", maxAttempts)
                .param("createdBy", createdBy)
                .param("username", username)
                .query(ROW_MAPPER)
                .optional();
    }

    public Optional<JobRow> findById(long id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM job WHERE id = :id")
                .param("id", id)
                .query(ROW_MAPPER)
                .optional();
    }

    public Optional<JobRow> findByIdempotencyKey(String idempotencyKey) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM job WHERE idempotency_key = :key")
                .param("key", idempotencyKey)
                .query(ROW_MAPPER)
                .optional();
    }

    public List<JobRow> search(String state, String type, Long createdBy, int limit, long offset) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = buildWhere(state, type, createdBy, params);
        params.put("limit", limit);
        params.put("offset", offset);
        return jdbc.sql("SELECT " + COLUMNS + " FROM job" + where
                        + " ORDER BY created_at DESC, id DESC LIMIT :limit OFFSET :offset")
                .params(params)
                .query(ROW_MAPPER)
                .list();
    }

    public long count(String state, String type, Long createdBy) {
        Map<String, Object> params = new LinkedHashMap<>();
        String where = buildWhere(state, type, createdBy, params);
        Long total = jdbc.sql("SELECT count(*) FROM job" + where).params(params).query(Long.class).single();
        return total == null ? 0 : total;
    }

    private static String buildWhere(String state, String type, Long createdBy, Map<String, Object> params) {
        StringBuilder where = new StringBuilder(" WHERE 1 = 1");
        if (state != null && !state.isBlank()) {
            where.append(" AND state = :state");
            params.put("state", state);
        }
        if (type != null && !type.isBlank()) {
            where.append(" AND job_type = :type");
            params.put("type", type);
        }
        if (createdBy != null) {
            where.append(" AND created_by = :createdBy");
            params.put("createdBy", createdBy);
        }
        return where.toString();
    }

    /** 原子领取最早的一个 PENDING 任务（跳过已请求取消的），置 RUNNING 且 attempt + 1。 */
    public Optional<JobRow> claimNext(int leaseSeconds) {
        return jdbc.sql("""
                        UPDATE job
                           SET state = 'RUNNING',
                               lease_until = now() + (:lease * interval '1 second'),
                               heartbeat_at = now(),
                               attempt = attempt + 1,
                               started_at = coalesce(started_at, now()),
                               updated_at = now()
                         WHERE id = (SELECT id FROM job
                                      WHERE state = 'PENDING' AND cancel_requested_at IS NULL
                                      ORDER BY created_at, id
                                      LIMIT 1
                                      FOR UPDATE SKIP LOCKED)
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("lease", leaseSeconds)
                .query(ROW_MAPPER)
                .optional();
    }

    /** 续租：只对仍是同一 attempt 的 RUNNING 任务生效；返回 false 表示租约已失效（被回收/被接管）。 */
    public boolean heartbeat(long jobId, int attempt, int leaseSeconds) {
        return jdbc.sql("""
                        UPDATE job
                           SET lease_until = now() + (:lease * interval '1 second'),
                               heartbeat_at = now(),
                               updated_at = now()
                         WHERE id = :id AND state = 'RUNNING' AND attempt = :attempt
                        """)
                .param("lease", leaseSeconds)
                .param("id", jobId)
                .param("attempt", attempt)
                .update() > 0;
    }

    /**
     * 更新进度（带 attempt fencing）。progress_total 只增不减（GREATEST），并保证 progress_done <= progress_total：
     * 调用方需保证 total >= done，且本 SQL 先取 GREATEST(progress_total, :total) 再写入 :done，满足 CHECK 约束。
     */
    public boolean updateProgress(long jobId, int attempt, int done, int total) {
        return jdbc.sql("""
                        UPDATE job
                           SET progress_total = GREATEST(progress_total, :total),
                               progress_done = :done,
                               updated_at = now()
                         WHERE id = :id AND state = 'RUNNING' AND attempt = :attempt
                        """)
                .param("total", total)
                .param("done", done)
                .param("id", jobId)
                .param("attempt", attempt)
                .update() > 0;
    }

    /** 收尾：成功（清空错误信息、释放租约）。返回空表示 attempt 已过期（fencing 生效，未写入）。 */
    public Optional<JobRow> finishSuccess(long jobId, int attempt, String resultJson) {
        return jdbc.sql("""
                        UPDATE job
                           SET state = 'SUCCEEDED',
                               result = CAST(:result AS jsonb),
                               error_code = NULL,
                               error_message = NULL,
                               lease_until = NULL,
                               finished_at = now(),
                               updated_at = now()
                         WHERE id = :id AND state = 'RUNNING' AND attempt = :attempt
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("result", resultJson, Types.VARCHAR)
                .param("id", jobId)
                .param("attempt", attempt)
                .query(ROW_MAPPER)
                .optional();
    }

    /** 收尾：失败（不可重试 / 重试耗尽）。返回空表示 attempt 已过期。 */
    public Optional<JobRow> finishFailed(long jobId, int attempt, String errorCode, String errorMessage,
                                         String resultJson) {
        return jdbc.sql("""
                        UPDATE job
                           SET state = 'FAILED',
                               error_code = :errorCode,
                               error_message = :errorMessage,
                               result = CAST(:result AS jsonb),
                               lease_until = NULL,
                               finished_at = now(),
                               updated_at = now()
                         WHERE id = :id AND state = 'RUNNING' AND attempt = :attempt
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("errorCode", errorCode, Types.VARCHAR)
                .param("errorMessage", errorMessage, Types.VARCHAR)
                .param("result", resultJson, Types.VARCHAR)
                .param("id", jobId)
                .param("attempt", attempt)
                .query(ROW_MAPPER)
                .optional();
    }

    /** 收尾：协作式取消（保留已产出结果与 cancel_requested_at；清空租约）。返回空表示 attempt 已过期。 */
    public Optional<JobRow> finishCancelled(long jobId, int attempt, String resultJson) {
        return jdbc.sql("""
                        UPDATE job
                           SET state = 'CANCELLED',
                               result = CAST(:result AS jsonb),
                               lease_until = NULL,
                               finished_at = now(),
                               updated_at = now()
                         WHERE id = :id AND state = 'RUNNING' AND attempt = :attempt
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("result", resultJson, Types.VARCHAR)
                .param("id", jobId)
                .param("attempt", attempt)
                .query(ROW_MAPPER)
                .optional();
    }

    /** 收尾：部分成功（行级任务，M6 批量整改；保留结果摘要，无错误码）。返回空表示 attempt 已过期。 */
    public Optional<JobRow> finishPartial(long jobId, int attempt, String resultJson) {
        return jdbc.sql("""
                        UPDATE job
                           SET state = 'PARTIAL',
                               result = CAST(:result AS jsonb),
                               error_code = NULL,
                               error_message = NULL,
                               lease_until = NULL,
                               finished_at = now(),
                               updated_at = now()
                         WHERE id = :id AND state = 'RUNNING' AND attempt = :attempt
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("result", resultJson, Types.VARCHAR)
                .param("id", jobId)
                .param("attempt", attempt)
                .query(ROW_MAPPER)
                .optional();
    }

    /**
     * 行级重试（M6）：把终态任务退回 PENDING 等待 worker 重新领取（领取时 attempt 自动 +1），
     * 清空上次收尾的错误信息与完成时间。只对 FAILED/PARTIAL 生效。
     */
    public boolean resetForRetry(long jobId) {
        return jdbc.sql("""
                        UPDATE job
                           SET state = 'PENDING',
                               finished_at = NULL,
                               error_code = NULL,
                               error_message = NULL,
                               lease_until = NULL,
                               heartbeat_at = NULL,
                               updated_at = now()
                         WHERE id = :id AND state IN ('FAILED', 'PARTIAL')
                        """)
                .param("id", jobId)
                .update() > 0;
    }

    /** 可重试失败：退回 PENDING 等待下一轮领取（attempt 在下次 claim 时 +1），记录最近一次错误供排查。 */
    public Optional<JobRow> requeue(long jobId, int attempt, String errorCode, String errorMessage) {
        return jdbc.sql("""
                        UPDATE job
                           SET state = 'PENDING',
                               lease_until = NULL,
                               heartbeat_at = NULL,
                               error_code = :errorCode,
                               error_message = :errorMessage,
                               updated_at = now()
                         WHERE id = :id AND state = 'RUNNING' AND attempt = :attempt
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("errorCode", errorCode, Types.VARCHAR)
                .param("errorMessage", errorMessage, Types.VARCHAR)
                .param("id", jobId)
                .param("attempt", attempt)
                .query(ROW_MAPPER)
                .optional();
    }

    /**
     * 回收：启动时与定时执行（每条 SQL 都是幂等的状态迁移）。
     * <ol>
     *   <li>PENDING 且已请求取消 → 直接 CANCELLED；</li>
     *   <li>RUNNING 且租约过期、attempt &lt; max_attempts → 退回 PENDING（下一轮重新领取，attempt 会再 +1）；</li>
     *   <li>RUNNING 且租约过期、attempt &gt;= max_attempts → FAILED（SAE-JOB-4001）。</li>
     * </ol>
     */
    public RecoveryResult recoverStale() {
        int cancelledPending = jdbc.sql("""
                        UPDATE job
                           SET state = 'CANCELLED',
                               finished_at = now(),
                               updated_at = now()
                         WHERE state = 'PENDING' AND cancel_requested_at IS NOT NULL
                        """)
                .update();
        int requeued = jdbc.sql("""
                        UPDATE job
                           SET state = 'PENDING',
                               lease_until = NULL,
                               heartbeat_at = NULL,
                               updated_at = now()
                         WHERE state = 'RUNNING' AND lease_until < now() AND attempt < max_attempts
                        """)
                .update();
        int failed = jdbc.sql("""
                        UPDATE job
                           SET state = 'FAILED',
                               error_code = 'SAE-JOB-4001',
                               error_message = '任务租约过期且超过最大重试次数',
                               finished_at = now(),
                               lease_until = NULL,
                               updated_at = now()
                         WHERE state = 'RUNNING' AND lease_until < now() AND attempt >= max_attempts
                        """)
                .update();
        return new RecoveryResult(cancelledPending, requeued, failed);
    }

    /** 置取消请求标记（只对 PENDING/RUNNING 且尚未标记过的任务生效）。 */
    public boolean markCancelRequested(long jobId) {
        return jdbc.sql("""
                        UPDATE job
                           SET cancel_requested_at = now(),
                               updated_at = now()
                         WHERE id = :id AND state IN ('PENDING', 'RUNNING') AND cancel_requested_at IS NULL
                        """)
                .param("id", jobId)
                .update() > 0;
    }

    /**
     * 立即取消一个仍处于 PENDING（尚未被 worker 领取）的任务；已被领取则返回空，由调用方转为置取消标记。
     * 同时写 cancel_requested_at，保证响应里 cancelRequested=true、可追溯。
     */
    public Optional<JobRow> cancelPendingNow(long jobId) {
        return jdbc.sql("""
                        UPDATE job
                           SET state = 'CANCELLED',
                               cancel_requested_at = coalesce(cancel_requested_at, now()),
                               lease_until = NULL,
                               finished_at = now(),
                               updated_at = now()
                         WHERE id = :id AND state = 'PENDING'
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("id", jobId)
                .query(ROW_MAPPER)
                .optional();
    }
}
