package com.sae.kb.api;

import com.sae.auth.api.CurrentUser;
import com.sae.auth.api.CurrentUserProvider;
import com.sae.batch.api.JobDto;
import com.sae.common.api.IfMatch;
import com.sae.common.api.PageResponse;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;
import com.sae.file.api.FileDto;
import com.sae.kb.api.dto.ApplyTagsRequest;
import com.sae.kb.api.dto.ApplyTagsResult;
import com.sae.kb.api.dto.ClauseDto;
import com.sae.kb.api.dto.CreateClauseRequest;
import com.sae.kb.api.dto.CreateDocumentRequest;
import com.sae.kb.api.dto.CreateVersionRequest;
import com.sae.kb.api.dto.DeactivatePreviewDto;
import com.sae.kb.api.dto.DeactivatePreviewRequest;
import com.sae.kb.api.dto.DeactivateRequest;
import com.sae.kb.api.dto.DeactivateResultDto;
import com.sae.kb.api.dto.DocumentDetailDto;
import com.sae.kb.api.dto.DocumentDto;
import com.sae.kb.api.dto.MergeClauseRequest;
import com.sae.kb.api.dto.ParseRequest;
import com.sae.kb.api.dto.PublishCheckDto;
import com.sae.kb.api.dto.PublishRequest;
import com.sae.kb.api.dto.SplitClauseRequest;
import com.sae.kb.api.dto.SplitResultDto;
import com.sae.kb.api.dto.UpdateClauseRequest;
import com.sae.kb.api.dto.UpdateDocumentRequest;
import com.sae.kb.api.dto.UpdateVersionRequest;
import com.sae.kb.api.dto.VersionDto;
import com.sae.kb.app.ClauseAppService;
import com.sae.kb.app.KbUploadService;
import com.sae.kb.app.StandardAppService;
import java.io.IOException;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

/**
 * 标准知识库接口（/api/kb）：题录、版本、上传解析、条款校对、发布校验与发布、停用/替代、重建切片。
 *
 * <p>权限：读接口登录即可（服务层保证非 ADMIN 看不到未发布内容，越权与不存在统一 404 SAE-KB-2001）；
 * 写接口全部 {@code @PreAuthorize("hasRole('ADMIN')")}（角色不足由全局 403 SAE-AUTH-3003 处理）。
 * 带 version 的资源写操作必须带 {@code If-Match}（{@link IfMatch#require} 解析，缺/非法 → 400 SYS-1001）。</p>
 */
@RestController
@RequestMapping("/api/kb")
public class KbDocumentController {

    private final StandardAppService standardAppService;
    private final ClauseAppService clauseAppService;
    private final KbUploadService uploadService;
    private final CurrentUserProvider currentUserProvider;

    public KbDocumentController(StandardAppService standardAppService, ClauseAppService clauseAppService,
                                KbUploadService uploadService, CurrentUserProvider currentUserProvider) {
        this.standardAppService = standardAppService;
        this.clauseAppService = clauseAppService;
        this.uploadService = uploadService;
        this.currentUserProvider = currentUserProvider;
    }

    // ================================================================== 文档（题录）

    @GetMapping("/documents")
    public PageResponse<DocumentDto> listDocuments(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String sourceType,
            @RequestParam(required = false) String effectStatus,
            @RequestParam(required = false) Boolean includeInactive,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer pageSize) {
        return standardAppService.list(keyword, sourceType, effectStatus, includeInactive, page, pageSize);
    }

    @PostMapping("/documents")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<DocumentDto> createDocument(@RequestBody CreateDocumentRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(standardAppService.createDocument(request));
    }

    @GetMapping("/documents/{docId}")
    public DocumentDetailDto getDocument(@PathVariable long docId) {
        return standardAppService.getDocument(docId);
    }

    @PatchMapping("/documents/{docId}")
    @PreAuthorize("hasRole('ADMIN')")
    public DocumentDto updateDocument(@PathVariable long docId,
                                      @RequestHeader(value = "If-Match", required = false) String ifMatch,
                                      @RequestBody UpdateDocumentRequest request) {
        return standardAppService.updateDocument(docId, IfMatch.require(ifMatch), request);
    }

    @PostMapping("/documents/{docId}/versions")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<VersionDto> createVersion(@PathVariable long docId,
                                                    @RequestBody CreateVersionRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(standardAppService.createVersion(docId, request));
    }

    // ================================================================== 版本

    @GetMapping("/versions/{vid}")
    public VersionDto getVersion(@PathVariable long vid) {
        return standardAppService.getVersion(vid);
    }

    @PatchMapping("/versions/{vid}")
    @PreAuthorize("hasRole('ADMIN')")
    public VersionDto updateVersion(@PathVariable long vid,
                                    @RequestHeader(value = "If-Match", required = false) String ifMatch,
                                    @RequestBody UpdateVersionRequest request) {
        return standardAppService.updateVersion(vid, IfMatch.require(ifMatch), request);
    }

    /** 上传并绑定源文件：非 DRAFT 在落盘前拦截（KB_2003）；multipart 字段名固定 file。 */
    @PostMapping(value = "/versions/{vid}/upload", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
    @PreAuthorize("hasRole('ADMIN')")
    public FileDto uploadSource(@PathVariable long vid,
                                @RequestParam(value = "file", required = false) MultipartFile file) {
        if (file == null) {
            throw new ApiException(ErrorCode.SYS_1001, "缺少上传文件字段 file",
                    List.of(FieldErrorItem.of("file", "缺少上传文件")));
        }
        byte[] bytes;
        try {
            bytes = file.getBytes();
        } catch (IOException ex) {
            throw new ApiException(ErrorCode.SYS_1001, "读取上传文件失败，请重试");
        }
        CurrentUser actor = currentUserProvider.requireCurrent();
        return uploadService.uploadSource(vid, bytes, file.getOriginalFilename(), file.getContentType(), actor);
    }

    /** 提交解析：202 JobDto；Idempotency-Key 可选。 */
    @PostMapping("/versions/{vid}/parse")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<JobDto> submitParse(@PathVariable long vid,
                                              @RequestHeader(value = "Idempotency-Key", required = false)
                                              String idempotencyKey,
                                              @RequestBody(required = false) ParseRequest request) {
        String fileId = request == null ? null : request.fileId();
        JobDto job = standardAppService.submitParse(vid, fileId, idempotencyKey);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(job);
    }

    // ================================================================== 条款

    /** 条款列表：view 参数接受但不影响返回（M2 校对与只读查看同结构）。 */
    @GetMapping("/versions/{vid}/clauses")
    public PageResponse<ClauseDto> listClauses(@PathVariable long vid,
                                               @RequestParam(required = false) String keyword,
                                               @RequestParam(required = false) String view,
                                               @RequestParam(required = false) Integer page,
                                               @RequestParam(required = false) Integer pageSize) {
        return clauseAppService.list(vid, keyword, page, pageSize);
    }

    @PostMapping("/versions/{vid}/clauses")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<ClauseDto> createClause(@PathVariable long vid,
                                                  @RequestBody CreateClauseRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(clauseAppService.create(vid, request));
    }

    @PostMapping("/versions/{vid}/apply-tags")
    @PreAuthorize("hasRole('ADMIN')")
    public ApplyTagsResult applyTags(@PathVariable long vid, @RequestBody ApplyTagsRequest request) {
        return standardAppService.applyTags(vid, request);
    }

    // ================================================================== 发布校验 / 发布

    @PostMapping("/versions/{vid}/publish-check")
    @PreAuthorize("hasRole('ADMIN')")
    public PublishCheckDto publishCheck(@PathVariable long vid) {
        return standardAppService.publishCheck(vid);
    }

    @PostMapping("/versions/{vid}/publish")
    @PreAuthorize("hasRole('ADMIN')")
    public VersionDto publish(@PathVariable long vid, @RequestBody(required = false) PublishRequest request) {
        String checkToken = request == null ? null : request.checkToken();
        String note = request == null ? null : request.note();
        return standardAppService.publish(vid, checkToken, note);
    }

    // ================================================================== 停用 / 替代

    @PostMapping("/versions/{vid}/deactivate-preview")
    @PreAuthorize("hasRole('ADMIN')")
    public DeactivatePreviewDto deactivatePreview(@PathVariable long vid,
                                                  @RequestBody(required = false) DeactivatePreviewRequest request) {
        String action = request == null ? null : request.action();
        String supersededBy = request == null ? null : request.supersededByVersionId();
        return standardAppService.deactivatePreview(vid, action, supersededBy);
    }

    @PostMapping("/versions/{vid}/deactivate")
    @PreAuthorize("hasRole('ADMIN')")
    public DeactivateResultDto deactivate(@PathVariable long vid,
                                          @RequestBody(required = false) DeactivateRequest request) {
        String confirmToken = request == null ? null : request.confirmToken();
        String reason = request == null ? null : request.reason();
        String action = request == null ? null : request.action();
        String supersededBy = request == null ? null : request.supersededByVersionId();
        return standardAppService.deactivate(vid, confirmToken, reason, action, supersededBy);
    }

    // ================================================================== 重建切片

    /** 提交重建切片任务：202 JobDto；body 可空。 */
    @PostMapping("/versions/{vid}/reindex")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<JobDto> reindex(@PathVariable long vid,
                                          @RequestHeader(value = "Idempotency-Key", required = false)
                                          String idempotencyKey) {
        JobDto job = standardAppService.reindex(vid, idempotencyKey);
        return ResponseEntity.status(HttpStatus.ACCEPTED).body(job);
    }

    // ================================================================== 单条款操作

    @PatchMapping("/clauses/{clauseId}")
    @PreAuthorize("hasRole('ADMIN')")
    public ClauseDto updateClause(@PathVariable long clauseId,
                                  @RequestHeader(value = "If-Match", required = false) String ifMatch,
                                  @RequestBody UpdateClauseRequest request) {
        return clauseAppService.update(clauseId, IfMatch.require(ifMatch), request);
    }

    @DeleteMapping("/clauses/{clauseId}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> deleteClause(@PathVariable long clauseId,
                                             @RequestHeader(value = "If-Match", required = false) String ifMatch) {
        clauseAppService.delete(clauseId, IfMatch.require(ifMatch));
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/clauses/{clauseId}/split")
    @PreAuthorize("hasRole('ADMIN')")
    public SplitResultDto splitClause(@PathVariable long clauseId,
                                      @RequestHeader(value = "If-Match", required = false) String ifMatch,
                                      @RequestBody SplitClauseRequest request) {
        return clauseAppService.split(clauseId, IfMatch.require(ifMatch), request);
    }

    @PostMapping("/clauses/{clauseId}/merge")
    @PreAuthorize("hasRole('ADMIN')")
    public ClauseDto mergeClause(@PathVariable long clauseId,
                                 @RequestHeader(value = "If-Match", required = false) String ifMatch,
                                 @RequestBody MergeClauseRequest request) {
        return clauseAppService.merge(clauseId, IfMatch.require(ifMatch), request);
    }
}
