package com.sae.agent.app;

import com.sae.agent.domain.ReActAction;
import com.sae.agent.domain.ReActDecision;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * ReAct 协议 JSON 解码与严格校验（Jackson 3）。
 *
 * <p>接受的两种决策：</p>
 * <ul>
 *   <li>{@code {"thought":"…","action":"tool_call","tool":"<工具名>","arguments":{…}}}</li>
 *   <li>{@code {"thought":"…","action":"final","answer":"…"}}</li>
 * </ul>
 *
 * <p>解码前去掉 Markdown 代码围栏（```json / ```）并 trim；要求根节点为 JSON 对象；
 * 结构不合法一律抛 {@link InvalidReActOutputException}（中文原因，供修复重试与错误步骤使用）。</p>
 */
@Component
public class ReActDecisionCodec {

    private static final TypeReference<LinkedHashMap<String, Object>> MAP_TYPE = new TypeReference<>() {
    };

    private final ObjectMapper objectMapper;

    public ReActDecisionCodec(ObjectMapper objectMapper) {
        this.objectMapper = objectMapper;
    }

    /**
     * 解码模型输出。
     *
     * @param content 模型输出原文
     * @return 决策（TOOL_CALL 或 FINAL）
     * @throws InvalidReActOutputException 输出为空 / 非 JSON / 不是对象 / 缺少必要字段
     */
    public ReActDecision decode(String content) {
        String text = stripFence(content);
        if (text.isEmpty()) {
            throw new InvalidReActOutputException("模型输出为空");
        }
        JsonNode root;
        try {
            root = objectMapper.readTree(text);
        } catch (RuntimeException ex) {
            throw new InvalidReActOutputException("输出不是合法的 JSON（" + brief(ex.getMessage()) + "）");
        }
        if (root == null || !root.isObject()) {
            throw new InvalidReActOutputException("输出必须是单个 JSON 对象");
        }
        String thought = readThought(root);
        String actionRaw = readText(root, "action");
        if (actionRaw == null) {
            throw new InvalidReActOutputException("缺少 action 字段（必须是 tool_call 或 final）");
        }
        String action = actionRaw.strip().toLowerCase(Locale.ROOT);
        if ("tool_call".equals(action)) {
            return decodeToolCall(root, thought);
        }
        if ("final".equals(action)) {
            return decodeFinal(root, thought);
        }
        throw new InvalidReActOutputException("action 必须是 tool_call 或 final，实际为：" + brief(actionRaw));
    }

    private ReActDecision decodeToolCall(JsonNode root, String thought) {
        String tool = readText(root, "tool");
        if (tool == null || tool.isBlank()) {
            throw new InvalidReActOutputException("action=tool_call 时必须提供非空的 tool 字段");
        }
        JsonNode argsNode = root.path("arguments");
        Map<String, Object> arguments;
        if (argsNode.isMissingNode() || argsNode.isNull()) {
            arguments = new LinkedHashMap<>();
        } else if (argsNode.isObject()) {
            try {
                arguments = objectMapper.readValue(objectMapper.writeValueAsString(argsNode), MAP_TYPE);
            } catch (RuntimeException ex) {
                throw new InvalidReActOutputException("arguments 无法解析为参数对象（" + brief(ex.getMessage()) + "）");
            }
        } else {
            throw new InvalidReActOutputException("arguments 必须是 JSON 对象（如 {\"query\":\"…\"}）");
        }
        return ReActDecision.toolCall(thought, tool.strip(), arguments == null ? Map.of() : arguments);
    }

    private ReActDecision decodeFinal(JsonNode root, String thought) {
        String answer = readText(root, "answer");
        if (answer == null || answer.isBlank()) {
            throw new InvalidReActOutputException("action=final 时必须提供非空的 answer 字段");
        }
        return ReActDecision.finalAnswer(thought, answer.strip());
    }

    private static String readThought(JsonNode root) {
        JsonNode node = root.path("thought");
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        String value;
        if (node.isString()) {
            value = node.asString();
        } else if (node.isNumber() || node.isBoolean()) {
            value = node.asText();
        } else {
            throw new InvalidReActOutputException("thought 必须是字符串");
        }
        String stripped = value == null ? "" : value.strip();
        return stripped.isEmpty() ? null : stripped;
    }

    /** 读取字符串字段：缺失/非字符串返回 null（由调用方给出具体中文原因）。 */
    private static String readText(JsonNode root, String field) {
        JsonNode node = root.path(field);
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (node.isString()) {
            return node.asString();
        }
        if (node.isNumber() || node.isBoolean()) {
            return node.asText();
        }
        return null;
    }

    /** 去掉首尾空白与 Markdown 代码围栏（```json / ```）。 */
    static String stripFence(String content) {
        if (content == null) {
            return "";
        }
        String text = content.strip();
        if (text.startsWith("```")) {
            int newline = text.indexOf('\n');
            if (newline >= 0) {
                text = text.substring(newline + 1).strip();
            } else {
                // 单行围栏（如 ```{"action":...}```）：去掉开头的 ``` 与结尾的 ```
                text = text.substring(3).strip();
            }
            if (text.endsWith("```")) {
                text = text.substring(0, text.length() - 3).strip();
            }
        }
        return text;
    }

    private static String brief(String message) {
        if (message == null) {
            return "未知原因";
        }
        String flat = message.replace('\n', ' ').strip();
        return flat.length() <= 120 ? flat : flat.substring(0, 120) + "…";
    }
}
