package com.sae.common.infra;

import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Optional;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Repository;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * 幂等重放仓储（common 基座，不依赖任何业务模块）：confirm/void/copy/export 等写操作的
 * {@code Idempotency-Key} 24h 重放支撑（m5-spec §A2）。
 *
 * <p>调用方模式：</p>
 * <pre>{@code
 * Replay replay = idempotencyRepository.reserve(key, scope, requestHash, userId);
 * if (replay.replayed()) {
 *     return 响应重建（replay.statusCode() + replay.body()）;
 * }
 * // ... 执行业务（同事务）...
 * idempotencyRepository.complete(key, 200, responseBody);
 * }</pre>
 *
 * <p>口径：</p>
 * <ul>
 *   <li>{@link #reserve}：{@code INSERT ... ON CONFLICT (idem_key) DO NOTHING} 抢占；
 *       冲突时按语义判定——同 key 不同 request_hash → 409 SYS_2002（"同一幂等键对应不同请求体"）；
 *       已存在但未完成（status_code 为空）→ 409 SYS_2002（"相同请求正在处理中"）；
 *       已完成且 hash 相同 → 返回 {@code Replay(replayed=true)}；过期行视为不存在（删后重占）；</li>
 *   <li>{@link #complete}：业务成功后回填 status_code + response_body（JSON 序列化存 JSONB）；
 *       失败/回滚时行自然留空（下次到达报"正在处理中"，24h 过期后可重试）；</li>
 *   <li>过期清理：每小时定时删除 {@code expires_at < now()} 的行。</li>
 * </ul>
 */
@Repository
public class IdempotencyRepository {

    private static final Logger log = LoggerFactory.getLogger(IdempotencyRepository.class);
    /** 重放窗口：24 小时。 */
    private static final Duration TTL = Duration.ofHours(24);

    private final JdbcClient jdbcClient;
    private final ObjectMapper objectMapper;

    public IdempotencyRepository(JdbcClient jdbcClient, ObjectMapper objectMapper) {
        this.jdbcClient = jdbcClient;
        this.objectMapper = objectMapper;
    }

    /**
     * 抢占幂等键：抢占成功返回 {@code Replay.none()}（replayed=false）；
     * 可重放时返回首次响应（replayed=true）；冲突（不同请求体 / 正在处理中）抛 409 SYS_2002。
     */
    public Replay reserve(String key, String scope, String requestHash, long userId) {
        OffsetDateTime expiresAt = OffsetDateTime.now().plus(TTL);
        // 1) 直接抢占（过期行会因部分条件不成立而冲突，进入下面分支处理）
        int inserted = jdbcClient.sql("""
                        INSERT INTO idempotency_record (idem_key, scope, request_hash, created_by, expires_at)
                        VALUES (?, ?, ?, ?, ?)
                        ON CONFLICT (idem_key) DO NOTHING
                        """)
                .param(key)
                .param(scope)
                .param(requestHash)
                .param(userId)
                .param(expiresAt)
                .update();
        if (inserted > 0) {
            return Replay.none();
        }
        // 2) 键已存在：查现有行判定语义（过期行删除后重占一次）
        Optional<Replay> replay = findActive(key, scope, requestHash);
        if (replay.isPresent()) {
            return replay.get();
        }
        int deleted = jdbcClient.sql("DELETE FROM idempotency_record WHERE idem_key = ? AND expires_at < now()")
                .param(key)
                .update();
        if (deleted > 0) {
            int retried = jdbcClient.sql("""
                            INSERT INTO idempotency_record (idem_key, scope, request_hash, created_by, expires_at)
                            VALUES (?, ?, ?, ?, ?)
                            ON CONFLICT (idem_key) DO NOTHING
                            """)
                    .param(key)
                    .param(scope)
                    .param(requestHash)
                    .param(userId)
                    .param(expiresAt)
                    .update();
            if (retried > 0) {
                return Replay.none();
            }
            // 并发下被其它请求抢先重占：按未完成处理（下次请求会看到该行）
        }
        throw new ApiException(ErrorCode.SYS_2002, "相同请求正在处理中，请稍后重试");
    }

    /**
     * 查未过期且已完成的幂等记录：无行/过期 → empty；
     * scope 或 request_hash 不同 → 409 SYS_2002；未完成（status_code 空）→ 409 SYS_2002；
     * 否则返回 {@code Replay(statusCode, body, replayed=true)}。
     */
    public Optional<Replay> findActive(String key, String scope, String requestHash) {
        return jdbcClient.sql("""
                        SELECT scope, request_hash, status_code, response_body
                        FROM idempotency_record
                        WHERE idem_key = ? AND expires_at >= now()
                        """)
                .param(key)
                .query((rs, rowNum) -> {
                    if (!scope.equals(rs.getString("scope"))) {
                        throw new ApiException(ErrorCode.SYS_2002, "同一幂等键已被其他操作占用");
                    }
                    if (!requestHash.equals(rs.getString("request_hash"))) {
                        throw new ApiException(ErrorCode.SYS_2002, "同一幂等键对应不同请求体");
                    }
                    int statusCode = rs.getInt("status_code");
                    if (rs.wasNull()) {
                        throw new ApiException(ErrorCode.SYS_2002, "相同请求正在处理中，请稍后重试");
                    }
                    JsonNode body = readBody(rs.getString("response_body"));
                    return new Replay(statusCode, body, true);
                })
                .optional();
    }

    /** 业务成功后回填首次响应（response_body 序列化为 JSONB）。 */
    public void complete(String key, int statusCode, Object responseBody) {
        String bodyJson = serialize(responseBody);
        jdbcClient.sql("""
                        UPDATE idempotency_record
                        SET status_code = ?, response_body = ?::jsonb
                        WHERE idem_key = ?
                        """)
                .param(statusCode)
                .param(bodyJson)
                .param(key)
                .update();
    }

    /** 过期清理：每小时删除过期行（索引 idx_idempotency_expiry 支撑）。 */
    @Scheduled(fixedDelay = 3_600_000L, initialDelay = 3_600_000L)
    public void purgeExpired() {
        int deleted = jdbcClient.sql("DELETE FROM idempotency_record WHERE expires_at < now()").update();
        if (deleted > 0) {
            log.info("幂等记录过期清理：删除 {} 行", deleted);
        }
    }

    private JsonNode readBody(String raw) {
        if (raw == null || raw.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(raw);
        } catch (RuntimeException ex) {
            // 理论不可达（写入口径保证 JSONB 合法）；兜底按无响应体处理
            return null;
        }
    }

    private String serialize(Object responseBody) {
        if (responseBody == null) {
            return "null";
        }
        try {
            return objectMapper.writeValueAsString(responseBody);
        } catch (RuntimeException ex) {
            // 序列化失败说明响应体本身不可 JSON 化（契约不允许），按空对象兜底避免业务被幂等层阻断
            return "{}";
        }
    }
}
