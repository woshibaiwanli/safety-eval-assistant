package com.sae.retrieval.app;

import com.sae.ai.api.AiDegradeReason;
import com.sae.ai.api.AiGateway;
import com.sae.ai.api.AiPurpose;
import com.sae.ai.api.AiUnavailableException;
import com.sae.ai.api.EmbedCommand;
import com.sae.ai.api.EmbedResult;
import com.sae.batch.api.JobContext;
import com.sae.batch.api.JobHandler;
import com.sae.batch.api.JobPermanentException;
import com.sae.batch.api.JobTypes;
import com.sae.kb.api.KbRetrievalPort;
import com.sae.kb.api.KbRetrievalPort.ChunkToEmbed;
import com.sae.kb.api.KbRetrievalPort.IndexableVersion;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * KB_INDEX 任务处理器：按版本批量向量化并写入 kb_chunk_embedding（幂等可重跑；发布 / 演示导入后自动触发）。
 *
 * <p>执行口径（契约 §3.4）：</p>
 * <ul>
 *   <li>payload：{@code {versionId}} 或 {@code {all:true}}（versionId 缺省视为 all）；</li>
 *   <li>目标版本 = {@code listIndexableVersions}；指定了 versionId 但列表为空 → {@link JobPermanentException}
 *       （SAE-KB-2003，版本不是已发布的现行版本）；</li>
 *   <li>先取各版本切片算总进度 {@code progressTotal}；每版本按配置化批量（sae.ai.embedding-batch-size）一批调
 *       {@link AiGateway#embed}（purpose=EMBED_DOC，refType=KB_VERSION，refId=versionId），每批前检查取消、续租心跳，批后 advance；</li>
 *   <li>全部批次成功后生成 {@code indexVersion = kb-<vid>-<epochSecond>}，调
 *       {@link KbRetrievalPort#saveVersionEmbeddings} 在一个事务里落库（旧 active 停用 + 插新 + 回写版本索引字段）；</li>
 *   <li>结果摘要：versions / chunks / modelId；</li>
 *   <li>异常分级：{@link AiUnavailableException} 的 AI_NOT_CONFIGURED → 永久失败 SAE-AI-4005；AI_OUTPUT_INVALID →
 *       永久失败 SAE-AI-4003；其它（超时/限流/预算等）原样上抛由 worker 重试；**不兜底 catch RuntimeException**
 *       （避免误吞 batch 的租约失效异常）。</li>
 * </ul>
 */
@Component
public class KbIndexJobHandler implements JobHandler {

    private static final Logger log = LoggerFactory.getLogger(KbIndexJobHandler.class);

    /** 向量维数（kb_chunk_embedding.embedding vector(1024)）。 */
    static final int EMBEDDING_DIM = 1024;

    private final KbRetrievalPort kbPort;
    private final AiGateway aiGateway;

    /**
     * 单次 embed 条数上限：读 `sae.ai.embedding-batch-size`（默认 32）。
     * 不能硬编码——OpenAI 兼容供应商的单次批量上限不一（如通义系 MaaS ≤25），
     * 必须与 AiInvocationService.embed 的入参校验（1..embeddingBatchSize）使用同一配置，否则索引任务永久失败。
     */
    private final int embedBatchSize;

    public KbIndexJobHandler(KbRetrievalPort kbPort, AiGateway aiGateway,
                             @org.springframework.beans.factory.annotation.Value("${sae.ai.embedding-batch-size:32}") int embedBatchSize) {
        this.kbPort = kbPort;
        this.aiGateway = aiGateway;
        this.embedBatchSize = embedBatchSize;
    }

    @Override
    public String jobType() {
        return JobTypes.KB_INDEX;
    }

    @Override
    public void handle(JobContext ctx) {
        Long versionId = ctx.payloadLong("versionId");
        List<IndexableVersion> targets;
        if (versionId != null) {
            targets = kbPort.listIndexableVersions(versionId);
            if (targets == null || targets.isEmpty()) {
                throw new JobPermanentException("SAE-KB-2003", "版本不是已发布的现行版本");
            }
        } else {
            targets = kbPort.listIndexableVersions(null);
            if (targets == null) {
                targets = List.of();
            }
        }

        // 先取各版本待向量化切片，算出总进度
        Map<Long, List<ChunkToEmbed>> chunksByVersion = new LinkedHashMap<>();
        int total = 0;
        for (IndexableVersion target : targets) {
            List<ChunkToEmbed> chunks = kbPort.listChunksForEmbedding(target.versionId());
            List<ChunkToEmbed> safe = chunks == null ? List.of() : chunks;
            chunksByVersion.put(target.versionId(), safe);
            total += safe.size();
        }
        ctx.progressTotal(total);

        String modelId = aiGateway.embeddingModelId();
        int versions = 0;
        int chunksWritten = 0;
        for (IndexableVersion target : targets) {
            long vid = target.versionId();
            List<ChunkToEmbed> chunks = chunksByVersion.get(vid);
            if (chunks.isEmpty()) {
                versions++;
                continue;
            }
            Map<Long, float[]> vectors = new LinkedHashMap<>();
            for (int from = 0; from < chunks.size(); from += embedBatchSize) {
                if (ctx.cancelRequested()) {
                    // 协作式取消：未落库的批次直接放弃（不写半套向量）
                    log.info("KB_INDEX 任务被取消 jobId={} versionId={} 已完成批次 {} 条", ctx.jobId(), vid, from);
                    return;
                }
                ctx.heartbeat();
                List<ChunkToEmbed> batch = new ArrayList<>(chunks.subList(from, Math.min(from + embedBatchSize, chunks.size())));
                List<String> texts = new ArrayList<>(batch.size());
                for (ChunkToEmbed chunk : batch) {
                    texts.add(chunk.embeddingText() == null ? "" : chunk.embeddingText());
                }
                EmbedResult result = embedBatch(texts, vid);
                if (result == null || result.vectors() == null || result.vectors().size() != batch.size()) {
                    throw new JobPermanentException("SAE-AI-4003", "向量化结果条数与输入不一致");
                }
                for (int i = 0; i < batch.size(); i++) {
                    float[] vector = result.vectors().get(i);
                    if (vector == null || vector.length != EMBEDDING_DIM) {
                        throw new JobPermanentException("SAE-AI-4003",
                                "向量维数不合法（期望 " + EMBEDDING_DIM + "，实际 " + (vector == null ? "null" : vector.length) + "）");
                    }
                    vectors.put(batch.get(i).chunkId(), vector);
                }
                ctx.advance(batch.size());
            }
            if (ctx.cancelRequested()) {
                return;
            }
            String indexVersion = "kb-" + vid + "-" + Instant.now().getEpochSecond();
            int written = kbPort.saveVersionEmbeddings(vid, modelId, indexVersion, vectors);
            versions++;
            chunksWritten += written;
            log.info("KB_INDEX 版本向量化完成 jobId={} versionId={} chunks={} modelId={} indexVersion={}",
                    ctx.jobId(), vid, written, modelId, indexVersion);
        }

        ctx.putResult("versions", versions);
        ctx.putResult("chunks", chunksWritten);
        ctx.putResult("modelId", modelId);
        log.info("KB_INDEX 任务完成 jobId={} versions={} chunks={} modelId={}", ctx.jobId(), versions, chunksWritten,
                modelId);
    }

    /**
     * 调一次 embed 并按契约分级异常：AI_NOT_CONFIGURED → 永久失败 SAE-AI-4005；AI_OUTPUT_INVALID → 永久失败
     * SAE-AI-4003；其它 AiUnavailableException（超时/限流/预算/向量服务不可用等）原样上抛，由 worker 按 max_attempts 重试。
     */
    private EmbedResult embedBatch(List<String> texts, long versionId) {
        try {
            return aiGateway.embed(new EmbedCommand(texts, AiPurpose.EMBED_DOC, null, "KB_VERSION",
                    String.valueOf(versionId)));
        } catch (AiUnavailableException ex) {
            AiDegradeReason reason = ex.reason();
            String message = ex.getMessage() == null ? "模型调用失败" : ex.getMessage();
            if (reason == AiDegradeReason.AI_NOT_CONFIGURED) {
                throw new JobPermanentException("SAE-AI-4005", message);
            }
            if (reason == AiDegradeReason.AI_OUTPUT_INVALID) {
                throw new JobPermanentException("SAE-AI-4003", message);
            }
            throw ex;
        }
    }
}
