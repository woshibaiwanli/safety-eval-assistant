package com.sae.rule.api;

import com.sae.auth.api.CurrentUser;
import com.sae.auth.api.CurrentUserProvider;
import com.sae.common.api.IfMatch;
import com.sae.common.api.PageResponse;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;
import com.sae.rule.api.dto.ImportRequest;
import com.sae.rule.api.dto.ImportResultDto;
import com.sae.rule.api.dto.RuleDto;
import com.sae.rule.app.RuleAppService;
import com.sae.rule.app.RuleImportService;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import org.springframework.http.CacheControl;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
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

/**
 * 评分规则接口（/api/rules）。
 *
 * <p>权限：写端点（创建/更新/删除/新建版本/发布/停用/导入/模板）仅 ADMIN（@PreAuthorize，非 ADMIN → 403 SAE-AUTH-3003）；
 * 列表与详情登录即可，服务层按角色过滤（ASSESSOR 仅见已发布当前版本，其余 404 SAE-RULE-2001）。
 * 写操作（PATCH/DELETE/publish/disable）必须带 {@code If-Match: <version>}（缺失 → 400 SAE-SYS-1001）。</p>
 */
@RestController
@RequestMapping("/api/rules")
public class RuleController {

    private static final MediaType XLSX_MEDIA_TYPE =
            MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");
    private static final String TEMPLATE_FILENAME = "rule-import-template.xlsx";

    private final RuleAppService ruleAppService;
    private final RuleImportService ruleImportService;
    private final CurrentUserProvider currentUserProvider;

    public RuleController(RuleAppService ruleAppService, RuleImportService ruleImportService,
                          CurrentUserProvider currentUserProvider) {
        this.ruleAppService = ruleAppService;
        this.ruleImportService = ruleImportService;
        this.currentUserProvider = currentUserProvider;
    }

    @GetMapping
    public PageResponse<RuleDto> list(
            @RequestParam(required = false) String keyword,
            @RequestParam(required = false) String state,
            @RequestParam(required = false) String level,
            @RequestParam(required = false) Long clauseId,
            @RequestParam(required = false) Integer page,
            @RequestParam(required = false) Integer pageSize) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        return ruleAppService.list(keyword, state, level, clauseId, page, pageSize, actor);
    }

    @PostMapping
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<RuleDto> create(@RequestBody Map<String, Object> body) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        RuleDto created = ruleAppService.create(body, actor);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @GetMapping("/{id}")
    public RuleDto get(@PathVariable long id) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        return ruleAppService.get(id, actor);
    }

    @PatchMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public RuleDto update(@PathVariable long id,
                          @RequestHeader(value = "If-Match", required = false) String ifMatch,
                          @RequestBody Map<String, Object> body) {
        int expectedVersion = IfMatch.require(ifMatch);
        CurrentUser actor = currentUserProvider.requireCurrent();
        return ruleAppService.update(id, expectedVersion, body, actor);
    }

    @DeleteMapping("/{id}")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<Void> delete(@PathVariable long id,
                                       @RequestHeader(value = "If-Match", required = false) String ifMatch) {
        int expectedVersion = IfMatch.require(ifMatch);
        CurrentUser actor = currentUserProvider.requireCurrent();
        ruleAppService.delete(id, expectedVersion, actor);
        return ResponseEntity.noContent().build();
    }

    @PostMapping("/{id}/new-version")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<RuleDto> newVersion(@PathVariable long id) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        RuleDto created = ruleAppService.newVersion(id, actor);
        return ResponseEntity.status(HttpStatus.CREATED).body(created);
    }

    @PostMapping("/{id}/publish")
    @PreAuthorize("hasRole('ADMIN')")
    public RuleDto publish(@PathVariable long id,
                           @RequestHeader(value = "If-Match", required = false) String ifMatch) {
        int expectedVersion = IfMatch.require(ifMatch);
        CurrentUser actor = currentUserProvider.requireCurrent();
        return ruleAppService.publish(id, expectedVersion, actor);
    }

    @PostMapping("/{id}/disable")
    @PreAuthorize("hasRole('ADMIN')")
    public RuleDto disable(@PathVariable long id,
                           @RequestHeader(value = "If-Match", required = false) String ifMatch) {
        int expectedVersion = IfMatch.require(ifMatch);
        CurrentUser actor = currentUserProvider.requireCurrent();
        return ruleAppService.disable(id, expectedVersion, actor);
    }

    @PostMapping("/import")
    @PreAuthorize("hasRole('ADMIN')")
    public ImportResultDto importRules(@RequestBody ImportRequest request) {
        long fileId = parseFileId(request == null ? null : request.fileId());
        boolean commit = request != null && Boolean.TRUE.equals(request.commit());
        CurrentUser actor = currentUserProvider.requireCurrent();
        return commit
                ? ruleImportService.importFile(fileId, true, actor)
                : ruleImportService.preview(fileId, actor);
    }

    @GetMapping("/import-template")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<byte[]> importTemplate() {
        byte[] bytes = ruleImportService.templateBytes();
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(TEMPLATE_FILENAME, StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .contentType(XLSX_MEDIA_TYPE)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header("X-Content-Type-Options", "nosniff")
                .cacheControl(CacheControl.noStore().cachePrivate())
                .contentLength(bytes.length)
                .body(bytes);
    }

    private static long parseFileId(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new ApiException(ErrorCode.SYS_1001, "缺少 fileId",
                    List.of(FieldErrorItem.of("fileId", "不能为空")));
        }
        long fileId;
        try {
            fileId = Long.parseLong(raw.trim());
        } catch (NumberFormatException ex) {
            throw new ApiException(ErrorCode.SYS_1001, "fileId 必须是数字字符串",
                    List.of(new FieldErrorItem("fileId", raw, "必须是非负整数")));
        }
        if (fileId <= 0) {
            throw new ApiException(ErrorCode.SYS_1001, "fileId 必须是数字字符串",
                    List.of(new FieldErrorItem("fileId", raw, "必须是非负整数")));
        }
        return fileId;
    }
}
