package com.sae.file.api;

import com.sae.auth.api.CurrentUser;
import com.sae.auth.api.CurrentUserProvider;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 文件接口：上传（STANDARD_DOC / RULE_IMPORT 仅 ADMIN；REMEDIATION_BATCH 登录即可，M6 批量整改）、
 * 元数据、鉴权下载（登录即可，权限在服务层判）。
 *
 * <p>上传 multipart 字段名固定 {@code file}，用途由查询参数 {@code kind} 指定；
 * CSRF 由全局 Spring Security 校验，本控制器不特判。下载响应带 nosniff 与 no-store，文件名同时给 filename 与 filename*。</p>
 */
@RestController
@RequestMapping("/api/files")
public class FileController {

    private final FileService fileService;
    private final CurrentUserProvider currentUserProvider;

    public FileController(FileService fileService, CurrentUserProvider currentUserProvider) {
        this.fileService = fileService;
        this.currentUserProvider = currentUserProvider;
    }

    @PostMapping(consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('ADMIN') or (#kind == 'REMEDIATION_BATCH')")
    public ResponseEntity<FileDto> upload(@RequestParam(value = "kind", required = false) String kind,
                                          @RequestParam(value = "file", required = false) MultipartFile file) {
        if (file == null) {
            throw new ApiException(ErrorCode.SYS_1001, "缺少上传文件字段 file",
                    List.of(FieldErrorItem.of("file", "缺少上传文件")));
        }
        FileKind fileKind = parseKind(kind);
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new ApiException(ErrorCode.SYS_1001, "读取上传文件失败，请重试");
        }
        CurrentUser actor = currentUserProvider.requireCurrent();
        FileDto dto = fileService.upload(bytes, file.getOriginalFilename(), file.getContentType(), fileKind, actor);
        return ResponseEntity.status(HttpStatus.CREATED).body(dto);
    }

    @GetMapping("/{fileId}")
    public FileDto metadata(@PathVariable long fileId) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        return fileService.metadata(fileId, actor);
    }

    @GetMapping("/{fileId}/download")
    public ResponseEntity<byte[]> download(@PathVariable long fileId) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        FileContent content = fileService.download(fileId, actor);
        MediaType mediaType;
        try {
            mediaType = MediaType.parseMediaType(content.contentType());
        } catch (RuntimeException ex) {
            mediaType = MediaType.APPLICATION_OCTET_STREAM;
        }
        // filename(name, UTF_8) 会同时输出 filename="..." 与 filename*=UTF-8''... 两份，兼容各浏览器
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(content.fileName(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .contentType(mediaType)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .contentLength(content.bytes().length)
                .body(content.bytes());
    }

    /** kind 缺失或非法统一按 SAE-FILE-1001（415，文件类型不支持）返回。 */
    private static FileKind parseKind(String kind) {
        if (kind == null || kind.isBlank()) {
            throw new ApiException(ErrorCode.FILE_1001, "缺少文件用途 kind 参数（允许 STANDARD_DOC / RULE_IMPORT / REMEDIATION_BATCH）",
                    List.of(FieldErrorItem.of("kind", "不能为空")));
        }
        try {
            return FileKind.valueOf(kind.trim());
        } catch (IllegalArgumentException ex) {
            throw new ApiException(ErrorCode.FILE_1001, "文件用途 kind 非法：" + kind,
                    List.of(FieldErrorItem.of("kind", "仅允许 STANDARD_DOC / RULE_IMPORT / REMEDIATION_BATCH")));
        }
    }
}
