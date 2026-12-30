package com.sae.kb.app;

import com.sae.batch.api.JobContext;
import com.sae.batch.api.JobHandler;
import com.sae.batch.api.JobPermanentException;
import com.sae.batch.api.JobTypes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * KB_REINDEX 任务处理器：按当前未删除条款重建生效中版本的 kb_chunk（事务在
 * {@link StandardAppService#rebuildChunks(long)} 内）。
 *
 * <p>版本不存在或已不是生效中的当前版本时，{@code rebuildChunks} 抛 {@link JobPermanentException}（SAE-KB-2001 /
 * SAE-KB-2003），原样上抛让 worker 直接置 FAILED 不重试；不 catch RuntimeException（避免误吞 batch 的租约失效异常）。</p>
 */
@Component
public class KbReindexJobHandler implements JobHandler {

    private static final Logger log = LoggerFactory.getLogger(KbReindexJobHandler.class);

    private final StandardAppService standardAppService;

    public KbReindexJobHandler(StandardAppService standardAppService) {
        this.standardAppService = standardAppService;
    }

    @Override
    public String jobType() {
        return JobTypes.KB_REINDEX;
    }

    @Override
    public void handle(JobContext ctx) {
        Long versionId = ctx.payloadLong("versionId");
        if (versionId == null) {
            throw new JobPermanentException("SAE-JOB-4001", "重建任务缺少 versionId 参数");
        }
        ctx.progressTotal(100);
        ctx.progressDone(20);
        if (ctx.cancelRequested()) {
            return;
        }
        StandardAppService.ReindexOutcome outcome = standardAppService.rebuildChunks(versionId);
        ctx.putResult("versionId", String.valueOf(versionId));
        ctx.putResult("clauseCount", outcome.clauseCount());
        ctx.putResult("chunkCount", outcome.chunkCount());
        ctx.putResult("indexVersion", outcome.indexVersion());
        ctx.progressDone(100);
        log.info("KB_REINDEX 任务完成 jobId={} versionId={} clauseCount={} chunkCount={}", ctx.jobId(), versionId,
                outcome.clauseCount(), outcome.chunkCount());
    }
}
