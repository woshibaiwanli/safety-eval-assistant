package com.sae.ai.infra;

import com.sae.ai.api.AgentChatCommand;
import com.sae.ai.api.AgentChatResult;
import com.sae.ai.api.AiDegradeReason;
import com.sae.ai.api.AiUnavailableException;
import com.sae.ai.api.ChatTurn;
import com.sae.ai.api.EmbedCommand;
import com.sae.ai.api.EmbedResult;
import com.sae.ai.api.F1RerankCommand;
import com.sae.ai.api.F1RerankItem;
import com.sae.ai.api.F1RerankResult;
import com.sae.ai.api.F1Source;
import com.sae.ai.api.F2InterpretCommand;
import com.sae.ai.api.F2InterpretResult;
import com.sae.ai.app.AiProvider;
import com.sae.ai.domain.F2PromptTemplates;
import com.sae.ai.api.F3ExtractCommand;
import com.sae.ai.api.F3ExtractResult;
import com.sae.ai.api.F3FollowUp;
import com.sae.ai.api.F3Slot;
import com.sae.ai.api.F4Measure;
import com.sae.ai.api.F4RemediateCommand;
import com.sae.ai.api.F4RemediateResult;
import com.sae.ai.app.AiProvider;
import com.sae.ai.domain.MarkdownPromptTemplates;
import com.sae.ai.domain.PromptTemplates;
import com.sae.ai.domain.TokenEstimator;
import java.net.SocketTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.http.MediaType;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.stereotype.Component;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * REAL 模式 Provider：OpenAI 兼容接口（{@code POST {baseUrl}/embeddings} 与 {@code POST {baseUrl}/chat/completions}）。
 *
 * <p>关键口径（m3-spec §0.4 / §2.2）：</p>
 * <ul>
 *   <li>任何调用前先检查配置（baseUrl / apiKey / chatModel / embeddingModel 非空，embeddingDim=1024），
 *       缺任一 → {@code AiUnavailableException(AI_NOT_CONFIGURED)}，不阻止应用启动；不日志/不落库/不返回密钥；</li>
 *   <li>超时 → {@code AI_TIMEOUT}；HTTP 429 → {@code AI_RATE_LIMITED}；HTTP 401/403 → {@code AI_NOT_CONFIGURED}（模型鉴权失败）；
 *       HTTP 5xx 或连接异常 → 重试 1 次（间隔 retryBackoffMs），仍失败 → {@code AI_RATE_LIMITED}（上游服务暂时不可用）；
 *       其它 4xx → {@code AI_OUTPUT_INVALID}；</li>
 *   <li>embedding 返回条数/维数不符或非数字 → {@code AI_OUTPUT_INVALID}；</li>
 *   <li>rerank 输出做严格 Schema 校验，不合法做 1 次修复重试（追加 assistant 上次原文 + user 修复指令），仍不合法 → {@code AI_OUTPUT_INVALID}。</li>
 * </ul>
 */
@Component
@ConditionalOnProperty(name = "sae.ai.mode", havingValue = "REAL")
public class OpenAiCompatibleAiProvider implements AiProvider {

    private static final String NOT_CONFIGURED_MESSAGE =
            "未配置真实模型：请检查 .env 的 AI_BASE_URL / AI_API_KEY / 模型名";
    private static final Set<String> RELEVANCE_VALUES = Set.of("STRONG", "WEAK", "NONE");
    private static final Set<String> CONFIDENCE_VALUES = Set.of("HIGH", "MEDIUM", "LOW");
    private static final Set<String> CHECKLIST_TYPES = Set.of("DOCUMENT", "SITE", "PERSON");
    private static final Set<String> F3_SLOT_KEYS =
            Set.of("time", "location", "object", "quantity", "personnel", "defect", "risk");
    private static final Set<String> F3_INPUT_TYPES = Set.of("DATE", "TEXT", "NUMBER", "SELECT");
    private static final Set<String> F4_SOURCE_LABELS = Set.of("BASED_ON_FACT", "AI_SUGGESTION");
    private static final int REASON_MAX_CHARS = 120;
    private static final int F3_TEXT_MAX_CHARS = 200;

    private final AiProperties props;
    /** 生效模型档案（M8）：baseUrl/apiKey/chatModel/embeddingModel 全部取自 resolveProfile()。 */
    private final AiProperties.ResolvedProfile profile;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    public OpenAiCompatibleAiProvider(AiProperties props, ObjectMapper objectMapper) {
        this.props = props;
        // 生效档案不存在时 resolveProfile 抛 IllegalStateException（启动失败）
        this.profile = props.resolveProfile();
        this.objectMapper = objectMapper;
        String baseUrl = stripTrailingSlashes(profile.baseUrl());
        this.restClient = baseUrl.isBlank() ? null : RestClient.builder()
                .baseUrl(baseUrl)
                .requestFactory(requestFactory(props))
                .build();
    }

    @Override
    public String mode() {
        return "REAL";
    }

    @Override
    public String embeddingModelId() {
        return profile.embeddingModel();
    }

    @Override
    public String chatModelId() {
        return profile.chatModel();
    }

    // ------------------------------------------------------------------ embed

    @Override
    public EmbedResult embed(EmbedCommand command) {
        requireConfigured();
        long startNanos = System.nanoTime();
        List<String> texts = command.texts();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", profile.embeddingModel());
        body.put("input", texts);
        String response = postJson("/embeddings", objectMapper.writeValueAsString(body));

        List<float[]> vectors = parseEmbeddings(response, texts.size());
        int totalTokens = extractTotalTokens(response, texts);
        long durationMs = elapsedMs(startNanos);
        return new EmbedResult(profile.embeddingModel(), props.embeddingDim(), vectors, totalTokens, null, false, durationMs);
    }

    private List<float[]> parseEmbeddings(String response, int expectedCount) {
        JsonNode root;
        try {
            root = objectMapper.readTree(response);
        } catch (RuntimeException ex) {
            throw invalidOutput("向量响应不是合法 JSON");
        }
        JsonNode data = root.path("data");
        if (!data.isArray()) {
            throw invalidOutput("向量响应缺少 data 数组");
        }
        if (data.size() != expectedCount) {
            throw invalidOutput("向量条数与输入不一致（期望 " + expectedCount + "，实际 " + data.size() + "）");
        }
        float[][] vectors = new float[expectedCount][];
        for (int i = 0; i < expectedCount; i++) {
            JsonNode item = data.get(i);
            if (item == null || !item.isObject()) {
                throw invalidOutput("向量响应 data[" + i + "] 不是对象");
            }
            int index = i;
            JsonNode indexNode = item.path("index");
            if (indexNode.isNumber()) {
                index = indexNode.asInt();
            }
            if (index < 0 || index >= expectedCount) {
                throw invalidOutput("向量响应 index 越界：" + index);
            }
            if (vectors[index] != null) {
                throw invalidOutput("向量响应 index 重复：" + index);
            }
            JsonNode embedding = item.path("embedding");
            if (!embedding.isArray()) {
                throw invalidOutput("向量响应 data[" + i + "] 缺少 embedding 数组");
            }
            if (embedding.size() != props.embeddingDim()) {
                throw invalidOutput("向量维数不符（期望 " + props.embeddingDim() + "，实际 " + embedding.size() + "）");
            }
            float[] vector = new float[embedding.size()];
            for (int d = 0; d < vector.length; d++) {
                JsonNode element = embedding.get(d);
                if (element == null || !element.isNumber()) {
                    throw invalidOutput("向量元素不是数字（data[" + i + "].embedding[" + d + "]）");
                }
                vector[d] = (float) element.asDouble();
            }
            vectors[index] = vector;
        }
        for (int i = 0; i < expectedCount; i++) {
            if (vectors[i] == null) {
                throw invalidOutput("向量响应缺少第 " + i + " 条");
            }
        }
        return List.of(vectors);
    }

    private int extractTotalTokens(String response, List<String> fallbackTexts) {
        try {
            JsonNode usage = objectMapper.readTree(response).path("usage");
            JsonNode total = usage.path("total_tokens");
            if (total.isNumber()) {
                return Math.max(0, total.asInt());
            }
            JsonNode prompt = usage.path("prompt_tokens");
            if (prompt.isNumber()) {
                return Math.max(0, prompt.asInt());
            }
        } catch (RuntimeException ignored) {
            // 用量字段缺失/无法解析时退回字符数估算
        }
        int sum = 0;
        for (String text : fallbackTexts) {
            sum += TokenEstimator.estimate(text);
        }
        return sum;
    }

    // ------------------------------------------------------------------ rerankF1

    @Override
    public F1RerankResult rerankF1(F1RerankCommand command) {
        requireConfigured();
        long startNanos = System.nanoTime();
        String query = command.query() == null ? "" : command.query();
        List<F1Source> candidates = command.candidates();

        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(message("system", PromptTemplates.get().systemPrompt()));
        messages.add(message("user", buildUserPrompt(command, candidates, query)));

        ParseOutcome first = callAndParse(messages, candidates);
        int promptTokens = first.promptTokens();
        int completionTokens = first.completionTokens();

        if (first.items() == null) {
            // 1 次修复重试：追加 assistant（上次原文）+ user（修复指令）
            messages.add(message("assistant", first.rawContent() == null ? "" : first.rawContent()));
            messages.add(message("user",
                    "上一次输出不合法：" + first.error() + "。只返回符合 Schema 的 JSON，不要其他文字。"));
            ParseOutcome second = callAndParse(messages, candidates);
            promptTokens += second.promptTokens();
            completionTokens += second.completionTokens();
            if (second.items() == null) {
                throw new AiUnavailableException(AiDegradeReason.AI_OUTPUT_INVALID,
                        "模型输出不合法（修复重试后仍不合法）：" + second.error());
            }
            return buildResult(second.items(), promptTokens, completionTokens, startNanos);
        }
        return buildResult(first.items(), promptTokens, completionTokens, startNanos);
    }

    private ParseOutcome callAndParse(List<Map<String, Object>> messages, List<F1Source> candidates) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", profile.chatModel());
        body.put("messages", messages);
        body.put("temperature", 0);
        body.put("max_tokens", props.maxOutputTokens());
        body.put("response_format", Map.of("type", "json_object"));
        String response = postJson("/chat/completions", objectMapper.writeValueAsString(body));

        JsonNode root;
        try {
            root = objectMapper.readTree(response);
        } catch (RuntimeException ex) {
            return new ParseOutcome(null, null, "响应不是合法 JSON", estimatePromptTokens(messages), 1);
        }
        int promptTokens = intOrMinusOne(root.path("usage").path("prompt_tokens"));
        int completionTokens = intOrMinusOne(root.path("usage").path("completion_tokens"));

        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            return new ParseOutcome(null, null, "响应缺少 choices",
                    promptTokens >= 0 ? promptTokens : estimatePromptTokens(messages),
                    completionTokens >= 0 ? completionTokens : 0);
        }
        JsonNode contentNode = choices.get(0).path("message").path("content");
        if (!contentNode.isString()) {
            return new ParseOutcome(null, null, "choices[0].message.content 缺失或不是字符串",
                    promptTokens >= 0 ? promptTokens : estimatePromptTokens(messages),
                    completionTokens >= 0 ? completionTokens : 0);
        }
        String content = contentNode.asString();
        if (content == null || content.isBlank()) {
            return new ParseOutcome(null, null, "模型返回空内容",
                    promptTokens >= 0 ? promptTokens : estimatePromptTokens(messages),
                    completionTokens >= 0 ? completionTokens : 0);
        }

        Parsed parsed = parseCandidates(content, candidates);
        if (promptTokens < 0) {
            promptTokens = estimatePromptTokens(messages);
        }
        if (completionTokens < 0) {
            completionTokens = TokenEstimator.estimate(content);
        }
        return new ParseOutcome(parsed.items(), content, parsed.error(), promptTokens, completionTokens);
    }

    /** 解析并校验模型输出（允许只返回部分候选；未返回的候选视为 NONE/LOW/"未给出判断"）。 */
    private Parsed parseCandidates(String content, List<F1Source> candidates) {
        String json = stripCodeFences(content);
        JsonNode root;
        try {
            root = objectMapper.readTree(json);
        } catch (RuntimeException ex) {
            return Parsed.error("输出不是合法 JSON");
        }
        if (root == null || !root.isObject()) {
            return Parsed.error("输出顶层必须是 JSON 对象");
        }
        JsonNode candidatesNode = root.path("candidates");
        if (!candidatesNode.isArray()) {
            return Parsed.error("缺少 candidates 数组");
        }

        Set<String> validIds = new LinkedHashSet<>();
        for (F1Source source : candidates) {
            if (source.clauseId() != null) {
                validIds.add(source.clauseId());
            }
        }

        Map<String, F1RerankItem> picked = new LinkedHashMap<>();
        for (int i = 0; i < candidatesNode.size(); i++) {
            JsonNode node = candidatesNode.get(i);
            if (node == null || !node.isObject()) {
                return Parsed.error("candidates[" + i + "] 不是对象");
            }
            JsonNode clauseIdNode = node.path("clauseId");
            if (!clauseIdNode.isString() || clauseIdNode.asString().isBlank()) {
                return Parsed.error("candidates[" + i + "].clauseId 缺失");
            }
            String clauseId = clauseIdNode.asString().trim();
            if (!validIds.contains(clauseId)) {
                return Parsed.error("candidates[" + i + "].clauseId 不在候选范围内：" + clip(clauseId, 64));
            }
            JsonNode relevanceNode = node.path("relevance");
            if (!relevanceNode.isString()) {
                return Parsed.error("candidates[" + i + "].relevance 缺失");
            }
            String relevance = relevanceNode.asString().trim().toUpperCase(Locale.ROOT);
            if (!RELEVANCE_VALUES.contains(relevance)) {
                return Parsed.error("candidates[" + i + "].relevance 取值非法：" + clip(relevance, 32));
            }
            JsonNode confidenceNode = node.path("confidence");
            if (!confidenceNode.isString()) {
                return Parsed.error("candidates[" + i + "].confidence 缺失");
            }
            String confidence = confidenceNode.asString().trim().toUpperCase(Locale.ROOT);
            if (!CONFIDENCE_VALUES.contains(confidence)) {
                return Parsed.error("candidates[" + i + "].confidence 取值非法：" + clip(confidence, 32));
            }
            JsonNode reasonNode = node.path("reason");
            if (!reasonNode.isString()) {
                return Parsed.error("candidates[" + i + "].reason 缺失或不是字符串");
            }
            String reason = clip(reasonNode.asString().strip(), REASON_MAX_CHARS);
            // 重复 clauseId 取第一条
            picked.putIfAbsent(clauseId, new F1RerankItem(clauseId, relevance, confidence, reason));
        }

        List<F1RerankItem> items = new ArrayList<>(candidates.size());
        for (F1Source source : candidates) {
            F1RerankItem item = source.clauseId() == null ? null : picked.get(source.clauseId());
            items.add(item != null ? item : new F1RerankItem(source.clauseId(), "NONE", "LOW", "未给出判断"));
        }
        return new Parsed(List.copyOf(items), null);
    }

    private F1RerankResult buildResult(List<F1RerankItem> items, int promptTokens, int completionTokens, long startNanos) {
        long durationMs = elapsedMs(startNanos);
        String overallConfidence = aggregateConfidence(items);
        return new F1RerankResult(true, null, PromptTemplates.PROMPT_KEY, PromptTemplates.PROMPT_VERSION,
                profile.chatModel(), items, overallConfidence, List.of(), null,
                promptTokens, completionTokens, durationMs, false);
    }

    // ------------------------------------------------------------------ extractF3（REAL）

    @Override
    public F3ExtractResult extractF3(F3ExtractCommand command) {
        requireConfigured();
        long startNanos = System.nanoTime();
        String inputText = command.inputText() == null ? "" : command.inputText();

        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(message("system", MarkdownPromptTemplates.F3_EXTRACT.systemPrompt()));
        messages.add(message("user", buildF3UserPrompt(command)));

        ChatReply first = chat(messages);
        ParseResult parsed = parseF3(first.content());
        if (parsed.error() != null) {
            // 1 次修复重试：追加 assistant（上次原文）+ user（修复指令）
            messages.add(message("assistant", first.content()));
            messages.add(message("user", "上一次输出不合法：" + parsed.error() + "。只返回符合 Schema 的 JSON，不要其他文字。"));
            ChatReply second = chat(messages);
            int promptTokens = first.promptTokens() + second.promptTokens();
            int completionTokens = first.completionTokens() + second.completionTokens();
            parsed = parseF3(second.content());
            if (parsed.error() != null) {
                throw new AiUnavailableException(AiDegradeReason.AI_OUTPUT_INVALID,
                        "模型输出不合法（修复重试后仍不合法）：" + parsed.error());
            }
            return f3Result(parsed, promptTokens, completionTokens, startNanos);
        }
        return f3Result(parsed, first.promptTokens(), first.completionTokens(), startNanos);
    }

    private F3ExtractResult f3Result(ParseResult parsed, int promptTokens, int completionTokens, long startNanos) {
        @SuppressWarnings("unchecked")
        List<F3Slot> slots = (List<F3Slot>) parsed.payload("slots");
        @SuppressWarnings("unchecked")
        List<F3FollowUp> followups = (List<F3FollowUp>) parsed.payload("followups");
        @SuppressWarnings("unchecked")
        List<String> placeholders = (List<String>) parsed.payload("placeholders");
        long durationMs = elapsedMs(startNanos);
        int explicitCount = 0;
        for (F3Slot slot : slots) {
            if (slot.explicit()) {
                explicitCount++;
            }
        }
        String confidence = explicitCount >= 3 ? "MEDIUM" : "LOW";
        return new F3ExtractResult(true, null, MarkdownPromptTemplates.F3_EXTRACT_KEY,
                MarkdownPromptTemplates.F3_EXTRACT_VERSION, profile.chatModel(), slots, followups,
                placeholders, confidence, List.of(), null,
                promptTokens, completionTokens, durationMs, false);
    }

    private String buildF3UserPrompt(F3ExtractCommand command) {
        StringBuilder sb = new StringBuilder(256);
        sb.append("<input>").append(escapeXml(command.inputText())).append("</input>\n");
        sb.append("<profile>").append(escapeXml(command.profileSummary())).append("</profile>\n");
        sb.append("<clause_path>").append(escapeXml(command.clauseNoPath())).append("</clause_path>");
        return sb.toString();
    }

    /** 解析并校验 F3 输出（slots/followups/placeholders）。error 非 null 表示不合法。 */
    private ParseResult parseF3(String rawContent) {
        String json = stripCodeFences(rawContent);
        JsonNode root;
        try {
            root = objectMapper.readTree(json);
        } catch (RuntimeException ex) {
            return ParseResult.error("输出不是合法 JSON");
        }
        if (root == null || !root.isObject()) {
            return ParseResult.error("输出顶层必须是 JSON 对象");
        }

        List<F3Slot> slots = new ArrayList<>();
        JsonNode slotsNode = root.path("slots");
        if (!slotsNode.isMissingNode() && !slotsNode.isArray()) {
            return ParseResult.error("slots 必须是数组");
        }
        if (slotsNode.isArray()) {
            for (int i = 0; i < slotsNode.size(); i++) {
                JsonNode node = slotsNode.get(i);
                if (node == null || !node.isObject()) {
                    return ParseResult.error("slots[" + i + "] 不是对象");
                }
                String key = textOrNull(node.path("key"));
                if (key == null || !F3_SLOT_KEYS.contains(key)) {
                    return ParseResult.error("slots[" + i + "].key 非法：" + clip(key, 32));
                }
                String value = textOrNull(node.path("value"));
                String unit = textOrNull(node.path("unit"));
                String rawEvidence = textOrNull(node.path("rawEvidence"));
                boolean explicit = node.path("explicit").isBoolean() && node.path("explicit").asBoolean();
                if (value != null && value.length() > F3_TEXT_MAX_CHARS) {
                    value = value.substring(0, F3_TEXT_MAX_CHARS);
                }
                slots.add(new F3Slot(key, slotLabel(key), value, unit, "USER_INPUT", explicit,
                        clip(rawEvidence, F3_TEXT_MAX_CHARS)));
            }
        }

        List<F3FollowUp> followups = new ArrayList<>();
        JsonNode followupsNode = root.path("followups");
        if (!followupsNode.isMissingNode() && !followupsNode.isArray()) {
            return ParseResult.error("followups 必须是数组");
        }
        if (followupsNode.isArray()) {
            for (int i = 0; i < followupsNode.size(); i++) {
                JsonNode node = followupsNode.get(i);
                if (node == null || !node.isObject()) {
                    return ParseResult.error("followups[" + i + "] 不是对象");
                }
                String field = textOrNull(node.path("field"));
                if (field == null || !F3_SLOT_KEYS.contains(field)) {
                    return ParseResult.error("followups[" + i + "].field 非法：" + clip(field, 32));
                }
                String label = textOrNull(node.path("label"));
                String why = textOrNull(node.path("why"));
                String inputType = textOrNull(node.path("inputType"));
                if (inputType == null) {
                    inputType = "TEXT";
                }
                inputType = inputType.toUpperCase(Locale.ROOT);
                if (!F3_INPUT_TYPES.contains(inputType)) {
                    return ParseResult.error("followups[" + i + "].inputType 取值非法：" + clip(inputType, 16));
                }
                boolean required = !node.path("required").isBoolean() || node.path("required").asBoolean();
                followups.add(new F3FollowUp(field, label != null ? label : slotLabel(field),
                        clip(why, REASON_MAX_CHARS), inputType, required, textOrNull(node.path("options"))));
            }
        }

        List<String> placeholders = new ArrayList<>();
        JsonNode placeholdersNode = root.path("placeholders");
        if (!placeholdersNode.isMissingNode() && !placeholdersNode.isArray()) {
            return ParseResult.error("placeholders 必须是数组");
        }
        if (placeholdersNode.isArray()) {
            for (int i = 0; i < placeholdersNode.size(); i++) {
                JsonNode node = placeholdersNode.get(i);
                if (node == null || !node.isTextual()) {
                    return ParseResult.error("placeholders[" + i + "] 不是字符串");
                }
                placeholders.add(node.asString().strip());
            }
        }
        return ParseResult.of(Map.of("slots", slots, "followups", followups, "placeholders", placeholders));
    }

    // ------------------------------------------------------------------ remediateF4（REAL）

    @Override
    public F4RemediateResult remediateF4(F4RemediateCommand command) {
        requireConfigured();
        long startNanos = System.nanoTime();

        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(message("system", MarkdownPromptTemplates.F4_REMEDIATE.systemPrompt()));
        messages.add(message("user", buildF4UserPrompt(command)));

        ChatReply first = chat(messages);
        ParseResult parsed = parseF4(first.content());
        if (parsed.error() != null) {
            // 1 次修复重试
            messages.add(message("assistant", first.content()));
            messages.add(message("user", "上一次输出不合法：" + parsed.error() + "。只返回符合 Schema 的 JSON，不要其他文字。"));
            ChatReply second = chat(messages);
            int promptTokens = first.promptTokens() + second.promptTokens();
            int completionTokens = first.completionTokens() + second.completionTokens();
            parsed = parseF4(second.content());
            if (parsed.error() != null) {
                throw new AiUnavailableException(AiDegradeReason.AI_OUTPUT_INVALID,
                        "模型输出不合法（修复重试后仍不合法）：" + parsed.error());
            }
            return f4Result(parsed, promptTokens, completionTokens, startNanos);
        }
        return f4Result(parsed, first.promptTokens(), first.completionTokens(), startNanos);
    }

    private F4RemediateResult f4Result(ParseResult parsed, int promptTokens, int completionTokens, long startNanos) {
        @SuppressWarnings("unchecked")
        List<F4Measure> corrective = (List<F4Measure>) parsed.payload("corrective");
        @SuppressWarnings("unchecked")
        List<F4Measure> preventive = (List<F4Measure>) parsed.payload("preventive");
        @SuppressWarnings("unchecked")
        List<F4Measure> extraMeasures = (List<F4Measure>) parsed.payload("extraMeasures");
        long durationMs = elapsedMs(startNanos);
        String confidence = corrective.isEmpty() ? "LOW" : "MEDIUM";
        return new F4RemediateResult(true, null, MarkdownPromptTemplates.F4_REMEDIATE_KEY,
                MarkdownPromptTemplates.F4_REMEDIATE_VERSION, profile.chatModel(), corrective, preventive,
                extraMeasures, confidence, List.of(), null,
                promptTokens, completionTokens, durationMs, false);
    }

    private String buildF4UserPrompt(F4RemediateCommand command) {
        StringBuilder sb = new StringBuilder(512);
        sb.append("<issue>");
        sb.append("缺陷：").append(escapeXml(command.defect()));
        sb.append("；地点/设备：").append(escapeXml(command.location()));
        sb.append("；对象：").append(escapeXml(command.objectName()));
        sb.append("；数量：").append(escapeXml(command.quantityText()));
        sb.append("</issue>\n");
        sb.append("<clause>");
        sb.append("条款号：").append(escapeXml(command.clauseNo()));
        sb.append("；标题：").append(escapeXml(command.clauseTitle()));
        sb.append("；原文摘录：").append(escapeXml(command.clauseExcerpt()));
        sb.append("</clause>\n");
        sb.append("<rule>");
        sb.append("规则编码：").append(escapeXml(command.ruleCode()));
        sb.append("；等级：").append(escapeXml(command.ruleLevel()));
        sb.append("；计分口径：").append(escapeXml(command.ruleSummary()));
        sb.append("</rule>\n");
        sb.append("<profile>").append(escapeXml(command.profileSummary())).append("</profile>\n");
        sb.append("<severity>").append(escapeXml(command.severity())).append("</severity>");
        return sb.toString();
    }

    /** 解析并校验 F4 输出（corrective/preventive/extraMeasures）。error 非 null 表示不合法。 */
    private ParseResult parseF4(String rawContent) {
        String json = stripCodeFences(rawContent);
        JsonNode root;
        try {
            root = objectMapper.readTree(json);
        } catch (RuntimeException ex) {
            return ParseResult.error("输出不是合法 JSON");
        }
        if (root == null || !root.isObject()) {
            return ParseResult.error("输出顶层必须是 JSON 对象");
        }
        Map<String, Object> payload = new java.util.LinkedHashMap<>();
        for (String listName : List.of("corrective", "preventive", "extraMeasures")) {
            JsonNode arrayNode = root.path(listName);
            if (!arrayNode.isArray()) {
                return ParseResult.error("缺少 " + listName + " 数组");
            }
            List<F4Measure> measures = new ArrayList<>();
            for (int i = 0; i < arrayNode.size(); i++) {
                JsonNode node = arrayNode.get(i);
                if (node == null || !node.isObject()) {
                    return ParseResult.error(listName + "[" + i + "] 不是对象");
                }
                String action = textOrNull(node.path("action"));
                if (action == null || action.isBlank()) {
                    return ParseResult.error(listName + "[" + i + "].action 缺失");
                }
                String sourceLabel = textOrNull(node.path("sourceLabel"));
                if (sourceLabel == null) {
                    sourceLabel = "BASED_ON_FACT";
                }
                sourceLabel = sourceLabel.toUpperCase(Locale.ROOT);
                if (!F4_SOURCE_LABELS.contains(sourceLabel)) {
                    return ParseResult.error(listName + "[" + i + "].sourceLabel 取值非法：" + clip(sourceLabel, 24));
                }
                measures.add(new F4Measure(clip(action, REASON_MAX_CHARS),
                        clip(textOrNull(node.path("object")), F3_TEXT_MAX_CHARS),
                        clip(textOrNull(node.path("degree")), F3_TEXT_MAX_CHARS),
                        clip(textOrNull(node.path("owner")), F3_TEXT_MAX_CHARS),
                        clip(textOrNull(node.path("deadline")), 64),
                        clip(textOrNull(node.path("verification")), F3_TEXT_MAX_CHARS),
                        sourceLabel));
            }
            payload.put(listName, measures);
        }
        return ParseResult.of(payload);
    }

    // ------------------------------------------------------------------ 通用 chat 调用

    /** 单次 chat 调用（默认输出 token 上限）；返回 content 与 token 用量（解析失败返回 error）。 */
    private ChatReply chat(List<Map<String, Object>> messages) {
        return chat(messages, null);
    }

    /** 单次 chat 调用（maxOutputTokens 为 null 或非正数时用 props.maxOutputTokens()）；解析失败返回 error。 */
    private ChatReply chat(List<Map<String, Object>> messages, Integer maxOutputTokens) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", profile.chatModel());
        body.put("messages", messages);
        body.put("temperature", 0);
        body.put("max_tokens", maxOutputTokens != null && maxOutputTokens > 0
                ? maxOutputTokens : props.maxOutputTokens());
        body.put("response_format", Map.of("type", "json_object"));
        String response = postJson("/chat/completions", objectMapper.writeValueAsString(body));

        JsonNode root;
        try {
            root = objectMapper.readTree(response);
        } catch (RuntimeException ex) {
            return new ChatReply(null, estimatePromptTokens(messages), 0, "响应不是合法 JSON");
        }
        int promptTokens = intOrMinusOne(root.path("usage").path("prompt_tokens"));
        int completionTokens = intOrMinusOne(root.path("usage").path("completion_tokens"));
        if (promptTokens < 0) {
            promptTokens = estimatePromptTokens(messages);
        }
        if (completionTokens < 0) {
            completionTokens = 0;
        }
        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            return new ChatReply(null, promptTokens, completionTokens, "响应缺少 choices");
        }
        JsonNode contentNode = choices.get(0).path("message").path("content");
        if (!contentNode.isString() || contentNode.asString().isBlank()) {
            return new ChatReply(null, promptTokens, completionTokens, "模型返回空内容");
        }
        return new ChatReply(contentNode.asString(), promptTokens, completionTokens, null);
    }

    /** 六要素槽位中文标签（与 StubF3ExtractPolicy.LABELS 一致）。 */
    private static String slotLabel(String key) {
        return switch (key) {
            case "time" -> "时间";
            case "location" -> "地点·设备";
            case "object" -> "对象·数量";
            case "quantity" -> "数量";
            case "personnel" -> "人员·岗位";
            case "defect" -> "事项·缺陷";
            case "risk" -> "风险·后果";
            default -> key;
        };
    }

    private static String textOrNull(JsonNode node) {
        if (node == null || node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (node.isTextual()) {
            String value = node.asString().strip();
            return value.isEmpty() ? null : value;
        }
        if (node.isNumber() || node.isBoolean()) {
            return node.asText();
        }
        return null;
    }

    /** chat 单次回复（content 为 null 时 error 给出原因）。 */
    private record ChatReply(String content, int promptTokens, int completionTokens, String error) {
    }

    /** 通用解析结果：payload 为解析产物；error 非 null 表示不合法。 */
    private record ParseResult(Map<String, Object> payload, String error) {

        static ParseResult of(Map<String, Object> payload) {
            return new ParseResult(payload, null);
        }

        static ParseResult error(String message) {
            return new ParseResult(null, message);
        }

        Object payload(String key) {
            return payload.get(key);
        }
    }

    /** 整体置信度：有 HIGH 或 ≥2 个 STRONG → HIGH；有 STRONG → MEDIUM；否则 LOW（与 Stub 策略一致）。 */
    private static String aggregateConfidence(List<F1RerankItem> items) {
        boolean anyHigh = false;
        int strongCount = 0;
        for (F1RerankItem item : items) {
            if ("HIGH".equals(item.confidence())) {
                anyHigh = true;
            }
            if ("STRONG".equals(item.relevance())) {
                strongCount++;
            }
        }
        if (anyHigh || strongCount >= 2) {
            return "HIGH";
        }
        return strongCount > 0 ? "MEDIUM" : "LOW";
    }

    private String buildUserPrompt(F1RerankCommand command, List<F1Source> candidates, String query) {        StringBuilder sb = new StringBuilder(512);
        sb.append("<sources>\n");
        for (int i = 0; i < candidates.size(); i++) {
            F1Source s = candidates.get(i);
            sb.append("<source id=\"C").append(i + 1)
                    .append("\" clauseId=\"").append(escapeXml(s.clauseId()))
                    .append("\" clauseNo=\"").append(escapeXml(s.clauseNo()))
                    .append("\" standardNo=\"").append(escapeXml(s.standardNo()))
                    .append("\" title=\"").append(escapeXml(s.title()))
                    .append("\">").append(escapeXml(s.excerpt())).append("</source>\n");
        }
        sb.append("</sources>\n");
        sb.append("<enterprise_profile>").append(escapeXml(command.profileSummary())).append("</enterprise_profile>\n");
        sb.append("<user_input>").append(escapeXml(query)).append("</user_input>\n");
        sb.append("<matched_terms>\n");
        for (F1Source s : candidates) {
            List<String> terms = s.matchedTerms() == null ? List.of() : s.matchedTerms();
            sb.append(escapeXml(s.clauseId())).append(": ").append(escapeXml(String.join("、", terms))).append("\n");
        }
        sb.append("</matched_terms>");
        return sb.toString();
    }

    // ------------------------------------------------------------------ interpretF2

    /**
     * F2 条款解读（m4-spec §2）：system = f2-interpret 提示词；user = 四段数据（clause/profile/rules/supplement）。
     * Schema 校验失败做 1 次修复重试，仍失败抛 {@code AiUnavailableException(AI_OUTPUT_INVALID)}；
     * 返回的 json 为模型原始输出（去围栏后），解析与引用校验由 interpret 模块负责。
     */
    @Override
    public F2InterpretResult interpretF2(F2InterpretCommand command) {
        requireConfigured();
        long startNanos = System.nanoTime();

        List<Map<String, Object>> messages = new ArrayList<>();
        messages.add(message("system", F2PromptTemplates.get().systemPrompt()));
        messages.add(message("user", buildF2UserPrompt(command)));

        F2ParseOutcome first = callAndParseF2(messages);
        int promptTokens = first.promptTokens();
        int completionTokens = first.completionTokens();

        if (first.json() == null) {
            // 1 次修复重试：追加 assistant（上次原文）+ user（修复指令）
            messages.add(message("assistant", first.rawContent() == null ? "" : first.rawContent()));
            messages.add(message("user",
                    "上一次输出不合法：" + first.error() + "。只返回符合 Schema 的 JSON，不要其他文字。"));
            F2ParseOutcome second = callAndParseF2(messages);
            promptTokens += second.promptTokens();
            completionTokens += second.completionTokens();
            if (second.json() == null) {
                throw new AiUnavailableException(AiDegradeReason.AI_OUTPUT_INVALID,
                        "模型输出不合法（修复重试后仍不合法）：" + second.error());
            }
            return buildF2Result(second.json(), promptTokens, completionTokens, startNanos);
        }
        return buildF2Result(first.json(), promptTokens, completionTokens, startNanos);
    }

    private F2ParseOutcome callAndParseF2(List<Map<String, Object>> messages) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", profile.chatModel());
        body.put("messages", messages);
        body.put("temperature", 0);
        body.put("max_tokens", props.maxOutputTokens());
        body.put("response_format", Map.of("type", "json_object"));
        String response = postJson("/chat/completions", objectMapper.writeValueAsString(body));

        JsonNode root;
        try {
            root = objectMapper.readTree(response);
        } catch (RuntimeException ex) {
            return new F2ParseOutcome(null, null, "响应不是合法 JSON", estimatePromptTokens(messages), 1);
        }
        int promptTokens = intOrMinusOne(root.path("usage").path("prompt_tokens"));
        int completionTokens = intOrMinusOne(root.path("usage").path("completion_tokens"));

        JsonNode choices = root.path("choices");
        if (!choices.isArray() || choices.isEmpty()) {
            return new F2ParseOutcome(null, null, "响应缺少 choices",
                    promptTokens >= 0 ? promptTokens : estimatePromptTokens(messages),
                    completionTokens >= 0 ? completionTokens : 0);
        }
        JsonNode contentNode = choices.get(0).path("message").path("content");
        if (!contentNode.isString()) {
            return new F2ParseOutcome(null, null, "choices[0].message.content 缺失或不是字符串",
                    promptTokens >= 0 ? promptTokens : estimatePromptTokens(messages),
                    completionTokens >= 0 ? completionTokens : 0);
        }
        String content = contentNode.asString();
        if (content == null || content.isBlank()) {
            return new F2ParseOutcome(null, null, "模型返回空内容",
                    promptTokens >= 0 ? promptTokens : estimatePromptTokens(messages),
                    completionTokens >= 0 ? completionTokens : 0);
        }

        ParsedF2 parsed = parseF2Json(content);
        if (promptTokens < 0) {
            promptTokens = estimatePromptTokens(messages);
        }
        if (completionTokens < 0) {
            completionTokens = TokenEstimator.estimate(content);
        }
        return new F2ParseOutcome(parsed.value(), content, parsed.error(), promptTokens, completionTokens);
    }

    /** 解析并校验 F2 输出 Schema（不合法返回 error，value 为 null）。 */
    private ParsedF2 parseF2Json(String content) {
        String json = stripCodeFences(content);
        JsonNode root;
        try {
            root = objectMapper.readTree(json);
        } catch (RuntimeException ex) {
            return ParsedF2.error("输出不是合法 JSON");
        }
        if (root == null || !root.isObject()) {
            return ParsedF2.error("输出顶层必须是 JSON 对象");
        }
        JsonNode scope = root.path("applicableScope");
        if (!scope.isString() || scope.asString().isBlank()) {
            return ParsedF2.error("applicableScope 缺失或不是字符串");
        }
        JsonNode points = root.path("requirementPoints");
        if (!points.isArray()) {
            return ParsedF2.error("缺少 requirementPoints 数组");
        }
        for (int i = 0; i < points.size(); i++) {
            JsonNode node = points.get(i);
            if (node == null || !node.isObject()) {
                return ParsedF2.error("requirementPoints[" + i + "] 不是对象");
            }
            if (!node.path("text").isString() || node.path("text").asString().isBlank()) {
                return ParsedF2.error("requirementPoints[" + i + "].text 缺失或不是字符串");
            }
            JsonNode sourceLabel = node.path("sourceLabel");
            if (!sourceLabel.isMissingNode() && !sourceLabel.isNull()) {
                String label = sourceLabel.isString() ? sourceLabel.asString().trim().toUpperCase(Locale.ROOT) : "";
                if (!"ORIGINAL".equals(label) && !"INFERENCE".equals(label)) {
                    return ParsedF2.error("requirementPoints[" + i + "].sourceLabel 取值非法：" + clip(label, 32));
                }
            }
            JsonNode quote = node.path("quote");
            if (!quote.isMissingNode() && !quote.isNull() && !quote.isString()) {
                return ParsedF2.error("requirementPoints[" + i + "].quote 必须是字符串或 null");
            }
        }
        JsonNode checklist = root.path("checklist");
        if (!checklist.isArray()) {
            return ParsedF2.error("缺少 checklist 数组");
        }
        for (int i = 0; i < checklist.size(); i++) {
            JsonNode node = checklist.get(i);
            if (node == null || !node.isObject()) {
                return ParsedF2.error("checklist[" + i + "] 不是对象");
            }
            String type = node.path("type").isString()
                    ? node.path("type").asString().trim().toUpperCase(Locale.ROOT) : "";
            if (!CHECKLIST_TYPES.contains(type)) {
                return ParsedF2.error("checklist[" + i + "].type 取值非法（须为 DOCUMENT/SITE/PERSON）");
            }
            for (String field : new String[]{"object", "action", "evidence", "judgment", "sampling"}) {
                if (!node.path(field).isString()) {
                    return ParsedF2.error("checklist[" + i + "]." + field + " 缺失或不是字符串");
                }
            }
        }
        JsonNode issues = root.path("commonIssues");
        if (!issues.isArray()) {
            return ParsedF2.error("缺少 commonIssues 数组");
        }
        for (int i = 0; i < issues.size(); i++) {
            JsonNode node = issues.get(i);
            if (node == null || !node.isObject()) {
                return ParsedF2.error("commonIssues[" + i + "] 不是对象");
            }
            if (!node.path("text").isString()) {
                return ParsedF2.error("commonIssues[" + i + "].text 缺失或不是字符串");
            }
            String source = node.path("source").isString()
                    ? node.path("source").asString().trim().toUpperCase(Locale.ROOT) : "";
            if (!"RULE_KB".equals(source) && !"AI_INFERENCE".equals(source)) {
                return ParsedF2.error("commonIssues[" + i + "].source 取值非法（须为 RULE_KB/AI_INFERENCE）");
            }
            JsonNode ruleCode = node.path("ruleCode");
            if (!ruleCode.isMissingNode() && !ruleCode.isNull() && !ruleCode.isString()) {
                return ParsedF2.error("commonIssues[" + i + "].ruleCode 必须是字符串或 null");
            }
        }
        JsonNode responsibilities = root.path("responsibilities");
        if (!responsibilities.isArray()) {
            return ParsedF2.error("缺少 responsibilities 数组");
        }
        for (int i = 0; i < responsibilities.size(); i++) {
            JsonNode node = responsibilities.get(i);
            if (node == null || !node.isObject() || !node.path("role").isString() || !node.path("reason").isString()) {
                return ParsedF2.error("responsibilities[" + i + "] 需要 role/reason 字符串");
            }
        }
        JsonNode uncertainties = root.path("uncertainties");
        if (!uncertainties.isArray()) {
            return ParsedF2.error("缺少 uncertainties 数组");
        }
        for (int i = 0; i < uncertainties.size(); i++) {
            JsonNode node = uncertainties.get(i);
            if (node == null || !node.isString()) {
                return ParsedF2.error("uncertainties[" + i + "] 不是字符串");
            }
        }
        return new ParsedF2(json, null);
    }

    private F2InterpretResult buildF2Result(String json, int promptTokens, int completionTokens, long startNanos) {
        long durationMs = elapsedMs(startNanos);
        return new F2InterpretResult(true, null, F2PromptTemplates.PROMPT_KEY, F2PromptTemplates.PROMPT_VERSION,
                profile.chatModel(), json, "MEDIUM", List.of(), null, promptTokens, completionTokens, durationMs, false);
    }

    /** F2 user 消息：四段纯数据（clause/profile/rules/supplement），不含任何指令。 */
    private String buildF2UserPrompt(F2InterpretCommand command) {
        StringBuilder sb = new StringBuilder(512);
        sb.append("<clause clauseId=\"").append(escapeXml(command.clauseId()))
                .append("\" clauseNo=\"").append(escapeXml(command.clauseNo()))
                .append("\" title=\"").append(escapeXml(command.clauseTitle()))
                .append("\" standardNo=\"").append(escapeXml(command.standardNo()))
                .append("\" standardName=\"").append(escapeXml(command.standardName()))
                .append("\">").append(escapeXml(command.clauseText())).append("</clause>\n");
        sb.append("<profile>").append(escapeXml(command.profileSummary())).append("</profile>\n");
        sb.append("<rules>").append(escapeXml(command.linkedRulesSummary())).append("</rules>\n");
        sb.append("<supplement>").append(escapeXml(command.supplement())).append("</supplement>");
        return sb.toString();
    }

    // ------------------------------------------------------------------ agentChat（M8）

    /**
     * Agent ReAct 循环多轮 JSON 对话：messages 原样映射（system/user/assistant）、temperature=0、
     * max_tokens 取命令值（null/非正数时用 sae.ai.max-output-tokens）、response_format=json_object；
     * 解析 choices[0].message.content，缺失/空白 → AI_OUTPUT_INVALID；HTTP/超时/429/401/5xx 异常映射与其它 chat 方法一致。
     */
    @Override
    public AgentChatResult agentChat(AgentChatCommand command) {
        requireConfigured();
        long startNanos = System.nanoTime();
        List<Map<String, Object>> messages = new ArrayList<>();
        if (command != null && command.messages() != null) {
            for (ChatTurn turn : command.messages()) {
                if (turn != null) {
                    messages.add(message(turn.role(), turn.content()));
                }
            }
        }
        Integer maxOutputTokens = command == null ? null : command.maxOutputTokens();
        ChatReply reply = chat(messages, maxOutputTokens);
        if (reply.error() != null) {
            throw invalidOutput(reply.error());
        }
        long durationMs = elapsedMs(startNanos);
        return new AgentChatResult(true, null, profile.chatModel(), reply.content(), "MEDIUM", List.of(), null,
                reply.promptTokens(), reply.completionTokens(), durationMs);
    }

    // ------------------------------------------------------------------ HTTP / 配置

    private void requireConfigured() {
        boolean configured = restClient != null
                && !profile.baseUrl().isBlank()
                && !profile.apiKey().isBlank()
                && !profile.chatModel().isBlank()
                && !profile.embeddingModel().isBlank()
                && props.embeddingDim() == 1024;
        if (!configured) {
            throw new AiUnavailableException(AiDegradeReason.AI_NOT_CONFIGURED, NOT_CONFIGURED_MESSAGE);
        }
    }

    /**
     * 发送 JSON POST：HTTP 5xx / 非超时的连接异常重试 1 次（总尝试次数 = maxAttempts，默认 2）；
     * 超时不重试（直接 AI_TIMEOUT）；429 不重试。
     */
    private String postJson(String path, String payload) {
        int maxAttempts = Math.max(1, props.maxAttempts());
        int attempt = 0;
        while (true) {
            attempt++;
            try {
                String body = restClient.post()
                        .uri(path)
                        .contentType(MediaType.APPLICATION_JSON)
                        .accept(MediaType.APPLICATION_JSON)
                        .header("Authorization", "Bearer " + profile.apiKey())
                        .body(payload)
                        .retrieve()
                        .body(String.class);
                if (body == null) {
                    throw invalidOutput("模型返回空响应");
                }
                return body;
            } catch (RestClientResponseException ex) {
                int status = ex.getStatusCode().value();
                if (status == 429) {
                    throw new AiUnavailableException(AiDegradeReason.AI_RATE_LIMITED, "模型服务限流（HTTP 429）");
                }
                if (status == 401 || status == 403) {
                    throw new AiUnavailableException(AiDegradeReason.AI_NOT_CONFIGURED,
                            "模型鉴权失败（HTTP " + status + "），请检查 .env 的 AI_API_KEY");
                }
                if (status >= 500) {
                    if (attempt < maxAttempts) {
                        sleepBackoff();
                        continue;
                    }
                    throw new AiUnavailableException(AiDegradeReason.AI_RATE_LIMITED,
                            "上游服务暂时不可用（HTTP " + status + "）");
                }
                throw invalidOutput("模型请求被拒绝（HTTP " + status + "）");
            } catch (ResourceAccessException ex) {
                if (isTimeout(ex)) {
                    throw new AiUnavailableException(AiDegradeReason.AI_TIMEOUT,
                            "模型服务响应超时（读超时 " + props.readTimeoutMs() + "ms）");
                }
                if (attempt < maxAttempts) {
                    sleepBackoff();
                    continue;
                }
                throw new AiUnavailableException(AiDegradeReason.AI_RATE_LIMITED, "上游服务暂时不可用（连接失败）");
            } catch (RestClientException ex) {
                // 读取响应头/响应体阶段的 IO 异常（如读超时）会被包装成通用 RestClientException
                if (isTimeout(ex)) {
                    throw new AiUnavailableException(AiDegradeReason.AI_TIMEOUT,
                            "模型服务响应超时（读超时 " + props.readTimeoutMs() + "ms）");
                }
                if (attempt < maxAttempts) {
                    sleepBackoff();
                    continue;
                }
                throw new AiUnavailableException(AiDegradeReason.AI_RATE_LIMITED, "上游服务暂时不可用（连接失败）");
            }
        }
    }

    private void sleepBackoff() {
        try {
            Thread.sleep(props.retryBackoffMs());
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new AiUnavailableException(AiDegradeReason.AI_TIMEOUT, "模型调用被中断");
        }
    }

    private static boolean isTimeout(Throwable ex) {
        Throwable current = ex;
        int depth = 0;
        while (current != null && depth++ < 8) {
            if (current instanceof SocketTimeoutException) {
                return true;
            }
            if (current.getClass().getName().contains("Timeout")) {
                return true;
            }
            String message = current.getMessage();
            if (message != null) {
                String lower = message.toLowerCase(Locale.ROOT);
                if (lower.contains("timed out") || lower.contains("timeout")) {
                    return true;
                }
            }
            current = current.getCause();
        }
        return false;
    }

    private static SimpleClientHttpRequestFactory requestFactory(AiProperties props) {
        SimpleClientHttpRequestFactory factory = new SimpleClientHttpRequestFactory();
        factory.setConnectTimeout(Duration.ofMillis(props.connectTimeoutMs()));
        factory.setReadTimeout(Duration.ofMillis(props.readTimeoutMs()));
        return factory;
    }

    /** 去掉 baseUrl 末尾的斜杠，避免与 "/embeddings" 拼接出双斜杠。 */
    private static String stripTrailingSlashes(String baseUrl) {
        String result = baseUrl == null ? "" : baseUrl.trim();
        while (result.endsWith("/")) {
            result = result.substring(0, result.length() - 1);
        }
        return result;
    }

    // ------------------------------------------------------------------ 工具

    private static Map<String, Object> message(String role, String content) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("role", role);
        message.put("content", content);
        return message;
    }

    private static int estimatePromptTokens(List<Map<String, Object>> messages) {
        int sum = 0;
        for (Map<String, Object> message : messages) {
            Object content = message.get("content");
            sum += TokenEstimator.estimate(content == null ? null : content.toString());
        }
        return sum;
    }

    private static int intOrMinusOne(JsonNode node) {
        return node != null && node.isNumber() ? Math.max(0, node.asInt()) : -1;
    }

    /** 去掉 ```json 围栏（若模型仍加了围栏）。 */
    static String stripCodeFences(String raw) {
        String text = raw.strip();
        if (text.startsWith("```")) {
            int newline = text.indexOf('\n');
            text = newline >= 0 ? text.substring(newline + 1) : text.substring(3);
            text = text.strip();
            if (text.endsWith("```")) {
                text = text.substring(0, text.length() - 3).strip();
            }
        }
        return text;
    }

    private static String escapeXml(String value) {
        if (value == null || value.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '&' -> sb.append("&amp;");
                case '<' -> sb.append("&lt;");
                case '>' -> sb.append("&gt;");
                case '"' -> sb.append("&quot;");
                case '\'' -> sb.append("&apos;");
                default -> sb.append(c);
            }
        }
        return sb.toString();
    }

    private static AiUnavailableException invalidOutput(String detail) {
        return new AiUnavailableException(AiDegradeReason.AI_OUTPUT_INVALID, "模型输出不合法：" + detail);
    }

    private static long elapsedMs(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000);
    }

    private static String clip(String value, int maxChars) {
        if (value == null) {
            return "";
        }
        return value.length() <= maxChars ? value : value.substring(0, maxChars);
    }

    /** 单次 chat 调用 + 解析结果；items 为 null 表示输出不合法（error 给出原因）。 */
    private record ParseOutcome(List<F1RerankItem> items, String rawContent, String error,
                                int promptTokens, int completionTokens) {
    }

    private record Parsed(List<F1RerankItem> items, String error) {
        static Parsed error(String message) {
            return new Parsed(null, message);
        }
    }

    /** F2 输出解析结果：value 为 null 表示不合法（error 给出原因）。 */
    private record ParsedF2(String value, String error) {
        static ParsedF2 error(String message) {
            return new ParsedF2(null, message);
        }
    }

    /** 单次 chat 调用 + F2 解析结果；json 为 null 表示输出不合法（error 给出原因）。 */
    private record F2ParseOutcome(String json, String rawContent, String error,
                                  int promptTokens, int completionTokens) {
    }
}
