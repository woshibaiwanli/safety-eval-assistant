package com.sae.ai.api;

import java.util.List;

/**
 * Agent 多轮 JSON 对话命令（M8 ReAct 循环每次模型调用一条；消息由 agent 模块组装，自带全部上下文）。
 *
 * @param messages        对话消息（system/user/assistant，1–30 条；最后一条 user 消息用于注入扫描与日志摘要）
 * @param maxOutputTokens 本次输出 token 上限（null = 使用 sae.ai.max-output-tokens）
 * @param actorId         发起用户 id（写入 ai_call_log.actor_id，可空）
 * @param refType         业务引用类型（如 AGENT_RUN；写入 ai_call_log.ref_type，可空）
 * @param refId           业务引用 id（如 runId；写入 ai_call_log.ref_id，可空）
 */
public record AgentChatCommand(List<ChatTurn> messages, Integer maxOutputTokens, Long actorId,
                               String refType, String refId) {
}
