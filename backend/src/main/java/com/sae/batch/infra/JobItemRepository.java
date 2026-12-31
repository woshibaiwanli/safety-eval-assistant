package com.sae.batch.infra;

import java.sql.Types;
import java.util.List;
import java.util.Optional;
import com.sae.batch.api.JobItemView;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

/**
 * job_item 表的数据访问（M6 行级任务）：单条参数化 SQL，无长事务。
 * 行载荷/行结果统一存 {@code result} jsonb（V7 现有结构，列名/原因存 error_code/error_message）。
 */
@Repository
public class JobItemRepository {

    private static final String COLUMNS =
            "id, job_id, seq_no, row_no, ref_type, ref_id, state, attempt, error_code, error_message,"
                    + " result::text AS result";

    private static final RowMapper<JobItemView> ROW_MAPPER = (rs, rowNum) -> new JobItemView(
            rs.getLong("id"),
            rs.getLong("job_id"),
            rs.getInt("seq_no"),
            rs.getObject("row_no") == null ? null : rs.getInt("row_no"),
            rs.getString("ref_type"),
            rs.getString("ref_id"),
            rs.getString("state"),
            rs.getInt("attempt"),
            rs.getString("error_code"),
            rs.getString("error_message"),
            rs.getString("result"));

    private final JdbcClient jdbc;

    public JobItemRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public Optional<JobItemView> findById(long jobId, long itemId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM job_item WHERE job_id = :jobId AND id = :id")
                .param("jobId", jobId)
                .param("id", itemId)
                .query(ROW_MAPPER)
                .optional();
    }

    public List<JobItemView> listByJob(long jobId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM job_item WHERE job_id = :jobId ORDER BY seq_no ASC, id ASC")
                .param("jobId", jobId)
                .query(ROW_MAPPER)
                .list();
    }

    public Optional<JobItemView> findByRowNo(long jobId, int rowNo) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM job_item WHERE job_id = :jobId AND row_no = :rowNo")
                .param("jobId", jobId)
                .param("rowNo", rowNo)
                .query(ROW_MAPPER)
                .optional();
    }

    /** 插入 PENDING 行（payloadJson 写入 result jsonb），返回完整行。 */
    public JobItemView insert(long jobId, int seqNo, Integer rowNo, String refType, String refId, String payloadJson) {
        return jdbc.sql("""
                        INSERT INTO job_item (job_id, seq_no, row_no, ref_type, ref_id, state, result)
                        VALUES (:jobId, :seqNo, :rowNo, :refType, :refId, 'PENDING', CAST(:result AS jsonb))
                        RETURNING %s
                        """.formatted(COLUMNS))
                .param("jobId", jobId)
                .param("seqNo", seqNo)
                .param("rowNo", rowNo)
                .param("refType", refType)
                .param("refId", refId)
                .param("result", payloadJson, Types.VARCHAR)
                .query(ROW_MAPPER)
                .single();
    }

    /** 行开始处理：PENDING → RUNNING（attempt + 1）。 */
    public void markRunning(long itemId) {
        jdbc.sql("""
                        UPDATE job_item
                           SET state = 'RUNNING', attempt = attempt + 1,
                               started_at = coalesce(started_at, now()), updated_at = now()
                         WHERE id = :id
                        """)
                .param("id", itemId)
                .update();
    }

    /** 行收终态（SUCCEEDED/FAILED/SKIPPED）。 */
    public void finish(long itemId, String state, String errorCode, String errorMessage, String resultJson) {
        jdbc.sql("""
                        UPDATE job_item
                           SET state = :state,
                               error_code = :errorCode,
                               error_message = :errorMessage,
                               result = coalesce(CAST(:result AS jsonb), result),
                               finished_at = now(),
                               duration_ms = CAST((extract(epoch FROM now() - started_at) * 1000) AS integer),
                               updated_at = now()
                         WHERE id = :id
                        """)
                .param("state", state)
                .param("errorCode", errorCode, Types.VARCHAR)
                .param("errorMessage", truncate(errorMessage), Types.VARCHAR)
                .param("result", resultJson, Types.VARCHAR)
                .param("id", itemId)
                .update();
    }

    /** FAILED/SKIPPED → PENDING（行级重试；清空错误与完成时间）。 */
    public boolean resetToPending(long itemId) {
        return jdbc.sql("""
                        UPDATE job_item
                           SET state = 'PENDING', error_code = NULL, error_message = NULL,
                               finished_at = NULL, duration_ms = NULL, updated_at = now()
                         WHERE id = :id AND state IN ('FAILED', 'SKIPPED')
                        """)
                .param("id", itemId)
                .update() > 0;
    }

    /** 批量重置：任务下所有 fromState 行 → PENDING。 */
    public int resetByState(long jobId, String fromState) {
        return jdbc.sql("""
                        UPDATE job_item
                           SET state = 'PENDING', error_code = NULL, error_message = NULL,
                               finished_at = NULL, duration_ms = NULL, updated_at = now()
                         WHERE job_id = :jobId AND state = :fromState
                        """)
                .param("jobId", jobId)
                .param("fromState", fromState)
                .update();
    }

    private static String truncate(String value) {
        if (value == null) {
            return null;
        }
        return value.length() <= 1000 ? value : value.substring(0, 1000);
    }
}
