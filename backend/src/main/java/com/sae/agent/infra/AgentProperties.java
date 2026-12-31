package com.sae.agent.infra;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Agent 配置（{@code sae.agent.*}，见 application.yml）。全部为严格正整数：任一非正数则启动失败并给出中文原因，
 * 避免配置写错后静默退化（如工具超时为 0 导致每次调用立即超时）。
 *
 * @param maxSteps            一次运行允许的工具调用次数上限（之后强制收尾 1 次）
 * @param historyMessageLimit 带入提示词的历史消息条数上限
 * @param workerPoolSize      并发执行线程数（core = max）
 * @param queueCapacity       等待队列长度（满则 503 SAE-AGENT-4001）
 * @param toolTimeoutMs       单个工具执行超时（毫秒）
 * @param maxInputLength      单条用户输入最大字符数
 * @param maxOutputTokens     每次决策输出 token 上限
 */
@ConfigurationProperties(prefix = "sae.agent")
public record AgentProperties(
        int maxSteps,
        int historyMessageLimit,
        int workerPoolSize,
        int queueCapacity,
        long toolTimeoutMs,
        int maxInputLength,
        int maxOutputTokens) {

    public AgentProperties {
        requirePositive("max-steps", maxSteps);
        requirePositive("history-message-limit", historyMessageLimit);
        requirePositive("worker-pool-size", workerPoolSize);
        requirePositive("queue-capacity", queueCapacity);
        requirePositive("tool-timeout-ms", toolTimeoutMs);
        requirePositive("max-input-length", maxInputLength);
        requirePositive("max-output-tokens", maxOutputTokens);
    }

    private static void requirePositive(String key, long value) {
        if (value <= 0) {
            throw new IllegalStateException("Agent 配置错误：sae.agent." + key + " 必须为正整数，当前为 " + value);
        }
    }
}
