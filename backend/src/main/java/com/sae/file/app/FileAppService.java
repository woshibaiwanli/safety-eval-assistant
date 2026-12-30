package com.sae.file.app;

import com.sae.audit.api.AuditActions;
import com.sae.audit.api.AuditCategory;
import com.sae.audit.api.AuditRecord;
import com.sae.audit.api.AuditRecorder;
import com.sae.auth.api.CurrentUser;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.file.api.FileContent;
import com.sae.file.api.FileDto;
import com.sae.file.api.FileKind;
import com.sae.file.api.FileMeta;
import com.sae.file.api.FileService;
import com.sae.file.domain.FilePolicies;
import com.sae.file.domain.FileStorage;
import com.sae.file.infra.FileObjectRepository;
import com.sae.file.infra.FileObjectRepository.FileRow;
import com.sae.file.infra.FileProperties;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.apache.pdfbox.Loader;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * 文件用例：上传落盘（校验 + 去重 + 审计）、鉴权下载、跨模块读取。
 *
 * <p>上传口径（契约 §4.1）：用途白名单 → 扩展名/魔数/大小 → 磁盘水位 → PDF 页数（加密/损坏的 PDF 允许入库但
 * pageCount 为 null，由解析阶段报 SAE-KB-2004）→ sha256 作为存储键落盘 → 写 file_object → 同事务写审计。</p>
 *
 * <p>权限口径：ADMIN 可访问任意文件；非 ADMIN 只能访问自己上传的文件，越权与不存在统一 404 SAE-FILE-2001。</p>
 */
@Service
public class FileAppService implements FileService {

    private static final Logger log = LoggerFactory.getLogger(FileAppService.class);
    private static final ZoneOffset DISPLAY_OFFSET = ZoneOffset.ofHours(8);

    private static final Map<String, String> DEFAULT_CONTENT_TYPES = Map.of(
            "pdf", "application/pdf",
            "docx", "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
            "xlsx", "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final FileStorage storage;
    private final FileObjectRepository files;
    private final FileProperties properties;
    private final AuditRecorder audit;

    public FileAppService(FileStorage storage, FileObjectRepository files, FileProperties properties,
                          AuditRecorder audit) {
        this.storage = storage;
        this.files = files;
        this.properties = properties;
        this.audit = audit;
    }

    @Override
    @Transactional
    public FileDto upload(byte[] bytes, String originalFilename, String contentType, FileKind kind, CurrentUser actor) {
        if (kind == null) {
            throw new ApiException(ErrorCode.FILE_1001, "缺少文件用途 kind");
        }
        FilePolicies.ValidatedUpload validated =
                FilePolicies.validateUpload(kind.name(), originalFilename, bytes, properties.maxUploadMb());
        ensureDiskSpace();
        Integer pageCount = "pdf".equals(validated.extension()) ? inspectPdf(bytes) : null;
        String sha256 = sha256Hex(bytes);
        // 同内容复用同一物理文件（storageKey = sha256）；put 幂等
        storage.put(sha256, bytes);
        long uploadedBy = parseUserId(actor);
        String normalizedType = normalizeContentType(contentType, validated.extension());
        FileRow row = files.insert(validated.fileName(), validated.extension(), normalizedType, bytes.length, sha256,
                kind, sha256, pageCount, uploadedBy);

        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("fileName", row.originalName());
        detail.put("sha256", row.sha256());
        detail.put("sizeBytes", row.sizeBytes());
        detail.put("kind", row.kind().name());
        detail.put("pageCount", row.pageCount());
        audit.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.FILE_UPLOADED,
                uploadedBy, actor.username(), "FILE", String.valueOf(row.id()),
                "上传文件 " + row.originalName() + "（" + row.kind().name() + "，" + row.sizeBytes() + " 字节）", detail));
        log.info("文件已入库 fileId={} kind={} size={} sha256={}", row.id(), row.kind(), row.sizeBytes(), row.sha256());
        return toDto(row);
    }

    @Override
    @Transactional(readOnly = true)
    public FileDto metadata(long fileId, CurrentUser actor) {
        return toDto(requireReadable(fileId, actor));
    }

    @Override
    @Transactional(readOnly = true)
    public FileContent download(long fileId, CurrentUser actor) {
        FileRow row = requireReadable(fileId, actor);
        byte[] bytes;
        try {
            bytes = storage.read(row.storageKey());
        } catch (IllegalStateException ex) {
            // 元数据在但物理文件丢失：按不存在处理，不泄漏存储路径
            throw notFound(fileId);
        }
        return new FileContent(row.originalName(), row.contentType(), row.sizeBytes(), bytes);
    }

    @Override
    @Transactional(readOnly = true)
    public FileMeta require(long fileId) {
        FileRow row = files.findById(fileId).orElseThrow(() -> notFound(fileId));
        return new FileMeta(row.id(), row.originalName(), row.extension(), row.contentType(), row.sizeBytes(),
                row.sha256(), row.kind(), row.pageCount(), row.uploadedBy());
    }

    @Override
    @Transactional(readOnly = true)
    public byte[] readBytes(long fileId) {
        FileRow row = files.findById(fileId).orElseThrow(() -> notFound(fileId));
        try {
            return storage.read(row.storageKey());
        } catch (IllegalStateException ex) {
            throw notFound(fileId);
        }
    }

    private FileRow requireReadable(long fileId, CurrentUser actor) {
        FileRow row = files.findById(fileId).orElseThrow(() -> notFound(fileId));
        if (!isAdmin(actor) && row.uploadedBy() != parseUserId(actor)) {
            throw notFound(fileId);
        }
        return row;
    }

    /** 磁盘水位：可用比例低于 (1 - diskWatermark) 即拒绝上传（413 SAE-FILE-1002）。 */
    private void ensureDiskSpace() {
        long total = storage.totalSpaceBytes();
        long usable = storage.usableSpaceBytes();
        if (total <= 0) {
            return;
        }
        double usableRatio = (double) usable / (double) total;
        double minUsableRatio = 1.0 - properties.diskWatermark();
        if (usableRatio < minUsableRatio) {
            log.warn("拒绝上传：存储空间不足 usable={} total={} ratio={} watermark={}", usable, total, usableRatio,
                    properties.diskWatermark());
            throw new ApiException(ErrorCode.FILE_1002, "服务器存储空间不足");
        }
    }

    /**
     * 用 PDFBox 读取页数：正常返回页数并校验上限（超限 422 SAE-FILE-1003）；
     * 加密（InvalidPasswordException）或损坏（IOException 等）返回 null——仍允许入库，由解析阶段报 SAE-KB-2004。
     */
    private Integer inspectPdf(byte[] bytes) {
        try (PDDocument document = Loader.loadPDF(bytes)) {
            int pages = document.getNumberOfPages();
            if (pages > properties.maxPdfPages()) {
                throw new ApiException(ErrorCode.FILE_1003,
                        "PDF 共 " + pages + " 页，超过上限 " + properties.maxPdfPages() + " 页");
            }
            return pages;
        } catch (InvalidPasswordException ex) {
            return null;
        } catch (ApiException ex) {
            throw ex;
        } catch (IOException | RuntimeException ex) {
            return null;
        }
    }

    /** 规范化上传的 Content-Type：去参数、转小写、长度与合法性校验，非法或为空时按扩展名给默认值。 */
    private static String normalizeContentType(String raw, String extension) {
        String fallback = DEFAULT_CONTENT_TYPES.getOrDefault(extension, MediaType.APPLICATION_OCTET_STREAM_VALUE);
        if (raw == null || raw.isBlank()) {
            return fallback;
        }
        String value = raw.trim();
        int semicolon = value.indexOf(';');
        if (semicolon >= 0) {
            value = value.substring(0, semicolon).trim();
        }
        value = value.toLowerCase(Locale.ROOT);
        if (value.isEmpty() || value.length() > 128) {
            return fallback;
        }
        try {
            MediaType.parseMediaType(value);
            return value;
        } catch (InvalidMediaTypeException ex) {
            return fallback;
        }
    }

    private static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(bytes));
        } catch (NoSuchAlgorithmException ex) {
            // JDK 必带 SHA-256，走到这里说明运行环境异常
            throw new IllegalStateException("当前运行环境不支持 SHA-256", ex);
        }
    }

    private static boolean isAdmin(CurrentUser actor) {
        return actor != null && actor.roles() != null && actor.roles().contains("ADMIN");
    }

    private static long parseUserId(CurrentUser actor) {
        if (actor == null || actor.userId() == null) {
            throw new IllegalStateException("缺少当前登录用户");
        }
        return Long.parseLong(actor.userId());
    }

    private static ApiException notFound(long fileId) {
        return new ApiException(ErrorCode.FILE_2001, "文件不存在或无权访问：" + fileId);
    }

    private static FileDto toDto(FileRow row) {
        return new FileDto(
                String.valueOf(row.id()),
                row.originalName(),
                row.contentType(),
                row.extension(),
                row.sizeBytes(),
                row.sha256(),
                row.kind().name(),
                row.pageCount(),
                String.valueOf(row.uploadedBy()),
                displayTime(row.createdAt()));
    }

    private static OffsetDateTime displayTime(OffsetDateTime utc) {
        return utc == null ? null : utc.withOffsetSameInstant(DISPLAY_OFFSET);
    }
}
