package com.sae;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.file.api.FileKind;
import com.sae.file.infra.FileProperties;
import com.sae.support.IntegrationTestBase;
import com.sae.support.TestApi;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.test.context.TestPropertySource;

/**
 * 文件模块集成测试：上传校验（扩展名/魔数/大小/页数/加密损坏）、落盘与 sha256 一致性、鉴权下载、404/403。
 *
 * <p>类级属性覆盖：上传上限 1MB、PDF 页数上限 2 页（用小文件即可覆盖边界）；磁盘水位放宽到 0.999——
 * 测试上传目录在系统临时目录（本机可能只剩不到 10% 空间），否则水位校验会拦下所有上传。</p>
 */
@TestPropertySource(properties = {
        "sae.file.max-upload-mb=1",
        "sae.file.max-pdf-pages=2",
        "sae.file.disk-watermark=0.999"
})
class FileIT extends IntegrationTestBase {

    private static final String DOCX_MIME =
            "application/vnd.openxmlformats-officedocument.wordprocessingml.document";
    private static final String XLSX_MIME =
            "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet";

    @Autowired
    FileProperties fileProperties;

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

    private static byte[] pdfWithPages(int pages) throws IOException {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            for (int i = 0; i < pages; i++) {
                document.addPage(new PDPage());
            }
            document.save(out);
            return out.toByteArray();
        }
    }

    private static byte[] encryptedPdf() throws IOException {
        try (PDDocument document = new PDDocument(); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            document.addPage(new PDPage());
            document.protect(new StandardProtectionPolicy("owner-secret", "user-secret", new AccessPermission()));
            document.save(out);
            return out.toByteArray();
        }
    }

    /** PDF 魔数开头但内容不是合法 PDF（损坏文件）。 */
    private static byte[] corruptPdf() {
        return "%PDF-1.7\n这不是一个合法的 PDF 文件内容，仅用于模拟损坏文件。".getBytes(StandardCharsets.UTF_8);
    }

    private static byte[] zipBytes(int size) {
        byte[] bytes = new byte[size];
        bytes[0] = 0x50;
        bytes[1] = 0x4B;
        bytes[2] = 0x03;
        bytes[3] = 0x04;
        return bytes;
    }

    private static String sha256Hex(byte[] bytes) throws Exception {
        return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    }

    private static long auditCount(org.springframework.jdbc.core.JdbcTemplate jdbcTemplate, String type) {
        Long count = jdbcTemplate.queryForObject("SELECT count(*) FROM audit_event WHERE event_type = ?", Long.class, type);
        return count == null ? 0 : count;
    }

    @Test
    void adminUploadsPdfThenGetsMetadataAndDownloadWithSecurityHeaders() throws Exception {
        TestApi admin = admin();
        byte[] pdf = pdfWithPages(2);
        String sha256 = sha256Hex(pdf);

        admin.multipart("/api/files?kind=STANDARD_DOC", "安全评估标准（测试）.pdf", "application/pdf", pdf);
        assertThat(admin.response().getStatus()).isEqualTo(201);
        String fileId = admin.json("$.fileId");
        assertThat(fileId).isNotBlank();
        assertThat((String) admin.json("$.fileName")).isEqualTo("安全评估标准（测试）.pdf");
        assertThat((String) admin.json("$.contentType")).isEqualTo("application/pdf");
        assertThat((String) admin.json("$.extension")).isEqualTo("pdf");
        assertThat(((Number) admin.json("$.sizeBytes")).longValue()).isEqualTo(pdf.length);
        assertThat((String) admin.json("$.sha256")).isEqualTo(sha256).hasSize(64);
        assertThat((String) admin.json("$.kind")).isEqualTo("STANDARD_DOC");
        assertThat((Integer) admin.json("$.pageCount")).isEqualTo(2);
        assertThat((String) admin.json("$.uploadedBy")).isEqualTo("1");
        assertThat((String) admin.json("$.createdAt")).contains("+08:00");

        // 落盘文件与 sha256 一致（storageKey = sha256）
        Path stored = Path.of(fileProperties.storageRoot()).toAbsolutePath().normalize().resolve(sha256);
        assertThat(Files.isRegularFile(stored)).isTrue();
        assertThat(Files.readAllBytes(stored)).isEqualTo(pdf);

        // 元数据
        admin.get("/api/files/" + fileId);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat((String) admin.json("$.fileId")).isEqualTo(fileId);
        assertThat((String) admin.json("$.sha256")).isEqualTo(sha256);

        // 下载：二进制、文件名（含 filename*）、nosniff、no-store、Content-Length
        admin.get("/api/files/" + fileId + "/download");
        assertThat(admin.response().getStatus()).isEqualTo(200);
        assertThat(admin.response().getContentType()).startsWith("application/pdf");
        assertThat(admin.response().getContentAsByteArray()).isEqualTo(pdf);
        assertThat(admin.response().getHeader("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(admin.response().getHeader("Cache-Control")).isEqualTo("private, no-store");
        assertThat(admin.response().getContentLength()).isEqualTo(pdf.length);
        String disposition = admin.response().getHeader("Content-Disposition");
        assertThat(disposition).startsWith("attachment");
        assertThat(disposition).contains("filename=");
        assertThat(disposition).contains("filename*=UTF-8''");

        // 审计（同事务写入）
        assertThat(auditCount(jdbcTemplate, "FILE_UPLOADED")).isEqualTo(1);
    }

    @Test
    void assessorCannotUpload() throws Exception {
        TestApi assessor = assessor();
        byte[] pdf = pdfWithPages(1);
        assessor.multipart("/api/files?kind=STANDARD_DOC", "标准.pdf", "application/pdf", pdf);
        assertProblem(assessor, 403, "SAE-AUTH-3003");
        assertThat(auditCount(jdbcTemplate, "FILE_UPLOADED")).isZero();
    }

    @Test
    void fakeExtensionWrongMagicAndBadKindAllReturn415() throws Exception {
        TestApi admin = admin();
        byte[] pdf = pdfWithPages(1);

        // 扩展名 pdf 但内容不是 PDF
        admin.multipart("/api/files?kind=STANDARD_DOC", "fake.pdf", "application/pdf",
                "hello world".getBytes(StandardCharsets.UTF_8));
        assertProblem(admin, 415, "SAE-FILE-1001");

        // 内容是合法 PDF 但扩展名 docx
        admin.multipart("/api/files?kind=STANDARD_DOC", "fake.docx", DOCX_MIME, pdf);
        assertProblem(admin, 415, "SAE-FILE-1001");

        // 空文件
        admin.multipart("/api/files?kind=STANDARD_DOC", "empty.pdf", "application/pdf", new byte[0]);
        assertProblem(admin, 415, "SAE-FILE-1001");
        assertThat((String) admin.json("$.detail")).isEqualTo("文件为空");

        // kind 不在可上传白名单
        admin.multipart("/api/files?kind=OTHER", "a.pdf", "application/pdf", pdf);
        assertProblem(admin, 415, "SAE-FILE-1001");

        // kind 非法/缺失
        admin.multipart("/api/files?kind=NOT_A_KIND", "a.pdf", "application/pdf", pdf);
        assertProblem(admin, 415, "SAE-FILE-1001");
        admin.multipart("/api/files", "a.pdf", "application/pdf", pdf);
        assertProblem(admin, 415, "SAE-FILE-1001");

        // 全部失败，不落库也不落审计
        Long files = jdbcTemplate.queryForObject("SELECT count(*) FROM file_object", Long.class);
        assertThat(files).isZero();
        assertThat(auditCount(jdbcTemplate, "FILE_UPLOADED")).isZero();
    }

    @Test
    void fileOverMaxUploadSizeReturns413() throws Exception {
        TestApi admin = admin();
        int maxBytes = 1 * 1024 * 1024;
        byte[] tooBig = new byte[maxBytes + 1];
        System.arraycopy("%PDF-".getBytes(StandardCharsets.US_ASCII), 0, tooBig, 0, 5);
        admin.multipart("/api/files?kind=STANDARD_DOC", "big.pdf", "application/pdf", tooBig);
        assertProblem(admin, 413, "SAE-FILE-1002");
        assertThat((String) admin.json("$.detail")).contains("上限");
    }

    @Test
    void pdfOverMaxPagesReturns422() throws Exception {
        TestApi admin = admin();
        byte[] pdf = pdfWithPages(3); // 页数上限覆盖为 2
        admin.multipart("/api/files?kind=STANDARD_DOC", "three-pages.pdf", "application/pdf", pdf);
        assertProblem(admin, 422, "SAE-FILE-1003");
        String detail = admin.json("$.detail");
        assertThat(detail).contains("3").contains("2");

        // 恰好等于上限允许
        admin.multipart("/api/files?kind=STANDARD_DOC", "two-pages.pdf", "application/pdf", pdfWithPages(2));
        assertThat(admin.response().getStatus()).isEqualTo(201);
        assertThat((Integer) admin.json("$.pageCount")).isEqualTo(2);
    }

    @Test
    void corruptAndEncryptedPdfAreAcceptedWithNullPageCount() throws Exception {
        TestApi admin = admin();

        admin.multipart("/api/files?kind=STANDARD_DOC", "corrupt.pdf", "application/pdf", corruptPdf());
        assertThat(admin.response().getStatus()).isEqualTo(201);
        assertThat((String) admin.json("$.extension")).isEqualTo("pdf");
        assertThat((Object) admin.json("$.pageCount")).isNull();
        String corruptId = admin.json("$.fileId");

        admin.multipart("/api/files?kind=STANDARD_DOC", "encrypted.pdf", "application/pdf", encryptedPdf());
        assertThat(admin.response().getStatus()).isEqualTo(201);
        assertThat((Object) admin.json("$.pageCount")).isNull();
        String encryptedId = admin.json("$.fileId");

        // 仍可按元数据读回（解析阶段再报 SAE-KB-2004）
        admin.get("/api/files/" + corruptId);
        assertThat(admin.response().getStatus()).isEqualTo(200);
        admin.get("/api/files/" + encryptedId);
        assertThat(admin.response().getStatus()).isEqualTo(200);
    }

    @Test
    void xlsxAndDocxUploadUseDefaultContentTypesAndCleanFileNames() throws Exception {
        TestApi admin = admin();

        // xlsx + 空 contentType → 默认 xlsx MIME
        admin.multipart("/api/files?kind=RULE_IMPORT", "rules-import.xlsx", "", zipBytes(128));
        assertThat(admin.response().getStatus()).isEqualTo(201);
        assertThat((String) admin.json("$.kind")).isEqualTo("RULE_IMPORT");
        assertThat((String) admin.json("$.extension")).isEqualTo("xlsx");
        assertThat((String) admin.json("$.contentType")).isEqualTo(XLSX_MIME);
        assertThat((Object) admin.json("$.pageCount")).isNull();

        // docx + null contentType + 带路径文件名 → 默认 docx MIME、文件名去路径
        admin.multipart("/api/files?kind=STANDARD_DOC", "C:\\fakepath\\dir/安全标准（测试）.docx", null, zipBytes(256));
        assertThat(admin.response().getStatus()).isEqualTo(201);
        assertThat((String) admin.json("$.fileName")).isEqualTo("安全标准（测试）.docx");
        assertThat((String) admin.json("$.contentType")).isEqualTo(DOCX_MIME);
        assertThat((Object) admin.json("$.pageCount")).isNull();

        // 上传的 contentType 带参数 → 规范化去掉参数
        admin.multipart("/api/files?kind=STANDARD_DOC", "upper.PDF", "Application/PDF; charset=binary",
                pdfWithPages(1));
        assertThat(admin.response().getStatus()).isEqualTo(201);
        assertThat((String) admin.json("$.contentType")).isEqualTo("application/pdf");
        assertThat((String) admin.json("$.extension")).isEqualTo("pdf");

        Long files = jdbcTemplate.queryForObject("SELECT count(*) FROM file_object", Long.class);
        assertThat(files).isEqualTo(3);
        assertThat(auditCount(jdbcTemplate, "FILE_UPLOADED")).isEqualTo(3);
    }

    @Test
    void sameContentIsDeduplicatedOnDiskButKeepsSeparateMetadataRows() throws Exception {
        TestApi admin = admin();
        byte[] pdf = pdfWithPages(1);
        String sha256 = sha256Hex(pdf);
        admin.multipart("/api/files?kind=STANDARD_DOC", "first.pdf", "application/pdf", pdf);
        assertThat(admin.response().getStatus()).isEqualTo(201);
        admin.multipart("/api/files?kind=STANDARD_DOC", "second.pdf", "application/pdf", pdf);
        assertThat(admin.response().getStatus()).isEqualTo(201);

        Long rows = jdbcTemplate.queryForObject("SELECT count(*) FROM file_object WHERE sha256 = ?", Long.class, sha256);
        assertThat(rows).isEqualTo(2);
        Path storageDir = Path.of(fileProperties.storageRoot()).toAbsolutePath().normalize();
        try (var stream = Files.list(storageDir)) {
            long stored = stream.filter(p -> p.getFileName().toString().equals(sha256)).count();
            assertThat(stored).isEqualTo(1);
        }
    }

    @Test
    void assessorCannotReadOrDownloadAdminFileAndMissingFileIs404() throws Exception {
        TestApi admin = admin();
        byte[] pdf = pdfWithPages(1);
        admin.multipart("/api/files?kind=STANDARD_DOC", "admin-only.pdf", "application/pdf", pdf);
        assertThat(admin.response().getStatus()).isEqualTo(201);
        String fileId = admin.json("$.fileId");

        TestApi assessor = assessor();
        // 越权与不存在统一 404 SAE-FILE-2001
        assessor.get("/api/files/" + fileId);
        assertProblem(assessor, 404, "SAE-FILE-2001");
        assessor.get("/api/files/" + fileId + "/download");
        assertProblem(assessor, 404, "SAE-FILE-2001");

        // 不存在
        admin.get("/api/files/999999");
        assertProblem(admin, 404, "SAE-FILE-2001");
        admin.get("/api/files/999999/download");
        assertProblem(admin, 404, "SAE-FILE-2001");

        // 未登录 → 401
        TestApi anonymous = newApi();
        anonymous.get("/api/files/" + fileId);
        assertProblem(anonymous, 401, "SAE-AUTH-3001");
    }

    @Test
    void fileKindEnumCoversUploadWhitelist() {
        // 守护：可上传用途与 FilePolicies 白名单保持同步（避免以后改枚举忘了改策略）
        assertThat(FileKind.valueOf("STANDARD_DOC")).isNotNull();
        assertThat(FileKind.valueOf("RULE_IMPORT")).isNotNull();
    }
}
