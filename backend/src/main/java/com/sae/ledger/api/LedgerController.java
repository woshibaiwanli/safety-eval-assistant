package com.sae.ledger.api;

import com.sae.common.api.PageResponse;
import com.sae.ledger.api.dto.LedgerDto;
import com.sae.ledger.api.dto.LedgerExportRequest;
import com.sae.ledger.api.dto.LedgerStatsDto;
import com.sae.ledger.app.LedgerAppService;
import java.nio.charset.StandardCharsets;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;
import org.springframework.http.ContentDisposition;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * 复核台账接口（契约 §B3；任何登录用户可读，未登录 401 SAE-AUTH-3001）：
 *
 * <ul>
 *   <li>GET /api/ledger → 200 PageResponse&lt;LedgerDto&gt;（默认不含作废）；</li>
 *   <li>GET /api/ledger/stats → 200 LedgerStatsDto（作废条目始终参与统计）；</li>
 *   <li>POST /api/ledger/export → 200 xlsx 流（行数超限 400 SAE-LEDGER-1002；头见下方 export 方法）。</li>
 * </ul>
 *
 * <p>入参校验在应用层完成（错误码 SAE-LEDGER-1001/1002），控制器不做业务判断。</p>
 */
@RestController
@RequestMapping("/api/ledger")
public class LedgerController {

    private static final MediaType XLSX =
            MediaType.parseMediaType("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet");

    private final LedgerAppService ledgerAppService;

    public LedgerController(LedgerAppService ledgerAppService) {
        this.ledgerAppService = ledgerAppService;
    }

    /** 台账分页列表（登录即可）：默认不含作废（includeVoided=false）。 */
    @GetMapping
    public PageResponse<LedgerDto> list(@RequestParam(required = false) String projectId,
                                        @RequestParam(required = false) String from,
                                        @RequestParam(required = false) String to,
                                        @RequestParam(required = false) String type,
                                        @RequestParam(required = false) String severity,
                                        @RequestParam(required = false) Boolean includeVoided,
                                        @RequestParam(required = false) String q,
                                        @RequestParam(required = false) Integer page,
                                        @RequestParam(required = false) Integer pageSize) {
        return ledgerAppService.list(projectId, from, to, type, severity, includeVoided, q, page, pageSize);
    }

    /** 台账统计（登录即可）：同筛选；作废条目始终参与统计。 */
    @GetMapping("/stats")
    public LedgerStatsDto stats(@RequestParam(required = false) String projectId,
                                @RequestParam(required = false) String from,
                                @RequestParam(required = false) String to,
                                @RequestParam(required = false) String type,
                                @RequestParam(required = false) String severity,
                                @RequestParam(required = false) Boolean includeVoided,
                                @RequestParam(required = false) String q) {
        return ledgerAppService.stats(projectId, from, to, type, severity, includeVoided, q);
    }

    /**
     * 导出台账 xlsx（登录即可）：body=同筛选。响应头：
     * <ul>
     *   <li>Content-Disposition：RFC 5987，文件名 {@code 台账-<yyyyMMdd-HHmmss>.xlsx}；</li>
     *   <li>X-Export-Rows：导出行数；</li>
     *   <li>X-Export-Scope：筛选摘要串；</li>
     *   <li>X-Generated-At：生成时间（+08:00）。</li>
     * </ul>
     */
    @PostMapping("/export")
    public ResponseEntity<byte[]> export(@RequestBody(required = false) LedgerExportRequest body) {
        LedgerAppService.LedgerExport export = ledgerAppService.export(body);
        // filename(name, UTF_8) 按 RFC 5987 输出 filename*=UTF-8''…（中文文件名）
        ContentDisposition disposition = ContentDisposition.attachment()
                .filename("台账-" + DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")
                        .format(export.generatedAt().truncatedTo(ChronoUnit.SECONDS)) + ".xlsx", StandardCharsets.UTF_8)
                .build();
        return ResponseEntity.ok()
                .contentType(XLSX)
                .header(HttpHeaders.CONTENT_DISPOSITION, disposition.toString())
                .header("X-Content-Type-Options", "nosniff")
                .header(HttpHeaders.CACHE_CONTROL, "private, no-store")
                .header("X-Export-Rows", String.valueOf(export.rows()))
                .header("X-Export-Scope", export.scope())
                .header("X-Generated-At", export.generatedAt().toString())
                .contentLength(export.bytes().length)
                .body(export.bytes());
    }
}
