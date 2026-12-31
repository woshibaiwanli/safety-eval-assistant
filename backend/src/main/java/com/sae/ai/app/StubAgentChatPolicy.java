package com.sae.ai.app;

import com.sae.ai.api.AgentChatCommand;
import com.sae.ai.api.ChatTurn;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * STUB 模式的 Agent 对话确定性策略（M8 §2.3；纯 Java、无模型调用、无随机，供 STUB 模式与 CI 集成测试）。
 *
 * <p>输入是 {@code AgentChatCommand.messages}（agent 模块按 m8-spec §4.3 组装：
 * {@code [system(协议+工具目录), 历史…, 用户问题, (assistant 决策 JSON, 观察 user 消息)*]}），
 * 输出 ReAct 协议 JSON 字符串（{@code AgentChatResult.content}）：</p>
 * <ul>
 *   <li>{@code {"thought":"…","action":"tool_call","tool":"…","arguments":{…}}}</li>
 *   <li>{@code {"thought":"…","action":"final","answer":"…"}}</li>
 * </ul>
 *
 * <p>所有输出统一用 Jackson {@link ObjectMapper} 构造，保证 JSON 严格合法；final.answer 只来自真实观察内容，
 * 不编造条款号/分值，≤400 字。</p>
 */
public final class StubAgentChatPolicy {

    public static final String MODEL_ID = "stub-chat-v0";
    public static final String CONFIDENCE = "MEDIUM";

    private static final ObjectMapper MAPPER = new ObjectMapper();
    /** 观察消息头：{@code 观察(第N步 tool_name): <json>}。 */
    private static final Pattern OBS_HEADER = Pattern.compile("^观察\\(第(\\d+)步\\s+([A-Za-z0-9_]+)\\)\\s*[:：]\\s*");
    /** 条款编号（合成标准）：SYN-XXX-00-000。 */
    private static final Pattern SYN_CLAUSE = Pattern.compile("SYN-[A-Z0-9-]+");
    /** “解读 <纯数字条款ID>” 形式。 */
    private static final Pattern INTERPRET_NUMERIC = Pattern.compile("解读\\s*(\\d{1,12})");
    /** “项目ID：123” / “项目ID 123” / “项目ID:123”。 */
    private static final Pattern PROJECT_ID = Pattern.compile("项目ID[:：]?\\s*(\\d+)");
    /** 用户问题末尾的当前项目提示（由 agent 模块追加，不直接当问题文本）。 */
    private static final Pattern PROJECT_SUFFIX = Pattern.compile("（当前项目 ID：[^）]*）\\s*$");

    private static final String USER_QUESTION_PREFIX = "用户问题：";
    private static final String OBS_PREFIX = "观察(第";
    private static final String FORCE_FINAL_MARK = "已达最大工具调用次数";
    private static final String MULTI_STEP_MARK = "多步";

    private static final int FINAL_MAX_CHARS = 400;
    private static final int KB_QUERY_SHORT = 60;
    private static final int KB_QUERY_LONG = 120;
    private static final int ERROR_SUMMARY_MAX_CHARS = 120;

    private StubAgentChatPolicy() {
    }

    /**
     * 生成下一步 ReAct 决策 JSON（严格合法）。
     *
     * @param command 对话命令（messages 至少 1 条；由 AiInvocationService 先行校验）
     * @return 协议 JSON 字符串（tool_call 或 final）
     */
    public static String decide(AgentChatCommand command) {
        List<ChatTurn> messages = command == null || command.messages() == null ? List.of() : command.messages();
        String lastUser = lastUserContent(messages);
        String question = extractQuestion(messages);
        List<Observation> observations = collectObservations(messages);

        // 1) 观察阶段：最后一条 user 消息是工具观察 → 决定继续调工具或收尾
        if (lastUser.strip().startsWith(OBS_PREFIX)) {
            return decideOnObservation(messages, question, observations);
        }
        // 2) 已达最大工具调用次数（forceFinal）：多步测试分支仍返回 kb_search 以触发 MAX_STEPS；否则直接 final
        if (lastUser.contains(FORCE_FINAL_MARK)) {
            if (question.contains(MULTI_STEP_MARK)) {
                return toolCall("仍需继续检索以验证步数上限", "kb_search",
                        kbSearchArgs(question, KB_QUERY_LONG, null));
            }
            return finalDecision("已达最大工具调用次数，基于已有观察整理答复", assembleAnswer(observations));
        }
        // 3) 首轮：按问题关键词选工具
        return decideFirstTurn(question);
    }

    // ------------------------------------------------------------------ 观察阶段决策

    private static String decideOnObservation(List<ChatTurn> messages, String question, List<Observation> observations) {
        String lastDecisionTool = lastAssistantTool(messages);
        Observation current = observations.isEmpty() ? null : observations.get(observations.size() - 1);
        String firstClauseId = current == null ? null : firstClauseId(current.json());
        boolean interpretCalled = hasToolCall(messages, "clause_interpret");
        boolean ruleLookupCalled = hasToolCall(messages, "rule_lookup");

        // 3.1 检索到条款 + 用户问“解读” + 尚未调用过 clause_interpret → 继续解读
        if ("kb_search".equals(lastDecisionTool) && question.contains("解读")
                && firstClauseId != null && !interpretCalled) {
            return toolCall("已检索到条款，继续生成解读", "clause_interpret",
                    argumentsOf("clauseId", firstClauseId));
        }
        // 3.2 检索到条款 + 用户问“规则/怎么扣/分值” + 尚未调用过 rule_lookup → 查询关联评分规则
        if ("kb_search".equals(lastDecisionTool) && containsAny(question, "规则", "怎么扣", "分值")
                && firstClauseId != null && !ruleLookupCalled) {
            return toolCall("已检索到条款，继续查询关联评分规则", "rule_lookup",
                    argumentsOf("clauseId", firstClauseId));
        }
        // 3.3 其它：整理答复
        return finalDecision("已获得观察，整理答复", assembleAnswer(observations));
    }

    // ------------------------------------------------------------------ 首轮决策

    private static String decideFirstTurn(String question) {
        String q = question == null ? "" : question.strip();
        // 台账/统计类
        if (q.contains("台账") || q.contains("统计") || q.contains("扣分合计")) {
            Map<String, Object> args = new LinkedHashMap<>();
            Matcher projectMatcher = PROJECT_ID.matcher(q);
            if (projectMatcher.find()) {
                args.put("projectId", projectMatcher.group(1));
            }
            return toolCall("需要查询台账统计数据", "ledger_stats", args);
        }
        boolean hasSyn = SYN_CLAUSE.matcher(q).find();
        if (q.contains("解读")) {
            // “解读 <纯数字条款ID>” → 直接解读
            Matcher numeric = INTERPRET_NUMERIC.matcher(q);
            if (numeric.find()) {
                return toolCall("直接解读指定条款", "clause_interpret",
                        argumentsOf("clauseId", numeric.group(1)));
            }
            // 含 SYN 条款编号 → 先检索条款再解读
            if (hasSyn) {
                return toolCall("先检索已发布标准中的条款", "kb_search",
                        kbSearchArgs(q, KB_QUERY_SHORT, 3));
            }
        }
        if (q.contains("条款") && hasSyn) {
            return toolCall("先检索已发布标准中的条款", "kb_search",
                    kbSearchArgs(q, KB_QUERY_SHORT, 3));
        }
        // 规则/扣分口径类 → 先检索条款
        if (containsAny(q, "规则", "怎么扣", "分值")) {
            return toolCall("先检索条款再查询关联评分规则", "kb_search",
                    kbSearchArgs(q, KB_QUERY_SHORT, null));
        }
        // 其它 → 默认知识库检索
        return toolCall("检索已发布标准中的相关条款", "kb_search", kbSearchArgs(q, KB_QUERY_LONG, null));
    }

    // ------------------------------------------------------------------ final.answer 拼装

    /**
     * 按 kb_search → clause_interpret → rule_lookup → ledger_stats 顺序各取一句拼接（来自真实观察内容，不编造），
     * ≤400 字截断。
     */
    static String assembleAnswer(List<Observation> observations) {
        Map<String, Observation> latestByTool = new LinkedHashMap<>();
        List<Observation> otherErrors = new ArrayList<>();
        for (Observation observation : observations) {
            String tool = observation.tool();
            if ("kb_search".equals(tool) || "clause_interpret".equals(tool) || "rule_lookup".equals(tool)
                    || "ledger_stats".equals(tool)) {
                latestByTool.put(tool, observation);
            } else {
                otherErrors.add(observation);
            }
        }
        List<String> pieces = new ArrayList<>();
        for (String tool : List.of("kb_search", "clause_interpret", "rule_lookup", "ledger_stats")) {
            Observation observation = latestByTool.get(tool);
            if (observation == null) {
                continue;
            }
            String piece = pieceFor(observation);
            if (piece != null && !piece.isBlank()) {
                pieces.add(piece);
            }
        }
        for (Observation observation : otherErrors) {
            String piece = errorPiece(observation);
            if (piece != null && !piece.isBlank()) {
                pieces.add(piece);
            }
        }
        if (pieces.isEmpty()) {
            return "暂未获得可用的工具观察结果，无法给出结论，请补充信息后重试。";
        }
        return clip(String.join("", pieces), FINAL_MAX_CHARS);
    }

    private static String pieceFor(Observation observation) {
        JsonNode root = observation.json();
        if (root == null || !root.isObject()) {
            return "工具调用未成功：观察结果不是合法 JSON。请检查输入后重试。";
        }
        JsonNode errorNode = root.path("error");
        if (!errorNode.isMissingNode() && !errorNode.isNull()) {
            return errorPiece(observation);
        }
        return switch (observation.tool()) {
            case "kb_search" -> kbSearchPiece(root);
            case "clause_interpret" -> interpretPiece(root);
            case "rule_lookup" -> ruleLookupPiece(root);
            case "ledger_stats" -> ledgerStatsPiece(root);
            default -> null;
        };
    }

    private static String errorPiece(Observation observation) {
        JsonNode root = observation.json();
        String message;
        if (root == null || !root.isObject()) {
            message = "观察结果不是合法 JSON";
        } else {
            JsonNode errorNode = root.path("error");
            message = errorNode.isMissingNode() || errorNode.isNull() ? "未知错误"
                    : (errorNode.isString() ? errorNode.asString() : errorNode.asText());
        }
        if (message == null || message.isBlank()) {
            message = "未知错误";
        }
        return "工具调用未成功：" + clip(message.strip(), ERROR_SUMMARY_MAX_CHARS) + "。请检查输入后重试。";
    }

    private static String kbSearchPiece(JsonNode root) {
        String aiStatus = text(root, "aiStatus");
        if ("GENERATED_DRAFT".equals(aiStatus)) {
            JsonNode items = root.path("items");
            if (!items.isArray() || items.isEmpty()) {
                return "未在已发布标准库中检索到足够可靠的依据（原因：未返回匹配条款），"
                        + "建议补充关键词或上传并发布相关标准后再试。";
            }
            JsonNode first = items.get(0);
            StringBuilder sb = new StringBuilder("根据已发布标准检索结果，最相关的条款是 ");
            sb.append(text(first, "clauseNo")).append("《").append(text(first, "title")).append("》（")
                    .append(text(first, "standardNo")).append(" ").append(text(first, "versionLabel")).append("）");
            String matchReason = text(first, "matchReason");
            if (!matchReason.isBlank()) {
                sb.append("，匹配理由：").append(matchReason);
            }
            sb.append("。以上为 AI 辅助生成的匹配草案，需评估员人工复核。");
            if (items.size() > 1) {
                List<String> others = new ArrayList<>();
                for (int i = 1; i < items.size(); i++) {
                    String clauseNo = text(items.get(i), "clauseNo");
                    if (!clauseNo.isBlank()) {
                        others.add(clauseNo);
                    }
                }
                if (!others.isEmpty()) {
                    sb.append("其他候选：").append(String.join("、", others)).append("。");
                }
            }
            return sb.toString();
        }
        if ("INSUFFICIENT_EVIDENCE".equals(aiStatus)) {
            String reason = text(root, "insufficientReason");
            if (reason.isBlank()) {
                reason = "未检索到匹配条款";
            }
            return "未在已发布标准库中检索到足够可靠的依据（原因：" + reason + "），"
                    + "建议补充关键词或上传并发布相关标准后再试。";
        }
        return null;
    }

    private static String interpretPiece(JsonNode root) {
        if (!"GENERATED_DRAFT".equals(text(root, "aiStatus"))) {
            return null;
        }
        String scope = text(root, "applicableScope");
        List<String> points = new ArrayList<>();
        JsonNode requirementPoints = root.path("requirementPoints");
        if (requirementPoints.isArray()) {
            for (int i = 0; i < requirementPoints.size() && points.size() < 3; i++) {
                String point = text(requirementPoints.get(i), "text");
                if (!point.isBlank()) {
                    points.add(point);
                }
            }
        }
        LinkedHashSet<String> types = new LinkedHashSet<>();
        JsonNode checklist = root.path("checklist");
        if (checklist.isArray()) {
            for (JsonNode item : checklist) {
                String type = text(item, "type");
                if (!type.isBlank()) {
                    types.add(type);
                }
            }
        }
        return "条款解读：适用范围——" + (scope.isBlank() ? "以条款原文为准" : scope)
                + "；要求点：" + (points.isEmpty() ? "见条款原文" : String.join("；", points))
                + "；核查类型：" + (types.isEmpty() ? "无" : String.join("、", types))
                + "。以上解读为 AI 生成草案，需人工复核。";
    }

    private static String ruleLookupPiece(JsonNode root) {
        JsonNode rules = root.path("rules");
        if (!rules.isArray() || rules.isEmpty()) {
            return "该条款暂无关联评分规则，不自动给分，可在问题单中申请新增规则。";
        }
        List<String> parts = new ArrayList<>();
        for (JsonNode rule : rules) {
            StringBuilder sb = new StringBuilder();
            sb.append(text(rule, "ruleCode")).append("《").append(text(rule, "title")).append("》");
            String summary = text(rule, "summary");
            if (!summary.isBlank()) {
                sb.append("（").append(summary).append("）");
            }
            parts.add(sb.toString());
        }
        return "该条款关联的已发布评分规则：" + String.join("；", parts)
                + "；扣分由规则引擎结合问题单事实计算，本答复不直接给分。";
    }

    private static String ledgerStatsPiece(JsonNode root) {
        return "当前台账统计：已确认 " + number(root, "confirmedCount") + " 条，扣分合计 "
                + number(root, "totalDeduction") + " 分，已作废 " + number(root, "voidedCount")
                + " 条（不计分），待人工核定 " + number(root, "pendingManualCount") + " 条，证据待补 "
                + number(root, "pendingEvidenceCount") + " 条。";
    }

    // ------------------------------------------------------------------ 消息解析

    /** 最后一条 user 消息内容（无则返回空串）。 */
    private static String lastUserContent(List<ChatTurn> messages) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            ChatTurn turn = messages.get(i);
            if (turn != null && "user".equalsIgnoreCase(nullToEmpty(turn.role()).trim()) && turn.content() != null) {
                return turn.content().strip();
            }
        }
        return "";
    }

    /**
     * 提取当前用户问题：优先取带 {@code 用户问题：} 前缀的 user 消息（去掉末尾的当前项目提示）；
     * 找不到前缀时退回第一条普通 user 消息（单测构造的简化消息）。
     */
    static String extractQuestion(List<ChatTurn> messages) {
        String fallback = "";
        for (ChatTurn turn : messages) {
            if (turn == null || turn.content() == null || !"user".equalsIgnoreCase(nullToEmpty(turn.role()).trim())) {
                continue;
            }
            String content = turn.content().strip();
            if (content.startsWith(USER_QUESTION_PREFIX)) {
                String question = content.substring(USER_QUESTION_PREFIX.length());
                return PROJECT_SUFFIX.matcher(question).replaceFirst("").strip();
            }
            if (fallback.isEmpty() && !content.startsWith(OBS_PREFIX) && !content.contains(FORCE_FINAL_MARK)) {
                fallback = content;
            }
        }
        return fallback;
    }

    /** 收集全部观察消息（工具名取自观察头，JSON 解析失败时 json=null）。 */
    private static List<Observation> collectObservations(List<ChatTurn> messages) {
        List<Observation> observations = new ArrayList<>();
        for (ChatTurn turn : messages) {
            if (turn == null || turn.content() == null || !"user".equalsIgnoreCase(nullToEmpty(turn.role()).trim())) {
                continue;
            }
            String content = turn.content().strip();
            if (!content.startsWith(OBS_PREFIX)) {
                continue;
            }
            Matcher matcher = OBS_HEADER.matcher(content);
            if (!matcher.find()) {
                continue;
            }
            String tool = matcher.group(2);
            String jsonText = content.substring(matcher.end()).strip();
            JsonNode node = null;
            try {
                node = MAPPER.readTree(jsonText);
            } catch (RuntimeException ignored) {
                // 观察被截断或不是合法 JSON → 视为工具执行失败（不编造内容）
            }
            observations.add(new Observation(tool, node, jsonText));
        }
        return observations;
    }

    /** 最后一条可解析为 JSON 对象的 assistant 消息（ReAct 决策）；无则返回 null。 */
    private static JsonNode lastAssistantDecision(List<ChatTurn> messages) {
        for (int i = messages.size() - 1; i >= 0; i--) {
            ChatTurn turn = messages.get(i);
            if (turn == null || turn.content() == null
                    || !"assistant".equalsIgnoreCase(nullToEmpty(turn.role()).trim())) {
                continue;
            }
            JsonNode node = tryParseObject(turn.content());
            if (node != null) {
                return node;
            }
        }
        return null;
    }

    private static String lastAssistantTool(List<ChatTurn> messages) {
        JsonNode decision = lastAssistantDecision(messages);
        return decision == null ? null : text(decision, "tool");
    }

    /** 历史中是否已出现指定工具的 tool_call 决策（只看可解析为 JSON 的 assistant 消息）。 */
    private static boolean hasToolCall(List<ChatTurn> messages, String tool) {
        for (ChatTurn turn : messages) {
            if (turn == null || turn.content() == null
                    || !"assistant".equalsIgnoreCase(nullToEmpty(turn.role()).trim())) {
                continue;
            }
            JsonNode node = tryParseObject(turn.content());
            if (node != null && tool.equals(text(node, "tool"))) {
                return true;
            }
        }
        return false;
    }

    private static JsonNode tryParseObject(String content) {
        String text = content.strip();
        if (text.startsWith("```")) {
            int newline = text.indexOf('\n');
            text = newline >= 0 ? text.substring(newline + 1).strip() : text;
            if (text.endsWith("```")) {
                text = text.substring(0, text.length() - 3).strip();
            }
        }
        try {
            JsonNode node = MAPPER.readTree(text);
            return node != null && node.isObject() ? node : null;
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static String firstClauseId(JsonNode root) {
        if (root == null || !root.isObject()) {
            return null;
        }
        JsonNode items = root.path("items");
        if (!items.isArray() || items.isEmpty()) {
            return null;
        }
        String clauseId = text(items.get(0), "clauseId");
        return clauseId.isBlank() ? null : clauseId;
    }

    // ------------------------------------------------------------------ 决策 JSON 构造

    private static String toolCall(String thought, String tool, Map<String, Object> arguments) {
        Map<String, Object> decision = new LinkedHashMap<>();
        decision.put("thought", thought);
        decision.put("action", "tool_call");
        decision.put("tool", tool);
        decision.put("arguments", arguments == null ? Map.of() : arguments);
        return writeJson(decision);
    }

    private static String finalDecision(String thought, String answer) {
        Map<String, Object> decision = new LinkedHashMap<>();
        decision.put("thought", thought);
        decision.put("action", "final");
        decision.put("answer", answer == null ? "" : answer);
        return writeJson(decision);
    }

    private static String writeJson(Map<String, Object> decision) {
        try {
            return MAPPER.writeValueAsString(decision);
        } catch (RuntimeException ex) {
            // 理论上不会发生（仅字符串/数字/Map）；兜底返回合法 final JSON
            return "{\"thought\":\"输出序列化失败\",\"action\":\"final\",\"answer\":\"暂无法生成答复，请重试。\"}";
        }
    }

    private static Map<String, Object> kbSearchArgs(String question, int maxChars, Integer topK) {
        Map<String, Object> args = new LinkedHashMap<>();
        String q = question == null ? "" : question.strip();
        if (q.isEmpty()) {
            q = "相关条款";
        }
        args.put("query", clip(q, maxChars));
        if (topK != null) {
            args.put("topK", topK);
        }
        return args;
    }

    private static Map<String, Object> argumentsOf(String key, Object value) {
        Map<String, Object> args = new LinkedHashMap<>();
        args.put(key, value);
        return args;
    }

    // ------------------------------------------------------------------ 小工具

    private static boolean containsAny(String text, String... keywords) {
        if (text == null) {
            return false;
        }
        for (String keyword : keywords) {
            if (text.contains(keyword)) {
                return true;
            }
        }
        return false;
    }

    private static String text(JsonNode node, String field) {
        if (node == null || !node.isObject()) {
            return "";
        }
        JsonNode value = node.path(field);
        if (value.isMissingNode() || value.isNull()) {
            return "";
        }
        if (value.isString()) {
            return value.asString().strip();
        }
        if (value.isNumber() || value.isBoolean()) {
            return value.asText();
        }
        return "";
    }

    private static String number(JsonNode node, String field) {
        JsonNode value = node == null ? null : node.path(field);
        if (value == null || !value.isNumber()) {
            return "0";
        }
        return value.asText();
    }

    private static String clip(String value, int maxChars) {
        if (value == null) {
            return "";
        }
        return value.length() <= maxChars ? value : value.substring(0, maxChars);
    }

    private static String nullToEmpty(String value) {
        return value == null ? "" : value;
    }

    /** 一条工具观察：tool=观察头中的工具名；json=观察体（解析失败为 null）；rawText=观察体原文。 */
    record Observation(String tool, JsonNode json, String rawText) {
    }
}
