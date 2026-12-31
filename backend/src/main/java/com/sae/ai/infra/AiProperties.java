package com.sae.ai.infra;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * AI 模块配置（application.yml 的 {@code sae.ai.*}）。
 *
 * <p>字段名与 yml 的 kebab-case 自动绑定。{@code mode} 去空白并转大写，只允许 STUB / REAL，
 * 其它值在绑定阶段直接抛异常（启动失败并给出中文原因，不静默降级）。</p>
 *
 * <p>模型档案（M8）：{@code chat-profile} 选择生效档案，{@code profiles} 为命名模型档案
 * （每个档案可独立配置 baseUrl/apiKey/chatModel/embeddingModel）；旧扁平字段（baseUrl/apiKey/chatModel/
 * embeddingModel）继续保留作为默认值与档案字段为空时的回落项。解析统一走 {@link #resolveProfile()}。</p>
 *
 * @param mode                运行模式：STUB / REAL
 * @param baseUrl             REAL 模式 OpenAI 兼容接口根地址（扁平字段，默认回落值）
 * @param apiKey              REAL 模式密钥（只来自 .env/环境变量；不日志、不落库、不返回）
 * @param chatModel           REAL 模式对话模型名（扁平字段）
 * @param embeddingModel      REAL 模式向量模型名（扁平字段）
 * @param embeddingDim        向量维数（必须为 1024）
 * @param embeddingBatchSize  单次向量化文本条数上限（默认 32）
 * @param rerankMaxCandidates 重排候选上限（默认 8）
 * @param maxAttempts         单次调用最大尝试次数（含首次；默认 2 = 传输层重试 1 次）
 * @param maxOutputTokens     重排输出 token 上限
 * @param connectTimeoutMs    连接超时（毫秒）
 * @param readTimeoutMs       读超时（毫秒）
 * @param retryBackoffMs      传输层重试间隔（毫秒，默认 300）
 * @param cacheTtlHours       进程内缓存 TTL（小时）
 * @param dailyTokenBudget    进程内每日 token 预算（<=0 表示不限）
 * @param dailyCallLimit      进程内每日调用次数上限（<=0 表示不限）
 * @param cacheEnabled        是否启用进程内缓存
 * @param chatProfile         生效模型档案名（默认 "default"）
 * @param profiles            命名模型档案（档案字段为空串时回落对应的扁平字段）
 */
@ConfigurationProperties(prefix = "sae.ai")
public record AiProperties(
        String mode,
        String baseUrl,
        String apiKey,
        String chatModel,
        String embeddingModel,
        int embeddingDim,
        int embeddingBatchSize,
        int rerankMaxCandidates,
        int maxAttempts,
        int maxOutputTokens,
        int connectTimeoutMs,
        int readTimeoutMs,
        int retryBackoffMs,
        int cacheTtlHours,
        long dailyTokenBudget,
        int dailyCallLimit,
        boolean cacheEnabled,
        String chatProfile,
        Map<String, ModelProfile> profiles) {

    /** 默认档案名。 */
    public static final String DEFAULT_PROFILE = "default";

    /** 命名模型档案：四类配置均可不填（空串回落扁平字段，便于 .env 只覆盖单个字段）。 */
    public record ModelProfile(String baseUrl, String apiKey, String chatModel, String embeddingModel) {

        public ModelProfile {
            baseUrl = normalize(baseUrl);
            apiKey = normalize(apiKey);
            chatModel = normalize(chatModel);
            embeddingModel = normalize(embeddingModel);
        }
    }

    /**
     * 解析后的生效模型配置。
     *
     * @param baseUrl        OpenAI 兼容接口根地址
     * @param apiKey         密钥
     * @param chatModel      对话模型
     * @param embeddingModel 向量模型
     * @param profileName    生效档案名（未配置档案回落时为 "default"）
     * @param partial        任一必需项（baseUrl/apiKey/chatModel/embeddingModel）为空 → true
     */
    public record ResolvedProfile(String baseUrl, String apiKey, String chatModel, String embeddingModel,
                                  String profileName, boolean partial) {

        /** 缺失的必需项（用于启动告警提示检查 .env）。 */
        public java.util.List<String> missingFields() {
            java.util.List<String> missing = new java.util.ArrayList<>(4);
            if (baseUrl.isBlank()) {
                missing.add("base-url（AI_BASE_URL）");
            }
            if (apiKey.isBlank()) {
                missing.add("api-key（AI_API_KEY）");
            }
            if (chatModel.isBlank()) {
                missing.add("chat-model（SAE_AI_CHAT_MODEL）");
            }
            if (embeddingModel.isBlank()) {
                missing.add("embedding-model（SAE_AI_EMBEDDING_MODEL）");
            }
            return java.util.List.copyOf(missing);
        }
    }

    public AiProperties {
        String normalizedMode = (mode == null || mode.isBlank()) ? AiMode.STUB.name() : mode.trim().toUpperCase(Locale.ROOT);
        if (!AiMode.STUB.name().equals(normalizedMode) && !AiMode.REAL.name().equals(normalizedMode)) {
            throw new IllegalStateException("sae.ai.mode 配置非法：" + mode + "（仅支持 STUB 或 REAL）");
        }
        mode = normalizedMode;
        baseUrl = normalize(baseUrl);
        apiKey = normalize(apiKey);
        chatModel = normalize(chatModel);
        embeddingModel = normalize(embeddingModel);
        if (embeddingDim <= 0) {
            embeddingDim = 1024;
        }
        if (embeddingBatchSize <= 0) {
            embeddingBatchSize = 32;
        }
        if (rerankMaxCandidates <= 0) {
            rerankMaxCandidates = 8;
        }
        if (maxAttempts <= 0) {
            maxAttempts = 2;
        }
        if (maxOutputTokens <= 0) {
            maxOutputTokens = 1500;
        }
        if (connectTimeoutMs <= 0) {
            connectTimeoutMs = 5000;
        }
        if (readTimeoutMs <= 0) {
            readTimeoutMs = 25000;
        }
        if (retryBackoffMs <= 0) {
            retryBackoffMs = 300;
        }
        if (cacheTtlHours <= 0) {
            cacheTtlHours = 24;
        }
        chatProfile = (chatProfile == null || chatProfile.isBlank()) ? DEFAULT_PROFILE : chatProfile.trim();
        Map<String, ModelProfile> normalizedProfiles = new LinkedHashMap<>();
        if (profiles != null) {
            for (Map.Entry<String, ModelProfile> entry : profiles.entrySet()) {
                if (entry.getKey() == null || entry.getKey().isBlank() || entry.getValue() == null) {
                    continue;
                }
                normalizedProfiles.put(entry.getKey().trim(), entry.getValue());
            }
        }
        profiles = Collections.unmodifiableMap(normalizedProfiles);
    }

    public AiMode aiMode() {
        return AiMode.valueOf(mode);
    }

    public boolean realMode() {
        return AiMode.REAL.name().equals(mode);
    }

    /**
     * 解析生效模型配置（M8 统一模型配置切换）。
     *
     * <ul>
     *   <li>{@code profiles} 为空或不含 {@code chatProfile}：回落扁平字段（{@code profileName="default"}）；
     *       但 {@code chatProfile} 显式非 {@code default} 且档案不存在 → 抛 {@link IllegalStateException}（启动失败）；</li>
     *   <li>命中档案：档案内字段为空串时回落扁平字段对应项（便于 .env 覆盖单个字段）；</li>
     *   <li>{@code partial=true} 表示任一必需项为空（REAL 模式下调用会 {@code AI_NOT_CONFIGURED}，不阻断启动）。</li>
     * </ul>
     */
    public ResolvedProfile resolveProfile() {
        String name = (chatProfile == null || chatProfile.isBlank()) ? DEFAULT_PROFILE : chatProfile.trim();
        ModelProfile profile = profiles == null ? null : profiles.get(name);
        if (profile == null) {
            if (!DEFAULT_PROFILE.equals(name)) {
                throw new IllegalStateException("sae.ai.chat-profile 指向不存在的模型档案：" + name
                        + "（已配置档案：" + (profiles == null || profiles.isEmpty() ? "无" : String.join("、", profiles.keySet()))
                        + "；请检查 SAE_AI_CHAT_PROFILE 与 sae.ai.profiles）");
            }
            return resolved(name, baseUrl, apiKey, chatModel, embeddingModel);
        }
        String resolvedBaseUrl = profile.baseUrl().isBlank() ? baseUrl : profile.baseUrl();
        String resolvedApiKey = profile.apiKey().isBlank() ? apiKey : profile.apiKey();
        String resolvedChatModel = profile.chatModel().isBlank() ? chatModel : profile.chatModel();
        String resolvedEmbeddingModel = profile.embeddingModel().isBlank() ? embeddingModel : profile.embeddingModel();
        return resolved(name, resolvedBaseUrl, resolvedApiKey, resolvedChatModel, resolvedEmbeddingModel);
    }

    private static ResolvedProfile resolved(String profileName, String baseUrl, String apiKey, String chatModel,
                                            String embeddingModel) {
        String b = normalize(baseUrl);
        String k = normalize(apiKey);
        String c = normalize(chatModel);
        String e = normalize(embeddingModel);
        boolean partial = b.isBlank() || k.isBlank() || c.isBlank() || e.isBlank();
        return new ResolvedProfile(b, k, c, e, profileName, partial);
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim();
    }
}
