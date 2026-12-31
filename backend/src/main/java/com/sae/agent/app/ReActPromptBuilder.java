package com.sae.agent.app;

import com.sae.agent.api.dto.ToolDefinition;
import com.sae.agent.domain.ToolParameter;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import org.springframework.stereotype.Component;

/**
 * ReAct 系统提示词组装（纯函数：同一模板 + 工具目录 + 步数上限 → 同一结果，便于单测）。
 *
 * <p>模板来自 classpath:agent/react-system.md（首行 HTML 注释声明 promptKey / promptVersion，不进入正文）。
 * 组装结果 = 模板正文 + 「可用工具」目录（每个工具一行：name、description、参数简约 schema） + 步数上限说明。</p>
 */
@Component
public class ReActPromptBuilder {

    /** 提示词标识（与 ai_call_log.prompt_key / prompt_version 口径一致）。 */
    public static final String PROMPT_KEY = "agent-react";
    public static final String PROMPT_VERSION = "agent-react@v1";
    /** 模板资源路径。 */
    public static final String TEMPLATE_LOCATION = "agent/react-system.md";

    private final String template;

    /** Spring 构造：加载 classpath 模板。 */
    public ReActPromptBuilder() {
        this(loadClasspathTemplate());
    }

    /** 单测构造：直接传入模板正文（允许带首行 HTML 注释，会被去掉）。 */
    public ReActPromptBuilder(String template) {
        this.template = stripHeaderComment(Objects.requireNonNull(template, "提示词模板不能为空"));
    }

    /** 提示词版本（写入 agent_run.prompt_version）。 */
    public String promptVersion() {
        return PROMPT_VERSION;
    }

    /**
     * 组装系统提示词。
     *
     * @param maxSteps 工具调用次数上限（写入步数限制说明）
     * @param tools    工具目录（按 name 排序，由 ToolRegistry 提供）
     */
    public String buildSystemPrompt(int maxSteps, List<ToolDefinition> tools) {
        if (maxSteps <= 0) {
            throw new IllegalArgumentException("maxSteps 必须大于 0");
        }
        List<ToolDefinition> catalog = tools == null ? List.of() : tools;
        StringBuilder sb = new StringBuilder(template.length() + 1024);
        sb.append(template);
        sb.append("\n\n可用工具（仅可调用以下工具）：");
        if (catalog.isEmpty()) {
            sb.append("\n（当前没有可用工具；请直接输出 final，并说明暂时无法查询依据）");
        } else {
            for (ToolDefinition tool : catalog) {
                sb.append("\n- ").append(tool.name()).append("：").append(tool.description())
                        .append("；参数：").append(describeParameters(tool.parameters()));
            }
        }
        sb.append("\n\n步数限制：本次运行最多调用工具 ").append(maxSteps)
                .append(" 次；达到上限后系统会要求你立即基于已有观察输出 final，不得再调用工具。");
        sb.append("\n再次强调：只输出一个严格合法的 JSON 对象，不要输出任何其他文字或 Markdown 代码围栏。");
        return sb.toString();
    }

    /** 参数简约 schema：{"query":"STRING 必填，检索关键词","topK":"INTEGER 可选，返回条数"}。 */
    static String describeParameters(List<ToolParameter> parameters) {
        if (parameters == null || parameters.isEmpty()) {
            return "{}";
        }
        StringBuilder sb = new StringBuilder("{");
        for (int i = 0; i < parameters.size(); i++) {
            ToolParameter p = parameters.get(i);
            if (i > 0) {
                sb.append("，");
            }
            sb.append("\"").append(p.name()).append("\":\"").append(p.type()).append(" ")
                    .append(p.required() ? "必填" : "可选");
            if (p.description() != null && !p.description().isBlank()) {
                sb.append("，").append(p.description().replace("\"", ""));
            }
            if (p.enumValues() != null && !p.enumValues().isEmpty()) {
                sb.append("，可选值：").append(String.join("/", p.enumValues()));
            }
            sb.append("\"");
        }
        return sb.append("}").toString();
    }

    /** 读取 classpath 模板并去掉首行开头的 HTML 注释（promptKey/promptVersion 声明行）。 */
    private static String loadClasspathTemplate() {
        ClassLoader loader = ReActPromptBuilder.class.getClassLoader();
        try (InputStream in = loader.getResourceAsStream(TEMPLATE_LOCATION)) {
            if (in == null) {
                throw new IllegalStateException("缺少 Agent 系统提示词模板：classpath:" + TEMPLATE_LOCATION);
            }
            String raw = new String(in.readAllBytes(), StandardCharsets.UTF_8);
            return stripHeaderComment(raw);
        } catch (IOException ex) {
            throw new IllegalStateException("读取 Agent 系统提示词模板失败：classpath:" + TEMPLATE_LOCATION, ex);
        }
    }

    /** 去掉正文开头的 HTML 注释（可多行），并 trim。 */
    static String stripHeaderComment(String raw) {
        String text = raw == null ? "" : raw.strip();
        while (text.startsWith("<!--")) {
            int end = text.indexOf("-->");
            if (end < 0) {
                break;
            }
            text = text.substring(end + 3).strip();
        }
        if (text.isBlank()) {
            throw new IllegalStateException("Agent 系统提示词模板正文为空");
        }
        return text;
    }
}
