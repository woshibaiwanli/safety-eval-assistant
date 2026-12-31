package com.sae.agent.app;

/**
 * 模型输出不符合 ReAct 协议（非 JSON / 结构不合法）时抛出；message 为中文原因，
 * 会用于修复重试的提示语与 agent_step.error_message。
 */
public class InvalidReActOutputException extends RuntimeException {

    public InvalidReActOutputException(String message) {
        super(message);
    }
}
