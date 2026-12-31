package com.sae.ai.app;

import com.github.benmanes.caffeine.cache.Cache;
import com.github.benmanes.caffeine.cache.Caffeine;
import com.sae.ai.api.AgentChatCommand;
import com.sae.ai.api.AgentChatResult;
import com.sae.ai.api.AiDegradeReason;
import com.sae.ai.api.AiGateway;
import com.sae.ai.api.AiPurpose;
import com.sae.ai.api.AiUnavailableException;
import com.sae.ai.api.AiWarning;
import com.sae.ai.api.ChatTurn;
import com.sae.ai.api.EmbedCommand;
import com.sae.ai.api.EmbedResult;
import com.sae.ai.api.F1RerankCommand;
import com.sae.ai.api.F1RerankItem;
import com.sae.ai.api.F1RerankResult;
import com.sae.ai.api.F1Source;
import com.sae.ai.api.F3ExtractCommand;
import com.sae.ai.api.F3ExtractResult;
import com.sae.ai.api.F4RemediateCommand;
import com.sae.ai.api.F4RemediateResult;
import com.sae.ai.domain.MarkdownPromptTemplates;
import com.sae.ai.api.F2InterpretCommand;
import com.sae.ai.api.F2InterpretResult;
import com.sae.ai.domain.F2PromptTemplates;
import com.sae.ai.domain.InjectionScanner;
import com.sae.ai.domain.PromptTemplates;
import com.sae.ai.domain.TokenEstimator;
import com.sae.ai.infra.AiCallLogRepository;
import com.sae.ai.infra.AiProperties;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.MDC;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * AI 网关实现（{@code com.sae.ai.api.AiGateway} 的唯一实现）：单次模型/向量调用 + 进程内缓存 + 预算护栏 +
 * ai_call_log 留痕 + 注入扫描告警；不查业务库、不做业务判定。
 *
 * <p>口径（m3-spec §2.2）：</p>
 * <ul>
 *   <li>embed：校验 1..embeddingBatchSize 条且每条非空（否则 IllegalArgumentException）；失败抛 {@code AiUnavailableException}
 *       （先按 reason 写日志：AI_TIMEOUT→status=TIMEOUT，其它→FAILED，error_code 映射 SAE-AI-4001..4005）；</li>
 *   <li>rerankF1：校验 1..rerankMaxCandidates 条；任何模型侧失败（含预算耗尽）都不向调用方抛异常，
 *       而是写日志并返回 {@code succeeded=false + degradeReason}；成功时对 query 与所有 reason 做注入扫描，
 *       命中则 warnings 加 {@code INJECTION_SUSPECTED}；</li>
 *   <li>interpretF2：缓存 key 含提示词版本/模型/条款/档案摘要/规则摘要/补充说明；任何失败都不抛出，
 *       返回 {@code succeeded=false + degradeReason}；成功时对 supplement 做注入扫描，命中则 warnings 仅 INJECTION_SUSPECTED；</li>
 *   <li>缓存命中：不调 provider、不耗预算，仍写一条 cache_hit=true 的 SUCCEEDED 日志；</li>
 *   <li>recordSkipped：写一条 status=REJECTED_INSUFFICIENT_EVIDENCE 的日志并返回 aiCallId，不计入预算。</li>
 * </ul>
 */
@Service
public class AiInvocationService implements AiGateway {

    private static final ZoneId BUDGET_ZONE = ZoneId.of("Asia/Shanghai");
    private static final int EXCERPT_MAX_CHARS = 2000;
    private static final int MESSAGE_MAX_CHARS = 500;
    private static final String TRACE_ID_MDC_KEY = "traceId";
    private static final String INJECTION_WARNING_MESSAGE = "输入或输出包含疑似指令注入内容，已按数据处理";
    /** Agent 对话（M8）：ai_call_log 的 prompt_key / prompt_version 固定口径。 */
    private static final String AGENT_REACT_PROMPT_KEY = "agent-react";
    private static final String AGENT_REACT_PROMPT_VERSION = "agent-react@v1";
    /** Agent 对话单次消息条数上限（system + 历史 + 观察）。 */
    private static final int AGENT_CHAT_MAX_MESSAGES = 30;

    private final AiProvider provider;
    private final AiProperties props;
    private final AiCallLogRepository logs;
    private final ObjectMapper objectMapper;
    private final Cache<String, float[]> embedCache;
    private final Cache<String, F1RerankResult> rerankCache;
    private final Cache<String, F3ExtractResult> f3Cache;
    private final Cache<String, F4RemediateResult> f4Cache;
    private final Cache<String, F2InterpretResult> interpretCache;

    /** 进程内按日预算计数（跨天重置；单实例语义，与 ADR-0009 不引 Redis 一致）。 */
    private final Object budgetLock = new Object();
    private LocalDate budgetDay = LocalDate.now(BUDGET_ZONE);
    private long dailyCalls = 0L;
    private long dailyTokens = 0L;

    public AiInvocationService(AiProvider provider, AiProperties props, AiCallLogRepository logs,
                               ObjectMapper objectMapper) {
        this.provider = provider;
        this.props = props;
        this.logs = logs;
        this.objectMapper = objectMapper;
        if (props.cacheEnabled()) {
            Duration ttl = Duration.ofHours(props.cacheTtlHours());
            this.embedCache = Caffeine.newBuilder().expireAfterWrite(ttl).maximumSize(20_000).build();
            this.rerankCache = Caffeine.newBuilder().expireAfterWrite(ttl).maximumSize(5_000).build();
            this.f3Cache = Caffeine.newBuilder().expireAfterWrite(ttl).maximumSize(5_000).build();
            this.f4Cache = Caffeine.newBuilder().expireAfterWrite(ttl).maximumSize(5_000).build();
            this.interpretCache = Caffeine.newBuilder().expireAfterWrite(ttl).maximumSize(2_000).build();
        } else {
            this.embedCache = null;
            this.rerankCache = null;
            this.f3Cache = null;
            this.f4Cache = null;
            this.interpretCache = null;
        }
    }

    // ------------------------------------------------------------------ AiGateway 基本属性

    @Override
    public String embeddingModelId() {
        return provider.embeddingModelId();
    }

    @Override
    public String chatModelId() {
        return provider.chatModelId();
    }

    @Override
    public String mode() {
        return provider.mode();
    }

    // ------------------------------------------------------------------ 预算查询（M6 批量整改预检）

    @Override
    public int dailyCallLimit() {
        return props.dailyCallLimit();
    }

    @Override
    public long usedCallsToday() {
        synchronized (budgetLock) {
            rollBudgetDayIfNeeded();
            return dailyCalls;
        }
    }

    // ------------------------------------------------------------------ embed

    @Override
    public EmbedResult embed(EmbedCommand command) {
        if (command == null) {
            throw new IllegalArgumentException("EmbedCommand 不能为空");
        }
        List<String> texts = command.texts();
        int batchSize = props.embeddingBatchSize();
        if (texts.isEmpty() || texts.size() > batchSize) {
            throw new IllegalArgumentException("单次向量化文本条数必须在 1–" + batchSize + " 之间，实际 " + texts.size());
        }
        for (String text : texts) {
            if (text == null || text.isBlank()) {
                throw new IllegalArgumentException("待向量化文本不能为空");
            }
        }
        AiPurpose purpose = command.purpose();
        String modelId = provider.embeddingModelId();
        int dim = props.embeddingDim();
        long startNanos = System.nanoTime();
        String requestExcerpt = clip(joinFirst(texts, 3), EXCERPT_MAX_CHARS);
        String requestHash = sha256Hex(requestExcerpt);

        // 1) 缓存命中（全部文本均命中才算命中：不调 provider、不耗预算，仍写一条 cache_hit=true 日志）
        if (embedCache != null) {
            List<float[]> cached = new ArrayList<>(texts.size());
            boolean allHit = true;
            for (String text : texts) {
                float[] vector = embedCache.getIfPresent(embedCacheKey(modelId, text));
                if (vector == null) {
                    allHit = false;
                    break;
                }
                cached.add(vector);
            }
            if (allHit) {
                long durationMs = elapsedMs(startNanos);
                String responseExcerpt = "embeddings x" + texts.size() + " dim=" + dim;
                String aiCallId = writeLog(purpose, command.actorId(), modelId, "", "", "SUCCEEDED",
                        requestHash, requestExcerpt, responseExcerpt, 0, 0, 0, durationMs, true,
                        command.refType(), command.refId(), null, null);
                return new EmbedResult(modelId, dim, List.copyOf(cached), 0, aiCallId, true, durationMs);
            }
        }

        // 2) 预算护栏（超限：写 FAILED 日志后抛出 AI_BUDGET_EXCEEDED）
        try {
            checkBudget();
        } catch (AiUnavailableException ex) {
            long durationMs = elapsedMs(startNanos);
            writeLog(purpose, command.actorId(), modelId, "", "", statusFor(ex.reason()),
                    requestHash, requestExcerpt, null, 0, 0, 0, durationMs, false,
                    command.refType(), command.refId(), errorCode(ex.reason()), errorMessage(ex));
            throw ex;
        }

        // 3) 调用 provider
        EmbedResult raw;
        try {
            raw = provider.embed(command);
        } catch (AiUnavailableException ex) {
            recordCallUsage(0);
            long durationMs = elapsedMs(startNanos);
            writeLog(purpose, command.actorId(), modelId, "", "", statusFor(ex.reason()),
                    requestHash, requestExcerpt, null, 0, 0, 0, durationMs, false,
                    command.refType(), command.refId(), errorCode(ex.reason()), errorMessage(ex));
            throw ex;
        } catch (RuntimeException ex) {
            recordCallUsage(0);
            long durationMs = elapsedMs(startNanos);
            AiDegradeReason reason = AiDegradeReason.EMBEDDING_UNAVAILABLE;
            AiUnavailableException wrapped = new AiUnavailableException(reason, "向量服务暂时不可用");
            writeLog(purpose, command.actorId(), modelId, "", "", "FAILED",
                    requestHash, requestExcerpt, null, 0, 0, 0, durationMs, false,
                    command.refType(), command.refId(), errorCode(reason), "向量服务异常（" + reason.name() + "）");
            throw wrapped;
        }
        recordCallUsage(raw.totalTokens());
        long durationMs = raw.durationMs() > 0 ? raw.durationMs() : elapsedMs(startNanos);

        // 4) 校验返回向量条数与维数
        List<float[]> vectors = raw.vectors();
        if (vectors == null || vectors.size() != texts.size()) {
            AiUnavailableException ex = new AiUnavailableException(AiDegradeReason.AI_OUTPUT_INVALID,
                    "向量条数与输入不一致");
            writeLog(purpose, command.actorId(), modelId, "", "", "FAILED",
                    requestHash, requestExcerpt, null, 0, 0, 0, durationMs, false,
                    command.refType(), command.refId(), errorCode(ex.reason()), errorMessage(ex));
            throw ex;
        }
        for (float[] vector : vectors) {
            if (vector == null || vector.length != dim) {
                AiUnavailableException ex = new AiUnavailableException(AiDegradeReason.AI_OUTPUT_INVALID,
                        "向量维数不符（期望 " + dim + "）");
                writeLog(purpose, command.actorId(), modelId, "", "", "FAILED",
                        requestHash, requestExcerpt, null, 0, 0, 0, durationMs, false,
                        command.refType(), command.refId(), errorCode(ex.reason()), errorMessage(ex));
                throw ex;
            }
        }

        // 5) 写缓存 + 成功日志
        if (embedCache != null) {
            for (int i = 0; i < texts.size(); i++) {
                embedCache.put(embedCacheKey(modelId, texts.get(i)), vectors.get(i));
            }
        }
        int tokens = Math.max(0, raw.totalTokens());
        String responseExcerpt = "embeddings x" + texts.size() + " dim=" + dim;
        String aiCallId = writeLog(purpose, command.actorId(), modelId, "", "", "SUCCEEDED",
                requestHash, requestExcerpt, responseExcerpt, tokens, 0, tokens, durationMs, false,
                command.refType(), command.refId(), null, null);
        return new EmbedResult(modelId, dim, List.copyOf(vectors), tokens, aiCallId, false, durationMs);
    }

    // ------------------------------------------------------------------ rerankF1

    @Override
    public F1RerankResult rerankF1(F1RerankCommand command) {
        if (command == null) {
            throw new IllegalArgumentException("F1RerankCommand 不能为空");
        }
        List<F1Source> candidates = command.candidates();
        int maxCandidates = props.rerankMaxCandidates();
        if (candidates.isEmpty() || candidates.size() > maxCandidates) {
            throw new IllegalArgumentException("重排候选条款条数必须在 1–" + maxCandidates + " 之间，实际 " + candidates.size());
        }
        String query = command.query() == null ? "" : command.query();
        String profile = command.profileSummary() == null ? "" : command.profileSummary();
        String modelId = provider.chatModelId();
        String promptKey = PromptTemplates.PROMPT_KEY;
        String promptVersion = PromptTemplates.PROMPT_VERSION;
        long startNanos = System.nanoTime();
        String requestExcerpt = clip("query=" + query + "\nclauseIds=" + candidateIds(candidates), EXCERPT_MAX_CHARS);
        String requestHash = sha256Hex(requestExcerpt);

        // 1) 缓存命中（不调 provider、不耗预算，仍写一条 cache_hit=true 的 SUCCEEDED 日志）
        if (rerankCache != null) {
            F1RerankResult cached = rerankCache.getIfPresent(
                    rerankCacheKey(promptVersion, modelId, query, candidates, profile));
            if (cached != null) {
                long durationMs = elapsedMs(startNanos);
                String aiCallId = writeLog(AiPurpose.F1_MATCH, command.actorId(), modelId, promptKey, promptVersion,
                        "SUCCEEDED", requestHash, requestExcerpt, itemsJson(cached.items()), 0, 0, 0, durationMs,
                        true, command.refType(), command.refId(), null, null);
                return new F1RerankResult(true, aiCallId, promptKey, promptVersion, modelId, cached.items(),
                        cached.confidence(), cached.warnings(), null, 0, 0, durationMs, true);
            }
        }

        // 2) 预算护栏：rerank 不抛出，转成降级结果 + FAILED 日志
        try {
            checkBudget();
        } catch (AiUnavailableException ex) {
            long durationMs = elapsedMs(startNanos);
            String aiCallId = writeLog(AiPurpose.F1_MATCH, command.actorId(), modelId, promptKey, promptVersion,
                    "FAILED", requestHash, requestExcerpt, null, 0, 0, 0, durationMs, false,
                    command.refType(), command.refId(), errorCode(ex.reason()), errorMessage(ex));
            return failedResult(aiCallId, promptKey, promptVersion, modelId, ex.reason(), durationMs);
        }

        // 3) 调用 provider：任何异常都降级为 succeeded=false（不向调用方抛）
        F1RerankResult raw;
        try {
            raw = provider.rerankF1(command);
        } catch (AiUnavailableException ex) {
            recordCallUsage(0);
            long durationMs = elapsedMs(startNanos);
            String aiCallId = writeLog(AiPurpose.F1_MATCH, command.actorId(), modelId, promptKey, promptVersion,
                    statusFor(ex.reason()), requestHash, requestExcerpt, null, 0, 0, 0, durationMs, false,
                    command.refType(), command.refId(), errorCode(ex.reason()), errorMessage(ex));
            return failedResult(aiCallId, promptKey, promptVersion, modelId, ex.reason(), durationMs);
        } catch (RuntimeException ex) {
            recordCallUsage(0);
            long durationMs = elapsedMs(startNanos);
            AiDegradeReason reason = AiDegradeReason.AI_OUTPUT_INVALID;
            String aiCallId = writeLog(AiPurpose.F1_MATCH, command.actorId(), modelId, promptKey, promptVersion,
                    "FAILED", requestHash, requestExcerpt, null, 0, 0, 0, durationMs, false,
                    command.refType(), command.refId(), errorCode(reason), "AI 处理异常（" + reason.name() + "）");
            return failedResult(aiCallId, promptKey, promptVersion, modelId, reason, durationMs);
        }
        if (raw == null || !raw.succeeded()) {
            AiDegradeReason reason = raw == null || raw.degradeReason() == null
                    ? AiDegradeReason.AI_OUTPUT_INVALID : raw.degradeReason();
            recordCallUsage(0);
            long durationMs = elapsedMs(startNanos);
            String aiCallId = writeLog(AiPurpose.F1_MATCH, command.actorId(), modelId, promptKey, promptVersion,
                    statusFor(reason), requestHash, requestExcerpt, null, 0, 0, 0, durationMs, false,
                    command.refType(), command.refId(), errorCode(reason), "模型未返回有效结果（" + reason.name() + "）");
            return failedResult(aiCallId, promptKey, promptVersion, modelId, reason, durationMs);
        }

        // 4) 成功：注入扫描告警 + 日志 + 回填 aiCallId + 写缓存
        int promptTokens = Math.max(0, raw.promptTokens());
        int completionTokens = Math.max(0, raw.completionTokens());
        recordCallUsage(promptTokens + completionTokens);
        long durationMs = raw.durationMs() > 0 ? raw.durationMs() : elapsedMs(startNanos);
        List<F1RerankItem> items = raw.items() == null ? List.of() : raw.items();
        List<AiWarning> warnings = new ArrayList<>();
        if (InjectionScanner.suspicious(query) || containsInjectionInReasons(items)) {
            warnings.add(new AiWarning("INJECTION_SUSPECTED", INJECTION_WARNING_MESSAGE));
        }
        String finalPromptKey = isBlank(raw.promptKey()) ? promptKey : raw.promptKey();
        String finalPromptVersion = isBlank(raw.promptVersion()) ? promptVersion : raw.promptVersion();
        String finalModelId = isBlank(raw.modelId()) ? modelId : raw.modelId();
        String confidence = isBlank(raw.confidence()) ? "LOW" : raw.confidence();
        String responseExcerpt = clip(itemsJson(items), EXCERPT_MAX_CHARS);
        String aiCallId = writeLog(AiPurpose.F1_MATCH, command.actorId(), finalModelId, finalPromptKey,
                finalPromptVersion, "SUCCEEDED", requestHash, requestExcerpt, responseExcerpt,
                promptTokens, completionTokens, promptTokens + completionTokens, durationMs, false,
                command.refType(), command.refId(), null, null);
        F1RerankResult result = new F1RerankResult(true, aiCallId, finalPromptKey, finalPromptVersion, finalModelId,
                items, confidence, List.copyOf(warnings), null, promptTokens, completionTokens, durationMs, false);
        if (rerankCache != null) {
            rerankCache.put(rerankCacheKey(finalPromptVersion, finalModelId, query, candidates, profile), result);
        }
        return result;
    }

    private static boolean containsInjectionInReasons(List<F1RerankItem> items) {
        for (F1RerankItem item : items) {
            if (item != null && InjectionScanner.suspicious(item.reason())) {
                return true;
            }
        }
        return false;
    }

    private static F1RerankResult failedResult(String aiCallId, String promptKey, String promptVersion,
                                               String modelId, AiDegradeReason reason, long durationMs) {
        return new F1RerankResult(false, aiCallId, promptKey, promptVersion, modelId, List.of(), "LOW",
                List.of(), reason, 0, 0, durationMs, false);
    }

    // ------------------------------------------------------------------ interpretF2

    /**
     * F2 条款解读（m4-spec §2）：与 rerankF1 同套路——缓存命中不调 provider 不耗预算（仍写 cache_hit 日志），
     * 预算超限与任何模型侧失败都返回 succeeded=false（不向调用方抛异常）；成功时对 supplement 做注入扫描。
     * json 为模型原始输出串，解析/Schema/引用校验由 interpret 模块负责。
     */
    @Override
    public F2InterpretResult interpretF2(F2InterpretCommand command) {
        if (command == null) {
            throw new IllegalArgumentException("F2InterpretCommand 不能为空");
        }
        String clauseId = nullToEmpty(command.clauseId());
        String clauseNo = nullToEmpty(command.clauseNo());
        String profile = nullToEmpty(command.profileSummary());
        String linkedRules = nullToEmpty(command.linkedRulesSummary());
        String supplement = nullToEmpty(command.supplement());
        String modelId = provider.chatModelId();
        String promptKey = F2PromptTemplates.PROMPT_KEY;
        String promptVersion = F2PromptTemplates.PROMPT_VERSION;
        long startNanos = System.nanoTime();
        String requestExcerpt = clip("clauseNo=" + clauseNo + "\nprofile=" + profile, EXCERPT_MAX_CHARS);
        String requestHash = sha256Hex(requestExcerpt);

        // 1) 缓存命中（同版本条款 + 同档案/规则摘要/补充说明）：不调 provider、不耗预算，仍写一条 cache_hit=true 日志
        if (interpretCache != null) {
            F2InterpretResult cached = interpretCache.getIfPresent(
                    interpretCacheKey(promptVersion, modelId, clauseId, clauseNo, profile, linkedRules, supplement));
            if (cached != null && cached.succeeded()) {
                long durationMs = elapsedMs(startNanos);
                String aiCallId = writeLog(AiPurpose.F2_INTERPRET, null, modelId, promptKey, promptVersion,
                        "SUCCEEDED", requestHash, requestExcerpt, clip(cached.json(), EXCERPT_MAX_CHARS),
                        0, 0, 0, durationMs, true, null, null, null, null);
                return new F2InterpretResult(true, aiCallId, promptKey, promptVersion, modelId, cached.json(),
                        cached.confidence(), cached.warnings(), null, 0, 0, durationMs, true);
            }
        }

        // 2) 预算护栏：超限不抛出，转成降级结果 + FAILED 日志
        try {
            checkBudget();
        } catch (AiUnavailableException ex) {
            long durationMs = elapsedMs(startNanos);
            String aiCallId = writeLog(AiPurpose.F2_INTERPRET, null, modelId, promptKey, promptVersion,
                    "FAILED", requestHash, requestExcerpt, null, 0, 0, 0, durationMs, false,
                    null, null, errorCode(ex.reason()), errorMessage(ex));
            return failedF2Result(aiCallId, promptKey, promptVersion, modelId, ex.reason(), durationMs);
        }

        // 3) 调用 provider：任何异常都降级为 succeeded=false（不向调用方抛）
        F2InterpretResult raw;
        try {
            raw = provider.interpretF2(command);
        } catch (AiUnavailableException ex) {
            recordCallUsage(0);
            long durationMs = elapsedMs(startNanos);
            String aiCallId = writeLog(AiPurpose.F2_INTERPRET, null, modelId, promptKey, promptVersion,
                    statusFor(ex.reason()), requestHash, requestExcerpt, null, 0, 0, 0, durationMs, false,
                    null, null, errorCode(ex.reason()), errorMessage(ex));
            return failedF2Result(aiCallId, promptKey, promptVersion, modelId, ex.reason(), durationMs);
        } catch (RuntimeException ex) {
            recordCallUsage(0);
            long durationMs = elapsedMs(startNanos);
            AiDegradeReason reason = AiDegradeReason.AI_OUTPUT_INVALID;
            String aiCallId = writeLog(AiPurpose.F2_INTERPRET, null, modelId, promptKey, promptVersion,
                    "FAILED", requestHash, requestExcerpt, null, 0, 0, 0, durationMs, false,
                    null, null, errorCode(reason), "AI 处理异常（" + reason.name() + "）");
            return failedF2Result(aiCallId, promptKey, promptVersion, modelId, reason, durationMs);
        }
        if (raw == null || !raw.succeeded() || raw.json() == null || raw.json().isBlank()) {
            AiDegradeReason reason = raw == null || raw.degradeReason() == null || raw.degradeReason().isBlank()
                    ? AiDegradeReason.AI_OUTPUT_INVALID : AiDegradeReason.valueOf(raw.degradeReason());
            recordCallUsage(0);
            long durationMs = elapsedMs(startNanos);
            String aiCallId = writeLog(AiPurpose.F2_INTERPRET, null, modelId, promptKey, promptVersion,
                    statusFor(reason), requestHash, requestExcerpt, null, 0, 0, 0, durationMs, false,
                    null, null, errorCode(reason), "模型未返回有效结果（" + reason.name() + "）");
            return failedF2Result(aiCallId, promptKey, promptVersion, modelId, reason, durationMs);
        }

        // 4) 成功：supplement 注入扫描 + 日志 + 回填 aiCallId + 写缓存
        int promptTokens = Math.max(0, raw.promptTokens());
        int completionTokens = Math.max(0, raw.completionTokens());
        recordCallUsage(promptTokens + completionTokens);
        long durationMs = raw.durationMs() > 0 ? raw.durationMs() : elapsedMs(startNanos);
        List<AiWarning> warnings = new ArrayList<>();
        if (InjectionScanner.suspicious(supplement)) {
            warnings.add(new AiWarning("INJECTION_SUSPECTED", INJECTION_WARNING_MESSAGE));
        }
        String finalPromptKey = isBlank(raw.promptKey()) ? promptKey : raw.promptKey();
        String finalPromptVersion = isBlank(raw.promptVersion()) ? promptVersion : raw.promptVersion();
        String finalModelId = isBlank(raw.modelId()) ? modelId : raw.modelId();
        String confidence = isBlank(raw.confidence()) ? "MEDIUM" : raw.confidence();
        String json = raw.json();
        String aiCallId = writeLog(AiPurpose.F2_INTERPRET, null, finalModelId, finalPromptKey,
                finalPromptVersion, "SUCCEEDED", requestHash, requestExcerpt, clip(json, EXCERPT_MAX_CHARS),
                promptTokens, completionTokens, promptTokens + completionTokens, durationMs, false,
                null, null, null, null);
        F2InterpretResult result = new F2InterpretResult(true, aiCallId, finalPromptKey, finalPromptVersion,
                finalModelId, json, confidence, List.copyOf(warnings), null,
                promptTokens, completionTokens, durationMs, false);
        if (interpretCache != null) {
            interpretCache.put(interpretCacheKey(finalPromptVersion, finalModelId, clauseId, clauseNo, profile,
                    linkedRules, supplement), result);
        }
        return result;
    }

    private static F2InterpretResult failedF2Result(String aiCallId, String promptKey, String promptVersion,
                                                    String modelId, AiDegradeReason reason, long durationMs) {
        return new F2InterpretResult(false, aiCallId, promptKey, promptVersion, modelId, null, "LOW",
                List.of(), reason == null ? null : reason.name(), 0, 0, durationMs, false);
    }

    // ------------------------------------------------------------------ extractF3

    @Override
    public F3ExtractResult extractF3(F3ExtractCommand command) {
        if (command == null) {
            throw new IllegalArgumentException("F3ExtractCommand 不能为空");
        }
        if (command.inputText() == null || command.inputText().isBlank()) {
            throw new IllegalArgumentException("F3 抽取的 inputText 不能为空");
        }
        String inputText = command.inputText().strip();
        String profile = command.profileSummary() == null ? "" : command.profileSummary();
        String clausePath = command.clauseNoPath() == null ? "" : command.clauseNoPath();
        String modelId = provider.chatModelId();
        String promptKey = MarkdownPromptTemplates.F3_EXTRACT_KEY;
        String promptVersion = MarkdownPromptTemplates.F3_EXTRACT_VERSION;
        long startNanos = System.nanoTime();
        String requestExcerpt = clip("input=" + inputText + "\nprofile=" + profile + "\nclause=" + clausePath,
                EXCERPT_MAX_CHARS);
        String requestHash = sha256Hex(requestExcerpt);

        // 1) 缓存命中（不调 provider、不耗预算，仍写一条 cache_hit=true 的 SUCCEEDED 日志）
        if (f3Cache != null) {
            F3ExtractResult cached = f3Cache.getIfPresent(
                    f3CacheKey(promptVersion, modelId, inputText, profile, clausePath));
            if (cached != null) {
                long durationMs = elapsedMs(startNanos);
                String aiCallId = writeLog(AiPurpose.F3_EXTRACT, null, modelId, promptKey, promptVersion,
                        "SUCCEEDED", requestHash, requestExcerpt, slotsJson(cached.slots()), 0, 0, 0, durationMs,
                        true, null, null, null, null);
                return new F3ExtractResult(true, aiCallId, promptKey, promptVersion, modelId, cached.slots(),
                        cached.followups(), cached.placeholders(), cached.confidence(), cached.warnings(), null,
                        0, 0, durationMs, true);
            }
        }

        // 2) 预算护栏：不抛出，转成降级结果 + FAILED 日志
        try {
            checkBudget();
        } catch (AiUnavailableException ex) {
            long durationMs = elapsedMs(startNanos);
            String aiCallId = writeLog(AiPurpose.F3_EXTRACT, null, modelId, promptKey, promptVersion,
                    "FAILED", requestHash, requestExcerpt, null, 0, 0, 0, durationMs, false,
                    null, null, errorCode(ex.reason()), errorMessage(ex));
            return f3FailedResult(aiCallId, promptKey, promptVersion, modelId, ex.reason(), durationMs);
        }

        // 3) 调用 provider：任何异常都降级为 succeeded=false（不向调用方抛）
        F3ExtractResult raw;
        try {
            raw = provider.extractF3(command);
        } catch (AiUnavailableException ex) {
            recordCallUsage(0);
            long durationMs = elapsedMs(startNanos);
            String aiCallId = writeLog(AiPurpose.F3_EXTRACT, null, modelId, promptKey, promptVersion,
                    statusFor(ex.reason()), requestHash, requestExcerpt, null, 0, 0, 0, durationMs, false,
                    null, null, errorCode(ex.reason()), errorMessage(ex));
            return f3FailedResult(aiCallId, promptKey, promptVersion, modelId, ex.reason(), durationMs);
        } catch (RuntimeException ex) {
            recordCallUsage(0);
            long durationMs = elapsedMs(startNanos);
            AiDegradeReason reason = AiDegradeReason.AI_OUTPUT_INVALID;
            String aiCallId = writeLog(AiPurpose.F3_EXTRACT, null, modelId, promptKey, promptVersion,
                    "FAILED", requestHash, requestExcerpt, null, 0, 0, 0, durationMs, false,
                    null, null, errorCode(reason), "AI 处理异常（" + reason.name() + "）");
            return f3FailedResult(aiCallId, promptKey, promptVersion, modelId, reason, durationMs);
        }
        if (raw == null || !raw.succeeded()) {
            AiDegradeReason reason = raw == null || raw.degradeReason() == null
                    ? AiDegradeReason.AI_OUTPUT_INVALID : raw.degradeReason();
            recordCallUsage(0);
            long durationMs = elapsedMs(startNanos);
            String aiCallId = writeLog(AiPurpose.F3_EXTRACT, null, modelId, promptKey, promptVersion,
                    statusFor(reason), requestHash, requestExcerpt, null, 0, 0, 0, durationMs, false,
                    null, null, errorCode(reason), "模型未返回有效结果（" + reason.name() + "）");
            return f3FailedResult(aiCallId, promptKey, promptVersion, modelId, reason, durationMs);
        }

        // 4) 成功：注入扫描告警（inputText）+ 日志 + 回填 aiCallId + 写缓存
        int promptTokens = Math.max(0, raw.promptTokens());
        int completionTokens = Math.max(0, raw.completionTokens());
        recordCallUsage(promptTokens + completionTokens);
        long durationMs = raw.durationMs() > 0 ? raw.durationMs() : elapsedMs(startNanos);
        List<AiWarning> warnings = new ArrayList<>();
        if (InjectionScanner.suspicious(inputText)) {
            warnings.add(new AiWarning("INJECTION_SUSPECTED", INJECTION_WARNING_MESSAGE));
        }
        String responseExcerpt = clip(slotsJson(raw.slots()), EXCERPT_MAX_CHARS);
        String aiCallId = writeLog(AiPurpose.F3_EXTRACT, null, modelId, promptKey, promptVersion,
                "SUCCEEDED", requestHash, requestExcerpt, responseExcerpt,
                promptTokens, completionTokens, promptTokens + completionTokens, durationMs, false,
                null, null, null, null);
        F3ExtractResult result = new F3ExtractResult(true, aiCallId, promptKey, promptVersion, modelId,
                raw.slots(), raw.followups(), raw.placeholders(), raw.confidence(), List.copyOf(warnings), null,
                promptTokens, completionTokens, durationMs, false);
        if (f3Cache != null) {
            f3Cache.put(f3CacheKey(promptVersion, modelId, inputText, profile, clausePath), result);
        }
        return result;
    }

    private static F3ExtractResult f3FailedResult(String aiCallId, String promptKey, String promptVersion,
                                                  String modelId, AiDegradeReason reason, long durationMs) {
        return new F3ExtractResult(false, aiCallId, promptKey, promptVersion, modelId, List.of(), List.of(),
                List.of(), "LOW", List.of(), reason, 0, 0, durationMs, false);
    }

    private String slotsJson(List<?> slots) {
        try {
            Map<String, Object> root = new LinkedHashMap<>();
            root.put("slots", slots);
            return objectMapper.writeValueAsString(root);
        } catch (RuntimeException ex) {
            return "{\"slots\":[]}";
        }
    }

    // ------------------------------------------------------------------ remediateF4

    @Override
    public F4RemediateResult remediateF4(F4RemediateCommand command) {
        if (command == null) {
            throw new IllegalArgumentException("F4RemediateCommand 不能为空");
        }
        if (command.defect() == null || command.defect().isBlank()) {
            throw new IllegalArgumentException("F4 生成的 defect 不能为空");
        }
        String defect = command.defect().strip();
        String modelId = provider.chatModelId();
        String promptKey = MarkdownPromptTemplates.F4_REMEDIATE_KEY;
        String promptVersion = MarkdownPromptTemplates.F4_REMEDIATE_VERSION;
        long startNanos = System.nanoTime();
        String requestExcerpt = clip("defect=" + defect + "\nlocation=" + nvl(command.location())
                + "\nobject=" + nvl(command.objectName()) + "\nclause=" + nvl(command.clauseNo())
                + "\nseverity=" + nvl(command.severity()), EXCERPT_MAX_CHARS);
        String requestHash = sha256Hex(requestExcerpt);

        // 1) 缓存命中
        if (f4Cache != null) {
            F4RemediateResult cached = f4Cache.getIfPresent(
                    f4CacheKey(promptVersion, modelId, command));
            if (cached != null) {
                long durationMs = elapsedMs(startNanos);
                String aiCallId = writeLog(AiPurpose.F4_SINGLE, null, modelId, promptKey, promptVersion,
                        "SUCCEEDED", requestHash, requestExcerpt, measuresJson(cached.corrective()), 0, 0, 0,
                        durationMs, true, null, null, null, null);
                return new F4RemediateResult(true, aiCallId, promptKey, promptVersion, modelId,
                        cached.corrective(), cached.preventive(), cached.extraMeasures(), cached.confidence(),
                        cached.warnings(), null, 0, 0, durationMs, true);
            }
        }

        // 2) 预算护栏
        try {
            checkBudget();
        } catch (AiUnavailableException ex) {
            long durationMs = elapsedMs(startNanos);
            String aiCallId = writeLog(AiPurpose.F4_SINGLE, null, modelId, promptKey, promptVersion,
                    "FAILED", requestHash, requestExcerpt, null, 0, 0, 0, durationMs, false,
                    null, null, errorCode(ex.reason()), errorMessage(ex));
            return f4FailedResult(aiCallId, promptKey, promptVersion, modelId, ex.reason(), durationMs);
        }

        // 3) 调用 provider
        F4RemediateResult raw;
        try {
            raw = provider.remediateF4(command);
        } catch (AiUnavailableException ex) {
            recordCallUsage(0);
            long durationMs = elapsedMs(startNanos);
            String aiCallId = writeLog(AiPurpose.F4_SINGLE, null, modelId, promptKey, promptVersion,
                    statusFor(ex.reason()), requestHash, requestExcerpt, null, 0, 0, 0, durationMs, false,
                    null, null, errorCode(ex.reason()), errorMessage(ex));
            return f4FailedResult(aiCallId, promptKey, promptVersion, modelId, ex.reason(), durationMs);
        } catch (RuntimeException ex) {
            recordCallUsage(0);
            long durationMs = elapsedMs(startNanos);
            AiDegradeReason reason = AiDegradeReason.AI_OUTPUT_INVALID;
            String aiCallId = writeLog(AiPurpose.F4_SINGLE, null, modelId, promptKey, promptVersion,
                    "FAILED", requestHash, requestExcerpt, null, 0, 0, 0, durationMs, false,
                    null, null, errorCode(reason), "AI 处理异常（" + reason.name() + "）");
            return f4FailedResult(aiCallId, promptKey, promptVersion, modelId, reason, durationMs);
        }
        if (raw == null || !raw.succeeded()) {
            AiDegradeReason reason = raw == null || raw.degradeReason() == null
                    ? AiDegradeReason.AI_OUTPUT_INVALID : raw.degradeReason();
            recordCallUsage(0);
            long durationMs = elapsedMs(startNanos);
            String aiCallId = writeLog(AiPurpose.F4_SINGLE, null, modelId, promptKey, promptVersion,
                    statusFor(reason), requestHash, requestExcerpt, null, 0, 0, 0, durationMs, false,
                    null, null, errorCode(reason), "模型未返回有效结果（" + reason.name() + "）");
            return f4FailedResult(aiCallId, promptKey, promptVersion, modelId, reason, durationMs);
        }

        // 4) 成功：注入扫描告警（defect）+ 日志 + 回填 aiCallId + 写缓存
        int promptTokens = Math.max(0, raw.promptTokens());
        int completionTokens = Math.max(0, raw.completionTokens());
        recordCallUsage(promptTokens + completionTokens);
        long durationMs = raw.durationMs() > 0 ? raw.durationMs() : elapsedMs(startNanos);
        List<AiWarning> warnings = new ArrayList<>();
        if (InjectionScanner.suspicious(defect)) {
            warnings.add(new AiWarning("INJECTION_SUSPECTED", INJECTION_WARNING_MESSAGE));
        }
        String responseExcerpt = clip(measuresJson(raw.corrective()), EXCERPT_MAX_CHARS);
        String aiCallId = writeLog(AiPurpose.F4_SINGLE, null, modelId, promptKey, promptVersion,
                "SUCCEEDED", requestHash, requestExcerpt, responseExcerpt,
                promptTokens, completionTokens, promptTokens + completionTokens, durationMs, false,
                null, null, null, null);
        F4RemediateResult result = new F4RemediateResult(true, aiCallId, promptKey, promptVersion, modelId,
                raw.corrective(), raw.preventive(), raw.extraMeasures(), raw.confidence(),
                List.copyOf(warnings), null, promptTokens, completionTokens, durationMs, false);
        if (f4Cache != null) {
            f4Cache.put(f4CacheKey(promptVersion, modelId, command), result);
        }
        return result;
    }

    private static F4RemediateResult f4FailedResult(String aiCallId, String promptKey, String promptVersion,
                                                    String modelId, AiDegradeReason reason, long durationMs) {
        return new F4RemediateResult(false, aiCallId, promptKey, promptVersion, modelId, List.of(), List.of(),
                List.of(), "LOW", List.of(), reason, 0, 0, durationMs, false);
    }

    private String measuresJson(List<?> measures) {
        try {
            Map<String, Object> root = new LinkedHashMap<>();
            root.put("measures", measures);
            return objectMapper.writeValueAsString(root);
        } catch (RuntimeException ex) {
            return "{\"measures\":[]}";
        }
    }

    private static String nvl(String value) {
        return value == null ? "" : value;
    }

    private static String interpretCacheKey(String promptVersion, String modelId, String clauseId, String clauseNo,
                                            String profileSummary, String linkedRulesSummary, String supplement) {
        return sha256Hex(promptVersion + '|' + modelId + '|' + clauseId + '|' + clauseNo + '|'
                + nullToEmpty(profileSummary) + '|' + nullToEmpty(linkedRulesSummary) + '|'
                + nullToEmpty(supplement));
    }
    private static String f3CacheKey(String promptVersion, String modelId, String inputText,
                                     String profileSummary, String clauseNoPath) {
        return sha256Hex(promptVersion + "|" + modelId + "|" + inputText + "|"
                + profileSummary + "|" + clauseNoPath);
    }

    private static String f4CacheKey(String promptVersion, String modelId, F4RemediateCommand c) {
        StringBuilder sb = new StringBuilder(256);
        sb.append(promptVersion).append('|').append(modelId).append('|')
                .append(nvl(c.issueRef())).append('|').append(nvl(c.defect())).append('|')
                .append(nvl(c.location())).append('|').append(nvl(c.objectName())).append('|')
                .append(nvl(c.quantityText())).append('|').append(nvl(c.clauseNo())).append('|')
                .append(nvl(c.clauseTitle())).append('|').append(nvl(c.clauseExcerpt())).append('|')
                .append(nvl(c.ruleCode())).append('|').append(nvl(c.ruleLevel())).append('|')
                .append(nvl(c.ruleSummary())).append('|').append(nvl(c.profileSummary())).append('|')
                .append(nvl(c.severity()));
        return sha256Hex(sb.toString());
    }

    // ------------------------------------------------------------------ agentChat（M8）

    /**
     * Agent ReAct 循环的多轮 JSON 对话：不缓存（对话有状态）；预算护栏同前；对最后一条 user 消息做注入扫描
     * （命中加 INJECTION_SUSPECTED 告警但不阻断）；成功/失败都写 ai_call_log（purpose=AGENT_CHAT、
     * prompt_key=agent-react、prompt_version=agent-react@v1）；失败不抛异常，返回 succeeded=false + degradeReason。
     * messages 为空 / 超过 30 条 / 任一 content 空白 → IllegalArgumentException。
     */
    @Override
    public AgentChatResult agentChat(AgentChatCommand command) {
        if (command == null) {
            throw new IllegalArgumentException("AgentChatCommand 不能为空");
        }
        List<ChatTurn> messages = command.messages();
        if (messages == null || messages.isEmpty()) {
            throw new IllegalArgumentException("对话消息不能为空");
        }
        if (messages.size() > AGENT_CHAT_MAX_MESSAGES) {
            throw new IllegalArgumentException("对话消息条数不能超过 " + AGENT_CHAT_MAX_MESSAGES
                    + " 条，实际 " + messages.size());
        }
        for (ChatTurn turn : messages) {
            if (turn == null || turn.content() == null || turn.content().isBlank()) {
                throw new IllegalArgumentException("对话消息内容不能为空");
            }
        }
        String modelId = provider.chatModelId();
        String promptKey = AGENT_REACT_PROMPT_KEY;
        String promptVersion = AGENT_REACT_PROMPT_VERSION;
        long startNanos = System.nanoTime();
        String lastUser = lastUserContent(messages);
        String requestExcerpt = clip(lastUser, EXCERPT_MAX_CHARS);
        String requestHash = sha256Hex(requestExcerpt);

        // 1) 预算护栏：超限不抛出，转成降级结果 + FAILED 日志
        try {
            checkBudget();
        } catch (AiUnavailableException ex) {
            long durationMs = elapsedMs(startNanos);
            String aiCallId = writeLog(AiPurpose.AGENT_CHAT, command.actorId(), modelId, promptKey, promptVersion,
                    "FAILED", requestHash, requestExcerpt, null, 0, 0, 0, durationMs, false,
                    command.refType(), command.refId(), errorCode(ex.reason()), errorMessage(ex));
            return failedAgentChat(aiCallId, modelId, ex.reason(), durationMs);
        }

        // 2) 调用 provider：任何异常都降级为 succeeded=false（不向调用方抛）
        AgentChatResult raw;
        try {
            raw = provider.agentChat(command);
        } catch (AiUnavailableException ex) {
            recordCallUsage(0);
            long durationMs = elapsedMs(startNanos);
            String aiCallId = writeLog(AiPurpose.AGENT_CHAT, command.actorId(), modelId, promptKey, promptVersion,
                    statusFor(ex.reason()), requestHash, requestExcerpt, null, 0, 0, 0, durationMs, false,
                    command.refType(), command.refId(), errorCode(ex.reason()), errorMessage(ex));
            return failedAgentChat(aiCallId, modelId, ex.reason(), durationMs);
        } catch (RuntimeException ex) {
            recordCallUsage(0);
            long durationMs = elapsedMs(startNanos);
            AiDegradeReason reason = AiDegradeReason.AI_OUTPUT_INVALID;
            String aiCallId = writeLog(AiPurpose.AGENT_CHAT, command.actorId(), modelId, promptKey, promptVersion,
                    "FAILED", requestHash, requestExcerpt, null, 0, 0, 0, durationMs, false,
                    command.refType(), command.refId(), errorCode(reason), "AI 处理异常（" + reason.name() + "）");
            return failedAgentChat(aiCallId, modelId, reason, durationMs);
        }
        if (raw == null || !raw.succeeded() || raw.content() == null || raw.content().isBlank()) {
            AiDegradeReason reason = raw != null && raw.succeeded()
                    ? AiDegradeReason.AI_OUTPUT_INVALID
                    : parseDegradeReason(raw == null ? null : raw.degradeReason());
            recordCallUsage(0);
            long durationMs = elapsedMs(startNanos);
            String aiCallId = writeLog(AiPurpose.AGENT_CHAT, command.actorId(), modelId, promptKey, promptVersion,
                    statusFor(reason), requestHash, requestExcerpt, null, 0, 0, 0, durationMs, false,
                    command.refType(), command.refId(), errorCode(reason), "模型未返回有效结果（" + reason.name() + "）");
            return failedAgentChat(aiCallId, modelId, reason, durationMs);
        }

        // 3) 成功：最后一条 user 消息注入扫描 + 日志 + 回填 aiCallId（不缓存）
        int promptTokens = Math.max(0, raw.promptTokens());
        int completionTokens = Math.max(0, raw.completionTokens());
        recordCallUsage(promptTokens + completionTokens);
        long durationMs = raw.durationMs() > 0 ? raw.durationMs() : elapsedMs(startNanos);
        List<AiWarning> warnings = new ArrayList<>();
        if (InjectionScanner.suspicious(lastUser)) {
            warnings.add(new AiWarning("INJECTION_SUSPECTED", INJECTION_WARNING_MESSAGE));
        }
        String finalModelId = isBlank(raw.modelId()) ? modelId : raw.modelId();
        String confidence = isBlank(raw.confidence()) ? "MEDIUM" : raw.confidence();
        String content = raw.content();
        String aiCallId = writeLog(AiPurpose.AGENT_CHAT, command.actorId(), finalModelId, promptKey, promptVersion,
                "SUCCEEDED", requestHash, requestExcerpt, clip(content, EXCERPT_MAX_CHARS),
                promptTokens, completionTokens, promptTokens + completionTokens, durationMs, false,
                command.refType(), command.refId(), null, null);
        return new AgentChatResult(true, aiCallId, finalModelId, content, confidence, List.copyOf(warnings), null,
                promptTokens, completionTokens, durationMs);
    }

    private static AgentChatResult failedAgentChat(String aiCallId, String modelId, AiDegradeReason reason,
                                                   long durationMs) {
        return new AgentChatResult(false, aiCallId, modelId, null, "LOW", List.of(),
                reason == null ? AiDegradeReason.AI_OUTPUT_INVALID.name() : reason.name(), 0, 0, durationMs);
    }

    /** 最后一条 user 消息内容（无 user 消息时退回最后一条消息内容），用于日志摘要与注入扫描。 */
    private static String lastUserContent(List<ChatTurn> messages) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            ChatTurn turn = messages.get(i);
            String role = turn == null || turn.role() == null ? "" : turn.role().trim();
            if ("user".equalsIgnoreCase(role)) {
                return turn.content() == null ? "" : turn.content();
            }
        }
        ChatTurn last = messages.get(messages.size() - 1);
        return last == null || last.content() == null ? "" : last.content();
    }

    private static AiDegradeReason parseDegradeReason(String raw) {
        if (raw == null || raw.isBlank()) {
            return AiDegradeReason.AI_OUTPUT_INVALID;
        }
        try {
            return AiDegradeReason.valueOf(raw.trim());
        } catch (IllegalArgumentException ex) {
            return AiDegradeReason.AI_OUTPUT_INVALID;
        }
    }

    // ------------------------------------------------------------------ recordSkipped

    @Override
    public String recordSkipped(AiPurpose purpose, Long actorId, String requestExcerpt, String reason) {
        AiPurpose effectivePurpose = purpose == null ? AiPurpose.F1_MATCH : purpose;
        String excerpt = clip(requestExcerpt, EXCERPT_MAX_CHARS);
        String hash = excerpt == null || excerpt.isEmpty() ? null : sha256Hex(excerpt);
        // 不计入预算：仅留痕一条 REJECTED_INSUFFICIENT_EVIDENCE 日志
        return logs.insert(new AiCallLogRepository.InsertCommand(
                effectivePurpose.name(), actorId, "", "", "", "REJECTED_INSUFFICIENT_EVIDENCE", hash,
                excerpt, null, 0, 0, 0, 0, false, 0, null, null, currentTraceId(), null,
                clip(reason, MESSAGE_MAX_CHARS)));
    }

    // ------------------------------------------------------------------ 预算护栏（进程内按日）

    private void checkBudget() {
        synchronized (budgetLock) {
            rollBudgetDayIfNeeded();
            if (props.dailyCallLimit() > 0 && dailyCalls >= props.dailyCallLimit()) {
                throw budgetExceeded();
            }
            if (props.dailyTokenBudget() > 0 && dailyTokens >= props.dailyTokenBudget()) {
                throw budgetExceeded();
            }
        }
    }

    private void recordCallUsage(int tokens) {
        synchronized (budgetLock) {
            rollBudgetDayIfNeeded();
            dailyCalls++;
            if (tokens > 0) {
                dailyTokens += tokens;
            }
        }
    }

    private void rollBudgetDayIfNeeded() {
        LocalDate today = LocalDate.now(BUDGET_ZONE);
        if (!today.equals(budgetDay)) {
            budgetDay = today;
            dailyCalls = 0L;
            dailyTokens = 0L;
        }
    }

    private static AiUnavailableException budgetExceeded() {
        return new AiUnavailableException(AiDegradeReason.AI_BUDGET_EXCEEDED, "今日 AI 调用额度已用完，请明日再试");
    }

    // ------------------------------------------------------------------ 日志写入

    private String writeLog(AiPurpose purpose, Long actorId, String modelName, String promptKey,
                            String promptVersion, String status, String requestHash, String requestExcerpt,
                            String responseExcerpt, int promptTokens, int completionTokens, int totalTokens,
                            long durationMs, boolean cacheHit, String refType, String refId,
                            String errorCode, String errorMessage) {
        return logs.insert(new AiCallLogRepository.InsertCommand(
                purpose.name(),
                actorId,
                nullToEmpty(modelName),
                nullToEmpty(promptKey),
                nullToEmpty(promptVersion),
                status,
                requestHash,
                clip(requestExcerpt, EXCERPT_MAX_CHARS),
                clip(responseExcerpt, EXCERPT_MAX_CHARS),
                Math.max(0, promptTokens),
                Math.max(0, completionTokens),
                Math.max(0, totalTokens),
                (int) Math.min(Math.max(0L, durationMs), Integer.MAX_VALUE),
                cacheHit,
                0,
                refType,
                refId,
                currentTraceId(),
                errorCode,
                clip(errorMessage, MESSAGE_MAX_CHARS)));
    }

    private static String statusFor(AiDegradeReason reason) {
        return reason == AiDegradeReason.AI_TIMEOUT ? "TIMEOUT" : "FAILED";
    }

    /** reason → error_code 映射（TIMEOUT 4001、RATE_LIMITED 4002、OUTPUT_INVALID 4003、BUDGET 4004、NOT_CONFIGURED 4005）。 */
    private static String errorCode(AiDegradeReason reason) {
        if (reason == null) {
            return null;
        }
        return switch (reason) {
            case AI_TIMEOUT -> "SAE-AI-4001";
            case AI_RATE_LIMITED -> "SAE-AI-4002";
            case AI_OUTPUT_INVALID -> "SAE-AI-4003";
            case AI_BUDGET_EXCEEDED -> "SAE-AI-4004";
            case AI_NOT_CONFIGURED -> "SAE-AI-4005";
            default -> null;
        };
    }

    private static String errorMessage(AiUnavailableException ex) {
        AiDegradeReason reason = ex.reason();
        String message = ex.getMessage();
        String reasonName = reason == null ? "UNKNOWN" : reason.name();
        if (message == null || message.isBlank()) {
            return "AI 调用失败（" + reasonName + "）";
        }
        return message + "（" + reasonName + "）";
    }

    // ------------------------------------------------------------------ 缓存 key / 摘要

    private static String embedCacheKey(String modelId, String text) {
        return sha256Hex(modelId + "|" + text);
    }

    private static String rerankCacheKey(String promptVersion, String modelId, String query,
                                         List<F1Source> candidates, String profileSummary) {
        StringBuilder sb = new StringBuilder();
        sb.append(promptVersion).append('|').append(modelId).append('|').append(query).append('|');
        for (F1Source source : candidates) {
            sb.append(source.clauseId()).append(',');
        }
        sb.append('|').append(profileSummary == null ? "" : profileSummary);
        return sha256Hex(sb.toString());
    }

    private static String candidateIds(List<F1Source> candidates) {
        List<String> ids = new ArrayList<>(candidates.size());
        for (F1Source source : candidates) {
            ids.add(source.clauseId() == null ? "" : source.clauseId());
        }
        return String.join(",", ids);
    }

    private String itemsJson(List<F1RerankItem> items) {
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("candidates", items == null ? List.of() : items);
        try {
            return objectMapper.writeValueAsString(root);
        } catch (RuntimeException ex) {
            return "{\"candidates\":[]}";
        }
    }

    private static String joinFirst(List<String> texts, int maxItems) {
        StringBuilder sb = new StringBuilder();
        int limit = Math.min(maxItems, texts.size());
        for (int i = 0; i < limit; i++) {
            if (i > 0) {
                sb.append(" | ");
            }
            sb.append(texts.get(i));
        }
        return sb.toString();
    }

    private static String currentTraceId() {
        String traceId = MDC.get(TRACE_ID_MDC_KEY);
        return traceId == null || traceId.isBlank() ? null : traceId;
    }

    private static String sha256Hex(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest((value == null ? "" : value).getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("当前 JVM 不支持 SHA-256", ex);
        }
    }

    private static String clip(String value, int maxChars) {
        if (value == null) {
            return null;
        }
        return value.length() <= maxChars ? value : value.substring(0, maxChars);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    private static boolean isBlank(String value) {
        return value == null || value.isBlank();
    }

    private static long elapsedMs(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000);
    }
}
