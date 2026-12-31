package com.sae.agent.domain;

/**
 * 工具业务异常（中文消息）：例如参数范围不合法。由 ToolInvoker 转为观察 {"error":"..."}，
 * 不中断 ReAct 循环，模型可据此改参重试。
 */
public class AgentToolException extends RuntimeException {

    public AgentToolException(String message) {
        super(message);
    }

    public AgentToolException(String message, Throwable cause) {
        super(message, cause);
    }
}
