package com.sae;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.support.IntegrationTestBase;
import com.sae.support.TestApi;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDRectangle;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.ss.usermodel.Workbook;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.junit.jupiter.api.Test;
import org.springframework.test.context.TestPropertySource;

/**
 * 解析链路集成测试（上传 → 提交解析任务 → worker 解析 → 条款回写）：
 * 20 页 PDF ≤10s、DOCX 中文“第X条” + 强制属性推断、扫描件/加密/无条款/损坏的失败口径（统一 SAE-KB-2004）、
 * 草稿版本对 ASSESSOR 不可见、已发布版本拒绝上传/解析（KB-2003，落盘前拦截）。
 *
 * <p>PDF 用内置 Helvetica 字体生成（仅 ASCII，避免依赖中文字体与 CI 环境）；中文条款切分由 DOCX 用例与
 * ClauseSplitter 单测覆盖。</p>
 */
@TestPropertySource(properties = {
        "sae.job.poll-interval-ms=80",
        "sae.file.disk-watermark=0.999",
        "sae.file.max-upload-mb=20",
        "sae.file.max-pdf-pages=200"
})
class KbParseIT extends IntegrationTestBase {

    private static final String DOCX_MIME =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String XLSX_MIME =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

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

    // ------------------------------------------------------------------ 测试文件生成

    /** 第 p 页的条款号：首段 1..99、后续段 1..9（如 1.1..1.9、2.1..2.9、3.1..3.2）。 */
    private static String clauseNoOfPage(int page) {
        return (1 + (page - 1) / 9) + "." + (1 + (page - 1) % 9);
    }

    /** 生成 pages 页文本 PDF：每页一个条款（标题行 + 两行正文）。 */
    private static byte[] clausesPdf(int pages) throws IOException {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int p = 1; p <= pages; p++) {
                PDPage page = new PDPage(PDRectangle.A4);
                document.addPage(page);
                try (PDPageContentStream cs = new PDPageContentStream(document, page)) {
                    cs.beginText();
                    cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                    cs.newLineAtOffset(50, 760);
                    cs.showText(clauseNoOfPage(p) + " Clause title page " + p);
                    cs.newLineAtOffset(0, -18);
                    cs.showText("This clause requires monthly inspection of equipment number " + p + ".");
                    cs.newLineAtOffset(0, -18);
                    cs.showText("Records shall be kept for at least one year.");
                    cs.endText();
                }
            }
            document.save(out);
            return out.toByteArray();
        }
    }

    /** 单页带条款的简单 PDF（正文里同时手工上传到 /api/files 的用例使用）。 */
    private static byte[] oneClausePdf() throws IOException {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(document, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(50, 760);
                cs.showText("4.1 Fire extinguisher inspection");
                cs.newLineAtOffset(0, -18);
                cs.showText("Extinguishers must be inspected every month.");
                cs.endText();
            }
            document.save(out);
            return out.toByteArray();
        }
    }

    /** 空白页 PDF：模拟扫描件（无文本层）。 */
    private static byte[] blankPdf(int pages) throws IOException {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < pages; i++) {
                document.addPage(new PDPage(PDRectangle.A4));
            }
            document.save(out);
            return out.toByteArray();
        }
    }

    /** 有文本但没有条款编号的 PDF。 */
    private static byte[] plainTextPdf() throws IOException {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(document, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(50, 760);
                cs.showText("This document contains only plain prose without any clause numbers.");
                cs.newLineAtOffset(0, -18);
                cs.showText("Another line of plain text used by the parser tests.");
                cs.endText();
            }
            document.save(out);
            return out.toByteArray();
        }
    }

    /** 加密 PDF（用户密码 user-secret）：上传允许（pageCount=null），解析必须报 KB-2004。 */
    private static byte[] encryptedPdf() throws IOException {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            PDPage page = new PDPage(PDRectangle.A4);
            document.addPage(page);
            try (PDPageContentStream cs = new PDPageContentStream(document, page)) {
                cs.beginText();
                cs.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
                cs.newLineAtOffset(50, 760);
                cs.showText("4.1 Secret clause that cannot be extracted");
                cs.endText();
            }
            document.protect(new StandardProtectionPolicy("owner-secret", "user-secret", new AccessPermission()));
            document.save(out);
            return out.toByteArray();
        }
    }

    /** 中文 DOCX：三条“第X条”条款，分别含 应当 / 宜 / 无关键词。 */
    private static byte[] chineseDocx() throws IOException {
        try (XWPFDocument document = new XWPFDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            addParagraph(document, "第一条 总则");
            addParagraph(document, "生产经营单位应当建立安全管理制度。");
            addParagraph(document, "第二条 术语");
            addParagraph(document, "本标准所用术语宜参照执行。");
            addParagraph(document, "第三条 其他");
            addParagraph(document, "其他未列明事项。");
            document.write(out);
            return out.toByteArray();
        }
    }

    private static void addParagraph(XWPFDocument document, String text) {
        document.createParagraph().createRun().setText(text);
    }

    private static byte[] xlsxBytes() throws IOException {
        try (Workbook workbook = new XSSFWorkbook(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            workbook.createSheet("Sheet1").createRow(0).createCell(0).setCellValue("规则");
            workbook.write(out);
            return out.toByteArray();
        }
    }

    private String draftVersion(TestApi admin, String standardNo, String sourceType) throws Exception {
        String docId = KbItSupport.createDocument(admin, "解析测试标准 " + standardNo, standardNo, sourceType);
        return KbItSupport.createVersion(admin, docId, "V1.0");
    }

    private String uploadAndSubmit(TestApi admin, String vid, String fileName, String contentType, byte[] bytes)
            throws Exception {
        admin.multipart("/api/kb/versions/" + vid + "/upload", fileName, contentType, bytes);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        String fileId = admin.json("$.fileId");
        admin.post("/api/kb/versions/" + vid + "/parse", Map.of("fileId", fileId));
        assertThat(admin.response().getStatus()).isEqualTo(202);
        return admin.json("$.jobId");
    }

    private Map<String, Object> parseBody(String fileId) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("fileId", fileId);
        return body;
    }

    // ------------------------------------------------------------------ 用例

    @Test
    void twentyPagePdfIsParsedWithinTenSecondsAndCanBeReparsed() throws Exception {
        TestApi admin = admin();
        String vid = draftVersion(admin, "PARSE-PDF-20", "OFFICIAL");
        byte[] pdf = clausesPdf(20);

        long startedAt = System.nanoTime();
        String jobId = uploadAndSubmit(admin, vid, "安全评估标准（20页）.pdf", "application/pdf", pdf);
        assertThat(jobId).isNotBlank();
        assertThat(awaitJob(admin, jobId, 20_000)).isEqualTo("SUCCEEDED");
        long elapsedMs = (System.nanoTime() - startedAt) / 1_000_000L;
        assertThat(elapsedMs).as("20 页 PDF 从上传到解析完成应 ≤ 10s").isLessThan(10_000L);

        // 任务结果摘要
        assertThat((String) admin.json("$.state")).isEqualTo("SUCCEEDED");
        assertThat((Integer) admin.json("$.attempt")).isEqualTo(1);
        assertThat((Integer) admin.json("$.progressDone")).isEqualTo(100);
        assertThat((String) admin.json("$.result.versionId")).isEqualTo(vid);
        assertThat((Integer) admin.json("$.result.pageCount")).isEqualTo(20);
        assertThat((Integer) admin.json("$.result.clauseCount")).isEqualTo(20);

        // 版本：已解析、页数回写、条款数实时统计
        admin.get("/api/kb/versions/" + vid);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.parseState")).isEqualTo("PARSED");
        assertThat((Object) admin.json("$.parseErrorCode")).isNull();
        assertThat((Object) admin.json("$.parseErrorMessage")).isNull();
        assertThat((Integer) admin.json("$.sourcePageCount")).isEqualTo(20);
        assertThat((Integer) admin.json("$.clauseCount")).isEqualTo(20);
        String fileId = admin.json("$.sourceFileId");
        assertThat(fileId).isNotBlank();
        assertThat((String) admin.json("$.sourceFileName")).isEqualTo("安全评估标准（20页）.pdf");
        assertThat((String) admin.json("$.sourceSha256")).hasSize(64);

        // 条款：每页一条，首条锚点在第 1 页，末条第 20 页；锚点偏移精确、级别/路径正确
        admin.get("/api/kb/versions/" + vid + "/clauses?pageSize=50");
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((Integer) admin.json("$.total")).isEqualTo(20);
        assertThat((String) admin.json("$.items[0].clauseNo")).isEqualTo("1.1");
        assertThat((String) admin.json("$.items[0].clausePath")).isEqualTo("1/1.1");
        assertThat((Integer) admin.json("$.items[0].clauseLevel")).isEqualTo(2);
        assertThat((String) admin.json("$.items[0].title")).isEqualTo("Clause title page 1");
        assertThat((String) admin.json("$.items[0].textContent")).startsWith("1.1 Clause title page 1")
                .contains("This clause requires monthly inspection of equipment number 1.");
        assertThat((String) admin.json("$.items[0].status")).isEqualTo("DRAFT");
        assertThat((Integer) admin.json("$.items[0].sortNo")).isEqualTo(1);
        assertThat((Integer) admin.json("$.items[0].anchors[0].page")).isEqualTo(1);
        assertThat((Integer) admin.json("$.items[0].anchors[0].charEnd"))
                .isGreaterThan((Integer) admin.json("$.items[0].anchors[0].charStart"));
        assertThat((String) admin.json("$.items[0].anchors[0].clauseNoPath")).isEqualTo("1.1");
        assertThat((String) admin.json("$.items[0].anchors[0].fileId")).isEqualTo(fileId);
        assertThat((String) admin.json("$.items[0].industryCode")).isEqualTo("WIND_POWER");
        assertThat((List<Object>) admin.json("$.items[0].domainTags")).isEmpty();
        assertThat((String) admin.json("$.items[0].mandatory")).isEqualTo("UNSPECIFIED");
        // 第 10 页 → 2.1；第 20 页 → 3.2
        assertThat((String) admin.json("$.items[9].clauseNo")).isEqualTo("2.1");
        assertThat((Integer) admin.json("$.items[9].anchors[0].page")).isEqualTo(10);
        assertThat((String) admin.json("$.items[19].clauseNo")).isEqualTo("3.2");
        assertThat((Integer) admin.json("$.items[19].anchors[0].page")).isEqualTo(20);

        // 审计：解析提交 + 解析完成
        Long submitted = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM audit_event WHERE event_type = 'KB_PARSE_SUBMITTED' AND target_id = ?",
                Long.class, vid);
        Long finished = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM audit_event WHERE event_type = 'KB_PARSE_FINISHED' AND target_id = ?",
                Long.class, vid);
        assertThat(submitted).isEqualTo(1);
        assertThat(finished).isEqualTo(1);

        // 重新解析：覆盖旧条款（软删旧行、插入新行），有效条款仍为 20 条
        int versionBefore = admin.json("$.items[0].version");
        assertThat(versionBefore).isEqualTo(0);
        admin.post("/api/kb/versions/" + vid + "/parse", parseBody(fileId));
        assertThat(admin.response().getStatus()).isEqualTo(202);
        String secondJobId = admin.json("$.jobId");
        assertThat(awaitJob(admin, secondJobId, 20_000)).isEqualTo("SUCCEEDED");
        Long active = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM kb_clause WHERE standard_version_id = ? AND deleted_at IS NULL", Long.class,
                Long.parseLong(vid));
        Long all = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM kb_clause WHERE standard_version_id = ?", Long.class, Long.parseLong(vid));
        assertThat(active).isEqualTo(20);
        assertThat(all).isEqualTo(40);
        admin.get("/api/kb/versions/" + vid + "/clauses?pageSize=50");
        assertThat((Integer) admin.json("$.total")).isEqualTo(20);
        assertThat((String) admin.json("$.items[0].clauseNo")).isEqualTo("1.1");

        // 草稿版本对 ASSESSOR 不可见（条款/版本/解析全部 404 或 403）
        TestApi assessor = assessor();
        assessor.get("/api/kb/versions/" + vid + "/clauses");
        assertProblem(assessor, 404, "SAE-KB-2001");
        assessor.get("/api/kb/versions/" + vid);
        assertProblem(assessor, 404, "SAE-KB-2001");
        assessor.get("/api/kb/documents");
        assertThat((Integer) assessor.json("$.total")).isEqualTo(0);
        assessor.post("/api/kb/versions/" + vid + "/parse", parseBody(fileId));
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assessor.multipart("/api/kb/versions/" + vid + "/upload", "x.pdf", "application/pdf", pdf);
        assertProblem(assessor, 403, "SAE-AUTH-3003");
    }

    @Test
    void chineseDocxIsParsedWithArticlePatternAndMandatoryInference() throws Exception {
        TestApi admin = admin();
        String vid = draftVersion(admin, "PARSE-DOCX-CN", "CUSTOM");

        admin.multipart("/api/kb/versions/" + vid + "/upload", "安全管理标准（中文）.docx", DOCX_MIME, chineseDocx());
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.extension")).isEqualTo("docx");
        assertThat((Object) admin.json("$.pageCount")).isNull();
        String fileId = admin.json("$.fileId");

        // 上传后重置解析状态（NOT_PARSED）、清空错误、version+1
        admin.get("/api/kb/versions/" + vid);
        assertThat((String) admin.json("$.parseState")).isEqualTo("NOT_PARSED");
        assertThat((String) admin.json("$.sourceFileId")).isEqualTo(fileId);
        assertThat((String) admin.json("$.sourceFileName")).isEqualTo("安全管理标准（中文）.docx");
        assertThat((Integer) admin.json("$.version")).isEqualTo(1);
        assertThat((Integer) admin.json("$.clauseCount")).isEqualTo(0);

        admin.post("/api/kb/versions/" + vid + "/parse", parseBody(fileId));
        assertThat(admin.response().getStatus()).isEqualTo(202);
        String jobId = admin.json("$.jobId");
        assertThat(awaitJob(admin, jobId, 15_000)).isEqualTo("SUCCEEDED");
        assertThat((Integer) admin.json("$.result.clauseCount")).isEqualTo(3);
        assertThat((Integer) admin.json("$.result.pageCount")).isEqualTo(1);

        admin.get("/api/kb/versions/" + vid + "/clauses");
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((Integer) admin.json("$.total")).isEqualTo(3);
        assertThat((List<String>) admin.json("$.items[*].clauseNo")).containsExactly("第一条", "第二条", "第三条");
        assertThat((List<String>) admin.json("$.items[*].title")).containsExactly("总则", "术语", "其他");
        assertThat((String) admin.json("$.items[0].textContent")).isEqualTo("第一条 总则\n生产经营单位应当建立安全管理制度。");
        assertThat((List<String>) admin.json("$.items[*].mandatory"))
                .containsExactly("MANDATORY", "RECOMMENDED", "UNSPECIFIED");
        assertThat((String) admin.json("$.items[0].clausePath")).isEqualTo("第一条");
        assertThat((Integer) admin.json("$.items[0].clauseLevel")).isEqualTo(1);
        assertThat((String) admin.json("$.items[0].industryCode")).isEqualTo("WIND_POWER");
        assertThat((Integer) admin.json("$.items[0].anchors[0].page")).isEqualTo(1);
        assertThat((String) admin.json("$.items[0].anchors[0].fileId")).isEqualTo(fileId);
        assertThat((Integer) admin.json("$.items[0].anchors[0].charEnd"))
                .isGreaterThan((Integer) admin.json("$.items[0].anchors[0].charStart"));

        admin.get("/api/kb/versions/" + vid);
        assertThat((String) admin.json("$.parseState")).isEqualTo("PARSED");
        assertThat((Integer) admin.json("$.sourcePageCount")).isEqualTo(1);
        assertThat((Integer) admin.json("$.clauseCount")).isEqualTo(3);
    }

    @Test
    void parseAcceptsFileUploadedDirectlyToFilesEndpoint() throws Exception {
        TestApi admin = admin();
        String vid = draftVersion(admin, "PARSE-FILE-DIRECT", "OFFICIAL");

        // 直接走 /api/files 上传（模拟已有文件再次解析）：版本尚未绑定 source 也可解析
        admin.multipart("/api/files?kind=STANDARD_DOC", "单页标准.pdf", "application/pdf", oneClausePdf());
        assertThat(admin.response().getStatus()).isEqualTo(201);
        String fileId = admin.json("$.fileId");

        admin.post("/api/kb/versions/" + vid + "/parse", parseBody(fileId));
        assertThat(admin.response().getStatus()).isEqualTo(202);
        String jobId = admin.json("$.jobId");
        assertThat(awaitJob(admin, jobId, 15_000)).isEqualTo("SUCCEEDED");

        admin.get("/api/kb/versions/" + vid);
        assertThat((String) admin.json("$.sourceFileId")).isEqualTo(fileId);
        assertThat((String) admin.json("$.sourceFileName")).isEqualTo("单页标准.pdf");
        assertThat((String) admin.json("$.parseState")).isEqualTo("PARSED");
        assertThat((Integer) admin.json("$.clauseCount")).isEqualTo(1);
        assertThat((Integer) admin.json("$.sourcePageCount")).isEqualTo(1);

        admin.get("/api/kb/versions/" + vid + "/clauses");
        assertThat((Integer) admin.json("$.total")).isEqualTo(1);
        assertThat((String) admin.json("$.items[0].clauseNo")).isEqualTo("4.1");
        assertThat((String) admin.json("$.items[0].title")).isEqualTo("Fire extinguisher inspection");
        assertThat((String) admin.json("$.items[0].textContent"))
                .isEqualTo("4.1 Fire extinguisher inspection\nExtinguishers must be inspected every month.");
    }

    @Test
    void blankScannedPdfFailsWithKb2004AndNoText() throws Exception {
        TestApi admin = admin();
        String vid = draftVersion(admin, "PARSE-SCAN", "OFFICIAL");

        String jobId = uploadAndSubmit(admin, vid, "扫描件.pdf", "application/pdf", blankPdf(2));
        assertThat(awaitJob(admin, jobId, 15_000)).isEqualTo("FAILED");
        assertThat((String) admin.json("$.errorCode")).isEqualTo("SAE-KB-2004");
        assertThat((String) admin.json("$.errorMessage")).contains("未提取到可用文本");
        assertThat((Integer) admin.json("$.attempt")).isEqualTo(1);

        admin.get("/api/kb/versions/" + vid);
        assertThat((String) admin.json("$.parseState")).isEqualTo("FAILED");
        assertThat((String) admin.json("$.parseErrorCode")).isEqualTo("SAE-KB-2004");
        assertThat((String) admin.json("$.parseErrorMessage")).contains("未提取到可用文本");
        assertThat((Integer) admin.json("$.clauseCount")).isEqualTo(0);
        Long active = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM kb_clause WHERE standard_version_id = ?", Long.class, Long.parseLong(vid));
        assertThat(active).isZero();
        Long failedAudit = jdbcTemplate.queryForObject(
                "SELECT count(*) FROM audit_event WHERE event_type = 'KB_PARSE_FINISHED' AND target_id = ?",
                Long.class, vid);
        assertThat(failedAudit).isEqualTo(1);
    }

    @Test
    void encryptedPdfFailsWithKb2004() throws Exception {
        TestApi admin = admin();
        String vid = draftVersion(admin, "PARSE-ENC", "OFFICIAL");

        admin.multipart("/api/kb/versions/" + vid + "/upload", "加密.pdf", "application/pdf", encryptedPdf());
        assertThat(admin.response().getStatus()).isEqualTo(200);
        // 加密 PDF 上传允许但页数为 null（留给解析报 SAE-KB-2004）
        assertThat((Object) admin.json("$.pageCount")).isNull();
        String fileId = admin.json("$.fileId");

        admin.post("/api/kb/versions/" + vid + "/parse", parseBody(fileId));
        assertThat(admin.response().getStatus()).isEqualTo(202);
        String jobId = admin.json("$.jobId");
        assertThat(awaitJob(admin, jobId, 15_000)).isEqualTo("FAILED");
        assertThat((String) admin.json("$.errorCode")).isEqualTo("SAE-KB-2004");
        assertThat((String) admin.json("$.errorMessage")).contains("PDF 已加密");
        assertThat((Integer) admin.json("$.attempt")).isEqualTo(1);

        admin.get("/api/kb/versions/" + vid);
        assertThat((String) admin.json("$.parseState")).isEqualTo("FAILED");
        assertThat((String) admin.json("$.parseErrorCode")).isEqualTo("SAE-KB-2004");
        assertThat((String) admin.json("$.parseErrorMessage")).contains("PDF 已加密");
    }

    @Test
    void pdfWithoutClausePatternFailsWithKb2004PatternMessage() throws Exception {
        TestApi admin = admin();
        String vid = draftVersion(admin, "PARSE-NOPATTERN", "OFFICIAL");

        String jobId = uploadAndSubmit(admin, vid, "无条款.pdf", "application/pdf", plainTextPdf());
        assertThat(awaitJob(admin, jobId, 15_000)).isEqualTo("FAILED");
        assertThat((String) admin.json("$.errorCode")).isEqualTo("SAE-KB-2004");
        assertThat((String) admin.json("$.errorMessage")).contains("未识别到条款结构");

        admin.get("/api/kb/versions/" + vid);
        assertThat((String) admin.json("$.parseState")).isEqualTo("FAILED");
        assertThat((String) admin.json("$.parseErrorMessage")).contains("未识别到条款结构");
    }

    @Test
    void parseRequestValidationAndFileChecks() throws Exception {
        TestApi admin = admin();
        String vid = draftVersion(admin, "PARSE-VALID", "OFFICIAL");

        // 缺 fileId / 非数字 → KB-1004
        admin.post("/api/kb/versions/" + vid + "/parse", Map.of());
        assertProblem(admin, 400, "SAE-KB-1004");
        assertThat((String) admin.json("$.fieldErrors[0].field")).isEqualTo("fileId");
        admin.post("/api/kb/versions/" + vid + "/parse", parseBody("abc"));
        assertProblem(admin, 400, "SAE-KB-1004");

        // 文件不存在 → 404 FILE-2001
        admin.post("/api/kb/versions/" + vid + "/parse", parseBody("999999"));
        assertProblem(admin, 404, "SAE-FILE-2001");

        // kind 不是 STANDARD_DOC → 415 FILE-1001（xlsx 规则导入文件）
        admin.multipart("/api/files?kind=RULE_IMPORT", "规则导入.xlsx", XLSX_MIME, xlsxBytes());
        assertThat(admin.response().getStatus()).isEqualTo(201);
        String xlsxFileId = admin.json("$.fileId");
        admin.post("/api/kb/versions/" + vid + "/parse", parseBody(xlsxFileId));
        assertProblem(admin, 415, "SAE-FILE-1001");
        assertThat((String) admin.json("$.detail")).isEqualTo("解析只接受 STANDARD_DOC 类型文件");

        // 版本不存在 → 404 KB-2001；版本或文件不存在都不应改变版本状态
        admin.post("/api/kb/versions/999999/parse", parseBody(xlsxFileId));
        assertProblem(admin, 404, "SAE-KB-2001");
        admin.get("/api/kb/versions/" + vid);
        assertThat((String) admin.json("$.parseState")).isEqualTo("NOT_PARSED");
        assertThat((Integer) admin.json("$.version")).isEqualTo(0);

        // 上传非法文件 → 415（文件类型校验在落盘前）
        admin.multipart("/api/kb/versions/" + vid + "/upload", "不是标准.pdf", "application/pdf",
                "plain text, not a pdf".getBytes(java.nio.charset.StandardCharsets.UTF_8));
        assertProblem(admin, 415, "SAE-FILE-1001");
        admin.multipart("/api/kb/versions/999999/upload", "单页.pdf", "application/pdf", oneClausePdf());
        assertProblem(admin, 404, "SAE-KB-2001");
        Long files = jdbcTemplate.queryForObject("SELECT count(*) FROM file_object", Long.class);
        assertThat(files).isEqualTo(1);
    }

    @Test
    void publishedVersionRejectsUploadAndParseBeforePersistingFile() throws Exception {
        TestApi admin = admin();
        String docId = KbItSupport.createDocument(admin, "已发布不可解析标准", "PARSE-PUB", "CUSTOM");
        String vid = KbItSupport.createReadyDraftVersion(admin, docId, "V1.0");
        String token = KbItSupport.passingPublishToken(admin, vid);
        admin.post("/api/kb/versions/" + vid + "/publish", Map.of("checkToken", token));
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.effectStatus")).isEqualTo("EFFECTIVE");

        Long filesBefore = jdbcTemplate.queryForObject("SELECT count(*) FROM file_object", Long.class);
        Integer versionBefore = jdbcTemplate.queryForObject("SELECT version FROM standard_version WHERE id = ?",
                Integer.class, Long.parseLong(vid));

        admin.multipart("/api/kb/versions/" + vid + "/upload", "单页.pdf", "application/pdf", oneClausePdf());
        assertProblem(admin, 409, "SAE-KB-2003");
        assertThat((String) admin.json("$.detail")).contains("仅草稿版本可上传");

        admin.post("/api/kb/versions/" + vid + "/parse", parseBody("1"));
        assertProblem(admin, 409, "SAE-KB-2003");
        assertThat((String) admin.json("$.detail")).contains("仅草稿版本可解析");

        // 关键：非草稿版本的上传在落盘前被拦截，不产生 file_object 记录、不改动版本
        Long filesAfter = jdbcTemplate.queryForObject("SELECT count(*) FROM file_object", Long.class);
        assertThat(filesAfter).isEqualTo(filesBefore);
        Integer versionAfter = jdbcTemplate.queryForObject("SELECT version FROM standard_version WHERE id = ?",
                Integer.class, Long.parseLong(vid));
        assertThat(versionAfter).isEqualTo(versionBefore);
    }
}
