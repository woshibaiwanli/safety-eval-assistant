package com.sae.ai.infra;

import com.sae.ai.api.AgentChatCommand;
import com.sae.ai.api.AgentChatResult;
import com.sae.ai.api.ChatTurn;
import com.sae.ai.api.EmbedCommand;
import com.sae.ai.api.EmbedResult;
import com.sae.ai.api.F1RerankCommand;
import com.sae.ai.api.F1RerankResult;
import com.sae.ai.api.F2InterpretCommand;
import com.sae.ai.api.F2InterpretResult;
import com.sae.ai.app.AiProvider;
import com.sae.ai.app.StubF2Policy;
import com.sae.ai.api.F3ExtractCommand;
import com.sae.ai.api.F3ExtractResult;
import com.sae.ai.api.F4RemediateCommand;
import com.sae.ai.api.F4RemediateResult;
import com.sae.ai.app.AiProvider;
import com.sae.ai.app.StubAgentChatPolicy;
import com.sae.ai.app.StubF3ExtractPolicy;
import com.sae.ai.app.StubF4RemediatePolicy;
import com.sae.ai.app.StubRerankPolicy;
import com.sae.ai.domain.StubEmbedding;
import com.sae.ai.domain.TokenEstimator;
import java.util.ArrayList;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/**
 * STUB 模式 Provider（默认）：embedding 用字符 n-gram 特征哈希的确定性 1024 维单位向量，
 * chat 重排用 {@link StubRerankPolicy}、F3 抽取用 {@link StubF3ExtractPolicy}、
 * F4 整改用 {@link StubF4RemediatePolicy} 的确定性策略；不访问外网、无随机。
 */
@Component
@ConditionalOnProperty(name = "sae.ai.mode", havingValue = "STUB", matchIfMissing = true)
public class StubAiProvider implements AiProvider {

    public static final String EMBEDDING_MODEL_ID = "stub-embed-v1";
    public static final String CHAT_MODEL_ID = "stub-chat-v0";

    private final StubEmbedding embedding;
    private final StubRerankPolicy rerankPolicy = new StubRerankPolicy();
    private final StubF3ExtractPolicy f3Policy = new StubF3ExtractPolicy();
    private final StubF4RemediatePolicy f4Policy = new StubF4RemediatePolicy();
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

    /** F2 解读：{@link StubF2Policy} 生成确定性合法 JSON（token 用字符数估算）。 */
    @Override
    public F2InterpretResult interpretF2(F2InterpretCommand command) {
        long startNanos = System.nanoTime();
        String json = StubF2Policy.build(command);
        long durationMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000);
        int promptTokens = estimateTokens(command == null ? null
                : String.join("|", java.util.Arrays.asList(command.clauseNo(), command.standardNo(),
                command.clauseText(), command.profileSummary(), command.linkedRulesSummary(), command.supplement())));
        return new F2InterpretResult(true, null, StubF2Policy.PROMPT_KEY, StubF2Policy.PROMPT_VERSION,
                StubF2Policy.MODEL_ID, json, StubF2Policy.CONFIDENCE, List.of(), null,
                promptTokens, TokenEstimator.estimate(json), durationMs, false);
    }

    private static int estimateTokens(String text) {
        return text == null ? 0 : TokenEstimator.estimate(text);
    }

    @Override
    public F3ExtractResult extractF3(F3ExtractCommand command) {
        long startNanos = System.nanoTime();
        F3ExtractResult base = f3Policy.extract(command);
        long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
        return new F3ExtractResult(base.succeeded(), base.aiCallId(), base.promptKey(), base.promptVersion(),
                base.modelId(), base.slots(), base.followups(), base.placeholders(), base.confidence(),
                base.warnings(), base.degradeReason(), base.promptTokens(), base.completionTokens(),
                durationMs, base.cacheHit());
    }

    @Override
    public F4RemediateResult remediateF4(F4RemediateCommand command) {
        long startNanos = System.nanoTime();
        F4RemediateResult base = f4Policy.remediate(command);
        long durationMs = (System.nanoTime() - startNanos) / 1_000_000;
        return new F4RemediateResult(base.succeeded(), base.aiCallId(), base.promptKey(), base.promptVersion(),
                base.modelId(), base.corrective(), base.preventive(), base.extraMeasures(), base.confidence(),
                base.warnings(), base.degradeReason(), base.promptTokens(), base.completionTokens(),
                durationMs, base.cacheHit());
    }

    /** Agent 多轮 JSON 对话（M8）：{@link StubAgentChatPolicy} 生成确定性协议 JSON（token 用字符数估算）。 */
    @Override
    public AgentChatResult agentChat(AgentChatCommand command) {
        long startNanos = System.nanoTime();
        String json = StubAgentChatPolicy.decide(command);
        long durationMs = Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000);
        int promptTokens = 0;
        if (command != null && command.messages() != null) {
            for (ChatTurn turn : command.messages()) {
                promptTokens += turn == null ? 0 : estimateTokens(turn.content());
            }
        }
        int completionTokens = estimateTokens(json);
        return new AgentChatResult(true, null, CHAT_MODEL_ID, json, StubAgentChatPolicy.CONFIDENCE, List.of(), null,
                promptTokens, completionTokens, durationMs);
    }
}
