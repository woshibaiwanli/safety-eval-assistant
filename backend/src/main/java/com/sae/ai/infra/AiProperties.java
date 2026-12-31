package com.sae.ai.infra;

import java.util.Locale;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * AI 模块配置（application.yml 的 {@code sae.ai.*}）。
 *
 * <p>字段名与 yml 的 kebab-case 自动绑定。{@code mode} 去空白并转大写，只允许 STUB / REAL，
 * 其它值在绑定阶段直接抛异常（启动失败并给出中文原因，不静默降级）。</p>
 *
 * @param mode                运行模式：STUB / REAL
 * @param baseUrl             REAL 模式 OpenAI 兼容接口根地址（如 https://api.openai.com/v1）
 * @param apiKey              REAL 模式密钥（只来自 .env/环境变量；不日志、不落库、不返回）
 * @param chatModel           REAL 模式对话模型名
 * @param embeddingModel      REAL 模式向量模型名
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
        boolean cacheEnabled) {

    public AiProperties {
        String normalizedMode = (mode == null || mode.isBlank()) ? AiMode.STUB.name() : mode.trim().toUpperCase(Locale.ROOT);
        if (!AiMode.STUB.name().equals(normalizedMode) && !AiMode.REAL.name().equals(normalizedMode)) {
            throw new IllegalStateException("sae.ai.mode 配置非法：" + mode + "（仅支持 STUB 或 REAL）");
        }
        mode = normalizedMode;
        baseUrl = baseUrl == null ? "" : baseUrl.trim();
        apiKey = apiKey == null ? "" : apiKey.trim();
        chatModel = chatModel == null ? "" : chatModel.trim();
        embeddingModel = embeddingModel == null ? "" : embeddingModel.trim();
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
    }

    public AiMode aiMode() {
        return AiMode.valueOf(mode);
    }

    public boolean realMode() {
        return AiMode.REAL.name().equals(mode);
    }
}
