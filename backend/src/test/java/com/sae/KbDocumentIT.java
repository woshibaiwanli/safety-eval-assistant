package com.sae;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.support.IntegrationTestBase;
import com.sae.support.TestApi;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 知识库题录/版本管理集成测试：CRUD、字段校验 KB-1004、重复编号 KB-1002、If-Match 冲突 KB-2006、
 * CUSTOM 未官方核验标识、ASSESSOR 403/404、草稿版本对 ASSESSOR 不可见。
 */
class KbDocumentIT extends IntegrationTestBase {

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

    private long auditCount(String type) {
        Long count = jdbcTemplate.queryForObject("SELECT count(*) FROM audit_event WHERE event_type = ?", Long.class, type);
        return count == null ? 0 : count;
    }

    @Test
    void adminCreatesDocumentWithCustomFlagAndListsWithFilters() throws Exception {
        TestApi admin = admin();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", "陆上风电评估标准（测试）");
        body.put("standardNo", "TEST-WIND-001");
        body.put("issuingBody", "测试编制组");
        body.put("publishDate", "2026-01-01");
        body.put("effectiveDate", "2026-02-01");
        body.put("standardLevel", "GROUP");
        body.put("industryCode", "WIND_POWER");
        body.put("scope", "适用于陆上风电安全评估");
        body.put("sourceUrl", "https://example.com/std");
        body.put("sourceType", "CUSTOM");

        admin.post("/api/kb/documents", body);
        assertThat(admin.response().getStatus()).isEqualTo(201);
        String docId = admin.json("$.documentId");
        assertThat(docId).isNotBlank();
        assertThat((String) admin.json("$.name")).isEqualTo("陆上风电评估标准（测试）");
        assertThat((String) admin.json("$.standardNo")).isEqualTo("TEST-WIND-001");
        assertThat((String) admin.json("$.issuingBody")).isEqualTo("测试编制组");
        assertThat((String) admin.json("$.publishDate")).isEqualTo("2026-01-01");
        assertThat((String) admin.json("$.effectiveDate")).isEqualTo("2026-02-01");
        assertThat((String) admin.json("$.standardLevel")).isEqualTo("GROUP");
        assertThat((String) admin.json("$.industryCode")).isEqualTo("WIND_POWER");
        assertThat((String) admin.json("$.sourceType")).isEqualTo("CUSTOM");
        assertThat((Boolean) admin.json("$.isCustomUnverified")).isTrue();
        assertThat((String) admin.json("$.lifecycleState")).isEqualTo("DRAFT");
        assertThat((String) admin.json("$.effectStatus")).isEqualTo("NOT_EFFECTIVE");
        assertThat((Object) admin.json("$.currentVersion")).isNull();
        assertThat((Integer) admin.json("$.versionCount")).isEqualTo(0);
        assertThat((Integer) admin.json("$.version")).isEqualTo(0);
        assertThat((Object) admin.json("$.supersededByDocumentId")).isNull();
        assertThat((String) admin.json("$.createdAt")).contains("+08:00");
        assertThat((String) admin.json("$.updatedAt")).contains("+08:00");
        // JSON 字段名固定为 isCustomUnverified（不被 Jackson 改成 customUnverified）
        assertThat(admin.body()).contains("\"isCustomUnverified\":true");

        // 官方来源：不带未官方核验标识
        Map<String, Object> official = KbItSupport.documentBody("官方标准（测试）", "TEST-OFF-002", "OFFICIAL");
        official.put("standardLevel", null);
        official.put("issuingBody", null);
        admin.post("/api/kb/documents", official);
        assertThat(admin.response().getStatus()).isEqualTo(201);
        assertThat((String) admin.json("$.sourceType")).isEqualTo("OFFICIAL");
        assertThat((Boolean) admin.json("$.isCustomUnverified")).isFalse();
        assertThat((String) admin.json("$.standardLevel")).isEqualTo("DEMO");

        // 详情：versions 为空数组
        admin.get("/api/kb/documents/" + docId);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.document.documentId")).isEqualTo(docId);
        assertThat((List<Object>) admin.json("$.versions")).isEmpty();

        // 列表与筛选
        admin.get("/api/kb/documents");
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((Integer) admin.json("$.total")).isEqualTo(2);
        assertThat((Integer) admin.json("$.page")).isEqualTo(1);
        assertThat((Integer) admin.json("$.pageSize")).isEqualTo(20);
        admin.get("/api/kb/documents?keyword=风电");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        assertThat((String) admin.json("$.items[0].standardNo")).isEqualTo("TEST-WIND-001");
        admin.get("/api/kb/documents?keyword=不存在的关键字");
        assertThat((Integer) admin.json("$.total")).isEqualTo(0);
        assertThat((List<Object>) admin.json("$.items")).isEmpty();
        admin.get("/api/kb/documents?sourceType=CUSTOM");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        admin.get("/api/kb/documents?sourceType=OFFICIAL");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        admin.get("/api/kb/documents?effectStatus=NOT_EFFECTIVE");
        assertThat((Integer) admin.json("$.total")).isEqualTo(2);
        admin.get("/api/kb/documents?effectStatus=EFFECTIVE");
        assertThat((Integer) admin.json("$.total")).isEqualTo(0);
        admin.get("/api/kb/documents?sourceType=BAD");
        assertProblem(admin, 400, "SAE-KB-1004");
        admin.get("/api/kb/documents?pageSize=51");
        assertProblem(admin, 400, "SAE-SYS-1001");

        assertThat(auditCount("KB_DOCUMENT_CREATED")).isEqualTo(2);
    }

    @Test
    void createDocumentFieldValidationReturnsKb1004WithFieldErrors() throws Exception {
        TestApi admin = admin();

        admin.post("/api/kb/documents", Map.of());
        assertProblem(admin, 400, "SAE-KB-1004");
        List<String> fields = admin.json("$.fieldErrors[*].field");
        assertThat(fields).contains("name", "standardNo", "sourceType");

        Map<String, Object> bad = KbItSupport.documentBody("名".repeat(300), "编号".repeat(40), "UNKNOWN");
        bad.put("publishDate", "2026/01/01");
        bad.put("effectiveDate", "not-a-date");
        bad.put("issuingBody", "机".repeat(129));
        admin.post("/api/kb/documents", bad);
        assertProblem(admin, 400, "SAE-KB-1004");
        List<String> badFields = admin.json("$.fieldErrors[*].field");
        assertThat(badFields).contains("name", "standardNo", "sourceType", "publishDate", "effectiveDate",
                "issuingBody");

        Long rows = jdbcTemplate.queryForObject("SELECT count(*) FROM standard_document", Long.class);
        assertThat(rows).isZero();
    }

    @Test
    void duplicateStandardNoReturns400Kb1002OnCreateAndUpdate() throws Exception {
        TestApi admin = admin();
        KbItSupport.createDocument(admin, "标准一", "DUP-001", "CUSTOM");
        String doc2 = KbItSupport.createDocument(admin, "标准二", "DUP-002", "OFFICIAL");

        admin.post("/api/kb/documents", KbItSupport.documentBody("标准三", "DUP-001", "CUSTOM"));
        assertProblem(admin, 400, "SAE-KB-1002");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("standardNo");

        // 修改题录把编号改成已存在的编号 → 同样 KB-1002
        Map<String, Object> update = new LinkedHashMap<>();
        update.put("standardNo", "DUP-001");
        admin.patch("/api/kb/documents/" + doc2, update, 0);
        assertProblem(admin, 400, "SAE-KB-1002");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("standardNo");

        // 改成自己的编号不算重复
        update.put("standardNo", "DUP-002");
        update.put("name", "标准二（改）");
        admin.patch("/api/kb/documents/" + doc2, update, 0);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.name")).isEqualTo("标准二（改）");
        assertThat((Integer) admin.json("$.version")).isEqualTo(1);
    }

    @Test
    void updateDocumentRequiresIfMatchAndReportsCurrentVersionOnConflict() throws Exception {
        TestApi admin = admin();
        String docId = KbItSupport.createDocument(admin, "原名称", "UPD-001", "CUSTOM");

        Map<String, Object> update = new LinkedHashMap<>();
        update.put("name", "新名称");
        update.put("effectiveDate", "2026-03-01");

        // 缺 If-Match → 400 SYS-1001
        admin.patch("/api/kb/documents/" + docId, update, null);
        assertProblem(admin, 400, "SAE-SYS-1001");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("If-Match");

        // 版本不匹配 → 409 KB-2006 + currentVersion
        admin.patch("/api/kb/documents/" + docId, update, 5);
        assertProblem(admin, 409, "SAE-KB-2006");
        assertThat((Integer) admin.json("$.currentVersion")).isEqualTo(0);

        // 正确版本：null 字段不改，传值即改
        admin.patch("/api/kb/documents/" + docId, update, 0);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.name")).isEqualTo("新名称");
        assertThat((String) admin.json("$.effectiveDate")).isEqualTo("2026-03-01");
        assertThat((String) admin.json("$.standardNo")).isEqualTo("UPD-001");
        assertThat((String) admin.json("$.issuingBody")).isEqualTo("测试编制组");
        assertThat((String) admin.json("$.publishDate")).isEqualTo("2026-01-01");
        assertThat((Integer) admin.json("$.version")).isEqualTo(1);

        // 旧版本再提交 → 409，currentVersion=1
        admin.patch("/api/kb/documents/" + docId, update, 0);
        assertProblem(admin, 409, "SAE-KB-2006");
        assertThat((Integer) admin.json("$.currentVersion")).isEqualTo(1);

        // 校验失败同样 KB-1004
        Map<String, Object> invalid = new LinkedHashMap<>();
        invalid.put("name", "  ");
        admin.patch("/api/kb/documents/" + docId, invalid, 1);
        assertProblem(admin, 400, "SAE-KB-1004");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("name");

        assertThat(auditCount("KB_DOCUMENT_UPDATED")).isEqualTo(1);
        assertThat(auditCount("KB_DOCUMENT_CREATED")).isEqualTo(1);

        admin.patch("/api/kb/documents/999999", update, 0);
        assertProblem(admin, 404, "SAE-KB-2001");
    }

    @Test
    void versionLifecycleDraftInfoAndValidation() throws Exception {
        TestApi admin = admin();
        TestApi assessor = assessor();
        String docId = KbItSupport.createDocument(admin, "版本测试标准", "VER-001", "CUSTOM");

        Map<String, Object> missingLabel = new LinkedHashMap<>();
        admin.post("/api/kb/documents/" + docId + "/versions", missingLabel);
        assertProblem(admin, 400, "SAE-KB-1004");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("versionLabel");

        Map<String, Object> badDate = new LinkedHashMap<>();
        badDate.put("versionLabel", "V0.9");
        badDate.put("effectiveDate", "2026-13-40");
        admin.post("/api/kb/documents/" + docId + "/versions", badDate);
        assertProblem(admin, 400, "SAE-KB-1004");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("effectiveDate");

        // 新建 V1.0：继承题录实施日期与未核验标识
        Map<String, Object> create = new LinkedHashMap<>();
        create.put("versionLabel", "V1.0");
        admin.post("/api/kb/documents/" + docId + "/versions", create);
        assertThat(admin.response().getStatus()).isEqualTo(201);
        String vid = admin.json("$.versionId");
        assertThat((String) admin.json("$.documentId")).isEqualTo(docId);
        assertThat((String) admin.json("$.versionLabel")).isEqualTo("V1.0");
        assertThat((Integer) admin.json("$.versionNo")).isEqualTo(1);
        assertThat((String) admin.json("$.effectStatus")).isEqualTo("DRAFT");
        assertThat((Boolean) admin.json("$.isCurrent")).isFalse();
        assertThat((Boolean) admin.json("$.isCustomUnverified")).isTrue();
        assertThat((String) admin.json("$.effectiveDate")).isEqualTo("2026-02-01");
        assertThat((String) admin.json("$.reviewerName")).isEqualTo("");
        assertThat((String) admin.json("$.parseState")).isEqualTo("NOT_PARSED");
        assertThat((Integer) admin.json("$.clauseCount")).isEqualTo(0);
        assertThat((Object) admin.json("$.publishedAt")).isNull();
        assertThat((Object) admin.json("$.basedOnVersionId")).isNull();
        assertThat((Integer) admin.json("$.version")).isEqualTo(0);
        assertThat(admin.body()).contains("\"isCurrent\":false");

        // 同题录已有草稿 → 409 KB-2003
        Map<String, Object> second = new LinkedHashMap<>();
        second.put("versionLabel", "V2.0");
        admin.post("/api/kb/documents/" + docId + "/versions", second);
        assertProblem(admin, 409, "SAE-KB-2003");
        assertThat((String) admin.json("$.detail")).contains("已有待发布的草稿版本");

        // 修改版本信息：缺 If-Match → 400；版本错 → 409 KB-2006
        Map<String, Object> info = new LinkedHashMap<>();
        info.put("reviewerName", "张三");
        info.put("reviewerDate", "2026-01-15");
        info.put("note", "首次发布备注");
        admin.patch("/api/kb/versions/" + vid, info, null);
        assertProblem(admin, 400, "SAE-SYS-1001");
        admin.patch("/api/kb/versions/" + vid, info, 3);
        assertProblem(admin, 409, "SAE-KB-2006");
        assertThat((Integer) admin.json("$.currentVersion")).isEqualTo(0);

        admin.patch("/api/kb/versions/" + vid, info, 0);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.reviewerName")).isEqualTo("张三");
        assertThat((String) admin.json("$.reviewerDate")).isEqualTo("2026-01-15");
        assertThat((String) admin.json("$.publishedNote")).isEqualTo("首次发布备注");
        assertThat((String) admin.json("$.effectiveDate")).isEqualTo("2026-02-01");
        assertThat((Integer) admin.json("$.version")).isEqualTo(1);

        // 校验失败：核对人超长
        Map<String, Object> tooLong = new LinkedHashMap<>();
        tooLong.put("reviewerName", "名".repeat(65));
        admin.patch("/api/kb/versions/" + vid, tooLong, 1);
        assertProblem(admin, 400, "SAE-KB-1004");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("reviewerName");

        // 详情里 versions 按 versionNo 倒序
        admin.get("/api/kb/documents/" + docId);
        assertThat((Integer) admin.json("$.document.versionCount")).isEqualTo(1);
        assertThat((List<Object>) admin.json("$.versions")).hasSize(1);
        assertThat((String) admin.json("$.versions[0].versionId")).isEqualTo(vid);
        assertThat((Integer) admin.json("$.versions[0].clauseCount")).isEqualTo(0);

        // 草稿版本/题录对 ASSESSOR 不可见（404 KB-2001）
        assessor.get("/api/kb/versions/" + vid);
        assertProblem(assessor, 404, "SAE-KB-2001");
        assessor.get("/api/kb/versions/" + vid + "/clauses");
        assertProblem(assessor, 404, "SAE-KB-2001");
        assessor.get("/api/kb/documents");
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((Integer) assessor.json("$.total")).isEqualTo(0);
        assessor.get("/api/kb/documents/" + docId);
        assertProblem(assessor, 404, "SAE-KB-2001");

        admin.get("/api/kb/versions/999999");
        assertProblem(admin, 404, "SAE-KB-2001");
        admin.get("/api/kb/documents/999999");
        assertProblem(admin, 404, "SAE-KB-2001");
    }

    @Test
    void assessorGets403OnAllAdminWriteEndpoints() throws Exception {
        TestApi admin = admin();
        TestApi assessor = assessor();
        String docId = KbItSupport.createDocument(admin, "权限测试标准", "PERM-001", "CUSTOM");
        Map<String, Object> versionBody = new LinkedHashMap<>();
        versionBody.put("versionLabel", "V1.0");
        admin.post("/api/kb/documents/" + docId + "/versions", versionBody);
        String vid = admin.json("$.versionId");

        assessor.post("/api/kb/documents", KbItSupport.documentBody("x", "PERM-X", "CUSTOM"));
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assessor.patch("/api/kb/documents/" + docId, Map.of("name", "x"), 0);
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assessor.post("/api/kb/documents/" + docId + "/versions", Map.of("versionLabel", "V2.0"));
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assessor.patch("/api/kb/versions/" + vid, Map.of("reviewerName", "x"), 0);
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assessor.post("/api/kb/versions/" + vid + "/parse", Map.of("fileId", "1"));
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assessor.post("/api/kb/versions/" + vid + "/clauses", KbItSupport.clauseBody("4.1", "t", "正文", null, null));
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assessor.post("/api/kb/versions/" + vid + "/apply-tags", Map.of("domainTags", List.of("x")));
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assessor.post("/api/kb/versions/" + vid + "/publish-check", null);
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assessor.post("/api/kb/versions/" + vid + "/publish", Map.of("checkToken", "x"));
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assessor.post("/api/kb/versions/" + vid + "/deactivate-preview", Map.of("action", "DEPRECATE"));
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assessor.post("/api/kb/versions/" + vid + "/deactivate", Map.of("confirmToken", "x", "reason", "x"));
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assessor.post("/api/kb/versions/" + vid + "/reindex", null);
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assessor.patch("/api/kb/clauses/1", Map.of("title", "x"), 0);
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assessor.delete("/api/kb/clauses/1", 0);
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        KbItSupport.postWithIfMatch(assessor, "/api/kb/clauses/1/split", Map.of("splitAt", 1, "newClauseNo", "x"), 0);
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        KbItSupport.postWithIfMatch(assessor, "/api/kb/clauses/1/merge", Map.of("nextClauseId", "2"), 0);
        assertProblem(assessor, 403, "SAE-AUTH-3003");

        // 未登录 → 401
        TestApi anonymous = newApi();
        anonymous.get("/api/kb/documents");
        assertProblem(anonymous, 401, "SAE-AUTH-3001");
    }
}
