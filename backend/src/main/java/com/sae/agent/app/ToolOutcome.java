package com.sae.agent.app;

/**
 * 一次工具调用的结果（不抛异常；失败以 success=false + resultJson={"error":"…"} 表达）。
 *
 * @param success            是否成功（参数校验通过、未超时且工具未抛异常）
 * @param resultJson         观察结果 JSON 文本（成功为工具返回值序列化并截断至 6000 字；失败为 {"error":"…"}）
 * @param durationMs         执行耗时（毫秒，含参数校验）
 * @param observationSummary 摘要（resultJson 前 120 字，用于 agent_step.observation_summary）
 */
public record ToolOutcome(boolean success, String resultJson, long durationMs, String observationSummary) {
}
