package com.sae.kb.app;

import com.sae.batch.api.JobContext;
import com.sae.batch.api.JobHandler;
import com.sae.batch.api.JobPermanentException;
import com.sae.batch.api.JobTypes;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.file.api.FileKind;
import com.sae.file.api.FileMeta;
import com.sae.file.api.FileService;
import com.sae.kb.domain.ClauseSplitter;
import com.sae.kb.domain.KbParseException;
import com.sae.kb.domain.ParsedClause;
import com.sae.kb.domain.ParsedDocument;
import com.sae.kb.infra.DocxTextExtractor;
import com.sae.kb.infra.PdfTextExtractor;
import java.util.List;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * KB_PARSE 任务处理器：抽取文本 → 条款初切 → 回写草稿条款（在 worker 线程执行，不在 Spring 事务里）。
 *
 * <p>异常约定（重要）：</p>
 * <ul>
 *   <li>只 catch 明确的业务失败：{@link KbParseException}（加密/无文本/无条款/损坏）→ 版本写 FAILED(SAE-KB-2004) 并抛
 *       {@link JobPermanentException}（不重试）；{@link ApiException}（如文件丢失 FILE-2001）→ 版本写
 *       FAILED(SAE-JOB-4001) 并抛 {@link JobPermanentException}；</li>
 *   <li>不兜底 catch RuntimeException/Exception：batch 的租约失效异常（LeaseLostException）是运行时异常，
 *       必须原样上抛让 worker 放弃写终态；其它未预期异常也交给 worker 重试/失败；</li>
 *   <li>进入解析时 {@code markParsing} 发现版本不存在或已非草稿，直接抛 {@link JobPermanentException}
 *       （已发布版本不可被重新解析，也不改它的 parse_state）。</li>
 * </ul>
 */
@Component
public class KbParseJobHandler implements JobHandler {

    private static final Logger log = LoggerFactory.getLogger(KbParseJobHandler.class);

    private final StandardAppService standardAppService;
    private final FileService fileService;
    private final PdfTextExtractor pdfTextExtractor;
    private final DocxTextExtractor docxTextExtractor;

    public KbParseJobHandler(StandardAppService standardAppService, FileService fileService,
                             PdfTextExtractor pdfTextExtractor, DocxTextExtractor docxTextExtractor) {
        this.standardAppService = standardAppService;
        this.fileService = fileService;
        this.pdfTextExtractor = pdfTextExtractor;
        this.docxTextExtractor = docxTextExtractor;
    }

    @Override
    public String jobType() {
        return JobTypes.KB_PARSE;
    }

    @Override
    public void handle(JobContext ctx) {
        Long versionId = ctx.payloadLong("versionId");
        Long fileId = ctx.payloadLong("fileId");
        if (versionId == null || fileId == null) {
            throw new JobPermanentException("SAE-JOB-4001", "解析任务缺少 versionId 或 fileId 参数");
        }
        ctx.progressTotal(100);
        // 进入解析：仅草稿版本可解析；不存在 → SAE-KB-2001，已发布 → SAE-KB-2003（均为 JobPermanentException，原样上抛）
        standardAppService.markParsing(versionId);
        ctx.progressDone(10);
        if (ctx.cancelRequested()) {
            return;
        }
        try {
            FileMeta meta = fileService.require(fileId);
            String extension = meta.extension() == null ? "" : meta.extension().toLowerCase(Locale.ROOT);
            if (meta.kind() != FileKind.STANDARD_DOC || (!"pdf".equals(extension) && !"docx".equals(extension))) {
                throw new ApiException(ErrorCode.FILE_1001, "解析只接受 PDF/DOCX 格式的标准文档");
            }
            byte[] bytes = fileService.readBytes(fileId);
            ctx.progressDone(30);
            ctx.heartbeat();
            if (ctx.cancelRequested()) {
                return;
            }
            ParsedDocument document = "pdf".equals(extension)
                    ? pdfTextExtractor.extract(bytes) : docxTextExtractor.extract(bytes);
            ctx.progressDone(50);
            ctx.heartbeat();
            if (ctx.cancelRequested()) {
                return;
            }
            String fullText = document.fullText();
            if (fullText == null || fullText.strip().length() < 20) {
                throw new KbParseException(KbParseException.NO_TEXT);
            }
            List<ParsedClause> parsed = ClauseSplitter.split(document, String.valueOf(fileId));
            if (parsed.isEmpty()) {
                throw new KbParseException(KbParseException.NO_CLAUSE_PATTERN);
            }
            ctx.progressDone(70);
            ctx.heartbeat();
            if (ctx.cancelRequested()) {
                return;
            }
            int count = standardAppService.replaceParsedClauses(versionId, parsed, document.pageCount());
            ctx.putResult("versionId", String.valueOf(versionId));
            ctx.putResult("fileId", String.valueOf(fileId));
            ctx.putResult("pageCount", document.pageCount());
            ctx.putResult("clauseCount", count);
            ctx.progressDone(100);
            log.info("KB_PARSE 任务完成 jobId={} versionId={} pageCount={} clauseCount={}", ctx.jobId(), versionId,
                    document.pageCount(), count);
        } catch (KbParseException ex) {
            // 解析失败：版本写 FAILED + 原因，任务永久失败（不重试）
            String reason = ex.getMessage() == null ? KbParseException.defaultMessage(ex.code()) : ex.getMessage();
            standardAppService.markParseFailed(versionId, ErrorCode.KB_2004.code(), reason);
            throw new JobPermanentException(ErrorCode.KB_2004.code(), reason);
        } catch (ApiException ex) {
            // 文件丢失/类型不符等业务失败：版本写 FAILED，任务按执行失败结束（不重试）
            String detail = ex.getMessage() == null ? ex.errorCode().title() : ex.getMessage();
            standardAppService.markParseFailed(versionId, "SAE-JOB-4001", detail);
            throw new JobPermanentException("SAE-JOB-4001", detail);
        }
    }
}
