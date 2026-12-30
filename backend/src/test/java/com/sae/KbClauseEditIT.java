package com.sae;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.kb.domain.TextHashing;
import com.sae.support.IntegrationTestBase;
import com.sae.support.TestApi;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 条款校对集成测试：新增/列表/编辑（If-Match 冲突 KB-2005）/拆分/合并/删除/批量标签。
 * 发布后只读等状态机断言在 {@link KbPublishIT}。
 */
class KbClauseEditIT extends IntegrationTestBase {

    private TestApi admin() throws Exception {
        TestApi api = newApi();
        api.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        return api;
    }

    private long auditCount(String type) {
        Long count = jdbcTemplate.queryForObject("SELECT count(*) FROM audit_event WHERE event_type = ?", Long.class, type);
        return count == null ? 0 : count;
    }

    private String draftVersion(TestApi admin, String standardNo) throws Exception {
        String docId = KbItSupport.createDocument(admin, "条款编辑测试标准 " + standardNo, standardNo, "CUSTOM");
        return KbItSupport.createVersion(admin, docId, "V1.0");
    }

    private static Map<String, Object> clauseWithAnchors(String clauseNo, String title, String text, String mandatory,
                                                         List<String> tags, List<Map<String, Object>> anchors) {
        Map<String, Object> body = KbItSupport.clauseBody(clauseNo, title, text, mandatory, tags);
        body.put("anchors", anchors);
        return body;
    }

    private static Map<String, Object> anchor(int page, int start, int end) {
        Map<String, Object> a = new LinkedHashMap<>();
        a.put("page", page);
        a.put("charStart", start);
        a.put("charEnd", end);
        return a;
    }

    @Test
    void createClauseAppliesDefaultsAndValidatesFields() throws Exception {
        TestApi admin = admin();
        String vid = draftVersion(admin, "CL-001");
        Long docIdLong = jdbcTemplate.queryForObject("SELECT document_id FROM standard_version WHERE id = ?",
                Long.class, Long.parseLong(vid));
        String docId = String.valueOf(docIdLong);

        Map<String, Object> body = clauseWithAnchors("4.1", "消防器材配置", "应配置灭火器。", "MANDATORY",
                List.of("消防与应急"), List.of(anchor(1, 0, 10)));
        body.put("clauseLevel", 2);
        admin.post("/api/kb/versions/" + vid + "/clauses", body);
        assertThat(admin.response().getStatus()).isEqualTo(201);
        String c1 = admin.json("$.clauseId");
        assertThat((String) admin.json("$.versionId")).isEqualTo(vid);
        assertThat((String) admin.json("$.documentId")).isEqualTo(docId);
        assertThat((String) admin.json("$.clauseNo")).isEqualTo("4.1");
        assertThat((String) admin.json("$.clausePath")).isEqualTo("4.1");
        assertThat((String) admin.json("$.title")).isEqualTo("消防器材配置");
        assertThat((String) admin.json("$.textContent")).isEqualTo("应配置灭火器。");
        assertThat((String) admin.json("$.textHash")).isEqualTo(TextHashing.sha256Hex("应配置灭火器。")).hasSize(64);
        assertThat((Integer) admin.json("$.clauseLevel")).isEqualTo(2);
        assertThat((String) admin.json("$.mandatory")).isEqualTo("MANDATORY");
        assertThat((String) admin.json("$.industryCode")).isEqualTo("WIND_POWER");
        assertThat((List<String>) admin.json("$.domainTags")).containsExactly("消防与应急");
        assertThat((Integer) admin.json("$.anchors[0].page")).isEqualTo(1);
        assertThat((Integer) admin.json("$.anchors[0].charStart")).isEqualTo(0);
        assertThat((Integer) admin.json("$.anchors[0].charEnd")).isEqualTo(10);
        assertThat((String) admin.json("$.anchors[0].clauseNoPath")).isEqualTo("4.1");
        assertThat((String) admin.json("$.status")).isEqualTo("DRAFT");
        assertThat((Integer) admin.json("$.sortNo")).isEqualTo(1);
        assertThat((Integer) admin.json("$.version")).isEqualTo(0);
        assertThat((String) admin.json("$.updatedAt")).contains("+08:00");

        // 第二、第三条：默认值（title=""、clausePath=clauseNo、mandatory=UNSPECIFIED、clauseLevel=1、domainTags=[]、anchors=[]）
        Map<String, Object> second = KbItSupport.clauseBody("4.2", null, "  应急演练每半年一次。  ", null, null);
        admin.post("/api/kb/versions/" + vid + "/clauses", second);
        assertThat(admin.response().getStatus()).isEqualTo(201);
        assertThat((String) admin.json("$.title")).isEqualTo("");
        assertThat((String) admin.json("$.textContent")).isEqualTo("应急演练每半年一次。");
        assertThat((String) admin.json("$.clausePath")).isEqualTo("4.2");
        assertThat((String) admin.json("$.mandatory")).isEqualTo("UNSPECIFIED");
        assertThat((Integer) admin.json("$.clauseLevel")).isEqualTo(1);
        assertThat((List<String>) admin.json("$.domainTags")).isEmpty();
        assertThat((List<Object>) admin.json("$.anchors")).isEmpty();
        assertThat((Integer) admin.json("$.sortNo")).isEqualTo(2);
        String c3 = KbItSupport.addClause(admin, vid, KbItSupport.clauseBody("4.3", "其他", "其他要求。", null, null));
        assertThat(c3).isNotBlank();

        // 重复条款号 → 400 KB-1004 fieldError clauseNo
        admin.post("/api/kb/versions/" + vid + "/clauses", KbItSupport.clauseBody("4.1", "重复", "正文内容。", null, null));
        assertProblem(admin, 400, "SAE-KB-1004");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("clauseNo");

        // 空正文 → KB-1004
        admin.post("/api/kb/versions/" + vid + "/clauses", KbItSupport.clauseBody("4.4", "空", "   ", null, null));
        assertProblem(admin, 400, "SAE-KB-1004");
        assertThat((List<String>) admin.json("$.fieldErrors[*].field")).contains("textContent");

        // 非法 mandatory / clauseLevel / anchors → KB-1004
        Map<String, Object> bad = clauseWithAnchors("4.4", "x", "正文。", "BAD", null, List.of(anchor(1, 5, 5)));
        bad.put("clauseLevel", 9);
        admin.post("/api/kb/versions/" + vid + "/clauses", bad);
        assertProblem(admin, 400, "SAE-KB-1004");
        assertThat((List<String>) admin.json("$.fieldErrors[*].field")).contains("mandatory", "clauseLevel", "anchors");

        // 列表：排序、分页、关键字
        admin.get("/api/kb/versions/" + vid + "/clauses");
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((Integer) admin.json("$.total")).isEqualTo(3);
        assertThat((String) admin.json("$.items[0].clauseId")).isEqualTo(c1);
        assertThat((List<Integer>) admin.json("$.items[*].sortNo")).containsExactly(1, 2, 3);
        admin.get("/api/kb/versions/" + vid + "/clauses?keyword=灭火器");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        admin.get("/api/kb/versions/" + vid + "/clauses?keyword=4.2");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        admin.get("/api/kb/versions/" + vid + "/clauses?page=2&pageSize=2&view=REVIEW");
        assertThat((Integer) admin.json("$.total")).isEqualTo(3);
        assertThat((Integer) admin.json("$.totalPages")).isEqualTo(2);
        assertThat((List<Object>) admin.json("$.items")).hasSize(1);
        admin.get("/api/kb/versions/" + vid + "/clauses?pageSize=0");
        assertProblem(admin, 400, "SAE-SYS-1001");
        admin.get("/api/kb/versions/999999/clauses");
        assertProblem(admin, 404, "SAE-KB-2001");
        admin.post("/api/kb/versions/999999/clauses", KbItSupport.clauseBody("1.1", "t", "正文", null, null));
        assertProblem(admin, 404, "SAE-KB-2001");

        assertThat(auditCount("KB_CLAUSE_CREATED")).isEqualTo(3);
    }

    @Test
    void updateClauseRecomputesHashAndEnforcesOptimisticLock() throws Exception {
        TestApi admin = admin();
        String vid = draftVersion(admin, "CL-002");
        String c1 = KbItSupport.addClause(admin, vid, KbItSupport.clauseBody("4.1", "旧标题", "旧正文。", "UNSPECIFIED",
                List.of("旧标签")));
        String c2 = KbItSupport.addClause(admin, vid, KbItSupport.clauseBody("4.2", "另一条", "另一条正文。", null, null));

        Map<String, Object> update = new LinkedHashMap<>();
        update.put("title", "新标题");
        update.put("textContent", "必须定期检查灭火器。");
        update.put("mandatory", "MANDATORY");
        update.put("domainTags", List.of(" 消防与应急 ", "设备设施", "消防与应急"));
        update.put("anchors", List.of(anchor(2, 10, 30)));
        update.put("industryCode", "FIRE");

        // 缺 If-Match → 400 SYS-1001
        admin.patch("/api/kb/clauses/" + c1, update, null);
        assertProblem(admin, 400, "SAE-SYS-1001");

        // 版本冲突 → 409 KB-2005 + currentVersion
        admin.patch("/api/kb/clauses/" + c1, update, 7);
        assertProblem(admin, 409, "SAE-KB-2005");
        assertThat((Integer) admin.json("$.currentVersion")).isEqualTo(0);

        admin.patch("/api/kb/clauses/" + c1, update, 0);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.clauseNo")).isEqualTo("4.1");
        assertThat((String) admin.json("$.clausePath")).isEqualTo("4.1");
        assertThat((String) admin.json("$.title")).isEqualTo("新标题");
        assertThat((String) admin.json("$.textContent")).isEqualTo("必须定期检查灭火器。");
        assertThat((String) admin.json("$.textHash")).isEqualTo(TextHashing.sha256Hex("必须定期检查灭火器。"));
        assertThat((String) admin.json("$.mandatory")).isEqualTo("MANDATORY");
        assertThat((List<String>) admin.json("$.domainTags")).containsExactly("消防与应急", "设备设施");
        assertThat((List<Object>) admin.json("$.anchors")).hasSize(1);
        assertThat((String) admin.json("$.anchors[0].clauseNoPath")).isEqualTo("4.1");
        assertThat((String) admin.json("$.industryCode")).isEqualTo("FIRE");
        assertThat((Integer) admin.json("$.version")).isEqualTo(1);

        // 旧版本再提交 → 409，currentVersion=1
        admin.patch("/api/kb/clauses/" + c1, update, 0);
        assertProblem(admin, 409, "SAE-KB-2005");
        assertThat((Integer) admin.json("$.currentVersion")).isEqualTo(1);

        // 改条款号为已存在的 4.2 → KB-1004 fieldError clauseNo
        Map<String, Object> dupNo = new LinkedHashMap<>();
        dupNo.put("clauseNo", "4.2");
        admin.patch("/api/kb/clauses/" + c1, dupNo, 1);
        assertProblem(admin, 400, "SAE-KB-1004");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("clauseNo");

        // 只改条款号 → clausePath 跟随
        Map<String, Object> rename = new LinkedHashMap<>();
        rename.put("clauseNo", "4.1.1");
        admin.patch("/api/kb/clauses/" + c1, rename, 1);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.clauseNo")).isEqualTo("4.1.1");
        assertThat((String) admin.json("$.clausePath")).isEqualTo("4.1.1");
        assertThat((Integer) admin.json("$.version")).isEqualTo(2);

        // 部分字段不改：只改标题，正文与标签保持
        Map<String, Object> onlyTitle = new LinkedHashMap<>();
        onlyTitle.put("title", "只改标题");
        admin.patch("/api/kb/clauses/" + c1, onlyTitle, 2);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.title")).isEqualTo("只改标题");
        assertThat((String) admin.json("$.textContent")).isEqualTo("必须定期检查灭火器。");
        assertThat((List<String>) admin.json("$.domainTags")).containsExactly("消防与应急", "设备设施");
        assertThat((Integer) admin.json("$.version")).isEqualTo(3);

        // 空正文 → KB-1004；不存在的条款 → 404；已存在的 c2 未被改动
        Map<String, Object> blank = new LinkedHashMap<>();
        blank.put("textContent", "  ");
        admin.patch("/api/kb/clauses/" + c1, blank, 3);
        assertProblem(admin, 400, "SAE-KB-1004");
        admin.patch("/api/kb/clauses/999999", blank, 0);
        assertProblem(admin, 404, "SAE-KB-2001");
        admin.get("/api/kb/versions/" + vid + "/clauses?keyword=另一条");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        assertThat((String) admin.json("$.items[0].clauseId")).isEqualTo(c2);

        assertThat(auditCount("KB_CLAUSE_UPDATED")).isEqualTo(3);
    }

    @Test
    void splitClauseInsertsNewClauseAfterAndShiftsSortOrder() throws Exception {
        TestApi admin = admin();
        String vid = draftVersion(admin, "CL-003");
        String text = "应配置灭火器。必须定期检查。";
        String aId = KbItSupport.addClause(admin, vid, clauseWithAnchors("4.1", "消防要求", text, "MANDATORY",
                List.of("消防与应急"), List.of(anchor(1, 0, 14))));
        String bId = KbItSupport.addClause(admin, vid, KbItSupport.clauseBody("4.2", "应急", "其他要求。", null, null));
        String cId = KbItSupport.addClause(admin, vid, KbItSupport.clauseBody("4.3", "其他", "其他要求。", null, null));

        // 越界 splitAt → KB-1004
        Map<String, Object> outOfRange = new LinkedHashMap<>();
        outOfRange.put("splitAt", 0);
        outOfRange.put("newClauseNo", "4.1a");
        KbItSupport.postWithIfMatch(admin, "/api/kb/clauses/" + aId + "/split", outOfRange, 0);
        assertProblem(admin, 400, "SAE-KB-1004");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("splitAt");

        outOfRange.put("splitAt", text.length());
        KbItSupport.postWithIfMatch(admin, "/api/kb/clauses/" + aId + "/split", outOfRange, 0);
        assertProblem(admin, 400, "SAE-KB-1004");

        // 新条款号重复 / 与原条款号相同 → KB-1004
        Map<String, Object> dup = new LinkedHashMap<>();
        dup.put("splitAt", 7);
        dup.put("newClauseNo", "4.2");
        KbItSupport.postWithIfMatch(admin, "/api/kb/clauses/" + aId + "/split", dup, 0);
        assertProblem(admin, 400, "SAE-KB-1004");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("newClauseNo");
        dup.put("newClauseNo", "4.1");
        KbItSupport.postWithIfMatch(admin, "/api/kb/clauses/" + aId + "/split", dup, 0);
        assertProblem(admin, 400, "SAE-KB-1004");

        // 缺 If-Match → 400；版本冲突 → 409 KB-2005
        Map<String, Object> splitBody = new LinkedHashMap<>();
        splitBody.put("splitAt", 7);
        splitBody.put("newClauseNo", "4.1a");
        splitBody.put("newTitle", "检查要求");
        KbItSupport.postWithIfMatch(admin, "/api/kb/clauses/" + aId + "/split", splitBody, null);
        assertProblem(admin, 400, "SAE-SYS-1001");
        KbItSupport.postWithIfMatch(admin, "/api/kb/clauses/" + aId + "/split", splitBody, 5);
        assertProblem(admin, 409, "SAE-KB-2005");
        assertThat((Integer) admin.json("$.currentVersion")).isEqualTo(0);

        // 正常拆分
        KbItSupport.postWithIfMatch(admin, "/api/kb/clauses/" + aId + "/split", splitBody, 0);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        String newId = admin.json("$.newClause.clauseId");
        assertThat(newId).isNotBlank().isNotEqualTo(aId);
        assertThat((String) admin.json("$.clause.clauseNo")).isEqualTo("4.1");
        assertThat((String) admin.json("$.clause.textContent")).isEqualTo("应配置灭火器。");
        assertThat((String) admin.json("$.clause.textHash")).isEqualTo(TextHashing.sha256Hex("应配置灭火器。"));
        assertThat((Integer) admin.json("$.clause.version")).isEqualTo(1);
        assertThat((Integer) admin.json("$.clause.sortNo")).isEqualTo(1);
        assertThat((List<Object>) admin.json("$.clause.anchors")).hasSize(1);
        assertThat((String) admin.json("$.newClause.clauseNo")).isEqualTo("4.1a");
        assertThat((String) admin.json("$.newClause.clausePath")).isEqualTo("4.1a");
        assertThat((String) admin.json("$.newClause.title")).isEqualTo("检查要求");
        assertThat((String) admin.json("$.newClause.textContent")).isEqualTo("必须定期检查。");
        assertThat((String) admin.json("$.newClause.textHash")).isEqualTo(TextHashing.sha256Hex("必须定期检查。"));
        assertThat((String) admin.json("$.newClause.mandatory")).isEqualTo("MANDATORY");
        assertThat((List<String>) admin.json("$.newClause.domainTags")).containsExactly("消防与应急");
        assertThat((String) admin.json("$.newClause.industryCode")).isEqualTo("WIND_POWER");
        assertThat((String) admin.json("$.newClause.status")).isEqualTo("DRAFT");
        assertThat((List<Object>) admin.json("$.newClause.anchors")).isEmpty();
        assertThat((Integer) admin.json("$.newClause.sortNo")).isEqualTo(2);
        assertThat((Integer) admin.json("$.newClause.version")).isEqualTo(0);

        // 顺序：4.1, 4.1a, 4.2, 4.3（原 4.2 顺延为 sortNo 3）
        admin.get("/api/kb/versions/" + vid + "/clauses");
        assertThat((Integer) admin.json("$.total")).isEqualTo(4);
        assertThat((List<String>) admin.json("$.items[*].clauseNo")).containsExactly("4.1", "4.1a", "4.2", "4.3");
        assertThat((List<String>) admin.json("$.items[*].clauseId")).containsExactly(aId, newId, bId, cId);
        assertThat((List<Integer>) admin.json("$.items[*].sortNo")).containsExactly(1, 2, 3, 4);

        assertThat(auditCount("KB_CLAUSE_SPLIT")).isEqualTo(1);
    }

    @Test
    void mergeClauseCombinesTextAnchorsTagsAndMandatory() throws Exception {
        TestApi admin = admin();
        String vid = draftVersion(admin, "CL-004");
        String aId = KbItSupport.addClause(admin, vid, clauseWithAnchors("4.1", "第一条", "第一款。", "RECOMMENDED",
                List.of("消防", "应急"), List.of(anchor(1, 0, 4))));
        String bId = KbItSupport.addClause(admin, vid, clauseWithAnchors("4.2", "第二条", "第二款。", "MANDATORY",
                List.of("应急", "设备"), List.of(anchor(1, 4, 8))));
        String cId = KbItSupport.addClause(admin, vid, KbItSupport.clauseBody("4.3", "第三条", "第三款。", null, null));

        // 不相邻 / 自身 / 不存在 → KB-1004 fieldError nextClauseId
        Map<String, Object> nonAdjacent = new LinkedHashMap<>();
        nonAdjacent.put("nextClauseId", cId);
        KbItSupport.postWithIfMatch(admin, "/api/kb/clauses/" + aId + "/merge", nonAdjacent, 0);
        assertProblem(admin, 400, "SAE-KB-1004");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("nextClauseId");
        assertThat((String) admin.json("$.detail")).isEqualTo("只能合并相邻的下一条条款");

        nonAdjacent.put("nextClauseId", aId);
        KbItSupport.postWithIfMatch(admin, "/api/kb/clauses/" + aId + "/merge", nonAdjacent, 0);
        assertProblem(admin, 400, "SAE-KB-1004");

        // 反向合并（b 合并到已在前面的 a）→ 不相邻
        Map<String, Object> backward = new LinkedHashMap<>();
        backward.put("nextClauseId", aId);
        KbItSupport.postWithIfMatch(admin, "/api/kb/clauses/" + bId + "/merge", backward, 0);
        assertProblem(admin, 400, "SAE-KB-1004");

        Map<String, Object> missing = new LinkedHashMap<>();
        missing.put("nextClauseId", "999999");
        KbItSupport.postWithIfMatch(admin, "/api/kb/clauses/" + aId + "/merge", missing, 0);
        assertProblem(admin, 400, "SAE-KB-1004");

        // 版本冲突 → 409 KB-2005
        Map<String, Object> mergeBody = new LinkedHashMap<>();
        mergeBody.put("nextClauseId", bId);
        KbItSupport.postWithIfMatch(admin, "/api/kb/clauses/" + aId + "/merge", mergeBody, 4);
        assertProblem(admin, 409, "SAE-KB-2005");
        assertThat((Integer) admin.json("$.currentVersion")).isEqualTo(0);

        // 正常合并：默认换行分隔
        KbItSupport.postWithIfMatch(admin, "/api/kb/clauses/" + aId + "/merge", mergeBody, 0);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.clauseId")).isEqualTo(aId);
        assertThat((String) admin.json("$.clauseNo")).isEqualTo("4.1");
        assertThat((String) admin.json("$.textContent")).isEqualTo("第一款。\n第二款。");
        assertThat((String) admin.json("$.textHash")).isEqualTo(TextHashing.sha256Hex("第一款。\n第二款。"));
        assertThat((String) admin.json("$.mandatory")).isEqualTo("MANDATORY");
        assertThat((List<String>) admin.json("$.domainTags")).containsExactly("消防", "应急", "设备");
        assertThat((List<Object>) admin.json("$.anchors")).hasSize(2);
        assertThat((Integer) admin.json("$.anchors[0].charStart")).isEqualTo(0);
        assertThat((Integer) admin.json("$.anchors[1].charStart")).isEqualTo(4);
        assertThat((Integer) admin.json("$.version")).isEqualTo(1);

        // b 已软删：列表只剩两条，4.3 顺延为 sortNo 2
        admin.get("/api/kb/versions/" + vid + "/clauses");
        assertThat((Integer) admin.json("$.total")).isEqualTo(2);
        assertThat((List<String>) admin.json("$.items[*].clauseId")).containsExactly(aId, cId);
        assertThat((List<String>) admin.json("$.items[*].clauseNo")).containsExactly("4.1", "4.3");
        assertThat((List<Integer>) admin.json("$.items[*].sortNo")).containsExactly(1, 2);

        // 再合并 c（当前唯一下一条）→ separator 为空串
        Map<String, Object> mergeC = new LinkedHashMap<>();
        mergeC.put("nextClauseId", cId);
        mergeC.put("separator", "");
        KbItSupport.postWithIfMatch(admin, "/api/kb/clauses/" + aId + "/merge", mergeC, 1);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.textContent")).isEqualTo("第一款。\n第二款。第三款。");
        assertThat((List<Object>) admin.json("$.anchors")).hasSize(2);

        Map<String, Object> everyClause = new LinkedHashMap<>();
        everyClause.put("nextClauseId", cId);
        KbItSupport.postWithIfMatch(admin, "/api/kb/clauses/" + aId + "/merge", everyClause, 2);
        assertProblem(admin, 400, "SAE-KB-1004");

        assertThat(auditCount("KB_CLAUSE_MERGED")).isEqualTo(2);
    }

    @Test
    void mergeWithCustomSeparatorAndMandatoryStrongerRules() throws Exception {
        TestApi admin = admin();
        String vid = draftVersion(admin, "CL-005");
        String aId = KbItSupport.addClause(admin, vid, KbItSupport.clauseBody("1.1", "A", "甲。", "UNSPECIFIED",
                List.of("a")));
        String bId = KbItSupport.addClause(admin, vid, KbItSupport.clauseBody("1.2", "B", "乙。", "RECOMMENDED",
                List.of("b")));
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("nextClauseId", bId);
        body.put("separator", "-");
        KbItSupport.postWithIfMatch(admin, "/api/kb/clauses/" + aId + "/merge", body, 0);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.textContent")).isEqualTo("甲。-乙。");
        // UNSPECIFIED 与 RECOMMENDED 取更强 → RECOMMENDED
        assertThat((String) admin.json("$.mandatory")).isEqualTo("RECOMMENDED");
        assertThat((List<String>) admin.json("$.domainTags")).containsExactly("a", "b");
    }

    @Test
    void deleteClauseRequiresIfMatchAndRenumbers() throws Exception {
        TestApi admin = admin();
        String vid = draftVersion(admin, "CL-006");
        String c1 = KbItSupport.addClause(admin, vid, KbItSupport.clauseBody("4.1", "一", "正文一。", null, null));
        String c2 = KbItSupport.addClause(admin, vid, KbItSupport.clauseBody("4.2", "二", "正文二。", null, null));
        String c3 = KbItSupport.addClause(admin, vid, KbItSupport.clauseBody("4.3", "三", "正文三。", null, null));

        admin.delete("/api/kb/clauses/" + c2, null);
        assertProblem(admin, 400, "SAE-SYS-1001");
        admin.delete("/api/kb/clauses/" + c2, 5);
        assertProblem(admin, 409, "SAE-KB-2005");
        assertThat((Integer) admin.json("$.currentVersion")).isEqualTo(0);

        admin.delete("/api/kb/clauses/" + c2, 0);
        assertThat(admin.response().getStatus()).isEqualTo(204);

        // 软删后列表重排 sortNo 1..2
        admin.get("/api/kb/versions/" + vid + "/clauses");
        assertThat((Integer) admin.json("$.total")).isEqualTo(2);
        assertThat((List<String>) admin.json("$.items[*].clauseId")).containsExactly(c1, c3);
        assertThat((List<Integer>) admin.json("$.items[*].sortNo")).containsExactly(1, 2);
        Long deleted = jdbcTemplate.queryForObject("SELECT count(*) FROM kb_clause WHERE id = ? AND deleted_at IS NOT NULL",
                Long.class, Long.parseLong(c2));
        assertThat(deleted).isEqualTo(1);

        // 已软删再删 → 404 KB-2001
        admin.delete("/api/kb/clauses/" + c2, 1);
        assertProblem(admin, 404, "SAE-KB-2001");

        // 同名条款号可在删除后重新使用
        String c2Again = KbItSupport.addClause(admin, vid, KbItSupport.clauseBody("4.2", "二（新）", "新正文。", null, null));
        admin.get("/api/kb/versions/" + vid + "/clauses");
        assertThat((Integer) admin.json("$.total")).isEqualTo(3);
        assertThat((List<String>) admin.json("$.items[*].clauseId")).containsExactly(c1, c3, c2Again);
        assertThat((List<Integer>) admin.json("$.items[*].sortNo")).containsExactly(1, 2, 3);

        assertThat(auditCount("KB_CLAUSE_DELETED")).isEqualTo(1);
    }

    @Test
    void applyTagsUpdatesUntaggedByDefaultAndAllWhenOverwrite() throws Exception {
        TestApi admin = admin();
        String vid = draftVersion(admin, "CL-007");
        String tagged = KbItSupport.addClause(admin, vid, KbItSupport.clauseBody("4.1", "一", "正文一。", null,
                List.of("既有标签")));
        String untagged1 = KbItSupport.addClause(admin, vid, KbItSupport.clauseBody("4.2", "二", "正文二。", null, null));
        String untagged2 = KbItSupport.addClause(admin, vid, KbItSupport.clauseBody("4.3", "三", "正文三。", null, null));

        // domainTags 必填非空、去重 trim、上限、单项长度
        admin.post("/api/kb/versions/" + vid + "/apply-tags", Map.of("domainTags", List.of()));
        assertProblem(admin, 400, "SAE-KB-1004");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("domainTags");
        List<String> tooMany = new ArrayList<>();
        for (int i = 0; i < 21; i++) {
            tooMany.add("标签" + i);
        }
        admin.post("/api/kb/versions/" + vid + "/apply-tags", Map.of("domainTags", tooMany));
        assertProblem(admin, 400, "SAE-KB-1004");
        admin.post("/api/kb/versions/" + vid + "/apply-tags", Map.of("domainTags", List.of("长".repeat(33))));
        assertProblem(admin, 400, "SAE-KB-1004");

        // overwrite=false（缺省）：只更新 domainTags 为空的 2 条
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("domainTags", List.of(" 消防与应急 ", "消防与应急", "设备设施"));
        body.put("industryCode", "FIRE");
        admin.post("/api/kb/versions/" + vid + "/apply-tags", body);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((Integer) admin.json("$.updated")).isEqualTo(2);

        admin.get("/api/kb/versions/" + vid + "/clauses");
        assertThat((String) admin.json("$.items[0].clauseId")).isEqualTo(tagged);
        assertThat((List<String>) admin.json("$.items[0].domainTags")).containsExactly("既有标签");
        assertThat((String) admin.json("$.items[0].industryCode")).isEqualTo("WIND_POWER");
        assertThat((Integer) admin.json("$.items[0].version")).isEqualTo(0);
        assertThat((String) admin.json("$.items[1].clauseId")).isEqualTo(untagged1);
        assertThat((List<String>) admin.json("$.items[1].domainTags")).containsExactly("消防与应急", "设备设施");
        assertThat((String) admin.json("$.items[1].industryCode")).isEqualTo("FIRE");
        assertThat((Integer) admin.json("$.items[1].version")).isEqualTo(1);
        assertThat((String) admin.json("$.items[2].clauseId")).isEqualTo(untagged2);
        assertThat((List<String>) admin.json("$.items[2].domainTags")).containsExactly("消防与应急", "设备设施");

        // overwrite=false 再跑：全部已有标签，命中 0 条
        Map<String, Object> again = new LinkedHashMap<>();
        again.put("domainTags", List.of("新标签"));
        admin.post("/api/kb/versions/" + vid + "/apply-tags", again);
        assertThat((Integer) admin.json("$.updated")).isEqualTo(0);

        // overwrite=true：全部命中
        Map<String, Object> overwrite = new LinkedHashMap<>();
        overwrite.put("domainTags", List.of("新标签"));
        overwrite.put("overwrite", true);
        admin.post("/api/kb/versions/" + vid + "/apply-tags", overwrite);
        assertThat((Integer) admin.json("$.updated")).isEqualTo(3);
        admin.get("/api/kb/versions/" + vid + "/clauses");
        assertThat((List<String>) admin.json("$.items[*].domainTags[0]")).containsOnly("新标签");
        assertThat((Integer) admin.json("$.items[0].version")).isEqualTo(1);
        assertThat((Integer) admin.json("$.items[1].version")).isEqualTo(2);

        admin.post("/api/kb/versions/999999/apply-tags", Map.of("domainTags", List.of("x")));
        assertProblem(admin, 404, "SAE-KB-2001");

        assertThat(auditCount("KB_CLAUSE_TAGS_APPLIED")).isEqualTo(3);
    }
}
