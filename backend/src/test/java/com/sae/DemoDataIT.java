package com.sae;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.demo.app.DemoDataService;
import com.sae.support.IntegrationTestBase;
import com.sae.support.TestApi;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * 合成演示数据一键导入（POST /api/admin/demo/import）的集成测试。
 *
 * <p>本 worktree 里 kb / rule 模块尚未合并，因此只调 demo 接口和 M1 已有的 /api/projects，
 * 其余全部用 JdbcTemplate 直接断言落库结果：计数、幂等、条款哈希与强制属性、切片偏移、
 * 规则发布态与条款关联、自定义标准“未官方核验”标识、审计留痕、权限（401/403）。</p>
 *
 * <p>演示开关：测试基类通过 {@code @DynamicPropertySource} 默认把 {@code sae.demo.enabled} 设为 false
 * （生产口径），且动态属性源优先级高于 {@code @TestPropertySource}（实测子类再声明同 key 也覆盖不掉）。
 * 为了不改基类，这里在用例前把注入到 {@code DemoDataService} 上的同一个开关字段置为 true，
 * 走的仍是真实接口与真实 SQL 脚本；“关闭时拒绝导入”由 {@code DemoDataDisabledIT} 用真实默认值覆盖。</p>
 */
class DemoDataIT extends IntegrationTestBase {

    @Autowired
    private DemoDataService demoDataService;

    @BeforeEach
    void enableDemoImportForTestCase() {
        ReflectionTestUtils.setField(demoDataService, "enabled", true);
    }

    /**
     * 关键：Spring 上下文在测试类之间共享，这个开关字段是单例上的实例状态。
     * 不复位会污染同上下文的其它测试（曾导致 CI 上 DemoDataDisabledIT 偶发失败：依赖执行顺序）。
     */
    @AfterEach
    void restoreDemoImportSwitch() {
        ReflectionTestUtils.setField(demoDataService, "enabled", false);
    }

    private static final List<String> CHAPTER_TAGS =
            List.of("总则", "安全管理", "设备设施", "消防与应急", "作业安全", "职业健康");
    private static final Map<String, Integer> EXPECTED_CHAPTER_COUNTS =
            Map.of("01", 6, "02", 8, "03", 8, "04", 8, "05", 8, "06", 6);

    private TestApi admin() throws Exception {
        TestApi admin = newApi();
        admin.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        return admin;
    }

    private long count(String sql, Object... args) {
        Long value = jdbcTemplate.queryForObject(sql, Long.class, args);
        return value == null ? 0 : value;
    }

    /** 与 kb.domain.TextHashing 同口径：统一换行、去首尾空白后对 UTF-8 字节求 SHA-256 小写十六进制。 */
    private static String sha256HexOfNormalized(String raw) throws Exception {
        String normalized = raw.replace("\r\n", "\n").replace('\r', '\n').trim();
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        return HexFormat.of().formatHex(digest.digest(normalized.getBytes(StandardCharsets.UTF_8)));
    }

    /** 与 kb.domain.ClauseSplitter 同口径的强制属性启发式（顺序敏感：先强制，再推荐）。 */
    private static String inferMandatory(String text) {
        if (text.contains("严禁") || text.contains("不得") || text.contains("必须")
                || text.contains("应当") || text.contains("应")) {
            return "MANDATORY";
        }
        if (text.contains("宜") || text.contains("可")) {
            return "RECOMMENDED";
        }
        return "UNSPECIFIED";
    }

    @Test
    void adminImportReturnsCountsAndIsIdempotent() throws Exception {
        TestApi admin = admin();

        admin.post("/api/admin/demo/import", null);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((Boolean) admin.json("$.imported")).isTrue();
        assertThat((Integer) admin.json("$.documents")).isEqualTo(1);
        assertThat((Integer) admin.json("$.versions")).isEqualTo(1);
        assertThat((Integer) admin.json("$.clauses")).isEqualTo(44);
        assertThat((Integer) admin.json("$.chunks")).isEqualTo(44);
        assertThat((Integer) admin.json("$.rules")).isEqualTo(3);
        assertThat((Integer) admin.json("$.projects")).isEqualTo(1);
        assertThat((String) admin.json("$.note")).isEqualTo("合成演示数据，不含任何真实内部标准");

        assertThat(count("SELECT count(*) FROM standard_document")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM standard_version")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM kb_clause")).isEqualTo(44);
        assertThat(count("SELECT count(*) FROM kb_chunk")).isEqualTo(44);
        assertThat(count("SELECT count(*) FROM scoring_rule")).isEqualTo(3);
        assertThat(count("SELECT count(*) FROM project")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM enterprise_profile")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM audit_event WHERE event_type = 'DEMO_DATA_IMPORTED'")).isEqualTo(1);

        // 第二次导入：按自然键硬删旧演示数据后重建，计数保持不变、无重复行、无孤儿档案
        admin.post("/api/admin/demo/import", null);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((Integer) admin.json("$.documents")).isEqualTo(1);
        assertThat((Integer) admin.json("$.versions")).isEqualTo(1);
        assertThat((Integer) admin.json("$.clauses")).isEqualTo(44);
        assertThat((Integer) admin.json("$.chunks")).isEqualTo(44);
        assertThat((Integer) admin.json("$.rules")).isEqualTo(3);
        assertThat((Integer) admin.json("$.projects")).isEqualTo(1);

        assertThat(count("SELECT count(*) FROM standard_document")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM standard_version")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM kb_clause")).isEqualTo(44);
        assertThat(count("SELECT count(*) FROM kb_chunk")).isEqualTo(44);
        assertThat(count("SELECT count(*) FROM kb_chunk_embedding")).isZero();
        assertThat(count("SELECT count(*) FROM scoring_rule WHERE state = 'PUBLISHED' AND is_current")).isEqualTo(3);
        assertThat(count("SELECT count(*) FROM project")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM enterprise_profile")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM audit_event WHERE event_type = 'DEMO_DATA_IMPORTED'")).isEqualTo(2);
    }

    @Test
    void importedDocumentAndVersionArePublishedCustomAndUnverified() throws Exception {
        TestApi admin = admin();
        admin.post("/api/admin/demo/import", null);
        assertThat(admin.response().getStatus()).isEqualTo(200);

        Map<String, Object> doc = jdbcTemplate.queryForMap("""
                SELECT name, standard_no, issuing_body, publish_date, effective_date, standard_level, industry_code,
                       source_type, lifecycle_state, effect_status, is_custom_unverified, scope, source_url
                FROM standard_document WHERE standard_no = 'SYN-LXFD-2026'
                """);
        assertThat(doc.get("name")).isEqualTo("陆上风电评估演示标准（合成）");
        assertThat(doc.get("issuing_body")).isEqualTo("演示数据编制组（合成）");
        assertThat(doc.get("publish_date").toString()).isEqualTo("2026-01-01");
        assertThat(doc.get("effective_date").toString()).isEqualTo("2026-02-01");
        assertThat(doc.get("standard_level")).isEqualTo("DEMO");
        assertThat(doc.get("industry_code")).isEqualTo("WIND_POWER");
        assertThat(doc.get("source_type")).isEqualTo("CUSTOM");
        assertThat(doc.get("lifecycle_state")).isEqualTo("PUBLISHED");
        assertThat(doc.get("effect_status")).isEqualTo("EFFECTIVE");
        assertThat(doc.get("is_custom_unverified")).isEqualTo(true);
        assertThat((String) doc.get("scope")).contains("合成数据");
        assertThat(doc.get("source_url")).isEqualTo("");

        Map<String, Object> ver = jdbcTemplate.queryForMap("""
                SELECT version_label, version_no, effect_status, is_current, is_custom_unverified, effective_date,
                       reviewer_name, reviewer_date, parse_state, published_at, published_by,
                       published_clause_count, chunk_count, index_version, snapshot::text AS snapshot,
                       source_file_id
                FROM standard_version
                """);
        assertThat(ver.get("version_label")).isEqualTo("V1.0（合成）");
        assertThat(ver.get("version_no")).isEqualTo(1);
        assertThat(ver.get("effect_status")).isEqualTo("EFFECTIVE");
        assertThat(ver.get("is_current")).isEqualTo(true);
        assertThat(ver.get("is_custom_unverified")).isEqualTo(true);
        assertThat(ver.get("effective_date").toString()).isEqualTo("2026-02-01");
        assertThat(ver.get("reviewer_name")).isEqualTo("演示编制组（合成）");
        assertThat(ver.get("reviewer_date").toString()).isEqualTo("2026-01-15");
        assertThat(ver.get("parse_state")).isEqualTo("PARSED");
        assertThat(ver.get("published_at")).isNotNull();
        assertThat(ver.get("published_by")).isNotNull();
        assertThat(ver.get("published_clause_count")).isEqualTo(44);
        assertThat(ver.get("chunk_count")).isEqualTo(44);
        assertThat(ver.get("index_version")).isEqualTo("kb-demo-v1");
        assertThat((String) ver.get("snapshot")).contains("\"synthetic\"").contains("true");
        assertThat(ver.get("source_file_id")).isNull();
    }

    @Test
    void fortyFourClausesHaveConsistentHashMandatoryTagsAndAnchors() throws Exception {
        TestApi admin = admin();
        admin.post("/api/admin/demo/import", null);
        assertThat(admin.response().getStatus()).isEqualTo(200);

        record ClauseRow(String clauseNo, String clausePath, String title, String textContent, String textHash,
                         int clauseLevel, String mandatory, String industryCode, String tag0, int tagCount,
                         int anchorCount, String anchorPath, int anchorPage, int anchorStart, int anchorEnd,
                         String anchorFileId, String status, int sortNo) {
        }
        List<ClauseRow> clauses = jdbcTemplate.query("""
                SELECT clause_no, clause_path, title, text_content, text_hash, clause_level, mandatory,
                       industry_code, domain_tags->>0 AS tag0, jsonb_array_length(domain_tags) AS tag_count,
                       jsonb_array_length(anchors) AS anchor_count, anchors->0->>'clauseNoPath' AS anchor_path,
                       (anchors->0->>'page')::int AS anchor_page, (anchors->0->>'charStart')::int AS anchor_start,
                       (anchors->0->>'charEnd')::int AS anchor_end, anchors->0->>'fileId' AS anchor_file_id,
                       status, sort_no
                FROM kb_clause
                ORDER BY sort_no
                """, (rs, rowNum) -> new ClauseRow(
                rs.getString("clause_no"), rs.getString("clause_path"), rs.getString("title"),
                rs.getString("text_content"), rs.getString("text_hash"), rs.getInt("clause_level"),
                rs.getString("mandatory"), rs.getString("industry_code"), rs.getString("tag0"),
                rs.getInt("tag_count"), rs.getInt("anchor_count"), rs.getString("anchor_path"),
                rs.getInt("anchor_page"), rs.getInt("anchor_start"), rs.getInt("anchor_end"),
                rs.getString("anchor_file_id"), rs.getString("status"), rs.getInt("sort_no")));

        assertThat(clauses).hasSize(44);

        Map<String, Integer> chapterCounts = new java.util.LinkedHashMap<>();
        String[][] expectedTitles = {
                {"SYN-LXFD-04-001", "风机机舱灭火器配置与检查"},
                {"SYN-LXFD-04-002", "消防设施年度检查"},
                {"SYN-LXFD-05-001", "高处作业许可"},
                {"SYN-LXFD-05-002", "临边防护"},
                {"SYN-LXFD-02-001", "安全培训记录"},
                {"SYN-LXFD-04-003", "应急演练"},
                {"SYN-LXFD-03-001", "设备定期巡视"},
                {"SYN-LXFD-06-001", "个体防护用品"},
        };
        Map<String, String> titleByClauseNo = new java.util.HashMap<>();
        for (String[] pair : expectedTitles) {
            titleByClauseNo.put(pair[0], pair[1]);
        }

        for (int i = 0; i < clauses.size(); i++) {
            ClauseRow c = clauses.get(i);
            // 条款号形如 SYN-LXFD-<章两位>-<序号三位>，章内序号从 001 连续递增
            assertThat(c.clauseNo()).matches("SYN-LXFD-0[1-6]-\\d{3}");
            String chapter = c.clauseNo().substring(9, 11);
            int withinChapter = Integer.parseInt(c.clauseNo().substring(12));
            chapterCounts.merge(chapter, 1, Integer::sum);
            assertThat(withinChapter).isEqualTo(chapterCounts.get(chapter));

            assertThat(c.sortNo()).isEqualTo(i + 1);
            assertThat(c.status()).isEqualTo("CURRENT");
            assertThat(c.clausePath()).isEqualTo(c.clauseNo());
            assertThat(c.clauseLevel()).isEqualTo(1);
            assertThat(c.industryCode()).isEqualTo("WIND_POWER");
            assertThat(c.title()).isNotBlank();
            if (titleByClauseNo.containsKey(c.clauseNo())) {
                assertThat(c.title()).isEqualTo(titleByClauseNo.get(c.clauseNo()));
            }

            // 正文 60–200 字（BMP 内字符，String.length 与 PG char_length 一致），且不含真实标准编号/ASCII 单引号
            assertThat(c.textContent().length()).isBetween(60, 200);
            assertThat(c.textContent()).doesNotContain("'").doesNotContain("GB").doesNotContain("DL/T");

            // text_hash 必须等于对规范化正文重算的 SHA-256（抓生成脚本的哈希错误）
            assertThat(c.textHash()).hasSize(64).isEqualTo(sha256HexOfNormalized(c.textContent()));
            // mandatory 与 kb.domain.ClauseSplitter 的启发式一致
            assertThat(c.mandatory()).isEqualTo(inferMandatory(c.textContent()));
            assertThat(c.mandatory()).isIn("MANDATORY", "RECOMMENDED", "UNSPECIFIED");

            // 领域标签按章
            int chapterIdx = Integer.parseInt(chapter) - 1;
            assertThat(c.tagCount()).isEqualTo(1);
            assertThat(c.tag0()).isEqualTo(CHAPTER_TAGS.get(chapterIdx));

            // 合成锚点：每条 1 个，page=(sortNo-1)/4+1，charStart=sortNo*100，charEnd=charStart+正文长度，fileId 为空
            assertThat(c.anchorCount()).isEqualTo(1);
            assertThat(c.anchorPath()).isEqualTo(c.clauseNo());
            assertThat(c.anchorPage()).isEqualTo((c.sortNo() - 1) / 4 + 1);
            assertThat(c.anchorStart()).isEqualTo(c.sortNo() * 100);
            assertThat(c.anchorEnd()).isEqualTo(c.anchorStart() + c.textContent().length());
            assertThat(c.anchorFileId()).isNull();
        }
        assertThat(chapterCounts).containsExactlyInAnyOrderEntriesOf(EXPECTED_CHAPTER_COUNTS);
        // 6 章共 44 条：01 总则 6、02 安全管理 8、03 设备设施 8、04 消防与应急 8、05 作业安全 8、06 职业健康 6
        assertThat(clauses.get(0).clauseNo()).isEqualTo("SYN-LXFD-01-001");
        assertThat(clauses.get(43).clauseNo()).isEqualTo("SYN-LXFD-06-006");
        assertThat(clauses.stream().filter(c -> "MANDATORY".equals(c.mandatory())).count()).isEqualTo(43);
        assertThat(clauses.stream().filter(c -> "RECOMMENDED".equals(c.mandatory())).count()).isEqualTo(1);
    }

    @Test
    void fortyFourChunksMatchClauseTextOffsetsAndEmbeddingPrefix() throws Exception {
        TestApi admin = admin();
        admin.post("/api/admin/demo/import", null);
        assertThat(admin.response().getStatus()).isEqualTo(200);

        record ChunkRow(int chunkNo, String content, int charStart, int charEnd, int tokenCount,
                        String clauseNo, String effectStatus, String industryCode, String tag0,
                        String embeddingText, String clauseText, String clauseTitle) {
        }
        List<ChunkRow> chunks = jdbcTemplate.query("""
                SELECT k.chunk_no, k.content, k.char_start, k.char_end, k.token_count, k.clause_no,
                       k.effect_status, k.industry_code, k.domain_tags->>0 AS tag0, k.embedding_text,
                       c.text_content AS clause_text, c.title AS clause_title
                FROM kb_chunk k
                JOIN kb_clause c ON c.id = k.clause_id
                ORDER BY k.clause_no, k.chunk_no
                """, (rs, rowNum) -> new ChunkRow(
                rs.getInt("chunk_no"), rs.getString("content"), rs.getInt("char_start"), rs.getInt("char_end"),
                rs.getInt("token_count"), rs.getString("clause_no"), rs.getString("effect_status"),
                rs.getString("industry_code"), rs.getString("tag0"), rs.getString("embedding_text"),
                rs.getString("clause_text"), rs.getString("clause_title")));

        assertThat(chunks).hasSize(44);
        for (ChunkRow k : chunks) {
            // 每条条款正文 <=300 字 → 整条 1 个 chunk：偏移精确等于 substring(0, 正文长度)
            assertThat(k.chunkNo()).isEqualTo(1);
            assertThat(k.charStart()).isZero();
            assertThat(k.charEnd()).isEqualTo(k.clauseText().length());
            assertThat(k.content()).isEqualTo(k.clauseText().substring(k.charStart(), k.charEnd()));
            assertThat(k.tokenCount()).isEqualTo(k.content().length());
            assertThat(k.effectStatus()).isEqualTo("EFFECTIVE");
            assertThat(k.industryCode()).isEqualTo("WIND_POWER");
            // embedding_text 前缀只用于向量化：标准编号 + 条款号 + 标题 + [行业] + 领域:标签 + 换行 + 正文
            String prefix = "SYN-LXFD-2026 " + k.clauseNo() + " " + k.clauseTitle()
                    + " [WIND_POWER] 领域:" + k.tag0();
            assertThat(k.embeddingText()).isEqualTo(prefix + "\n" + k.clauseText());
        }
    }

    @Test
    void threeRulesArePublishedCurrentAndLinkedToSyntheticClauses() throws Exception {
        TestApi admin = admin();
        admin.post("/api/admin/demo/import", null);
        assertThat(admin.response().getStatus()).isEqualTo(200);

        record RuleRow(String ruleCode, int ruleVersion, String title, String level, String scoringUnit,
                       String calcMode, BigDecimal unitPoints, BigDecimal rangeMin, BigDecimal rangeMax,
                       BigDecimal maxPoints, String stepTiers, String state, boolean current,
                       String sourceNote, String snapshot, Object publishedAt, String clauseNo,
                       String clauseStatus, String versionEffect) {
        }
        List<RuleRow> rules = jdbcTemplate.query("""
                SELECT r.rule_code, r.rule_version, r.title, r.level, r.scoring_unit, r.calc_mode, r.unit_points,
                       r.range_min, r.range_max, r.max_points, r.step_tiers::text AS step_tiers, r.state,
                       r.is_current, r.source_note, r.snapshot::text AS snapshot, r.published_at,
                       c.clause_no, c.status AS clause_status, v.effect_status AS version_effect
                FROM scoring_rule r
                LEFT JOIN kb_clause c ON c.id = r.clause_id
                LEFT JOIN standard_version v ON v.id = r.standard_version_id
                WHERE r.rule_code IN ('R-FIRE-001', 'R-FIRE-002', 'R-STEP-001')
                ORDER BY r.rule_code
                """, (rs, rowNum) -> new RuleRow(
                rs.getString("rule_code"), rs.getInt("rule_version"), rs.getString("title"),
                rs.getString("level"), rs.getString("scoring_unit"), rs.getString("calc_mode"),
                rs.getBigDecimal("unit_points"), rs.getBigDecimal("range_min"), rs.getBigDecimal("range_max"),
                rs.getBigDecimal("max_points"), rs.getString("step_tiers"), rs.getString("state"),
                rs.getBoolean("is_current"), rs.getString("source_note"), rs.getString("snapshot"),
                rs.getObject("published_at"), rs.getString("clause_no"), rs.getString("clause_status"),
                rs.getString("version_effect")));

        assertThat(rules).hasSize(3);
        for (RuleRow r : rules) {
            assertThat(r.ruleVersion()).isEqualTo(1);
            assertThat(r.state()).isEqualTo("PUBLISHED");
            assertThat(r.current()).isTrue();
            assertThat(r.sourceNote()).isEqualTo("合成演示规则，自拟，非真实扣分标准");
            // clause_id / standard_version_id 子查询必须真的命中演示条款与版本
            assertThat(r.clauseNo()).isNotNull();
            assertThat(r.clauseStatus()).isEqualTo("CURRENT");
            assertThat(r.versionEffect()).isEqualTo("EFFECTIVE");
            // 发布快照非空且包含核心字段
            assertThat(r.snapshot()).isNotBlank().contains("\"ruleCode\"").contains("\"calcMode\"");
            assertThat(r.publishedAt()).isNotNull();
        }

        RuleRow fire1 = rules.stream().filter(r -> r.ruleCode().equals("R-FIRE-001")).findFirst().orElseThrow();
        assertThat(fire1.title()).isEqualTo("灭火器未按要求检查或失效（合成演示规则）");
        assertThat(fire1.level()).isEqualTo("GENERAL");
        assertThat(fire1.scoringUnit()).isEqualTo("PER_ITEM");
        assertThat(fire1.calcMode()).isEqualTo("FIXED");
        assertThat(fire1.unitPoints()).isEqualByComparingTo("1.00");
        assertThat(fire1.maxPoints()).isEqualByComparingTo("2.00");
        assertThat(fire1.rangeMin()).isNull();
        assertThat(fire1.rangeMax()).isNull();
        assertThat(fire1.stepTiers()).isNull();
        assertThat(fire1.clauseNo()).isEqualTo("SYN-LXFD-04-001");

        RuleRow fire2 = rules.stream().filter(r -> r.ruleCode().equals("R-FIRE-002")).findFirst().orElseThrow();
        assertThat(fire2.title()).isEqualTo("消防设施配置不足（合成演示规则）");
        assertThat(fire2.level()).isEqualTo("SERIOUS");
        assertThat(fire2.scoringUnit()).isEqualTo("PER_ITEM");
        assertThat(fire2.calcMode()).isEqualTo("RANGE");
        assertThat(fire2.unitPoints()).isNull();
        assertThat(fire2.rangeMin()).isEqualByComparingTo("1.00");
        assertThat(fire2.rangeMax()).isEqualByComparingTo("2.00");
        assertThat(fire2.maxPoints()).isEqualByComparingTo("2.00");
        assertThat(fire2.stepTiers()).isNull();
        assertThat(fire2.clauseNo()).isEqualTo("SYN-LXFD-04-002");

        RuleRow step = rules.stream().filter(r -> r.ruleCode().equals("R-STEP-001")).findFirst().orElseThrow();
        assertThat(step.title()).isEqualTo("同一问题重复出现（合成演示规则）");
        assertThat(step.level()).isEqualTo("SERIOUS");
        assertThat(step.scoringUnit()).isEqualTo("PER_TIME");
        assertThat(step.calcMode()).isEqualTo("STEP");
        assertThat(step.unitPoints()).isNull();
        assertThat(step.rangeMin()).isNull();
        assertThat(step.rangeMax()).isNull();
        assertThat(step.maxPoints()).isEqualByComparingTo("4.00");
        assertThat(step.stepTiers()).isNotNull()
                .contains("\"from\": 1").contains("\"to\": 2").contains("\"points\": 2")
                .contains("\"from\": 3").contains("\"to\": null").contains("\"points\": 4");
        assertThat(step.clauseNo()).isEqualTo("SYN-LXFD-05-001");
    }

    @Test
    void syntheticProjectAndProfileAreImportableAndVisibleThroughProjectApi() throws Exception {
        TestApi admin = admin();
        admin.post("/api/admin/demo/import", null);
        assertThat(admin.response().getStatus()).isEqualTo(200);

        Map<String, Object> project = jdbcTemplate.queryForMap("""
                SELECT p.name, p.code, p.industry, p.scope_note, p.start_date, p.end_date,
                       p.enterprise_profile_version, e.company_name, e.industry AS profile_industry,
                       e.scale_note, e.business_types::text AS business_types, e.posts::text AS posts,
                       e.equipments::text AS equipments, e.system_elements::text AS system_elements,
                       e.remark
                FROM project p
                JOIN enterprise_profile e ON e.id = p.enterprise_profile_id
                WHERE p.code = 'SYN-WIND-001'
                """);
        assertThat(project.get("name")).isEqualTo("示范陆上风电场 2026 年度安全评估（合成）");
        assertThat(project.get("industry")).isEqualTo("陆上风电");
        assertThat(project.get("scope_note")).isEqualTo("全场站（合成演示项目）");
        assertThat(project.get("start_date").toString()).isEqualTo("2026-01-01");
        assertThat(project.get("end_date").toString()).isEqualTo("2026-12-31");
        assertThat(project.get("enterprise_profile_version")).isEqualTo(0);
        assertThat(project.get("company_name")).isEqualTo("示范陆上风电场（合成）");
        assertThat(project.get("profile_industry")).isEqualTo("陆上风电");
        assertThat((String) project.get("business_types")).contains("风力发电").contains("新能源");
        assertThat((String) project.get("posts")).contains("场长").contains("安全员").contains("值班员").contains("检修工");
        assertThat((String) project.get("equipments")).contains("风力发电机组").contains("灭火器");
        assertThat((String) project.get("system_elements")).contains("安全生产责任制").contains("消防安全管理制度");
        assertThat((String) project.get("remark")).contains("合成演示企业档案");

        // 通过 M1 已有接口确认项目与档案可读（列表按 keyword 搜项目编号；档案要素齐全）
        admin.get("/api/projects?keyword=SYN-WIND-001");
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        assertThat((String) admin.json("$.items[0].code")).isEqualTo("SYN-WIND-001");
        String projectId = admin.json("$.items[0].id");
        admin.get("/api/projects/" + projectId + "/enterprise-profile");
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.companyName")).isEqualTo("示范陆上风电场（合成）");
        assertThat((List<Object>) admin.json("$.missingFields")).isEmpty();
    }

    @Test
    void demoImportIsAudited() throws Exception {
        TestApi admin = admin();
        admin.post("/api/admin/demo/import", null);
        assertThat(admin.response().getStatus()).isEqualTo(200);

        Map<String, Object> audit = jdbcTemplate.queryForMap("""
                SELECT event_category, event_type, actor_id, actor_username, target_type, target_id, summary,
                       detail->>'documents' AS documents, detail->>'versions' AS versions,
                       detail->>'clauses' AS clauses, detail->>'chunks' AS chunks,
                       detail->>'rules' AS rules, detail->>'projects' AS projects
                FROM audit_event WHERE event_type = 'DEMO_DATA_IMPORTED'
                """);
        assertThat(audit.get("event_category")).isEqualTo("BUSINESS");
        assertThat(audit.get("actor_id")).isNotNull();
        assertThat(audit.get("actor_username")).isEqualTo(ADMIN_USERNAME);
        assertThat(audit.get("target_type")).isEqualTo("DEMO");
        assertThat(audit.get("target_id")).isEqualTo("v0");
        assertThat(audit.get("summary")).isEqualTo("导入合成演示数据");
        assertThat(audit.get("documents")).isEqualTo("1");
        assertThat(audit.get("versions")).isEqualTo("1");
        assertThat(audit.get("clauses")).isEqualTo("44");
        assertThat(audit.get("chunks")).isEqualTo("44");
        assertThat(audit.get("rules")).isEqualTo("3");
        assertThat(audit.get("projects")).isEqualTo("1");
    }

    @Test
    void assessorCannotImportDemoData() throws Exception {
        TestApi assessor = newApi();
        assessor.login(ASSESSOR_USERNAME, ASSESSOR_PASSWORD);

        assessor.post("/api/admin/demo/import", null);
        assertProblem(assessor, 403, "SAE-AUTH-3003");

        // 越权调用不得产生任何演示数据或审计记录
        assertThat(count("SELECT count(*) FROM standard_document")).isZero();
        assertThat(count("SELECT count(*) FROM kb_clause")).isZero();
        assertThat(count("SELECT count(*) FROM scoring_rule")).isZero();
        assertThat(count("SELECT count(*) FROM project")).isZero();
        assertThat(count("SELECT count(*) FROM enterprise_profile")).isZero();
        assertThat(count("SELECT count(*) FROM audit_event WHERE event_type = 'DEMO_DATA_IMPORTED'")).isZero();
    }

    @Test
    void anonymousCannotImportDemoData() throws Exception {
        TestApi anonymous = newApi();
        anonymous.refreshCsrf();
        anonymous.post("/api/admin/demo/import", null);
        assertProblem(anonymous, 401, "SAE-AUTH-3001");

        assertThat(count("SELECT count(*) FROM standard_document")).isZero();
    }
}
