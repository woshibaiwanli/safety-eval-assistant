package com.sae.ai.api;

/**
 * 多轮对话中的一条消息（M8 agentChat）。
 *
 * @param role    角色：system / user / assistant（原样映射到模型接口）
 * @param content 消息内容（非空白）
 */
public record ChatTurn(String role, String content) {
}
