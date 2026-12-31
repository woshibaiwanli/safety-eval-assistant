package com.sae.file.domain;

import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import java.util.Locale;
import java.util.Set;

/**
 * 上传文件的纯规则校验（不依赖 Spring/JDBC，可直接单测）：用途→扩展名白名单、文件名清理、魔数、大小上限。
 *
 * <p>校验顺序：用途白名单 → 空文件（SAE-FILE-1001）→ 大小上限（SAE-FILE-1002，413）→ 扩展名白名单（1001）
 * → 扩展名与魔数一致（1001）。规则与错误码对齐契约 §4.1；页数上限（SAE-FILE-1003）需要 PDF 解析，放在 app 层。</p>
 *
 * <p>注意：本类位于 domain 包，只能使用 JDK 与 com.sae..domain 类型，因此用途用字符串（{@code FileKind.name()}）
 * 传入，而不是直接引用 api 包的枚举。</p>
 */
public final class FilePolicies {

    /** 清理后文件名最大长度（含扩展名）。 */
    public static final int MAX_FILE_NAME_LENGTH = 200;

    private static final byte[] PDF_MAGIC = {'%', 'P', 'D', 'F', '-'};
    private static final byte[] ZIP_MAGIC = {0x50, 0x4B, 0x03, 0x04};

    /** 校验通过后的规范化结果：清理后的文件名 + 小写扩展名（不带点）。 */
    public record ValidatedUpload(String fileName, String extension) {
    }

    private FilePolicies() {
    }

    /**
     * 某用途允许的扩展名（小写、不带点）。允许 STANDARD_DOC → pdf/docx、RULE_IMPORT → xlsx、
     * REMEDIATION_BATCH → xlsx/docx（M6 批量整改，魔数同为 PDF/ZIP 头）；
     * 其余用途（EXPORT/EVIDENCE/OTHER 或未知值/空）一律为空集合，表示不允许上传。
     */
    public static Set<String> allowedExtensions(String kind) {
        if ("STANDARD_DOC".equals(kind)) {
            return Set.of("pdf", "docx");
        }
        if ("RULE_IMPORT".equals(kind)) {
            return Set.of("xlsx");
        }
        if ("REMEDIATION_BATCH".equals(kind)) {
            return Set.of("xlsx", "docx");
        }
        return Set.of();
    }

    /**
     * 完整校验并返回规范化文件名/扩展名。
     *
     * @throws ApiException 文件为空/类型不支持/魔数不符 → SAE-FILE-1001（415）；超过大小上限 → SAE-FILE-1002（413）
     */
    public static ValidatedUpload validateUpload(String kind, String originalFilename, byte[] bytes, int maxUploadMb) {
        Set<String> allowed = allowedExtensions(kind);
        if (allowed.isEmpty()) {
            throw new ApiException(ErrorCode.FILE_1001, "该文件用途不允许上传：" + (kind == null ? "（未指定）" : kind));
        }
        if (bytes == null || bytes.length == 0) {
            throw new ApiException(ErrorCode.FILE_1001, "文件为空");
        }
        long maxBytes = (long) Math.max(maxUploadMb, 0) * 1024L * 1024L;
        if (bytes.length > maxBytes) {
            throw new ApiException(ErrorCode.FILE_1002, "文件大小超过上限（最大 " + maxUploadMb + " MB）");
        }
        String extension = extractExtension(originalFilename);
        if (extension.isEmpty() || !allowed.contains(extension)) {
            throw new ApiException(ErrorCode.FILE_1001,
                    "文件扩展名不支持，当前用途仅允许：" + String.join(" / ", allowed.stream().sorted().toList()));
        }
        if (!magicMatches(extension, bytes)) {
            throw new ApiException(ErrorCode.FILE_1001, "文件内容与扩展名不符（文件头魔数校验失败）");
        }
        return new ValidatedUpload(sanitizeFileName(originalFilename, extension), extension);
    }

    /** 取扩展名：去路径 → 取最后一个点之后 → 去空白转小写；无扩展名返回空串。 */
    public static String extractExtension(String filename) {
        if (filename == null) {
            return "";
        }
        String base = baseName(filename);
        int dot = base.lastIndexOf('.');
        if (dot < 0 || dot == base.length() - 1) {
            return "";
        }
        return base.substring(dot + 1).trim().toLowerCase(Locale.ROOT);
    }

    /** 魔数校验：pdf → 前 5 字节 {@code %PDF-}；docx/xlsx → 前 4 字节 ZIP 头 {@code 50 4B 03 04}。 */
    public static boolean magicMatches(String extension, byte[] bytes) {
        if (bytes == null || extension == null) {
            return false;
        }
        return switch (extension.toLowerCase(Locale.ROOT)) {
            case "pdf" -> startsWith(bytes, PDF_MAGIC);
            case "docx", "xlsx" -> startsWith(bytes, ZIP_MAGIC);
            default -> false;
        };
    }

    /**
     * 文件名清理：取基础名（去目录路径）→ 去控制字符 → 去双引号 → trim；
     * 空名用 {@code upload.<ext>}；超过 200 字符时截断主体并保留扩展名。
     */
    public static String sanitizeFileName(String originalFilename, String extension) {
        String ext = extension == null ? "" : extension.toLowerCase(Locale.ROOT);
        String defaultName = ext.isEmpty() ? "upload" : "upload." + ext;
        if (originalFilename == null) {
            return defaultName;
        }
        String name = stripControlChars(baseName(originalFilename)).replace("\"", "").trim();
        if (name.isEmpty() || ".".equals(name) || "..".equals(name)) {
            return defaultName;
        }
        if (name.length() > MAX_FILE_NAME_LENGTH) {
            String suffix = ext.isEmpty() ? "" : "." + ext;
            String stem = (!suffix.isEmpty() && name.toLowerCase(Locale.ROOT).endsWith(suffix))
                    ? name.substring(0, name.length() - suffix.length())
                    : name;
            int stemMax = Math.max(1, MAX_FILE_NAME_LENGTH - suffix.length());
            if (stem.length() > stemMax) {
                stem = stem.substring(0, stemMax);
            }
            name = stem + suffix;
        }
        return name;
    }

    private static String baseName(String filename) {
        int slash = Math.max(filename.lastIndexOf('/'), filename.lastIndexOf('\\'));
        return slash >= 0 ? filename.substring(slash + 1) : filename;
    }

    private static String stripControlChars(String value) {
        StringBuilder sb = new StringBuilder(value.length());
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!Character.isISOControl(c)) {
                sb.append(c);
            }
        }
        return sb.toString();
    }

    private static boolean startsWith(byte[] bytes, byte[] magic) {
        if (bytes == null || bytes.length < magic.length) {
            return false;
        }
        for (int i = 0; i < magic.length; i++) {
            if (bytes[i] != magic[i]) {
                return false;
            }
        }
        return true;
    }
}
