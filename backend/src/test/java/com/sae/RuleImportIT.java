package com.sae;

import static org.assertj.core.api.Assertions.assertThat;

import com.jayway.jsonpath.JsonPath;
import com.sae.support.IntegrationTestBase;
import com.sae.support.TestApi;
import jakarta.servlet.http.Cookie;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Field;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.poi.ss.usermodel.Cell;
import org.apache.poi.ss.usermodel.CellStyle;
import org.apache.poi.ss.usermodel.Row;
import org.apache.poi.ss.usermodel.Sheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * 规则导入集成测试：xlsx 上传（POI 内存生成）→ 预览（CREATE / UPDATE_DRAFT / NEW_VERSION / UNCHANGED / 逐行错误）
 * → 提交落库 → 幂等复导 → 表头缺失/非 xlsx/损坏文件 → 模板下载可读可导入。
 *
 * <p>磁盘水位放宽到 0.999：上传目录在临时目录，避免本机剩余空间比例偏低时被文件模块拦截（与 FileIT 一致）。</p>
 */
@TestPropertySource(properties = {
        "sae.file.disk-watermark=0.999"
})
class RuleImportIT extends IntegrationTestBase {

    private static final String XLSX_MIME =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    private static final String[] HEADERS = {
            "规则编码", "规则名称", "等级", "计分单位", "计算方式", "规则原文", "问题类型", "单位分值",
            "区间下限", "区间上限", "阶梯分档", "单条上限", "可叠加", "生效起始", "生效截止", "来源说明"
    };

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

    private long ruleCount() {
        Long count = jdbcTemplate.queryForObject("SELECT count(*) FROM scoring_rule WHERE deleted_at IS NULL", Long.class);
        return count == null ? 0 : count;
    }

    private static double num(TestApi api, String path) {
        return ((Number) api.json(path)).doubleValue();
    }

    // ---------------- xlsx 构造与上传 ----------------

    private static Map<String, Object> row(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) {
            map.put((String) kv[i], kv[i + 1]);
        }
        return map;
    }

    private static Object[][] table(String[] headers, List<Map<String, Object>> rows) {
        Object[][] data = new Object[rows.size() + 1][headers.length];
        for (int c = 0; c < headers.length; c++) {
            data[0][c] = headers[c];
        }
        for (int r = 0; r < rows.size(); r++) {
            for (int c = 0; c < headers.length; c++) {
                data[r + 1][c] = rows.get(r).get(headers[c]);
            }
        }
        return data;
    }

    private static byte[] xlsx(Object[][] rows) throws IOException {
        try (XSSFWorkbook wb = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            Sheet sheet = wb.createSheet("规则导入");
            CellStyle dateStyle = wb.createCellStyle();
            dateStyle.setDataFormat(wb.getCreationHelper().createDataFormat().getFormat("yyyy-mm-dd"));
            for (int r = 0; r < rows.length; r++) {
                Row excelRow = sheet.createRow(r);
                for (int c = 0; c < rows[r].length; c++) {
                    Object value = rows[r][c];
                    if (value == null) {
                        continue;
                    }
                    Cell cell = excelRow.createCell(c);
                    if (value instanceof String s) {
                        cell.setCellValue(s);
                    } else if (value instanceof Number n) {
                        cell.setCellValue(n.doubleValue());
                    } else if (value instanceof LocalDate d) {
                        cell.setCellValue(d);
                        cell.setCellStyle(dateStyle);
                    } else {
                        cell.setCellValue(String.valueOf(value));
                    }
                }
            }
            wb.write(out);
            return out.toByteArray();
        }
    }

    private static byte[] pdfOnePage() throws IOException {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            document.addPage(new PDPage());
            document.save(out);
            return out.toByteArray();
        }
    }

    private String upload(TestApi admin, byte[] bytes, String filename) throws Exception {
        admin.multipart("/api/files?kind=RULE_IMPORT", filename, XLSX_MIME, bytes);
        assertThat(admin.response().getStatus()).as(admin.body()).isEqualTo(201);
        return admin.json("$.fileId");
    }

    private String uploadTable(TestApi admin, Object[][] data) throws Exception {
        return upload(admin, xlsx(data), "rules.xlsx");
    }

    private void callImport(TestApi admin, String fileId, Boolean commit) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("fileId", fileId);
        if (commit != null) {
            body.put("commit", commit);
        }
        admin.post("/api/rules/import", body);
    }

    // ---------------- 带 If-Match 的 POST（发布用；TestApi 无此方法，用其会话/CSRF 走 MockMvc） ----------------

    private record Resp(int status, String body) {
        <T> T json(String path) {
            return JsonPath.read(body, path);
        }
    }

    private Resp postWithIfMatch(TestApi api, String url, int ifMatch) throws Exception {
        Object tokenObj = field(api, "csrfToken");
        if (tokenObj == null) {
            api.refreshCsrf();
            tokenObj = field(api, "csrfToken");
        }
        String token = (String) tokenObj;
        MockMvc mvc = (MockMvc) field(api, "mvc");
        var builder = MockMvcRequestBuilders.post(url)
                .cookie(new Cookie("XSRF-TOKEN", token))
                .header("X-XSRF-TOKEN", token)
                .header("If-Match", String.valueOf(ifMatch));
        if (api.session() != null) {
            builder.session(api.session());
        }
        MockHttpServletResponse response = mvc.perform(builder).andReturn().getResponse();
        return new Resp(response.getStatus(), new String(response.getContentAsByteArray(), StandardCharsets.UTF_8));
    }

    private static Object field(TestApi api, String name) throws Exception {
        Field f = TestApi.class.getDeclaredField(name);
        f.setAccessible(true);
        return f.get(api);
    }

    // ---------------- 样例数据 ----------------

    private static List<Map<String, Object>> threeRules() {
        return List.of(
                row("规则编码", "R-IMP-001", "规则名称", "固定分规则", "等级", "一般", "计分单位", "每具",
                        "计算方式", "固定分", "规则原文", "每发现 1 具计 1 分。", "问题类型", "FIRE_EQUIPMENT",
                        "单位分值", 1, "单条上限", "2", "可叠加", "否", "生效起始", "2026-01-01",
                        "生效截止", "2026-12-31", "来源说明", "导入测试"),
                row("规则编码", "R-IMP-002", "规则名称", "区间分规则", "等级", "严重", "计分单位", "每处",
                        "计算方式", "区间分", "区间下限", "1", "区间上限", "2", "单条上限", "2", "可叠加", "否"),
                row("规则编码", "R-IMP-003", "规则名称", "阶梯分规则", "等级", "重大", "计分单位", "每次",
                        "计算方式", "阶梯分", "阶梯分档", "1-2:2;3-:4", "单条上限", "4", "可叠加", "是"));
    }

    private static Map<String, Object> upRow(String code, int unitPoints) {
        return row("规则编码", code, "规则名称", "可更新规则", "等级", "一般", "计分单位", "每具",
                "计算方式", "固定分", "规则原文", "每发现 1 具计 1 分。", "问题类型", "FIRE_EQUIPMENT",
                "单位分值", unitPoints, "单条上限", 2, "可叠加", "否", "生效起始", "2026-01-01",
                "生效截止", "2026-12-31", "来源说明", "导入测试");
    }

    // ---------------- 用例 ----------------

    @Test
    void previewCreatesThenCommitAndRepreviewIsIdempotent() throws Exception {
        TestApi admin = admin();
        String fileId = uploadTable(admin, table(HEADERS, threeRules()));

        // 预览：3 行全部 CREATE，未落库
        callImport(admin, fileId, false);
        assertThat(admin.response().getStatus()).as(admin.body()).isEqualTo(200);
        assertThat((Boolean) admin.json("$.commit")).isFalse();
        assertThat((Boolean) admin.json("$.canCommit")).isTrue();
        assertThat((Integer) admin.json("$.summary.totalRows")).isEqualTo(3);
        assertThat((Integer) admin.json("$.summary.create")).isEqualTo(3);
        assertThat((Integer) admin.json("$.summary.updateDraft")).isZero();
        assertThat((Integer) admin.json("$.summary.newVersion")).isZero();
        assertThat((Integer) admin.json("$.summary.unchanged")).isZero();
        assertThat((Integer) admin.json("$.summary.errors")).isZero();
        assertThat((List<Object>) admin.json("$.errors")).isEmpty();
        assertThat((List<Object>) admin.json("$.rules")).isEmpty();
        assertThat((List<Object>) admin.json("$.rows")).hasSize(3);
        assertThat((Integer) admin.json("$.rows[0].rowNo")).isEqualTo(2);
        assertThat((String) admin.json("$.rows[0].ruleCode")).isEqualTo("R-IMP-001");
        assertThat((String) admin.json("$.rows[0].action")).isEqualTo("CREATE");
        assertThat((Object) admin.json("$.rows[0].ruleId")).isNull();
        assertThat((Integer) admin.json("$.rows[0].ruleVersion")).isEqualTo(1);
        List<String> createFields = admin.json("$.rows[0].changes[*].field");
        assertThat(createFields).contains("unitPoints", "title");
        int unitPointsIdx = createFields.indexOf("unitPoints");
        assertThat(((Number) admin.json("$.rows[0].changes[" + unitPointsIdx + "].after")).doubleValue())
                .isEqualTo(1.0);
        assertThat((Object) admin.json("$.rows[0].changes[" + unitPointsIdx + "].before")).isNull();
        assertThat((List<Object>) admin.json("$.rows[0].messages")).isEmpty();
        assertThat((List<String>) admin.json("$.rows[2].changes[*].field")).contains("stepTiers");
        assertThat(ruleCount()).isZero();
        assertThat(auditCount("RULE_IMPORTED")).isZero();

        // 提交：落库 3 条 DRAFT v1
        callImport(admin, fileId, true);
        assertThat(admin.response().getStatus()).as(admin.body()).isEqualTo(200);
        assertThat((Boolean) admin.json("$.commit")).isTrue();
        assertThat((List<Object>) admin.json("$.rules")).hasSize(3);
        assertThat((String) admin.json("$.rules[0].action")).isEqualTo("CREATE");
        assertThat((String) admin.json("$.rules[0].ruleCode")).isEqualTo("R-IMP-001");
        assertThat((Integer) admin.json("$.rules[0].ruleVersion")).isEqualTo(1);
        String rule1Id = admin.json("$.rules[0].ruleId");
        assertThat(rule1Id).isNotBlank();
        assertThat((String) admin.json("$.rules[2].ruleCode")).isEqualTo("R-IMP-003");
        assertThat(ruleCount()).isEqualTo(3);
        Long drafts = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM scoring_rule WHERE state = 'DRAFT' AND is_current = false AND version = 0", Long.class);
        assertThat(drafts).isEqualTo(3);
        BigDecimal unitPoints = jdbcTemplate.queryForObject(
                "SELECT unit_points FROM scoring_rule WHERE rule_code = 'R-IMP-001'", BigDecimal.class);
        assertThat(unitPoints).isEqualByComparingTo("1");
        String tiers = jdbcTemplate.queryForObject(
                "SELECT step_tiers::text FROM scoring_rule WHERE rule_code = 'R-IMP-003'", String.class);
        assertThat(tiers).contains("\"from\": 3").contains("\"to\": null").contains("\"points\": 4");
        assertThat(auditCount("RULE_IMPORTED")).isEqualTo(1);

        // 落库后可按正常接口读取
        admin.get("/api/rules/" + rule1Id);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.state")).isEqualTo("DRAFT");
        assertThat(num(admin, "$.unitPoints")).isEqualTo(1.0);
        assertThat((String) admin.json("$.sourceNote")).isEqualTo("导入测试");

        // 同一文件再次预览 → 全部 UNCHANGED，canCommit=false
        callImport(admin, fileId, false);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((Boolean) admin.json("$.canCommit")).isFalse();
        assertThat((Integer) admin.json("$.summary.unchanged")).isEqualTo(3);
        assertThat((Integer) admin.json("$.summary.create")).isZero();
        assertThat((Integer) admin.json("$.summary.errors")).isZero();
        assertThat((List<String>) admin.json("$.rows[*].action")).containsExactly("UNCHANGED", "UNCHANGED", "UNCHANGED");
        assertThat((Integer) admin.json("$.rows[0].ruleVersion")).isEqualTo(1);
        assertThat((Object) admin.json("$.rows[0].ruleId")).isNull();
        assertThat((List<Object>) admin.json("$.rows[0].changes")).isEmpty();

        // 再次提交（幂等）→ 不写入任何行
        callImport(admin, fileId, true);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((List<Object>) admin.json("$.rules")).isEmpty();
        assertThat(ruleCount()).isEqualTo(3);
        assertThat(auditCount("RULE_IMPORTED")).isEqualTo(2);
    }

    @Test
    void rowErrorsAreReportedAndCommitRejectsWholeBatch() throws Exception {
        TestApi admin = admin();
        List<Map<String, Object>> rows = List.of(
                upRow("R-ERR-001", 1),
                row("规则编码", "R-ERR-002", "规则名称", "坏规则", "等级", "未知等级", "计分单位", "每具",
                        "计算方式", "固定分", "单位分值", "abc"),
                row("规则编码", "R-ERR-001", "规则名称", "重复编码", "等级", "一般", "计分单位", "每具",
                        "计算方式", "固定分", "单位分值", 2));
        String fileId = uploadTable(admin, table(HEADERS, rows));

        callImport(admin, fileId, false);
        assertThat(admin.response().getStatus()).as(admin.body()).isEqualTo(200);
        assertThat((Boolean) admin.json("$.canCommit")).isFalse();
        assertThat((Integer) admin.json("$.summary.totalRows")).isEqualTo(3);
        assertThat((Integer) admin.json("$.summary.create")).isEqualTo(1);
        assertThat((Integer) admin.json("$.summary.errors")).isEqualTo(3);
        assertThat((List<Object>) admin.json("$.errors")).hasSize(3);

        assertThat((Integer) admin.json("$.errors[0].rowNo")).isEqualTo(3);
        assertThat((String) admin.json("$.errors[0].column")).isEqualTo("等级");
        assertThat((String) admin.json("$.errors[0].field")).isEqualTo("level");
        assertThat((String) admin.json("$.errors[0].message")).contains("等级取值非法");
        assertThat((Integer) admin.json("$.errors[1].rowNo")).isEqualTo(3);
        assertThat((String) admin.json("$.errors[1].column")).isEqualTo("单位分值");
        assertThat((String) admin.json("$.errors[1].field")).isEqualTo("unitPoints");
        assertThat((String) admin.json("$.errors[1].message")).isEqualTo("单位分值必须是数字");
        assertThat((Integer) admin.json("$.errors[2].rowNo")).isEqualTo(4);
        assertThat((String) admin.json("$.errors[2].column")).isEqualTo("规则编码");
        assertThat((String) admin.json("$.errors[2].field")).isEqualTo("ruleCode");
        assertThat((String) admin.json("$.errors[2].message")).isEqualTo("规则编码在文件中重复");

        assertThat((String) admin.json("$.rows[0].action")).isEqualTo("CREATE");
        assertThat((String) admin.json("$.rows[1].action")).isEqualTo("ERROR");
        assertThat((Object) admin.json("$.rows[1].ruleId")).isNull();
        assertThat((Object) admin.json("$.rows[1].ruleVersion")).isNull();
        assertThat((List<String>) admin.json("$.rows[1].messages")).hasSize(2);
        assertThat((String) admin.json("$.rows[2].action")).isEqualTo("ERROR");
        assertThat((String) admin.json("$.rows[2].ruleCode")).isEqualTo("R-ERR-001");

        // 有错误行时提交 → 400 RULE-1002，整批拒绝
        callImport(admin, fileId, true);
        assertProblem(admin, 400, "SAE-RULE-1002");
        assertThat((String) admin.json("$.detail")).contains("未导入任何规则");
        assertThat((List<String>) admin.json("$.fieldErrors[*].field")).contains("3:level", "3:unitPoints", "4:ruleCode");
        assertThat(ruleCount()).isZero();
        assertThat(auditCount("RULE_IMPORTED")).isZero();
    }

    @Test
    void updateDraftNewVersionAndUnchangedForPublishedRule() throws Exception {
        TestApi admin = admin();

        // 1) 首次导入 → CREATE 草稿 v1
        String file1 = uploadTable(admin, table(HEADERS, List.of(upRow("R-UP-001", 1))));
        callImport(admin, file1, true);
        assertThat(admin.response().getStatus()).as(admin.body()).isEqualTo(200);
        String draftId = admin.json("$.rules[0].ruleId");
        assertThat((String) admin.json("$.rules[0].action")).isEqualTo("CREATE");

        // 2) 同编码不同分值 → UPDATE_DRAFT（只列变化字段）
        String file2 = uploadTable(admin, table(HEADERS, List.of(upRow("R-UP-001", 2))));
        callImport(admin, file2, false);
        assertThat(admin.response().getStatus()).as(admin.body()).isEqualTo(200);
        assertThat((String) admin.json("$.rows[0].action")).isEqualTo("UPDATE_DRAFT");
        assertThat((String) admin.json("$.rows[0].ruleId")).isEqualTo(draftId);
        assertThat((Integer) admin.json("$.rows[0].ruleVersion")).isEqualTo(1);
        assertThat((List<Object>) admin.json("$.rows[0].changes")).hasSize(1);
        assertThat((String) admin.json("$.rows[0].changes[0].field")).isEqualTo("unitPoints");
        assertThat(((Number) admin.json("$.rows[0].changes[0].before")).doubleValue()).isEqualTo(1.0);
        assertThat(((Number) admin.json("$.rows[0].changes[0].after")).doubleValue()).isEqualTo(2.0);
        assertThat((Integer) admin.json("$.summary.updateDraft")).isEqualTo(1);
        assertThat((Boolean) admin.json("$.canCommit")).isTrue();

        callImport(admin, file2, true);
        assertThat(admin.response().getStatus()).as(admin.body()).isEqualTo(200);
        assertThat((String) admin.json("$.rules[0].action")).isEqualTo("UPDATE_DRAFT");
        assertThat((String) admin.json("$.rules[0].ruleId")).isEqualTo(draftId);
        assertThat((Integer) admin.json("$.rules[0].ruleVersion")).isEqualTo(1);
        admin.get("/api/rules/" + draftId);
        assertThat(num(admin, "$.unitPoints")).isEqualTo(2.0);
        assertThat((Integer) admin.json("$.version")).isEqualTo(1);
        assertThat(ruleCount()).isEqualTo(1);

        // 3) 发布草稿 v1（version 1 → 2）
        Resp published = postWithIfMatch(admin, "/api/rules/" + draftId + "/publish", 1);
        assertThat(published.status()).as(published.body()).isEqualTo(200);
        assertThat((String) published.json("$.state")).isEqualTo("PUBLISHED");
        assertThat((Boolean) published.json("$.isCurrent")).isTrue();

        // 4) 已发布规则导入不同分值 → NEW_VERSION（不改已发布 v1）
        String file3 = uploadTable(admin, table(HEADERS, List.of(upRow("R-UP-001", 3))));
        callImport(admin, file3, false);
        assertThat(admin.response().getStatus()).as(admin.body()).isEqualTo(200);
        assertThat((String) admin.json("$.rows[0].action")).isEqualTo("NEW_VERSION");
        assertThat((Object) admin.json("$.rows[0].ruleId")).isNull();
        assertThat((Integer) admin.json("$.rows[0].ruleVersion")).isEqualTo(2);
        assertThat((String) admin.json("$.rows[0].changes[0].field")).isEqualTo("unitPoints");
        assertThat(((Number) admin.json("$.rows[0].changes[0].before")).doubleValue()).isEqualTo(2.0);
        assertThat(((Number) admin.json("$.rows[0].changes[0].after")).doubleValue()).isEqualTo(3.0);
        assertThat((Integer) admin.json("$.summary.newVersion")).isEqualTo(1);

        callImport(admin, file3, true);
        assertThat(admin.response().getStatus()).as(admin.body()).isEqualTo(200);
        assertThat((String) admin.json("$.rules[0].action")).isEqualTo("NEW_VERSION");
        assertThat((Integer) admin.json("$.rules[0].ruleVersion")).isEqualTo(2);
        String v2Id = admin.json("$.rules[0].ruleId");
        assertThat(v2Id).isNotBlank().isNotEqualTo(draftId);
        assertThat(ruleCount()).isEqualTo(2);

        // 已发布 v1 未被修改：仍 PUBLISHED/current、分值与 version 不变
        Map<String, Object> v1 = jdbcTemplate.queryForMap(
                "SELECT state, is_current, unit_points, version, rule_version FROM scoring_rule WHERE id = ?",
                Long.parseLong(draftId));
        assertThat(v1.get("state")).isEqualTo("PUBLISHED");
        assertThat(v1.get("is_current")).isEqualTo(true);
        assertThat((BigDecimal) v1.get("unit_points")).isEqualByComparingTo("2");
        assertThat(v1.get("version")).isEqualTo(2);
        assertThat(v1.get("rule_version")).isEqualTo(1);

        // 新草稿 v2 已生成且为 DRAFT
        admin.get("/api/rules/" + v2Id);
        assertThat((String) admin.json("$.state")).isEqualTo("DRAFT");
        assertThat((Integer) admin.json("$.ruleVersion")).isEqualTo(2);
        assertThat((Boolean) admin.json("$.isCurrent")).isFalse();
        assertThat((Integer) admin.json("$.version")).isEqualTo(0);
        assertThat(num(admin, "$.unitPoints")).isEqualTo(3.0);

        // 5) 再预览同一文件 → 最新行是内容相同的草稿 v2 → UNCHANGED
        callImport(admin, file3, false);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.rows[0].action")).isEqualTo("UNCHANGED");
        assertThat((Integer) admin.json("$.rows[0].ruleVersion")).isEqualTo(2);
        assertThat((Object) admin.json("$.rows[0].ruleId")).isNull();
        assertThat((List<Object>) admin.json("$.rows[0].changes")).isEmpty();
        assertThat((Integer) admin.json("$.summary.unchanged")).isEqualTo(1);
        assertThat((Boolean) admin.json("$.canCommit")).isFalse();

        // 6) 无草稿的已发布规则，导入完全相同的内容 → UNCHANGED
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("ruleCode", "R-PUB-001");
        body.put("title", "可更新规则");
        body.put("ruleText", "每发现 1 具计 1 分。");
        body.put("level", "GENERAL");
        body.put("issueType", "FIRE_EQUIPMENT");
        body.put("scoringUnit", "PER_ITEM");
        body.put("calcMode", "FIXED");
        body.put("unitPoints", 1);
        body.put("maxPoints", 2);
        body.put("stackable", false);
        body.put("effectiveFrom", "2026-01-01");
        body.put("effectiveTo", "2026-12-31");
        body.put("sourceNote", "导入测试");
        admin.post("/api/rules", body);
        assertThat(admin.response().getStatus()).isEqualTo(201);
        String pubId = admin.json("$.ruleId");
        Resp pub = postWithIfMatch(admin, "/api/rules/" + pubId + "/publish", 0);
        assertThat(pub.status()).as(pub.body()).isEqualTo(200);

        String file4 = uploadTable(admin, table(HEADERS, List.of(upRow("R-PUB-001", 1))));
        callImport(admin, file4, false);
        assertThat(admin.response().getStatus()).as(admin.body()).isEqualTo(200);
        assertThat((String) admin.json("$.rows[0].action")).isEqualTo("UNCHANGED");
        assertThat((Integer) admin.json("$.rows[0].ruleVersion")).isEqualTo(1);
        assertThat((Integer) admin.json("$.summary.unchanged")).isEqualTo(1);
        assertThat((Boolean) admin.json("$.canCommit")).isFalse();
        callImport(admin, file4, true);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((List<Object>) admin.json("$.rules")).isEmpty();
        Long pubRows = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM scoring_rule WHERE rule_code = 'R-PUB-001'", Long.class);
        assertThat(pubRows).isEqualTo(1);
    }

    @Test
    void missingHeaderBadFilesAndRequestValidation() throws Exception {
        TestApi admin = admin();

        // 缺必需列「等级」→ 400 RULE-1002
        String[] noLevel = {"规则编码", "规则名称", "计分单位", "计算方式", "单位分值"};
        Object[][] data = {
                noLevel,
                {"R-HDR-001", "缺列规则", "每具", "固定分", "1"}
        };
        String missingHeaderFile = uploadTable(admin, data);
        callImport(admin, missingHeaderFile, false);
        assertProblem(admin, 400, "SAE-RULE-1002");
        assertThat((String) admin.json("$.detail")).contains("等级");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("等级");

        // 非 xlsx（用 STANDARD_DOC 上传的 pdf）→ 400 RULE-1002
        admin.multipart("/api/files?kind=STANDARD_DOC", "doc.pdf", "application/pdf", pdfOnePage());
        assertThat(admin.response().getStatus()).isEqualTo(201);
        String pdfFileId = admin.json("$.fileId");
        callImport(admin, pdfFileId, false);
        assertProblem(admin, 400, "SAE-RULE-1002");
        assertThat((String) admin.json("$.detail")).contains(".xlsx");

        // 损坏的 xlsx（有 ZIP 魔数但不是合法工作簿）→ 400 RULE-1002
        byte[] corrupt = new byte[]{0x50, 0x4B, 0x03, 0x04, 1, 2, 3, 4, 5, 6, 7, 8, 9, 10};
        String corruptFileId = upload(admin, corrupt, "corrupt.xlsx");
        callImport(admin, corruptFileId, false);
        assertProblem(admin, 400, "SAE-RULE-1002");
        assertThat((String) admin.json("$.detail")).contains(".xlsx");

        // 文件不存在 → 404 SAE-FILE-2001
        callImport(admin, "999999", false);
        assertProblem(admin, 404, "SAE-FILE-2001");

        // 缺 fileId / fileId 非数字 → 400 SYS-1001
        admin.post("/api/rules/import", Map.of("commit", false));
        assertProblem(admin, 400, "SAE-SYS-1001");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("fileId");
        admin.post("/api/rules/import", Map.of("fileId", "abc", "commit", false));
        assertProblem(admin, 400, "SAE-SYS-1001");

        // 只有表头（无数据行）→ 预览 0 行，提交成功但不写入
        String headerOnly = uploadTable(admin, new Object[][]{HEADERS});
        callImport(admin, headerOnly, false);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((Integer) admin.json("$.summary.totalRows")).isZero();
        assertThat((Boolean) admin.json("$.canCommit")).isFalse();
        assertThat((List<Object>) admin.json("$.errors")).isEmpty();
        callImport(admin, headerOnly, true);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((List<Object>) admin.json("$.rules")).isEmpty();
        assertThat(ruleCount()).isZero();

        // ASSESSOR 不可导入/下载模板
        TestApi assessor = assessor();
        assessor.post("/api/rules/import", Map.of("fileId", headerOnly, "commit", false));
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assessor.get("/api/rules/import-template");
        assertProblem(assessor, 403, "SAE-AUTH-3003");
    }

    @Test
    void templateDownloadIsReadableAndImportable() throws Exception {
        TestApi admin = admin();
        admin.get("/api/rules/import-template");
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat(admin.response().getContentType()).startsWith(XLSX_MIME);
        String disposition = admin.response().getHeader("Content-Disposition");
        assertThat(disposition).startsWith("attachment");
        assertThat(disposition).contains("filename=\"rule-import-template.xlsx\"");
        assertThat(disposition).contains("filename*=UTF-8''rule-import-template.xlsx");
        assertThat(admin.response().getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        byte[] bytes = admin.response().getContentAsByteArray();
        assertThat(bytes.length).isGreaterThan(0);

        // POI 能读：第一个工作表表头与 3 行示例；第二个工作表为填写说明
        try (XSSFWorkbook wb = new XSSFWorkbook(new java.io.ByteArrayInputStream(bytes))) {
            assertThat(wb.getNumberOfSheets()).isEqualTo(2);
            Sheet sheet = wb.getSheetAt(0);
            assertThat(sheet.getSheetName()).isEqualTo("规则导入");
            Row header = sheet.getRow(0);
            assertThat(header.getLastCellNum()).isEqualTo((short) HEADERS.length);
            for (int c = 0; c < HEADERS.length; c++) {
                assertThat(header.getCell(c).getStringCellValue()).isEqualTo(HEADERS[c]);
            }
            assertThat(sheet.getLastRowNum()).isEqualTo(3);
            assertThat(sheet.getRow(1).getCell(0).getStringCellValue()).isEqualTo("R-FIRE-001");
            assertThat(sheet.getRow(2).getCell(0).getStringCellValue()).isEqualTo("R-FIRE-002");
            assertThat(sheet.getRow(3).getCell(0).getStringCellValue()).isEqualTo("R-STEP-001");
            assertThat(wb.getSheetAt(1).getSheetName()).isEqualTo("填写说明");
        }

        // 模板可直接上传预览并导入（3 行示例均合法）
        String fileId = upload(admin, bytes, "rule-import-template.xlsx");
        callImport(admin, fileId, false);
        assertThat(admin.response().getStatus()).as(admin.body()).isEqualTo(200);
        assertThat((Integer) admin.json("$.summary.totalRows")).isEqualTo(3);
        assertThat((Integer) admin.json("$.summary.create")).isEqualTo(3);
        assertThat((Integer) admin.json("$.summary.errors")).isZero();
        assertThat((Boolean) admin.json("$.canCommit")).isTrue();
        callImport(admin, fileId, true);
        assertThat(admin.response().getStatus()).as(admin.body()).isEqualTo(200);
        assertThat((List<Object>) admin.json("$.rules")).hasSize(3);
        assertThat(ruleCount()).isEqualTo(3);
    }

    @Test
    void dateAndNumericCellsAreParsedAndBlankRowsSkipped() throws Exception {
        TestApi admin = admin();
        List<Map<String, Object>> rows = List.of(
                row("规则编码", "R-CELL-001", "规则名称", "单元格类型规则", "等级", "一般", "计分单位", "每具",
                        "计算方式", "固定分", "单位分值", 1.5, "单条上限", 3,
                        "生效起始", LocalDate.of(2026, 6, 1), "生效截止", LocalDate.of(2026, 12, 31)),
                row(), // 整行空白：跳过，但行号仍按 Excel 计
                row("规则编码", "R-CELL-002", "规则名称", "文本数字规则", "等级", "严重", "计分单位", "每处",
                        "计算方式", "固定分", "单位分值", "2"));
        String fileId = uploadTable(admin, table(HEADERS, rows));
        callImport(admin, fileId, false);
        assertThat(admin.response().getStatus()).as(admin.body()).isEqualTo(200);
        assertThat((Integer) admin.json("$.summary.totalRows")).isEqualTo(2);
        assertThat((Integer) admin.json("$.summary.create")).isEqualTo(2);
        assertThat((Integer) admin.json("$.rows[0].rowNo")).isEqualTo(2);
        assertThat((Integer) admin.json("$.rows[1].rowNo")).isEqualTo(4);

        callImport(admin, fileId, true);
        assertThat(admin.response().getStatus()).as(admin.body()).isEqualTo(200);
        String id = admin.json("$.rules[0].ruleId");
        admin.get("/api/rules/" + id);
        assertThat(num(admin, "$.unitPoints")).isEqualTo(1.5);
        assertThat(num(admin, "$.maxPoints")).isEqualTo(3.0);
        assertThat((String) admin.json("$.effectiveFrom")).isEqualTo("2026-06-01");
        assertThat((String) admin.json("$.effectiveTo")).isEqualTo("2026-12-31");
        assertThat((String) admin.json("$.level")).isEqualTo("GENERAL");
    }
}
