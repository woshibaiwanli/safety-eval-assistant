package com.sae;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.support.IntegrationTestBase;
import com.sae.support.TestApi;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** 项目与企业档案：CRUD、If-Match 乐观锁、404、字段校验、分页上限、审计留痕。 */
class ProjectIT extends IntegrationTestBase {

    private long auditCount(String type) {
        Long count = jdbcTemplate.queryForObject("SELECT count(*) FROM audit_event WHERE event_type = ?", Long.class, type);
        return count == null ? 0 : count;
    }

    private Map<String, Object> newProjectBody(String name, String code) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", name);
        body.put("code", code);
        body.put("industry", "陆上风电");
        body.put("scopeNote", "全场站年度评估");
        body.put("startDate", "2026-01-01");
        body.put("endDate", "2026-12-31");
        return body;
    }

    private String createProject(TestApi api, String name, String code) throws Exception {
        api.post("/api/projects", newProjectBody(name, code));
        assertThat(api.response().getStatus()).isEqualTo(201);
        return api.json("$.id");
    }

    private Map<String, Object> fullProfileBody() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("companyName", "示范陆上风电场（合成）");
        body.put("industry", "陆上风电");
        body.put("businessTypes", List.of("风力发电", "升压站运维"));
        body.put("scaleNote", "装机 50MW，2 座升压站");
        body.put("posts", List.of("场长", "安全员", "运维班组"));
        body.put("equipments", List.of("风力发电机组", "灭火器", "安全带"));
        body.put("systemElements", List.of("消防安全管理制度", "高处作业管理规定"));
        body.put("remark", "合成演示档案");
        return body;
    }

    @Test
    void anyLoggedInUserCanCreateListAndGetProject() throws Exception {
        TestApi assessor = newApi();
        assessor.login(ASSESSOR_USERNAME, ASSESSOR_PASSWORD);

        assessor.post("/api/projects", newProjectBody("示范陆上风电场 2026 年度评估", "wf-2026-01"));
        assertThat(assessor.response().getStatus()).isEqualTo(201);
        assertThat((String) assessor.json("$.code")).isEqualTo("WF-2026-01");
        assertThat((String) assessor.json("$.name")).isEqualTo("示范陆上风电场 2026 年度评估");
        assertThat((String) assessor.json("$.industry")).isEqualTo("陆上风电");
        assertThat((String) assessor.json("$.startDate")).isEqualTo("2026-01-01");
        assertThat((String) assessor.json("$.endDate")).isEqualTo("2026-12-31");
        assertThat((Integer) assessor.json("$.version")).isEqualTo(0);
        assertThat((String) assessor.json("$.enterpriseProfileId")).isNotBlank();
        assertThat((String) assessor.json("$.createdAt")).contains("+08:00");
        String id = assessor.json("$.id");

        assessor.get("/api/projects/" + id);
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((String) assessor.json("$.id")).isEqualTo(id);

        assessor.get("/api/projects");
        assertThat((Integer) assessor.json("$.total")).isEqualTo(1);
        assertThat((Integer) assessor.json("$.page")).isEqualTo(1);
        assertThat((Integer) assessor.json("$.pageSize")).isEqualTo(20);
        assertThat((Integer) assessor.json("$.totalPages")).isEqualTo(1);
        assertThat((String) assessor.json("$.items[0].id")).isEqualTo(id);

        assessor.get("/api/projects?keyword=风电场");
        assertThat((Integer) assessor.json("$.total")).isEqualTo(1);
        assessor.get("/api/projects?keyword=不存在的关键字");
        assertThat((Integer) assessor.json("$.total")).isEqualTo(0);
        assertThat((List<Object>) assessor.json("$.items")).isEmpty();
        assessor.get("/api/projects?industry=陆上风电");
        assertThat((Integer) assessor.json("$.total")).isEqualTo(1);
        assessor.get("/api/projects?industry=光伏电站");
        assertThat((Integer) assessor.json("$.total")).isEqualTo(0);

        // 新建时同时生成一份空档案
        assessor.get("/api/projects/" + id + "/enterprise-profile");
        assertThat(assessor.response().getStatus()).isEqualTo(200);
        assertThat((Integer) assessor.json("$.version")).isEqualTo(0);
        assertThat((List<String>) assessor.json("$.missingFields")).hasSize(6);

        assertThat(auditCount("PROJECT_CREATED")).isEqualTo(1);
    }

    @Test
    void duplicateProjectCodeReturns409AndRollsBackProfileInsert() throws Exception {
        TestApi admin = newApi();
        admin.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        createProject(admin, "示范项目", "WF-2026-01");

        admin.post("/api/projects", newProjectBody("另一个项目", "wf-2026-01"));
        assertProblem(admin, 409, "SAE-PROJ-2003");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("code");
        assertThat((String) admin.json("$.fieldErrors[0].reason")).isEqualTo("DUPLICATE");

        // 冲突时不能留下孤儿档案
        Long profiles = jdbcTemplate.queryForObject("SELECT count(*) FROM enterprise_profile", Long.class);
        assertThat(profiles).isEqualTo(1);
        Long projects = jdbcTemplate.queryForObject("SELECT count(*) FROM project", Long.class);
        assertThat(projects).isEqualTo(1);
        assertThat(auditCount("PROJECT_CREATED")).isEqualTo(1);
    }

    @Test
    void invalidProjectFieldsReturn400WithFieldErrors() throws Exception {
        TestApi admin = newApi();
        admin.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("name", " ");
        body.put("code", "bad code!");
        body.put("industry", "");
        admin.post("/api/projects", body);
        assertProblem(admin, 400, "SAE-PROJ-1001");
        assertThat((List<String>) admin.json("$.fieldErrors[*].field")).contains("code", "industry", "name");
    }

    @Test
    void dateRangeMustBeOrdered() throws Exception {
        TestApi admin = newApi();
        admin.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        Map<String, Object> body = newProjectBody("日期错乱", "WF-DATE-1");
        body.put("startDate", "2026-12-31");
        body.put("endDate", "2026-01-01");
        admin.post("/api/projects", body);
        assertProblem(admin, 400, "SAE-PROJ-1001");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("endDate");
        Long projects = jdbcTemplate.queryForObject("SELECT count(*) FROM project", Long.class);
        assertThat(projects).isZero();
    }

    @Test
    void updateProjectRequiresIfMatchAndReportsCurrentVersionOnConflict() throws Exception {
        TestApi admin = newApi();
        admin.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        String id = createProject(admin, "示范项目", "WF-2026-02");

        Map<String, Object> update = new LinkedHashMap<>();
        update.put("name", "示范项目（改）");
        update.put("industry", "陆上风电");
        update.put("scopeNote", "");
        update.put("startDate", null);
        update.put("endDate", "2026-06-30");

        // 缺 If-Match → 400 SYS-1001
        admin.patch("/api/projects/" + id, update, null);
        assertProblem(admin, 400, "SAE-SYS-1001");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("If-Match");

        // 版本不匹配 → 409 PROJ-2002 + currentVersion
        admin.patch("/api/projects/" + id, update, 5);
        assertProblem(admin, 409, "SAE-PROJ-2002");
        assertThat((Integer) admin.json("$.currentVersion")).isEqualTo(0);

        // 正确版本 → 200，version+1，日期可清空
        admin.patch("/api/projects/" + id, update, 0);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.name")).isEqualTo("示范项目（改）");
        assertThat((String) admin.json("$.scopeNote")).isEqualTo("");
        assertThat((String) admin.json("$.startDate")).isNull();
        assertThat((String) admin.json("$.endDate")).isEqualTo("2026-06-30");
        assertThat((Integer) admin.json("$.version")).isEqualTo(1);

        // 旧版本再次提交 → 409，currentVersion=1
        admin.patch("/api/projects/" + id, update, 0);
        assertProblem(admin, 409, "SAE-PROJ-2002");
        assertThat((Integer) admin.json("$.currentVersion")).isEqualTo(1);

        admin.get("/api/projects/" + id);
        assertThat((Integer) admin.json("$.version")).isEqualTo(1);
        assertThat(auditCount("PROJECT_UPDATED")).isEqualTo(1);
    }

    @Test
    void enterpriseProfileSaveFlowWithOptimisticLock() throws Exception {
        TestApi admin = newApi();
        admin.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        String id = createProject(admin, "示范项目", "WF-2026-03");

        admin.get("/api/projects/" + id + "/enterprise-profile");
        assertThat((List<String>) admin.json("$.missingFields")).containsExactly(
                "企业/场站名称", "行业", "业态", "岗位配置", "设备特征", "制度摘要");

        // 缺 If-Match → 400
        admin.put("/api/projects/" + id + "/enterprise-profile", fullProfileBody(), null);
        assertProblem(admin, 400, "SAE-SYS-1001");

        // 首次保存（version 0）→ 成功、要素齐全、version=1
        admin.put("/api/projects/" + id + "/enterprise-profile", fullProfileBody(), 0);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((Integer) admin.json("$.version")).isEqualTo(1);
        assertThat((List<String>) admin.json("$.missingFields")).isEmpty();
        assertThat((String) admin.json("$.companyName")).isEqualTo("示范陆上风电场（合成）");
        assertThat((List<String>) admin.json("$.posts")).containsExactly("场长", "安全员", "运维班组");

        // 项目上的 enterpriseProfileVersion 同步为 1
        admin.get("/api/projects/" + id);
        assertThat((Integer) admin.json("$.enterpriseProfileVersion")).isEqualTo(1);
        assertThat((Integer) admin.json("$.version")).isEqualTo(0); // 档案版本变化不改变项目自身乐观锁

        // 旧版本再提交 → 409 + currentVersion=1
        admin.put("/api/projects/" + id + "/enterprise-profile", fullProfileBody(), 0);
        assertProblem(admin, 409, "SAE-PROJ-2002");
        assertThat((Integer) admin.json("$.currentVersion")).isEqualTo(1);

        // 清空业态后重新计算缺失项
        Map<String, Object> partial = fullProfileBody();
        partial.put("businessTypes", List.of());
        admin.put("/api/projects/" + id + "/enterprise-profile", partial, 1);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((Integer) admin.json("$.version")).isEqualTo(2);
        assertThat((List<String>) admin.json("$.missingFields")).containsExactly("业态");

        assertThat(auditCount("PROFILE_UPDATED")).isEqualTo(2);
    }

    @Test
    void profileSaveValidatesFieldsAndTrimsListItems() throws Exception {
        TestApi admin = newApi();
        admin.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        String id = createProject(admin, "示范项目", "WF-2026-04");

        Map<String, Object> invalid = fullProfileBody();
        invalid.put("companyName", " ");
        invalid.put("posts", null);
        admin.put("/api/projects/" + id + "/enterprise-profile", invalid, 0);
        assertProblem(admin, 400, "SAE-PROJ-1001");
        assertThat((List<String>) admin.json("$.fieldErrors[*].field")).contains("companyName", "posts");

        Map<String, Object> messy = fullProfileBody();
        messy.put("businessTypes", List.of("  风力发电  ", "", "  ", "风力发电", "升压站运维"));
        admin.put("/api/projects/" + id + "/enterprise-profile", messy, 0);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((List<String>) admin.json("$.businessTypes")).containsExactly("风力发电", "升压站运维");
    }

    @Test
    void unknownProjectAndProfileReturn404() throws Exception {
        TestApi admin = newApi();
        admin.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        admin.get("/api/projects/999999");
        assertProblem(admin, 404, "SAE-PROJ-2001");
        admin.get("/api/projects/999999/enterprise-profile");
        assertProblem(admin, 404, "SAE-PROJ-2001");
        Map<String, Object> update = new LinkedHashMap<>();
        update.put("name", "x");
        update.put("industry", "陆上风电");
        update.put("scopeNote", "");
        admin.patch("/api/projects/999999", update, 0);
        assertProblem(admin, 404, "SAE-PROJ-2001");
        admin.put("/api/projects/999999/enterprise-profile", fullProfileBody(), 0);
        assertProblem(admin, 404, "SAE-PROJ-2001");
    }

    @Test
    void pagingAndTypeValidation() throws Exception {
        TestApi admin = newApi();
        admin.login(ADMIN_USERNAME, ADMIN_PASSWORD);
        for (int i = 1; i <= 3; i++) {
            createProject(admin, "项目 " + i, "WF-PAGE-" + i);
        }
        admin.get("/api/projects?page=1&pageSize=2");
        assertThat((Integer) admin.json("$.total")).isEqualTo(3);
        assertThat((Integer) admin.json("$.totalPages")).isEqualTo(2);
        assertThat((List<Object>) admin.json("$.items")).hasSize(2);

        admin.get("/api/projects?pageSize=51");
        assertProblem(admin, 400, "SAE-SYS-1001");
        admin.get("/api/projects?page=0");
        assertProblem(admin, 400, "SAE-SYS-1001");
        admin.get("/api/projects?page=abc");
        assertProblem(admin, 400, "SAE-SYS-1002");
        admin.get("/api/projects/not-a-number");
        assertProblem(admin, 400, "SAE-SYS-1002");
    }

    @Test
    void creatingRequiresLogin() throws Exception {
        TestApi anonymous = newApi();
        anonymous.refreshCsrf();
        anonymous.post("/api/projects", newProjectBody("匿名项目", "WF-ANON-1"));
        assertProblem(anonymous, 401, "SAE-AUTH-3001");
        Long projects = jdbcTemplate.queryForObject("SELECT count(*) FROM project", Long.class);
        assertThat(projects).isZero();
    }
}
