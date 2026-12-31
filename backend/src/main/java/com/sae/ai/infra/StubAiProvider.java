package com.sae.ai.infra;

import com.sae.ai.api.EmbedCommand;
import com.sae.ai.api.EmbedResult;
import com.sae.ai.api.F1RerankCommand;
import com.sae.ai.api.F1RerankResult;
import com.sae.ai.app.AiProvider;
import com.sae.ai.app.StubRerankPolicy;
import com.sae.ai.domain.StubEmbedding;
import com.sae.ai.domain.TokenEstimator;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * STUB 模式 Provider（默认）：embedding 用字符 n-gram 特征哈希的确定性 1024 维单位向量，
 * chat 重排用 {@link StubRerankPolicy} 的确定性策略；不访问外网、无随机。
 */
@Component
@ConditionalOnProperty(name = "sae.ai.mode", havingValue = "STUB", matchIfMissing = true)
public class StubAiProvider implements AiProvider {

    public static final String EMBEDDING_MODEL_ID = "stub-embed-v1";
    public static final String CHAT_MODEL_ID = "stub-chat-v0";

    private final StubEmbedding embedding;
    private final StubRerankPolicy rerankPolicy = new StubRerankPolicy();
    private final int dim;

    public StubAiProvider(AiProperties properties) {
        this.dim = properties.embeddingDim();
        this.embedding = new StubEmbedding(dim, EMBEDDING_MODEL_ID);
    }

    @Override
    public String mode() {
        return "STUB";
    }

    @Override
    public String embeddingModelId() {
        return EMBEDDING_MODEL_ID;
    }

    @Override
    public String chatModelId() {
        return CHAT_MODEL_ID;
    }

    @Override
    public EmbedResult embed(EmbedCommand command) {
        long startNanos = System.nanoTime();
        List<float[]> vectors = new ArrayList<>(command.texts().size());
        int totalTokens = 0;
        for (String text : command.texts()) {
            vectors.add(embedding.embed(text));
            totalTokens += TokenEstimator.estimate(text);
        }
        long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
        return new EmbedResult(EMBEDDING_MODEL_ID, dim, List.copyOf(vectors), totalTokens, null, false, durationMs);
    }

    @Override
    public F1RerankResult rerankF1(F1RerankCommand command) {
        long startNanos = System.nanoTime();
        F1RerankResult base = rerankPolicy.rerank(command);
        long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
        return new F1RerankResult(base.succeeded(), base.aiCallId(), base.promptKey(), base.promptVersion(),
                base.modelId(), base.items(), base.confidence(), base.warnings(), base.degradeReason(),
                base.promptTokens(), base.completionTokens(), durationMs, base.cacheHit());
    }
}
