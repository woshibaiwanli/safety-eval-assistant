package com.sae.file.domain;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import org.junit.jupiter.api.Test;

/** FilePolicies 纯逻辑单测（不启动 Spring）：用途白名单、扩展名、魔数、大小边界、文件名清理。 */
class FilePoliciesTest {

    private static byte[] pdf(int size) {
        byte[] bytes = new byte[size];
        byte[] magic = "%PDF-".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(magic, 0, bytes, 0, Math.min(magic.length, size));
        return bytes;
    }

    private static byte[] zip(int size) {
        byte[] bytes = new byte[size];
        if (size > 0) {
            bytes[0] = 0x50;
        }
        if (size > 1) {
            bytes[1] = 0x4B;
        }
        if (size > 2) {
            bytes[2] = 0x03;
        }
        if (size > 3) {
            bytes[3] = 0x04;
        }
        return bytes;
    }

    private static void assertCode(Runnable action, ErrorCode expected) {
        assertThatThrownBy(action::run).isInstanceOfSatisfying(ApiException.class,
                ex -> assertThat(ex.errorCode()).isEqualTo(expected));
    }

    @Test
    void allowedExtensionsFollowKindWhitelist() {
        assertThat(FilePolicies.allowedExtensions("STANDARD_DOC")).containsExactlyInAnyOrder("pdf", "docx");
        assertThat(FilePolicies.allowedExtensions("RULE_IMPORT")).containsExactly("xlsx");
        assertThat(FilePolicies.allowedExtensions("EXPORT")).isEmpty();
        assertThat(FilePolicies.allowedExtensions("EVIDENCE")).isEmpty();
        assertThat(FilePolicies.allowedExtensions("OTHER")).isEmpty();
        assertThat(FilePolicies.allowedExtensions(null)).isEmpty();
        assertThat(FilePolicies.allowedExtensions("pdf")).isEmpty();
    }

    @Test
    void extractExtensionIsCaseInsensitiveAndIgnoresPath() {
        assertThat(FilePolicies.extractExtension("报告.PDF")).isEqualTo("pdf");
        assertThat(FilePolicies.extractExtension("C:\\fakepath\\dir/report.docx")).isEqualTo("docx");
        assertThat(FilePolicies.extractExtension("noext")).isEmpty();
        assertThat(FilePolicies.extractExtension("trailing.")).isEmpty();
        assertThat(FilePolicies.extractExtension(null)).isEmpty();
    }

    @Test
    void magicBytesMustMatchExtension() {
        assertThat(FilePolicies.magicMatches("pdf", pdf(16))).isTrue();
        assertThat(FilePolicies.magicMatches("docx", zip(16))).isTrue();
        assertThat(FilePolicies.magicMatches("xlsx", zip(16))).isTrue();
        // 扩展名与魔数不符
        assertThat(FilePolicies.magicMatches("pdf", zip(16))).isFalse();
        assertThat(FilePolicies.magicMatches("docx", pdf(16))).isFalse();
        assertThat(FilePolicies.magicMatches("xlsx", pdf(16))).isFalse();
        // 太短
        assertThat(FilePolicies.magicMatches("pdf", "%PDF".getBytes(StandardCharsets.US_ASCII))).isFalse();
        assertThat(FilePolicies.magicMatches("docx", new byte[]{0x50, 0x4B, 0x03})).isFalse();
        assertThat(FilePolicies.magicMatches("pdf", null)).isFalse();
    }

    @Test
    void validateUploadAcceptsPdfAndDocxForStandardDoc() {
        FilePolicies.ValidatedUpload pdfUpload =
                FilePolicies.validateUpload("STANDARD_DOC", "安全标准.pdf", pdf(1024), 20);
        assertThat(pdfUpload.fileName()).isEqualTo("安全标准.pdf");
        assertThat(pdfUpload.extension()).isEqualTo("pdf");

        FilePolicies.ValidatedUpload docxUpload =
                FilePolicies.validateUpload("STANDARD_DOC", "C:\\fakepath\\安全标准.DOCX", zip(2048), 20);
        assertThat(docxUpload.fileName()).isEqualTo("安全标准.DOCX");
        assertThat(docxUpload.extension()).isEqualTo("docx");

        FilePolicies.ValidatedUpload xlsxUpload =
                FilePolicies.validateUpload("RULE_IMPORT", "rules-import.xlsx", zip(512), 20);
        assertThat(xlsxUpload.fileName()).isEqualTo("rules-import.xlsx");
        assertThat(xlsxUpload.extension()).isEqualTo("xlsx");
    }

    @Test
    void validateUploadRejectsUnsupportedKind() {
        assertCode(() -> FilePolicies.validateUpload("OTHER", "a.pdf", pdf(16), 20), ErrorCode.FILE_1001);
        assertCode(() -> FilePolicies.validateUpload("EXPORT", "a.pdf", pdf(16), 20), ErrorCode.FILE_1001);
        assertCode(() -> FilePolicies.validateUpload(null, "a.pdf", pdf(16), 20), ErrorCode.FILE_1001);
        // 用途与扩展名交叉不允许：STANDARD_DOC 不能传 xlsx，RULE_IMPORT 只能传 xlsx
        assertCode(() -> FilePolicies.validateUpload("STANDARD_DOC", "a.xlsx", zip(16), 20), ErrorCode.FILE_1001);
        assertCode(() -> FilePolicies.validateUpload("RULE_IMPORT", "a.pdf", pdf(16), 20), ErrorCode.FILE_1001);
        assertCode(() -> FilePolicies.validateUpload("RULE_IMPORT", "a.docx", zip(16), 20), ErrorCode.FILE_1001);
        assertCode(() -> FilePolicies.validateUpload("STANDARD_DOC", "noext", pdf(16), 20), ErrorCode.FILE_1001);
    }

    @Test
    void validateUploadRejectsMagicMismatch() {
        assertCode(() -> FilePolicies.validateUpload("STANDARD_DOC", "fake.pdf", "not a pdf".getBytes(StandardCharsets.UTF_8), 20),
                ErrorCode.FILE_1001);
        assertCode(() -> FilePolicies.validateUpload("STANDARD_DOC", "fake.docx", pdf(16), 20), ErrorCode.FILE_1001);
        assertCode(() -> FilePolicies.validateUpload("RULE_IMPORT", "fake.xlsx", pdf(16), 20), ErrorCode.FILE_1001);
    }

    @Test
    void emptyFileIsRejectedWithEmptyDetail() {
        assertThatThrownBy(() -> FilePolicies.validateUpload("STANDARD_DOC", "empty.pdf", new byte[0], 20))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(ErrorCode.FILE_1001);
                    assertThat(ex.getMessage()).isEqualTo("文件为空");
                    assertThat(ex.errorCode().httpStatus()).isEqualTo(415);
                });
        assertCode(() -> FilePolicies.validateUpload("STANDARD_DOC", "null.pdf", null, 20), ErrorCode.FILE_1001);
    }

    @Test
    void sizeUpperBoundIsInclusiveAndExceedingIs413() {
        int limitMb = 1;
        int limitBytes = limitMb * 1024 * 1024;
        // 恰好等于上限：允许
        FilePolicies.ValidatedUpload ok =
                FilePolicies.validateUpload("STANDARD_DOC", "edge.pdf", pdf(limitBytes), limitMb);
        assertThat(ok.extension()).isEqualTo("pdf");
        // 超过 1 字节：413 SAE-FILE-1002
        byte[] tooBig = Arrays.copyOf(pdf(limitBytes), limitBytes + 1);
        assertThatThrownBy(() -> FilePolicies.validateUpload("STANDARD_DOC", "big.pdf", tooBig, limitMb))
                .isInstanceOfSatisfying(ApiException.class, ex -> {
                    assertThat(ex.errorCode()).isEqualTo(ErrorCode.FILE_1002);
                    assertThat(ex.errorCode().httpStatus()).isEqualTo(413);
                    assertThat(ex.getMessage()).contains("1 MB");
                });
    }

    @Test
    void sanitizeFileNameStripsPathControlsAndKeepsExtensionWhenTruncating() {
        // 去目录路径
        assertThat(FilePolicies.sanitizeFileName("C:\\fakepath\\dir/规范.pdf", "pdf")).isEqualTo("规范.pdf");
        assertThat(FilePolicies.sanitizeFileName("../../etc/passwd.pdf", "pdf")).isEqualTo("passwd.pdf");
        // 去控制字符与首尾空白、双引号
        assertThat(FilePolicies.sanitizeFileName("  报\u0000告\u001f.pdf  ", "pdf")).isEqualTo("报告.pdf");
        assertThat(FilePolicies.sanitizeFileName("\"quoted\".pdf", "pdf")).isEqualTo("quoted.pdf");
        // 空名/点/空引用 → upload.<ext>
        assertThat(FilePolicies.sanitizeFileName(null, "pdf")).isEqualTo("upload.pdf");
        assertThat(FilePolicies.sanitizeFileName("   ", "docx")).isEqualTo("upload.docx");
        assertThat(FilePolicies.sanitizeFileName("path/", "xlsx")).isEqualTo("upload.xlsx");
        assertThat(FilePolicies.sanitizeFileName("..", "pdf")).isEqualTo("upload.pdf");
        // 超长：截断主体但保留扩展名，总长恰为 200
        String longName = "长".repeat(260) + ".pdf";
        String cleaned = FilePolicies.sanitizeFileName(longName, "pdf");
        assertThat(cleaned).hasSize(FilePolicies.MAX_FILE_NAME_LENGTH);
        assertThat(cleaned).endsWith(".pdf");
        // 正常长度原样保留
        assertThat(FilePolicies.sanitizeFileName("陆上风电评估标准（合成）.docx", "docx"))
                .isEqualTo("陆上风电评估标准（合成）.docx");
    }

    @Test
    void validateUploadReturnsSanitizedFileName() {
        FilePolicies.ValidatedUpload upload =
                FilePolicies.validateUpload("STANDARD_DOC", "  C:\\fakepath\\\t.pdf  ", pdf(64), 20);
        // 原始名去路径后只剩控制字符/扩展名：主体被清理后保留清理结果（非空即原样）
        assertThat(upload.extension()).isEqualTo("pdf");
        assertThat(upload.fileName()).isEqualTo(".pdf");

        // 文件名为空时无法确定扩展名 → 按类型不支持拒绝（清理为 upload.<ext> 的兜底由 sanitizeFileName 覆盖）
        assertCode(() -> FilePolicies.validateUpload("STANDARD_DOC", null, pdf(64), 20), ErrorCode.FILE_1001);
    }
}
