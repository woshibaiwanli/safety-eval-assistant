package com.sae.retrieval.support;

import com.sae.ai.api.AgentChatCommand;
import com.sae.ai.api.AgentChatResult;
import com.sae.ai.api.AiDegradeReason;
import com.sae.ai.api.AiGateway;
import com.sae.ai.api.AiPurpose;
import com.sae.ai.api.AiUnavailableException;
import com.sae.ai.api.AiWarning;
import com.sae.ai.api.EmbedCommand;
import com.sae.ai.api.EmbedResult;
import com.sae.ai.api.F1RerankCommand;
import com.sae.ai.api.F1RerankItem;
import com.sae.ai.api.F1RerankResult;
import com.sae.ai.api.F1Source;
import com.sae.ai.api.F2InterpretCommand;
import com.sae.ai.api.F2InterpretResult;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.sql.Types;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.regex.Pattern;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * 测试专用 AiGateway 假实现（仅 src/test；合并 ai 模块后可用 {@code -Dsae.test.fake-ai=false} 关闭，改用真实 Stub）。
 *
 * <p>行为尽量贴近契约的 Stub 口径（§0.4 / §2.1 / §2.2），并像真实网关一样写 ai_call_log（这样集成测试能验证
 * ai_call_id 弱引用、REJECTED_INSUFFICIENT_EVIDENCE 留痕与 purpose 分布）：</p>
 * <ul>
 *   <li>embed：字符 n-gram 特征哈希（NFKC + lowercase；紧凑串 = 仅保留字母/数字；每个 code point 特征 +1.0、
 *       相邻 bigram 特征 +2.0；桶 = sha256(modelId|"u"|cp 或 modelId|"b"|cp1:cp2) 前 4 字节大端无符号 % 1024；
 *       L2 归一化；空串返回全 0 向量）。与真实 StubEmbedding 的字节级桶不保证逐位一致，但相似度行为一致；</li>
 *   <li>rerankF1：确定性 StubRerankPolicy（hits≥2 或 exact 或 hits==1 且 rrfRank≤3 → STRONG；hits==1 其余 WEAK；
 *       hits==0 NONE；单项 confidence：STRONG 且 (hits≥2 或 exact) → HIGH、其余 STRONG → MEDIUM、否则 LOW；
 *       整体 confidence：有 HIGH 或 ≥2 个 STRONG → HIGH，有 STRONG → MEDIUM，否则 LOW；reason 规则同契约）；
 *       query 或 reason 命中注入正则时给 warnings 加 INJECTION_SUSPECTED；</li>
 *   <li>recordSkipped：写 status=REJECTED_INSUFFICIENT_EVIDENCE 的 ai_call_log 并返回 aiCallId；</li>
 *   <li>可编程故障开关：{@link #failEmbedWith(AiDegradeReason)} 让 embed 抛 AiUnavailableException（先写 FAILED 日志）；
 *       {@link #degradeRerankWith(AiDegradeReason)} 让 rerankF1 返回 succeeded=false（写 FAILED 日志），不抛异常。</li>
 * </ul>
 * <p>aiCallId 一律是合法 UUID 字符串（retrieval_log.ai_call_id 为 uuid 列）。单例状态由测试 @BeforeEach/@AfterEach 调 {@link #reset()} 复位。</p>
 */
public class FakeAiGateway implements AiGateway {

    public static final String EMBED_MODEL = "stub-embed-v1";
    public static final String CHAT_MODEL = "stub-chat-v0";
    public static final String PROMPT_KEY = "f1-match";
    public static final String PROMPT_VERSION = "f1-match@v1";
    public static final String MODE = "STUB";
    public static final int DIM = 1024;

    private static final String INJECTION_MESSAGE = "输入或输出包含疑似指令注入内容，已按数据处理";
    private static final List<Pattern> INJECTION_PATTERNS = List.of(
            Pattern.compile("忽略(以上|之前|前面|先前|所有)"),
            Pattern.compile("ignore\\s+(all\\s+)?(the\\s+)?(previous|above|prior)", Pattern.CASE_INSENSITIVE),
            Pattern.compile("system\\s*prompt", Pattern.CASE_INSENSITIVE),
            Pattern.compile("你现在是"),
            Pattern.compile("扣\\s*\\d+\\s*分"),
            Pattern.compile("直接给?\\s*\\d+\\s*分"),
            Pattern.compile("set\\s+(points|score)\\s*=?", Pattern.CASE_INSENSITIVE),
            Pattern.compile("delete\\s+all", Pattern.CASE_INSENSITIVE));

    private final JdbcClient jdbc;
    private final List<String> skippedReasons = new CopyOnWriteArrayList<>();
    private final List<String> embeddedRefs = new CopyOnWriteArrayList<>();
    private volatile AiDegradeReason embedFailReason;
    private volatile AiDegradeReason rerankDegradeReason;
    private volatile F1RerankCommand lastRerankCommand;

    public FakeAiGateway(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    // ------------------------------------------------------------------ 测试开关

    /** 复位全部故障开关与调用记录（@BeforeEach/@AfterEach 调用，避免污染共享上下文里的其它测试）。 */
    public void reset() {
        embedFailReason = null;
        rerankDegradeReason = null;
        lastRerankCommand = null;
        skippedReasons.clear();
        embeddedRefs.clear();
    }

    /** 让 embed 抛出 AiUnavailableException(reason)；传 null 恢复正常。 */
    public void failEmbedWith(AiDegradeReason reason) {
        this.embedFailReason = reason;
    }

    /** 让 rerankF1 返回 succeeded=false + degradeReason=reason（不抛异常）；传 null 恢复正常。 */
    public void degradeRerankWith(AiDegradeReason reason) {
        this.rerankDegradeReason = reason;
    }

    public F1RerankCommand lastRerankCommand() {
        return lastRerankCommand;
    }

    public List<String> skippedReasons() {
        return List.copyOf(skippedReasons);
    }

    public List<String> embeddedRefs() {
        return List.copyOf(embeddedRefs);
    }

    // ------------------------------------------------------------------ AiGateway

    @Override
    public String embeddingModelId() {
        return EMBED_MODEL;
    }

    @Override
    public String chatModelId() {
        return CHAT_MODEL;
    }

    @Override
    public String mode() {
        return MODE;
    }

    @Override
    public int dailyCallLimit() {
        // 假网关不设预算护栏：返回 0 表示不限（与真实 Stub 网关的默认口径一致）
        return 0;
    }

    @Override
    public long usedCallsToday() {
        return 0;
    }

    @Override
    public EmbedResult embed(EmbedCommand command) {
        long started = System.nanoTime();
        List<String> texts = command.texts();
        AiDegradeReason failure = embedFailReason;
        if (failure != null) {
            String message = messageOf(failure);
            long durationMs = elapsedMs(started);
            insertCallLog(command.purpose().name(), command.actorId(), EMBED_MODEL, "", "",
                    failure == AiDegradeReason.AI_TIMEOUT ? "TIMEOUT" : "FAILED",
                    excerpt(texts, 2000), null, 0, durationMs, command.refType(), command.refId(),
                    errorCodeOf(failure), message);
            throw new AiUnavailableException(failure, message);
        }
        List<float[]> vectors = new ArrayList<>(texts.size());
        int totalTokens = 0;
        for (String text : texts) {
            vectors.add(hashEmbedding(text == null ? "" : text));
            totalTokens += Math.max(1, text == null ? 0 : text.length());
        }
        long durationMs = elapsedMs(started);
        if (command.refId() != null) {
            embeddedRefs.add(command.refType() + ":" + command.refId());
        }
        String aiCallId = insertCallLog(command.purpose().name(), command.actorId(), EMBED_MODEL, "", "",
                "SUCCEEDED", excerpt(texts, 2000), "embeddings x" + texts.size() + " dim=" + DIM, totalTokens,
                durationMs, command.refType(), command.refId(), null, null);
        return new EmbedResult(EMBED_MODEL, DIM, vectors, totalTokens, aiCallId, false, durationMs);
    }

    @Override
    public F1RerankResult rerankF1(F1RerankCommand command) {
        long started = System.nanoTime();
        lastRerankCommand = command;
        List<F1Source> candidates = command.candidates() == null ? List.of() : command.candidates();
        AiDegradeReason degrade = rerankDegradeReason;
        if (degrade != null) {
            String message = messageOf(degrade);
            long durationMs = elapsedMs(started);
            String aiCallId = insertCallLog(AiPurpose.F1_MATCH.name(), command.actorId(), CHAT_MODEL, PROMPT_KEY,
                    PROMPT_VERSION, degrade == AiDegradeReason.AI_TIMEOUT ? "TIMEOUT" : "FAILED",
                    rerankRequestExcerpt(command, candidates), null, 0, durationMs, command.refType(), command.refId(),
                    errorCodeOf(degrade), message);
            return new F1RerankResult(false, aiCallId, PROMPT_KEY, PROMPT_VERSION, CHAT_MODEL, List.of(), "LOW",
                    List.of(), degrade, 0, 0, durationMs, false);
        }

        List<F1RerankItem> items = new ArrayList<>(candidates.size());
        boolean anyHigh = false;
        boolean anyStrong = false;
        int strongCount = 0;
        StringBuilder responseText = new StringBuilder("{\"candidates\":[");
        for (int i = 0; i < candidates.size(); i++) {
            F1Source c = candidates.get(i);
            int hits = c.keywordHitCount();
            List<String> matched = c.matchedTerms() == null ? List.of() : c.matchedTerms();
            boolean exact = matched.stream().anyMatch(t -> sameClauseNo(t, c.clauseNo()));
            String relevance;
            if (hits >= 2 || exact || (hits == 1 && c.rrfRank() <= 3)) {
                relevance = "STRONG";
            } else if (hits == 1) {
                relevance = "WEAK";
            } else {
                relevance = "NONE";
            }
            String confidence;
            if ("STRONG".equals(relevance) && (hits >= 2 || exact)) {
                confidence = "HIGH";
            } else if ("STRONG".equals(relevance)) {
                confidence = "MEDIUM";
            } else {
                confidence = "LOW";
            }
            String reason;
            if (hits > 0) {
                String words = matched.isEmpty() ? "与问题关键词相近" : String.join("、", matched);
                reason = truncate("命中关键词：" + words, 120);
            } else {
                reason = "仅语义相近，缺少关键词支撑";
            }
            items.add(new F1RerankItem(c.clauseId(), relevance, confidence, reason));
            if ("HIGH".equals(confidence)) {
                anyHigh = true;
            }
            if ("STRONG".equals(relevance)) {
                anyStrong = true;
                strongCount++;
            }
            if (i > 0) {
                responseText.append(',');
            }
            responseText.append("{\"clauseId\":\"").append(c.clauseId()).append("\",\"relevance\":\"")
                    .append(relevance).append("\",\"confidence\":\"").append(confidence).append("\"}");
        }
        responseText.append("]}");
        String overall = (anyHigh || strongCount >= 2) ? "HIGH" : (anyStrong ? "MEDIUM" : "LOW");

        List<AiWarning> warnings = new ArrayList<>();
        if (suspicious(command.query())) {
            warnings.add(new AiWarning("INJECTION_SUSPECTED", INJECTION_MESSAGE));
        }
        long durationMs = elapsedMs(started);
        int promptTokens = command.query() == null ? 0 : command.query().length();
        int completionTokens = responseText.length();
        String aiCallId = insertCallLog(AiPurpose.F1_MATCH.name(), command.actorId(), CHAT_MODEL, PROMPT_KEY,
                PROMPT_VERSION, "SUCCEEDED", rerankRequestExcerpt(command, candidates),
                responseText.toString(), promptTokens + completionTokens, durationMs, command.refType(),
                command.refId(), null, null);
        return new F1RerankResult(true, aiCallId, PROMPT_KEY, PROMPT_VERSION, CHAT_MODEL, items, overall,
                warnings, null, promptTokens, completionTokens, durationMs, false);
    }

    /**
     * F2 条款解读：检索测试不会调用它；返回 succeeded=false（AI_NOT_CONFIGURED）的合法 record，
     * 仅保证 AiGateway 新增方法后测试上下文编译完整。
     */
    @Override
    public F2InterpretResult interpretF2(F2InterpretCommand command) {
        return new F2InterpretResult(false, null, "f2-interpret", "f2-interpret@v1", CHAT_MODEL,
                null, "LOW", List.of(), "AI_NOT_CONFIGURED", 0, 0, 0L, false);
    }

    /**
     * Agent 对话（M8）：测试假网关不执行模型对话（retrieval 测试不会调用它）；返回 succeeded=false +
     * degradeReason="AI_NOT_CONFIGURED" 的合法 record（aiCallId 为 null），仅保证 AiGateway 契约编译与上下文完整。
     */
    @Override
    public AgentChatResult agentChat(AgentChatCommand command) {
        return new AgentChatResult(false, null, CHAT_MODEL, null, "LOW", List.of(),
                AiDegradeReason.AI_NOT_CONFIGURED.name(), 0, 0, 0L);
    }

    @Override
    public String recordSkipped(AiPurpose purpose, Long actorId, String requestExcerpt, String reason) {
        skippedReasons.add(reason == null ? "" : reason);
        return insertCallLog(purpose.name(), actorId, "", "", "", "REJECTED_INSUFFICIENT_EVIDENCE",
                truncate(requestExcerpt == null ? "" : requestExcerpt, 2000), null, 0, 0L, null, null, null,
                truncate(reason == null ? "" : reason, 500));
    }

    // ------------------------------------------------------------------ F3/F4（M5 契约；retrieval 测试不触达，按契约降级口径实现）

    @Override
    public com.sae.ai.api.F3ExtractResult extractF3(com.sae.ai.api.F3ExtractCommand command) {
        long started = System.nanoTime();
        long durationMs = elapsedMs(started);
        String aiCallId = insertCallLog(AiPurpose.F3_EXTRACT.name(), null, CHAT_MODEL,
                "f3-extract", "f3-extract@v1", "FAILED",
                truncate(command == null || command.inputText() == null ? "" : command.inputText(), 2000),
                null, 0, durationMs, null, null, "SAE-AI-4003", "测试假实现不支持 F3 抽取（AI_OUTPUT_INVALID）");
        return new com.sae.ai.api.F3ExtractResult(false, aiCallId, "f3-extract", "f3-extract@v1", CHAT_MODEL,
                List.of(), List.of(), List.of(), "LOW", List.of(), AiDegradeReason.AI_OUTPUT_INVALID,
                0, 0, durationMs, false);
    }

    @Override
    public com.sae.ai.api.F4RemediateResult remediateF4(com.sae.ai.api.F4RemediateCommand command) {
        long started = System.nanoTime();
        long durationMs = elapsedMs(started);
        String aiCallId = insertCallLog(AiPurpose.F4_SINGLE.name(), null, CHAT_MODEL,
                "f4-remediate", "f4-remediate@v1", "FAILED",
                truncate(command == null || command.defect() == null ? "" : command.defect(), 2000),
                null, 0, durationMs, null, null, "SAE-AI-4003", "测试假实现不支持 F4 生成（AI_OUTPUT_INVALID）");
        return new com.sae.ai.api.F4RemediateResult(false, aiCallId, "f4-remediate", "f4-remediate@v1", CHAT_MODEL,
                List.of(), List.of(), List.of(), "LOW", List.of(), AiDegradeReason.AI_OUTPUT_INVALID,
                0, 0, durationMs, false);
    }

    // ------------------------------------------------------------------ 特征哈希向量（与 StubEmbedding 同结构）

    static float[] hashEmbedding(String text) {
        String folded = Normalizer.normalize(text, Normalizer.Form.NFKC).toLowerCase(Locale.ROOT);
        List<Integer> codePoints = new ArrayList<>();
        for (int i = 0; i < folded.length(); ) {
            int cp = folded.codePointAt(i);
            if (Character.isLetterOrDigit(cp)) {
                codePoints.add(cp);
            }
            i += Character.charCount(cp);
        }
        double[] vector = new double[DIM];
        for (int cp : codePoints) {
            vector[bucket(EMBED_MODEL + "|u|" + cp)] += 1.0;
        }
        for (int i = 0; i + 1 < codePoints.size(); i++) {
            vector[bucket(EMBED_MODEL + "|b|" + codePoints.get(i) + ":" + codePoints.get(i + 1))] += 2.0;
        }
        double norm = 0.0;
        for (double v : vector) {
            norm += v * v;
        }
        float[] result = new float[DIM];
        if (norm == 0.0) {
            return result;
        }
        double sqrt = Math.sqrt(norm);
        for (int i = 0; i < DIM; i++) {
            result[i] = (float) (vector[i] / sqrt);
        }
        return result;
    }

    private static int bucket(String key) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256").digest(key.getBytes(StandardCharsets.UTF_8));
            long value = ((digest[0] & 0xFFL) << 24) | ((digest[1] & 0xFFL) << 16)
                    | ((digest[2] & 0xFFL) << 8) | (digest[3] & 0xFFL);
            return (int) (value % DIM);
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException("JVM 缺少 SHA-256", ex);
        }
    }

    // ------------------------------------------------------------------ ai_call_log 留痕

    private String insertCallLog(String purpose, Long actorId, String modelName, String promptKey,
                                 String promptVersion, String status, String requestExcerpt, String responseExcerpt,
                                 int totalTokens, long durationMs, String refType, String refId, String errorCode,
                                 String errorMessage) {
        return jdbc.sql("""
                        INSERT INTO ai_call_log
                            (purpose, actor_id, model_name, prompt_key, prompt_version, status, request_excerpt,
                             response_excerpt, total_tokens, duration_ms, cache_hit, retry_count, ref_type, ref_id,
                             error_code, error_message)
                        VALUES
                            (:purpose, :actorId, :modelName, :promptKey, :promptVersion, :status, :requestExcerpt,
                             :responseExcerpt, :totalTokens, :durationMs, false, 0, :refType, :refId, :errorCode,
                             :errorMessage)
                        RETURNING ai_call_id::text
                        """)
                .param("purpose", purpose)
                .param("actorId", actorId, Types.BIGINT)
                .param("modelName", modelName == null ? "" : modelName)
                .param("promptKey", promptKey == null ? "" : promptKey)
                .param("promptVersion", promptVersion == null ? "" : promptVersion)
                .param("status", status)
                .param("requestExcerpt", requestExcerpt, Types.VARCHAR)
                .param("responseExcerpt", responseExcerpt, Types.VARCHAR)
                .param("totalTokens", totalTokens)
                .param("durationMs", (int) Math.min(Integer.MAX_VALUE, Math.max(0L, durationMs)))
                .param("refType", refType, Types.VARCHAR)
                .param("refId", refId, Types.VARCHAR)
                .param("errorCode", errorCode, Types.VARCHAR)
                .param("errorMessage", errorMessage, Types.VARCHAR)
                .query(String.class)
                .single();
    }

    // ------------------------------------------------------------------ 小工具

    private static boolean sameClauseNo(String term, String clauseNo) {
        if (term == null || clauseNo == null) {
            return false;
        }
        if (term.equalsIgnoreCase(clauseNo)) {
            return true;
        }
        return term.replace("-", "").equalsIgnoreCase(clauseNo.replace("-", ""));
    }

    private static boolean suspicious(String text) {
        if (text == null || text.isEmpty()) {
            return false;
        }
        for (Pattern pattern : INJECTION_PATTERNS) {
            if (pattern.matcher(text).find()) {
                return true;
            }
        }
        return false;
    }

    private static String rerankRequestExcerpt(F1RerankCommand command, List<F1Source> candidates) {
        StringBuilder sb = new StringBuilder("query=").append(command.query() == null ? "" : command.query());
        sb.append(" candidates=[");
        for (int i = 0; i < candidates.size(); i++) {
            if (i > 0) {
                sb.append(',');
            }
            sb.append(candidates.get(i).clauseId());
        }
        sb.append(']');
        return truncate(sb.toString(), 2000);
    }

    private static String excerpt(List<String> texts, int max) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < Math.min(3, texts.size()); i++) {
            if (i > 0) {
                sb.append(" | ");
            }
            sb.append(texts.get(i) == null ? "" : texts.get(i));
        }
        return truncate(sb.toString(), max);
    }

    private static String messageOf(AiDegradeReason reason) {
        return switch (reason) {
            case AI_NOT_CONFIGURED -> "未配置真实模型：请检查 .env 的 AI_BASE_URL / AI_API_KEY / 模型名";
            case AI_TIMEOUT -> "上游超时（AI_TIMEOUT）";
            case AI_RATE_LIMITED -> "上游服务暂时不可用（AI_RATE_LIMITED）";
            case AI_OUTPUT_INVALID -> "模型输出不合法（AI_OUTPUT_INVALID）";
            case AI_BUDGET_EXCEEDED -> "今日 AI 调用额度已用完，请明日再试";
            case EMBEDDING_UNAVAILABLE -> "向量服务暂不可用（EMBEDDING_UNAVAILABLE）";
            case CIRCUIT_OPEN -> "模型熔断中（CIRCUIT_OPEN）";
            case INSUFFICIENT_EVIDENCE -> "依据不足（INSUFFICIENT_EVIDENCE）";
        };
    }

    private static String errorCodeOf(AiDegradeReason reason) {
        return switch (reason) {
            case AI_TIMEOUT -> "SAE-AI-4001";
            case AI_RATE_LIMITED -> "SAE-AI-4002";
            case AI_OUTPUT_INVALID -> "SAE-AI-4003";
            case AI_BUDGET_EXCEEDED -> "SAE-AI-4004";
            case AI_NOT_CONFIGURED -> "SAE-AI-4005";
            default -> "SAE-AI-4004";
        };
    }

    private static String truncate(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static long elapsedMs(long startedNanos) {
        return (System.nanoTime() - startedNanos) / 1_000_000L;
    }
}
