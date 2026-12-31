package com.sae.agent.domain;

import java.util.List;
import java.util.Map;

/**
 * Agent 可调用工具的领域接口（纯 Java，不依赖 Spring/Jackson）。
 *
 * <p>实现类（{@code com.sae.agent.tools}）以 Spring Bean 注册，由 ToolRegistry 收集；
 * {@link #execute(Map)} 的入参已由 ToolArgumentValidator 规范化（类型转换/必填校验/未知参数忽略）。</p>
 */
public interface AgentTool {

    /** 工具名（全局唯一，匹配 ^[a-z][a-z0-9_]{1,40}$）。 */
    String name();

    /** 工具用途与返回摘要（供模型提示词与前端「可用工具」展示）。 */
    String description();

    /** 参数定义列表（可为空列表）。 */
    List<ToolParameter> parameters();

    /**
     * 执行工具并返回可 JSON 序列化的结果（通常为 Map）。
     * 参数业务校验失败请抛 {@link AgentToolException}（由 ToolInvoker 转成 error 观察，模型可改参重试）。
     */
    Object execute(Map<String, Object> arguments) throws Exception;
}
