package com.sae.demo.app;

import com.sae.audit.api.AuditActions;
import com.sae.audit.api.AuditCategory;
import com.sae.audit.api.AuditRecord;
import com.sae.audit.api.AuditRecorder;
import com.sae.auth.api.CurrentUser;
import com.sae.auth.api.CurrentUserProvider;
import com.sae.batch.api.JobService;
import com.sae.batch.api.JobTypes;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.demo.api.DemoImportResult;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.ByteArrayResource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.EncodedResource;
import org.springframework.jdbc.core.ConnectionCallback;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.init.ScriptUtils;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 合成演示数据导入服务：在同一个事务里执行 {@code db/demo/demo-data.sql}，统计各表计数并写审计。
 *
 * <p>为什么直接用 JDBC 执行 SQL 脚本而不复用 kb / rule 模块的服务：演示数据要求“一键到位、幂等可重放”，
 * 脚本本身已按发布态写入同样形状的行（含快照、切片、审计无关字段），复用业务服务会引入跨模块依赖与
 * 多步事务；同时 demo 模块只需依赖 auth.api / audit.api，保持依赖白名单干净。</p>
 *
 * <p>为什么用 {@code JdbcTemplate.execute(ConnectionCallback)} + {@code ScriptUtils}：{@code @Transactional}
 * 已开启事务，回调拿到的连接即当前事务连接，脚本里的所有 DELETE/INSERT 与随后的计数查询、审计写入
 * 处于同一事务——任一步失败整体回滚，不会留下半套演示数据。</p>
 */
@Service
public class DemoDataService {

    /** 合成演示数据脚本（classpath 资源，UTF-8 编码；内容由生成脚本产出，见文件头注释）。 */
    static final String SCRIPT_LOCATION = "db/demo/demo-data.sql";

    /** 演示自然键：标准编号、规则编码、项目编号（幂等清理与计数都按它们定位）。 */
    private static final String DEMO_STANDARD_NO = "SYN-LXFD-2026";
    private static final String DEMO_PROJECT_CODE = "SYN-WIND-001";
    private static final String DEMO_RULE_CODES = "'R-FIRE-001', 'R-FIRE-002', 'R-STEP-001'";

    private final JdbcTemplate jdbcTemplate;
    private final AuditRecorder auditRecorder;
    private final CurrentUserProvider currentUserProvider;
    private final JobService jobService;
    private final boolean enabled;

    public DemoDataService(JdbcTemplate jdbcTemplate,
                           AuditRecorder auditRecorder,
                           CurrentUserProvider currentUserProvider,
                           JobService jobService,
                           @Value("${sae.demo.enabled:true}") boolean enabled) {
        this.jdbcTemplate = jdbcTemplate;
        this.auditRecorder = auditRecorder;
        this.currentUserProvider = currentUserProvider;
        this.jobService = jobService;
        this.enabled = enabled;
    }

    /**
     * 幂等导入合成演示数据。
     *
     * <p>脚本开头按演示自然键硬删旧演示数据（顺序遵循外键依赖），再重建标准题录、版本、44 条条款、
     * 44 个切片、3 条已发布规则、1 份企业档案与 1 个评估项目，因此重复调用后各表计数保持不变。</p>
     *
     * @throws ApiException 403 SAE-AUTH-3003（detail“演示数据导入已在当前环境关闭”）当 {@code sae.demo.enabled=false}；
     *                      401 SAE-AUTH-3001 当无登录用户
     */
    @Transactional
    public DemoImportResult importDemo() {
        if (!enabled) {
            // 生产/受限环境可关闭演示数据导入；沿用“角色无权访问”错误码，HTTP 403 与前端的权限提示一致。
            throw new ApiException(ErrorCode.AUTH_3003, "演示数据导入已在当前环境关闭");
        }
        CurrentUser actor = currentUserProvider.requireCurrent();

        String script = loadScript();
        // 与 @Transactional 同一连接：ScriptUtils 逐条执行脚本语句，全部处于当前事务内。
        jdbcTemplate.execute((ConnectionCallback<Void>) connection -> {
            ScriptUtils.executeSqlScript(connection,
                    new EncodedResource(new ByteArrayResource(script.getBytes(StandardCharsets.UTF_8)),
                            StandardCharsets.UTF_8));
            return null;
        });

        int documents = count("SELECT count(*) FROM standard_document WHERE standard_no = ? AND deleted_at IS NULL",
                DEMO_STANDARD_NO);
        int versions = count("""
                SELECT count(*) FROM standard_version v
                JOIN standard_document d ON d.id = v.document_id
                WHERE d.standard_no = ? AND v.deleted_at IS NULL
                """, DEMO_STANDARD_NO);
        int clauses = count("""
                SELECT count(*) FROM kb_clause c
                JOIN standard_document d ON d.id = c.document_id
                WHERE d.standard_no = ? AND c.deleted_at IS NULL
                """, DEMO_STANDARD_NO);
        int chunks = count("""
                SELECT count(*) FROM kb_chunk k
                JOIN standard_version v ON v.id = k.standard_version_id
                JOIN standard_document d ON d.id = v.document_id
                WHERE d.standard_no = ? AND k.deleted_at IS NULL
                """, DEMO_STANDARD_NO);
        int rules = count("SELECT count(*) FROM scoring_rule WHERE rule_code IN (" + DEMO_RULE_CODES
                + ") AND deleted_at IS NULL");
        int projects = count("SELECT count(*) FROM project WHERE code = ? AND deleted_at IS NULL", DEMO_PROJECT_CODE);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("standardNo", DEMO_STANDARD_NO);
        detail.put("projectCode", DEMO_PROJECT_CODE);
        detail.put("documents", documents);
        detail.put("versions", versions);
        detail.put("clauses", clauses);
        detail.put("chunks", chunks);
        detail.put("rules", rules);
        detail.put("projects", projects);
        // 审计与业务同事务：脚本或计数失败则审计也不会落库。
        auditRecorder.record(new AuditRecord(
                AuditCategory.BUSINESS,
                AuditActions.DEMO_DATA_IMPORTED,
                parseUserId(actor),
                actor.username(),
                "DEMO",
                "v0",
                "导入合成演示数据",
                detail));

        // 导入后自动提交向量索引任务（KB_INDEX）：演示库切片刚被重建，需要重新向量化才能被检索命中；
        // 与导入同事务插入 job 行（无幂等 key，重复导入会各自提交一次，索引本身幂等可重跑）。
        Long demoVersionId = findDemoVersionId();
        if (demoVersionId != null) {
            jobService.submit(JobTypes.KB_INDEX, Map.of("versionId", String.valueOf(demoVersionId)), null, actor);
        }

        return DemoImportResult.success(documents, versions, clauses, chunks, rules, projects);
    }

    /** 演示标准当前版本的 id（导入脚本刚写入，必然存在；不存在返回 null 容错）。 */
    private Long findDemoVersionId() {
        return jdbcTemplate.query("""
                SELECT v.id FROM standard_version v
                JOIN standard_document d ON d.id = v.document_id
                WHERE d.standard_no = ? AND v.is_current AND v.deleted_at IS NULL
                LIMIT 1
                """, rs -> rs.next() ? rs.getLong(1) : null, DEMO_STANDARD_NO);
    }

    private int count(String sql, Object... args) {
        Integer value = jdbcTemplate.queryForObject(sql, Integer.class, args);
        return value == null ? 0 : value;
    }

    private static String loadScript() {
        ClassPathResource resource = new ClassPathResource(SCRIPT_LOCATION);
        try (InputStream in = resource.getInputStream()) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException ex) {
            throw new IllegalStateException("读取演示数据脚本失败：" + SCRIPT_LOCATION, ex);
        }
    }

    private static Long parseUserId(CurrentUser actor) {
        try {
            return Long.valueOf(actor.userId());
        } catch (NumberFormatException ex) {
            return null;
        }
    }
}
