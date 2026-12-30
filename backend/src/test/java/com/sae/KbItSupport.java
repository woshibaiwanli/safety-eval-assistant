package com.sae;

import com.sae.support.TestApi;
import jakarta.servlet.http.Cookie;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * kb 集成测试共用的小工具（不匹配 *Test / *IT 命名，不会被 Surefire 当测试类执行）。
 * 只做“建题录 → 建版本 → 加条款 → 发布”这类重复步骤的封装，断言仍写在各 IT 里。
 */
final class KbItSupport {

    private KbItSupport() {
    }

    /**
     * 带 If-Match 的 POST（拆分/合并）：TestApi.post 不支持 If-Match 头，这里手工带上 CSRF 双提交令牌后走
     * {@link TestApi#writeWithoutCsrf(MockHttpServletRequestBuilder, Object)}。
     */
    static TestApi postWithIfMatch(TestApi api, String url, Object body, Integer ifMatch) throws Exception {
        api.refreshCsrf();
        String token = api.json("$.token");
        MockHttpServletRequestBuilder builder = MockMvcRequestBuilders.post(url)
                .cookie(new Cookie("XSRF-TOKEN", token))
                .header("X-XSRF-TOKEN", token);
        if (ifMatch != null) {
            builder.header("If-Match", String.valueOf(ifMatch));
        }
        return api.writeWithoutCsrf(builder, body);
    }

    static Map<String, Object> documentBody(String name, String standardNo, String sourceType) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("standardNo", standardNo);
        body.put("issuingBody", "测试编制组");
        body.put("publishDate", "2026-01-01");
        body.put("effectiveDate", "2026-02-01");
        body.put("standardLevel", "GROUP");
        body.put("industryCode", "WIND_POWER");
        body.put("scope", "适用于测试");
        body.put("sourceUrl", "");
        body.put("sourceType", sourceType);
        return body;
    }

    static Map<String, Object> clauseBody(String clauseNo, String title, String textContent, String mandatory,
                                          List<String> tags) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("clauseNo", clauseNo);
        body.put("title", title);
        body.put("textContent", textContent);
        if (mandatory != null) {
            body.put("mandatory", mandatory);
        }
        if (tags != null) {
            body.put("domainTags", tags);
        }
        return body;
    }

    static String createDocument(TestApi admin, String name, String standardNo, String sourceType) throws Exception {
        admin.post("/api/kb/documents", documentBody(name, standardNo, sourceType));
        if (admin.response().getStatus() != 201) {
            throw new AssertionError("创建题录失败 status=" + admin.response().getStatus() + " body=" + admin.body());
        }
        return admin.json("$.documentId");
    }

    static String createVersion(TestApi admin, String docId, String label) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("versionLabel", label);
        admin.post("/api/kb/documents/" + docId + "/versions", body);
        if (admin.response().getStatus() != 201) {
            throw new AssertionError("创建版本失败 status=" + admin.response().getStatus() + " body=" + admin.body());
        }
        return admin.json("$.versionId");
    }

    static String addClause(TestApi admin, String vid, Map<String, Object> body) throws Exception {
        admin.post("/api/kb/versions/" + vid + "/clauses", body);
        if (admin.response().getStatus() != 201) {
            throw new AssertionError("新增条款失败 status=" + admin.response().getStatus() + " body=" + admin.body());
        }
        return admin.json("$.clauseId");
    }

    /** 修改版本信息（要求版本行当前 version 为 expectedVersion）。 */
    static void patchVersionInfo(TestApi admin, String vid, int expectedVersion, String reviewer,
                                 String reviewerDate, String effectiveDate) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("reviewerName", reviewer);
        body.put("reviewerDate", reviewerDate);
        body.put("effectiveDate", effectiveDate);
        admin.patch("/api/kb/versions/" + vid, body, expectedVersion);
        if (admin.response().getStatus() != 200) {
            throw new AssertionError("修改版本信息失败 status=" + admin.response().getStatus() + " body=" + admin.body());
        }
    }

    /** 批量打标签（overwrite 由调用方决定）。 */
    static int applyTags(TestApi admin, String vid, List<String> tags, boolean overwrite) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("domainTags", tags);
        body.put("overwrite", overwrite);
        admin.post("/api/kb/versions/" + vid + "/apply-tags", body);
        if (admin.response().getStatus() != 200) {
            throw new AssertionError("批量标签失败 status=" + admin.response().getStatus() + " body=" + admin.body());
        }
        return admin.json("$.updated");
    }

    /** 执行 publish-check 并要求通过，返回一次性 checkToken。 */
    static String passingPublishToken(TestApi admin, String vid) throws Exception {
        admin.post("/api/kb/versions/" + vid + "/publish-check", null);
        if (admin.response().getStatus() != 200) {
            throw new AssertionError("发布校验失败 status=" + admin.response().getStatus() + " body=" + admin.body());
        }
        if (!Boolean.TRUE.equals(admin.json("$.passed"))) {
            throw new AssertionError("发布校验未通过 body=" + admin.body());
        }
        return admin.json("$.checkToken");
    }

    /** 建一个只含一条合格条款的草稿版本（已打标签、已填核对信息），返回 versionId；版本行 version=1。 */
    static String createReadyDraftVersion(TestApi admin, String docId, String label) throws Exception {
        String vid = createVersion(admin, docId, label);
        addClause(admin, vid, clauseBody("4.1", "条款一", "应配置灭火器并定期检查。", "MANDATORY", null));
        // 条款建时无标签，批量标签命中后条款 version 由 0 → 1
        applyTags(admin, vid, List.of("消防与应急"), false);
        patchVersionInfo(admin, vid, 0, "张三", "2026-01-15", "2026-02-01");
        return vid;
    }

    /** 一步发布：建题录（CUSTOM）+ 草稿版本，返回已生效的 versionId。 */
    static String createPublishedVersion(TestApi admin, String name, String standardNo) throws Exception {
        String docId = createDocument(admin, name, standardNo, "CUSTOM");
        String vid = createReadyDraftVersion(admin, docId, "V1.0");
        String token = passingPublishToken(admin, vid);
        Map<String, Object> publishBody = new LinkedHashMap<>();
        publishBody.put("checkToken", token);
        publishBody.put("note", "测试发布");
        admin.post("/api/kb/versions/" + vid + "/publish", publishBody);
        if (admin.response().getStatus() != 200) {
            throw new AssertionError("发布失败 status=" + admin.response().getStatus() + " body=" + admin.body());
        }
        return vid;
    }
}
