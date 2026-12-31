package com.sae.ai.api;

import java.util.List;

/**
 * Agent 多轮 JSON 对话结果（M8）：content 为模型原始输出串（协议 JSON，由 agent 模块解析校验）。
 * 任何模型侧失败都不抛异常，而是 succeeded=false + degradeReason（枚举名，如 AI_NOT_CONFIGURED）。
 *
 * @param succeeded        是否成功
 * @param aiCallId         本次调用留痕的 ai_call_log.ai_call_id（失败时也可能有）
 * @param modelId          实际使用的对话模型 id
 * @param content          模型输出原文（协议 JSON 字符串）
 * @param confidence       置信度（HIGH/MEDIUM/LOW）
 * @param warnings         告警（如 INJECTION_SUSPECTED）
 * @param degradeReason    降级原因（AiDegradeReason 枚举名；成功时为 null）
 * @param promptTokens     输入 token 数
 * @param completionTokens 输出 token 数
 * @param durationMs       耗时（毫秒）
 */
public record AgentChatResult(boolean succeeded, String aiCallId, String modelId, String content,
                              String confidence, List<AiWarning> warnings, String degradeReason,
                              int promptTokens, int completionTokens, long durationMs) {
}
