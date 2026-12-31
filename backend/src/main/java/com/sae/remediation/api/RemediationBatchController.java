package com.sae.remediation.api;

import com.sae.batch.api.JobDto;
import com.sae.remediation.api.dto.BatchPreviewDto;
import com.sae.remediation.app.RemediationBatchAppService;
import java.nio.charset.StandardCharsets;
import java.util.Map;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * F4-2 批量整改接口（m6-spec §1；错误码 SAE-REM-*，登录即可，模块内做归属校验）：
 *
 * <ul>
 *   <li>GET /api/remediations/batch/template → 200 xlsx 模板下载；</li>
 *   <li>POST /api/remediations/batch/preview {fileId} → 200 BatchPreviewDto（同步解析+逐行校验，不写库）；</li>
 *   <li>POST /api/remediations/batch {fileId} + Header Idempotency-Key（必填）→ 202 JobDto；</li>
 *   <li>GET /api/remediations/batch/{jobId}/error-report → 200 xlsx（行号/列名/原因/原始内容）；
 *       无失败行 → 404 SAE-REM-2001；</li>
 *   <li>GET /api/remediations/batch/{jobId}/result-export → 200 xlsx（行号/问题单ID/状态/整改方案ID/版本/错误原因）；
 *       任务未结束 → 409 SAE-REM-2006。</li>
 * </ul>
 */
@RestController
public class RemediationBatchController {

    private static final MediaType XLSX_MEDIA_TYPE =
            MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final RemediationBatchAppService appService;

    public RemediationBatchController(RemediationBatchAppService appService) {
        this.appService = appService;
    }

    /** 下载批量整改 xlsx 模板。 */
    @GetMapping("/api/remediations/batch/template")
    public ResponseEntity<byte[]> template() {
        return xlsx(appService.template(), "批量整改导入模板.xlsx");
    }

    /** 预览：同步解析 + 逐行校验（不写库不生成）。 */
    @PostMapping("/api/remediations/batch/preview")
    public BatchPreviewDto preview(@RequestBody(required = false) Map<String, Object> body) {
        return appService.preview(fileIdOf(body));
    }

    /** 提交批量任务（Idempotency-Key 必填）→ 202 JobDto（type=REMEDIATION_BATCH）。 */
    @PostMapping("/api/remediations/batch")
    public ResponseEntity<JobDto> submit(@RequestHeader(value = "Idempotency-Key", required = false) String idempotencyKey,
                                         @RequestBody(required = false) Map<String, Object> body) {
        JobDto job = appService.submit(fileIdOf(body), idempotencyKey);
        return ResponseEntity.accepted().body(job);
    }

    /** 错误报告下载（xlsx）；无失败行 → 404 SAE-REM-2001。 */
    @GetMapping("/api/remediations/batch/{jobId}/error-report")
    public ResponseEntity<byte[]> errorReport(@PathVariable String jobId) {
        RemediationBatchAppService.ExportResult result = appService.errorReport(jobId);
        return xlsx(result.content(), result.fileName());
    }

    /** 结果导出下载（xlsx）；任务未结束 → 409 SAE-REM-2006。 */
    @GetMapping("/api/remediations/batch/{jobId}/result-export")
    public ResponseEntity<byte[]> resultExport(@PathVariable String jobId) {
        RemediationBatchAppService.ExportResult result = appService.resultExport(jobId);
        return xlsx(result.content(), result.fileName());
    }

    // ------------------------------------------------------------------ 内部

    private static String fileIdOf(Map<String, Object> body) {
        if (body == null || body.get("fileId") == null) {
            return null; // fileId 缺失由应用层统一按 SAE-REM-1001 返回（带 fieldErrors）
        }
        return String.valueOf(body.get("fileId"));
    }

    private static ResponseEntity<byte[]> xlsx(byte[] bytes, String fileName) {
        // filename(name, UTF_8) 同时输出 filename 与 filename*（RFC 5987），中文文件名浏览器兼容
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename(fileName, StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.status(HttpStatus.OK)
                .contentType(XLSX_MEDIA_TYPE)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header("X-Content-Type-Options", "nosniff")
                .contentLength(bytes.length)
                .body(bytes);
    }
}
