package com.sae.ai.infra;

import com.sae.ai.api.AiDegradeReason;
import com.sae.ai.api.AiUnavailableException;
import com.sae.ai.api.EmbedCommand;
import com.sae.ai.api.EmbedResult;
import com.sae.ai.api.F1RerankCommand;
import com.sae.ai.api.F1RerankItem;
import com.sae.ai.api.F1RerankResult;
import com.sae.ai.api.F1Source;
import com.sae.ai.app.AiProvider;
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
    private static final int REASON_MAX_CHARS = 120;

    private final AiProperties props;
    private final ObjectMapper objectMapper;
    private final RestClient restClient;

    public OpenAiCompatibleAiProvider(AiProperties props, ObjectMapper objectMapper) {
        this.props = props;
        this.objectMapper = objectMapper;
        String baseUrl = stripTrailingSlashes(props.baseUrl());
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
        return props.embeddingModel();
    }

    @Override
    public String chatModelId() {
        return props.chatModel();
    }

    // ------------------------------------------------------------------ embed

    @Override
    public EmbedResult embed(EmbedCommand command) {
        requireConfigured();
        long startNanos = System.nanoTime();
        List<String> texts = command.texts();

        Map<String, Object> body = new LinkedHashMap<>();
        body.put("model", props.embeddingModel());
        body.put("input", texts);
        String response = postJson("/embeddings", objectMapper.writeValueAsString(body));

        List<float[]> vectors = parseEmbeddings(response, texts.size());
        int totalTokens = extractTotalTokens(response, texts);
        long durationMs = elapsedMs(startNanos);
        return new EmbedResult(props.embeddingModel(), props.embeddingDim(), vectors, totalTokens, null, false, durationMs);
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
        body.put("model", props.chatModel());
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
                props.chatModel(), items, overallConfidence, List.of(), null,
                promptTokens, completionTokens, durationMs, false);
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

    private String buildUserPrompt(F1RerankCommand command, List<F1Source> candidates, String query) {
        StringBuilder sb = new StringBuilder(512);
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

    // ------------------------------------------------------------------ HTTP / 配置

    private void requireConfigured() {
        boolean configured = restClient != null
                && !props.baseUrl().isBlank()
                && !props.apiKey().isBlank()
                && !props.chatModel().isBlank()
                && !props.embeddingModel().isBlank()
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
                        .header("Authorization", "Bearer " + props.apiKey())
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
}
