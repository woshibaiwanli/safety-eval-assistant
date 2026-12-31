package com.sae.remediation.api;

import com.sae.common.api.PageResponse;
import com.sae.remediation.api.dto.RemediationCreateRequest;
import com.sae.remediation.api.dto.RemediationDto;
import com.sae.remediation.api.dto.RemediationUpdateRequest;
import com.sae.remediation.app.RemediationAppService;
import java.nio.charset.StandardCharsets;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * F4-1 单条整改接口（m5-spec §B4；错误码 SAE-REM-*）：
 *
 * <ul>
 *   <li>POST /api/remediations（登录）→ 201 RemediationDto（AI 失败按映射透传 SAE-AI-4001..4005）；</li>
 *   <li>GET /api/remediations?projectId&amp;mine&amp;page&amp;pageSize（登录；非 ADMIN 强制 mine）→ 200 PageResponse；</li>
 *   <li>GET /api/remediations/{id}（本人或 ADMIN，否则 404）→ 200 RemediationDto（含版本历史）；</li>
 *   <li>PATCH /api/remediations/{id}（If-Match 必带）→ 200 RemediationDto（新版本）；</li>
 *   <li>POST /api/remediations/{id}/export → 200 docx 流（Content-Disposition RFC 5987）。</li>
 * </ul>
 *
 * <p>权限：全部登录即可（模块内做归属校验，越权/不存在统一 404 SAE-REM-2001）；
 * 入参校验在应用层完成，控制器不做业务判断。</p>
 */
@RestController
public class RemediationController {

    private static final MediaType DOCX_MIME_TYPE = MediaType
            .parseMediaType("application/vnd.openxmlformats-officedocument.wordprocessingml.document");

    private final RemediationAppService appService;

    public RemediationController(RemediationAppService appService) {
        this.appService = appService;
    }

    /** 生成整改方案 → 201 RemediationDto。 */
    @PostMapping("/api/remediations")
    public ResponseEntity<RemediationDto> create(@RequestBody(required = false) RemediationCreateRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(appService.create(request));
    }

    /** 整改方案列表（登录即可；非 ADMIN 强制 mine=true）。 */
    @GetMapping("/api/remediations")
    public PageResponse<RemediationDto> list(@RequestParam(required = false) String projectId,
                                             @RequestParam(required = false) Boolean mine,
                                             @RequestParam(required = false) Integer page,
                                             @RequestParam(required = false) Integer pageSize) {
        return appService.list(projectId, mine, page, pageSize);
    }

    /** 整改方案详情（含版本历史）；不存在或无权访问 → 404 SAE-REM-2001。 */
    @GetMapping("/api/remediations/{id}")
    public RemediationDto detail(@PathVariable String id) {
        return appService.detail(parseId(id));
    }

    /** 编辑措施（三组整体替换）→ 新版本；If-Match 缺失 400、冲突 409 SAE-REM-2004。 */
    @PatchMapping("/api/remediations/{id}")
    public RemediationDto update(@PathVariable String id,
                                 @RequestHeader(value = "If-Match", required = false) String ifMatch,
                                 @RequestBody(required = false) RemediationUpdateRequest request) {
        return appService.update(parseId(id),
                com.sae.common.api.IfMatch.require(ifMatch), request);
    }

    /** 导出 docx：Content-Disposition RFC 5987「整改方案-&lt;issueId&gt;-v&lt;N&gt;.docx」。 */
    @PostMapping("/api/remediations/{id}/export")
    public ResponseEntity<byte[]> export(@PathVariable String id) {
        RemediationAppService.ExportResult result = appService.export(parseId(id));
        // filename(name, UTF_8) 同时输出 filename="..." 与 filename*=UTF-8''...，中文文件名按 RFC 5987 编码
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(result.fileName(), StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .contentType(DOCX_MIME_TYPE)
                .body(result.content());
    }

    /** 路径 id 严格解析（非数字按不存在处理 → 404 SAE-REM-2001）。 */
    private static long parseId(String raw) {
        Long id = RemediationAppService.parseLongStrict(raw);
        if (id == null || id <= 0) {
            throw new com.sae.common.domain.ApiException(com.sae.common.domain.ErrorCode.REM_2001,
                    "整改方案不存在：" + raw);
        }
        return id;
    }
}
