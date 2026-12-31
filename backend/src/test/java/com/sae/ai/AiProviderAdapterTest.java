package com.sae.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.catchThrowableOfType;

import com.sae.ai.api.AgentChatCommand;
import com.sae.ai.api.AgentChatResult;
import com.sae.ai.api.AiDegradeReason;
import com.sae.ai.api.AiPurpose;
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
import com.sae.ai.infra.AiProperties;
import com.sae.ai.infra.OpenAiCompatibleAiProvider;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.ObjectMapper;

/**
 * REAL 适配器（OpenAiCompatibleAiProvider）单测：不启动 Spring，用 JDK 自带 HttpServer 起假 OpenAI 兼容服务
 * （绑定 127.0.0.1:0 随机端口），覆盖 embed/chat 成功、修复重试、两次非法、429、5xx 重试、鉴权失败、缺配置、超时。
 */
class AiProviderAdapterTest {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    private static final String SECRET_KEY = "sk-test-secret-key-do-not-leak";

    // ------------------------------------------------------------------ 假服务

    private static final class FakeServer implements AutoCloseable {
        private final HttpServer server;
        private final ExecutorService executor;
        private final List<String> bodies = Collections.synchronizedList(new ArrayList<>());
        private final List<String> authHeaders = Collections.synchronizedList(new ArrayList<>());
        private final AtomicInteger calls = new AtomicInteger();

        FakeServer(HttpHandler handler) throws IOException {
            this.executor = Executors.newCachedThreadPool();
            this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            this.server.createContext("/", exchange -> {
                byte[] requestBody = exchange.getRequestBody().readAllBytes();
                bodies.add(new String(requestBody, StandardCharsets.UTF_8));
                String auth = exchange.getRequestHeaders().getFirst("Authorization");
                authHeaders.add(auth == null ? "" : auth);
                calls.incrementAndGet();
                handler.handle(exchange);
            });
            this.server.setExecutor(executor);
            this.server.start();
        }

        String baseUrl() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        int calls() {
            return calls.get();
        }

        List<String> bodies() {
            return bodies;
        }

        List<String> authHeaders() {
            return authHeaders;
        }

        @Override
        public void close() {
            server.stop(0);
            executor.shutdownNow();
        }
    }

    private static void respond(HttpExchange exchange, int status, String body) {
        try {
            byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        } catch (IOException ignored) {
            // 客户端超时后连接已关闭，写回失败可忽略
        }
    }

    private static AiProperties props(String baseUrl, String apiKey, String chatModel, String embeddingModel,
                                      int readTimeoutMs) {
        return new AiProperties("REAL", baseUrl, apiKey, chatModel, embeddingModel,
                1024, 32, 8, 2, 256, 500, readTimeoutMs, 10, 24, 500_000L, 300, false,
                null, null);
    }

    private static AiProperties props(String baseUrl) {
        return props(baseUrl, SECRET_KEY, "real-chat", "real-embed", 2000);
    }

    private static OpenAiCompatibleAiProvider provider(AiProperties props) {
        return new OpenAiCompatibleAiProvider(props, new ObjectMapper());
    }

    private static String embeddingResponse(int count, int dim) {
        List<Map<String, Object>> data = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            List<Double> vector = new ArrayList<>(dim);
            for (int d = 0; d < dim; d++) {
                vector.add(d == 0 ? 0.5 : 0.0);
            }
            Map<String, Object> item = new LinkedHashMap<>();
            item.put("object", "embedding");
            item.put("index", i);
            item.put("embedding", vector);
            data.add(item);
        }
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("data", data);
        root.put("usage", Map.of("prompt_tokens", 5, "total_tokens", 5));
        return MAPPER.writeValueAsString(root);
    }

    private static String chatResponse(String content, int promptTokens, int completionTokens) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("role", "assistant");
        message.put("content", content);
        Map<String, Object> root = new LinkedHashMap<>();
        root.put("choices", List.of(Map.of("index", 0, "message", message)));
        root.put("usage", Map.of("prompt_tokens", promptTokens, "completion_tokens", completionTokens,
                "total_tokens", promptTokens + completionTokens));
        return MAPPER.writeValueAsString(root);
    }

    private static List<F1Source> candidates() {
        return List.of(
                new F1Source("101", "SYN-LXFD-04-001", "SYN-LXFD-2026", "消防器材检查",
                        "灭火器压力表应定期检查，发现超压应及时更换。", 2, 1, List.of("灭火器", "压力表")),
                new F1Source("102", "SYN-LXFD-05-001", "SYN-LXFD-2026", "高处作业",
                        "高处作业人员必须正确系挂安全带。", 0, 2, List.of()));
    }

    private static F1RerankCommand rerankCommand() {
        return new F1RerankCommand("风机机舱灭火器压力表超压了", candidates(), "企业/场站：示范风电场",
                null, 1L, "RETRIEVAL", null);
    }

    private static EmbedCommand embedCommand() {
        return new EmbedCommand(List.of("灭火器压力表超压"), AiPurpose.EMBED_QUERY, 1L, "TEST", null);
    }

    private static final String CLAUSE_TEXT = "每台风力发电机组的机舱内应配置不少于两具手提式干粉灭火器，"
            + "并固定在便于取用的位置。场站应明确灭火器的检查周期。";

    private static F2InterpretCommand interpretCommand() {
        return new F2InterpretCommand("5", "SYN-LXFD-04-001", "风机机舱灭火器配置与检查", "SYN-LXFD-2026",
                "陆上风电评估演示标准（合成）", CLAUSE_TEXT, "企业/场站：示范陆上风电场；行业：陆上风电",
                "R-FIRE-001 灭火器未按要求检查或失效", "请重点关注机舱灭火器");
    }

    private static String validInterpretJson() {
        return "{\"applicableScope\":\"本条款适用于陆上风电场所\","
                + "\"requirementPoints\":[{\"text\":\"要求点1：配置灭火器\",\"sourceLabel\":\"ORIGINAL\","
                + "\"quote\":\"每台风力发电机组的机舱内应配置不少于两具手提式干粉灭火器\"},"
                + "{\"text\":\"推演：建立检查闭环\",\"sourceLabel\":\"INFERENCE\",\"quote\":null}],"
                + "\"checklist\":[{\"type\":\"DOCUMENT\",\"object\":\"制度与台账\",\"action\":\"查阅\","
                + "\"evidence\":\"记录\",\"judgment\":\"覆盖\",\"sampling\":\"抽查\"}],"
                + "\"commonIssues\":[{\"text\":\"未周期检查\",\"source\":\"RULE_KB\",\"ruleCode\":\"R-FIRE-001\"}],"
                + "\"responsibilities\":[{\"role\":\"安全管理部门\",\"reason\":\"牵头\"}],"
                + "\"uncertainties\":[\"需确认制度覆盖\"]}";
    }

    // ------------------------------------------------------------------ embed

    @Test
    void embedSuccessParsesVectorsAndTokens() throws Exception {
        try (FakeServer server = new FakeServer(ex -> respond(ex, 200, embeddingResponse(1, 1024)))) {
            OpenAiCompatibleAiProvider provider = provider(props(server.baseUrl()));

            EmbedResult result = provider.embed(embedCommand());

            assertThat(result.modelId()).isEqualTo("real-embed");
            assertThat(result.dim()).isEqualTo(1024);
            assertThat(result.vectors()).hasSize(1);
            assertThat(result.vectors().get(0)).hasSize(1024);
            assertThat(result.vectors().get(0)[0]).isEqualTo(0.5f);
            assertThat(result.totalTokens()).isEqualTo(5);
            assertThat(result.aiCallId()).isNull();
            assertThat(result.cacheHit()).isFalse();

            assertThat(server.calls()).isEqualTo(1);
            assertThat(server.authHeaders().get(0)).isEqualTo("Bearer " + SECRET_KEY);
            String requestBody = server.bodies().get(0);
            assertThat(requestBody).contains("\"model\":\"real-embed\"").contains("\"input\":[\"灭火器压力表超压\"]");
        }
    }

    @Test
    void embedWrongVectorDimensionIsOutputInvalid() throws Exception {
        try (FakeServer server = new FakeServer(ex -> respond(ex, 200, embeddingResponse(1, 512)))) {
            OpenAiCompatibleAiProvider provider = provider(props(server.baseUrl()));

            AiUnavailableException ex = catchThrowableOfType(() -> provider.embed(embedCommand()),
                    AiUnavailableException.class);

            assertThat(ex).isNotNull();
            assertThat(ex.reason()).isEqualTo(AiDegradeReason.AI_OUTPUT_INVALID);
        }
    }

    @Test
    void embedVectorCountMismatchIsOutputInvalid() throws Exception {
        try (FakeServer server = new FakeServer(ex -> respond(ex, 200, embeddingResponse(2, 1024)))) {
            OpenAiCompatibleAiProvider provider = provider(props(server.baseUrl()));

            AiUnavailableException ex = catchThrowableOfType(() -> provider.embed(embedCommand()),
                    AiUnavailableException.class);

            assertThat(ex).isNotNull();
            assertThat(ex.reason()).isEqualTo(AiDegradeReason.AI_OUTPUT_INVALID);
        }
    }

    @Test
    void embedNonNumericVectorIsOutputInvalid() throws Exception {
        // 1024 个元素、第 0 个是字符串 → 非数字 → AI_OUTPUT_INVALID
        List<Object> vector = new ArrayList<>();
        vector.add("not-a-number");
        for (int i = 1; i < 1024; i++) {
            vector.add(0.1);
        }
        String body = MAPPER.writeValueAsString(Map.of("data", List.of(Map.of("index", 0, "embedding", vector))));
        try (FakeServer server = new FakeServer(ex -> respond(ex, 200, body))) {
            OpenAiCompatibleAiProvider provider = provider(props(server.baseUrl()));

            AiUnavailableException ex = catchThrowableOfType(() -> provider.embed(embedCommand()),
                    AiUnavailableException.class);

            assertThat(ex).isNotNull();
            assertThat(ex.reason()).isEqualTo(AiDegradeReason.AI_OUTPUT_INVALID);
        }
    }

    // ------------------------------------------------------------------ chat / rerank

    @Test
    void chatSuccessParsesItemsAndStripsCodeFences() throws Exception {
        String modelJson = "{\"candidates\":[{\"clauseId\":\"101\",\"relevance\":\"STRONG\",\"confidence\":\"HIGH\","
                + "\"reason\":\"条款直接涉及灭火器压力表检查\"}]}";
        String fenced = "```json\n" + modelJson + "\n```";
        try (FakeServer server = new FakeServer(ex -> respond(ex, 200, chatResponse(fenced, 120, 30)))) {
            OpenAiCompatibleAiProvider provider = provider(props(server.baseUrl()));

            F1RerankResult result = provider.rerankF1(rerankCommand());

            assertThat(result.succeeded()).isTrue();
            assertThat(result.promptKey()).isEqualTo("f1-match");
            assertThat(result.promptVersion()).isEqualTo("f1-match@v1");
            assertThat(result.modelId()).isEqualTo("real-chat");
            assertThat(result.promptTokens()).isEqualTo(120);
            assertThat(result.completionTokens()).isEqualTo(30);
            assertThat(result.confidence()).isEqualTo("HIGH");
            assertThat(result.items()).hasSize(2);
            F1RerankItem first = result.items().get(0);
            assertThat(first.clauseId()).isEqualTo("101");
            assertThat(first.relevance()).isEqualTo("STRONG");
            assertThat(first.confidence()).isEqualTo("HIGH");
            assertThat(first.reason()).isEqualTo("条款直接涉及灭火器压力表检查");
            // 未返回的候选视为 NONE / LOW / 未给出判断
            F1RerankItem second = result.items().get(1);
            assertThat(second.clauseId()).isEqualTo("102");
            assertThat(second.relevance()).isEqualTo("NONE");
            assertThat(second.confidence()).isEqualTo("LOW");
            assertThat(second.reason()).isEqualTo("未给出判断");

            assertThat(server.calls()).isEqualTo(1);
            String requestBody = server.bodies().get(0);
            assertThat(requestBody)
                    .contains("\"model\":\"real-chat\"")
                    .contains("\"temperature\":0")
                    .contains("\"max_tokens\":256")
                    .contains("\"response_format\":{\"type\":\"json_object\"}")
                    .contains("<sources>")
                    .contains("<source id=\\\"C1\\\" clauseId=\\\"101\\\"")
                    .contains("<enterprise_profile>企业/场站：示范风电场</enterprise_profile>")
                    .contains("<user_input>风机机舱灭火器压力表超压了</user_input>")
                    .contains("<matched_terms>")
                    .contains("101: 灭火器、压力表");
        }
    }

    @Test
    void chatInvalidOutputIsRepairedOnSecondAttempt() throws Exception {
        String invalid = "{\"candidates\":[{\"clauseId\":\"999\",\"relevance\":\"STRONG\","
                + "\"confidence\":\"HIGH\",\"reason\":\"不在候选内\"}]}";
        String valid = "{\"candidates\":[{\"clauseId\":\"101\",\"relevance\":\"STRONG\","
                + "\"confidence\":\"HIGH\",\"reason\":\"命中关键词\"}]}";
        AtomicInteger counter = new AtomicInteger();
        try (FakeServer server = new FakeServer(ex -> {
            int n = counter.incrementAndGet();
            respond(ex, 200, chatResponse(n == 1 ? invalid : valid, 100, 20));
        })) {
            OpenAiCompatibleAiProvider provider = provider(props(server.baseUrl()));

            F1RerankResult result = provider.rerankF1(rerankCommand());

            assertThat(result.succeeded()).isTrue();
            assertThat(result.items().get(0).clauseId()).isEqualTo("101");
            assertThat(result.items().get(0).relevance()).isEqualTo("STRONG");
            assertThat(result.promptTokens()).isEqualTo(200);
            assertThat(result.completionTokens()).isEqualTo(40);
            assertThat(server.calls()).isEqualTo(2);

            String repairBody = server.bodies().get(1);
            assertThat(repairBody)
                    .contains("上一次输出不合法")
                    .contains("clauseId 不在候选范围内")
                    .contains("\"role\":\"assistant\"");
        }
    }

    @Test
    void chatTwiceInvalidThrowsOutputInvalid() throws Exception {
        String invalid = "{\"candidates\":[{\"clauseId\":\"101\",\"relevance\":\"MAYBE\","
                + "\"confidence\":\"HIGH\",\"reason\":\"非法相关度\"}]}";
        try (FakeServer server = new FakeServer(ex -> respond(ex, 200, chatResponse(invalid, 50, 10)))) {
            OpenAiCompatibleAiProvider provider = provider(props(server.baseUrl()));

            AiUnavailableException ex = catchThrowableOfType(() -> provider.rerankF1(rerankCommand()),
                    AiUnavailableException.class);

            assertThat(ex).isNotNull();
            assertThat(ex.reason()).isEqualTo(AiDegradeReason.AI_OUTPUT_INVALID);
            assertThat(ex.getMessage()).contains("修复重试后仍不合法");
            assertThat(server.calls()).isEqualTo(2);
        }
    }

    @Test
    void chatNonJsonContentIsRepairedThenSucceedsOrFails() throws Exception {
        String valid = "{\"candidates\":[{\"clauseId\":\"102\",\"relevance\":\"WEAK\","
                + "\"confidence\":\"LOW\",\"reason\":\"仅部分相关\"}]}";
        AtomicInteger counter = new AtomicInteger();
        try (FakeServer server = new FakeServer(ex -> {
            int n = counter.incrementAndGet();
            respond(ex, 200, chatResponse(n == 1 ? "这不是 JSON" : valid, 40, 10));
        })) {
            OpenAiCompatibleAiProvider provider = provider(props(server.baseUrl()));

            F1RerankResult result = provider.rerankF1(rerankCommand());

            assertThat(result.succeeded()).isTrue();
            assertThat(result.items().get(0).relevance()).isEqualTo("NONE");
            assertThat(result.items().get(1).clauseId()).isEqualTo("102");
            assertThat(result.items().get(1).relevance()).isEqualTo("WEAK");
            assertThat(result.confidence()).isEqualTo("LOW");
            assertThat(server.bodies().get(1)).contains("上一次输出不合法").contains("输出不是合法 JSON");
        }
    }

    @Test
    void chatReasonIsTruncatedTo120Chars() throws Exception {
        String longReason = "相关".repeat(100);
        String modelJson = "{\"candidates\":[{\"clauseId\":\"101\",\"relevance\":\"WEAK\","
                + "\"confidence\":\"LOW\",\"reason\":\"" + longReason + "\"}]}";
        try (FakeServer server = new FakeServer(ex -> respond(ex, 200, chatResponse(modelJson, 10, 10)))) {
            OpenAiCompatibleAiProvider provider = provider(props(server.baseUrl()));

            F1RerankResult result = provider.rerankF1(rerankCommand());

            assertThat(result.items().get(0).reason()).hasSize(120);
        }
    }

    // ------------------------------------------------------------------ chat / interpretF2

    @Test
    void interpretSuccessParsesJsonAndSendsDataSections() throws Exception {
        try (FakeServer server = new FakeServer(ex -> respond(ex, 200, chatResponse(validInterpretJson(), 300, 80)))) {
            OpenAiCompatibleAiProvider provider = provider(props(server.baseUrl()));

            F2InterpretResult result = provider.interpretF2(interpretCommand());

            assertThat(result.succeeded()).isTrue();
            assertThat(result.promptKey()).isEqualTo("f2-interpret");
            assertThat(result.promptVersion()).isEqualTo("f2-interpret@v1");
            assertThat(result.modelId()).isEqualTo("real-chat");
            assertThat(result.json()).isEqualTo(validInterpretJson());
            assertThat(result.confidence()).isEqualTo("MEDIUM");
            assertThat(result.promptTokens()).isEqualTo(300);
            assertThat(result.completionTokens()).isEqualTo(80);
            assertThat(result.aiCallId()).isNull();

            assertThat(server.calls()).isEqualTo(1);
            String requestBody = server.bodies().get(0);
            assertThat(requestBody)
                    .contains("\"model\":\"real-chat\"")
                    .contains("\"temperature\":0")
                    .contains("\"max_tokens\":256")
                    .contains("\"response_format\":{\"type\":\"json_object\"}")
                    .contains("<clause clauseId=\\\"5\\\" clauseNo=\\\"SYN-LXFD-04-001\\\"")
                    .contains("<profile>企业/场站：示范陆上风电场；行业：陆上风电</profile>")
                    .contains("<rules>R-FIRE-001 灭火器未按要求检查或失效</rules>")
                    .contains("<supplement>请重点关注机舱灭火器</supplement>");
        }
    }

    @Test
    void interpretInvalidOutputIsRepairedOnSecondAttempt() throws Exception {
        String invalid = "{\"applicableScope\":\"范围\",\"requirementPoints\":[{\"text\":\"要求\",\"sourceLabel\":\"MAYBE\"}]}";
        AtomicInteger counter = new AtomicInteger();
        try (FakeServer server = new FakeServer(ex -> {
            int n = counter.incrementAndGet();
            respond(ex, 200, chatResponse(n == 1 ? invalid : validInterpretJson(), 100, 20));
        })) {
            OpenAiCompatibleAiProvider provider = provider(props(server.baseUrl()));

            F2InterpretResult result = provider.interpretF2(interpretCommand());

            assertThat(result.succeeded()).isTrue();
            assertThat(result.json()).isEqualTo(validInterpretJson());
            assertThat(server.calls()).isEqualTo(2);
            String repairBody = server.bodies().get(1);
            assertThat(repairBody)
                    .contains("上一次输出不合法")
                    .contains("sourceLabel 取值非法")
                    .contains("\"role\":\"assistant\"");
        }
    }

    @Test
    void interpretTwiceInvalidThrowsOutputInvalid() throws Exception {
        String invalid = "{\"applicableScope\":\"范围\",\"requirementPoints\":\"不是数组\"}";
        try (FakeServer server = new FakeServer(ex -> respond(ex, 200, chatResponse(invalid, 50, 10)))) {
            OpenAiCompatibleAiProvider provider = provider(props(server.baseUrl()));

            AiUnavailableException ex = catchThrowableOfType(() -> provider.interpretF2(interpretCommand()),
                    AiUnavailableException.class);

            assertThat(ex).isNotNull();
            assertThat(ex.reason()).isEqualTo(AiDegradeReason.AI_OUTPUT_INVALID);
            assertThat(ex.getMessage()).contains("修复重试后仍不合法");
            assertThat(server.calls()).isEqualTo(2);
        }
    }

    @Test
    void interpretMissingApiKeyIsNotConfiguredWithoutHttpCall() throws Exception {
        try (FakeServer server = new FakeServer(ex -> respond(ex, 200, chatResponse(validInterpretJson(), 10, 10)))) {
            OpenAiCompatibleAiProvider provider = provider(props(server.baseUrl(), "", "real-chat", "real-embed", 2000));

            AiUnavailableException ex = catchThrowableOfType(() -> provider.interpretF2(interpretCommand()),
                    AiUnavailableException.class);

            assertThat(ex).isNotNull();
            assertThat(ex.reason()).isEqualTo(AiDegradeReason.AI_NOT_CONFIGURED);
            assertThat(ex.getMessage()).contains("未配置真实模型").doesNotContain("sk-");
            assertThat(server.calls()).isZero();
        }
    }

    // ------------------------------------------------------------------ chat / agentChat（M8）

    private static AgentChatCommand agentChatCommand(Integer maxOutputTokens) {
        return new AgentChatCommand(List.of(
                new ChatTurn("system", "你是安全评估助手，每次只输出一个严格 JSON"),
                new ChatTurn("user", "用户问题：灭火器压力表超压怎么办？"),
                new ChatTurn("assistant", "{\"thought\":\"先检索\",\"action\":\"tool_call\",\"tool\":\"kb_search\",\"arguments\":{\"query\":\"灭火器\"}}"),
                new ChatTurn("user", "观察(第1步 kb_search): {\"aiStatus\":\"INSUFFICIENT_EVIDENCE\",\"items\":[]}")),
                maxOutputTokens, 1L, "AGENT_RUN", "77");
    }

    @Test
    void agentChatSuccessReturnsContentAndUsage() throws Exception {
        String decision = "{\"thought\":\"整理答复\",\"action\":\"final\",\"answer\":\"未检索到足够依据，请补充关键词。\"}";
        try (FakeServer server = new FakeServer(ex -> respond(ex, 200, chatResponse(decision, 210, 45)))) {
            OpenAiCompatibleAiProvider provider = provider(props(server.baseUrl()));

            AgentChatResult result = provider.agentChat(agentChatCommand(900));

            assertThat(result.succeeded()).isTrue();
            assertThat(result.modelId()).isEqualTo("real-chat");
            assertThat(result.content()).isEqualTo(decision);
            assertThat(result.confidence()).isEqualTo("MEDIUM");
            assertThat(result.promptTokens()).isEqualTo(210);
            assertThat(result.completionTokens()).isEqualTo(45);
            assertThat(result.aiCallId()).isNull();
            assertThat(result.degradeReason()).isNull();
            assertThat(result.warnings()).isEmpty();

            assertThat(server.calls()).isEqualTo(1);
            assertThat(server.authHeaders().get(0)).isEqualTo("Bearer " + SECRET_KEY);
            String requestBody = server.bodies().get(0);
            assertThat(requestBody)
                    .contains("\"model\":\"real-chat\"")
                    .contains("\"temperature\":0")
                    .contains("\"max_tokens\":900")
                    .contains("\"response_format\":{\"type\":\"json_object\"}")
                    .contains("\"role\":\"system\"")
                    .contains("你是安全评估助手，每次只输出一个严格 JSON")
                    .contains("\"role\":\"user\"")
                    .contains("用户问题：灭火器压力表超压怎么办？")
                    .contains("\"role\":\"assistant\"")
                    .contains("观察(第1步 kb_search)");
        }
    }

    @Test
    void agentChatNullMaxOutputTokensUsesDefault() throws Exception {
        String decision = "{\"thought\":\"整理答复\",\"action\":\"final\",\"answer\":\"答复\"}";
        try (FakeServer server = new FakeServer(ex -> respond(ex, 200, chatResponse(decision, 10, 5)))) {
            OpenAiCompatibleAiProvider provider = provider(props(server.baseUrl()));

            AgentChatResult result = provider.agentChat(agentChatCommand(null));

            assertThat(result.succeeded()).isTrue();
            assertThat(server.bodies().get(0)).contains("\"max_tokens\":256");
        }
    }

    @Test
    void agentChatEmptyContentIsOutputInvalid() throws Exception {
        try (FakeServer server = new FakeServer(ex -> respond(ex, 200, chatResponse("   ", 10, 2)))) {
            OpenAiCompatibleAiProvider provider = provider(props(server.baseUrl()));

            AiUnavailableException ex = catchThrowableOfType(() -> provider.agentChat(agentChatCommand(900)),
                    AiUnavailableException.class);

            assertThat(ex).isNotNull();
            assertThat(ex.reason()).isEqualTo(AiDegradeReason.AI_OUTPUT_INVALID);
            assertThat(ex.getMessage()).contains("模型输出不合法");
            assertThat(server.calls()).isEqualTo(1);
        }
    }

    @Test
    void agentChatMissingChoicesIsOutputInvalid() throws Exception {
        try (FakeServer server = new FakeServer(ex -> respond(ex, 200, "{\"choices\":[],\"usage\":{}}"))) {
            OpenAiCompatibleAiProvider provider = provider(props(server.baseUrl()));

            AiUnavailableException ex = catchThrowableOfType(() -> provider.agentChat(agentChatCommand(null)),
                    AiUnavailableException.class);

            assertThat(ex).isNotNull();
            assertThat(ex.reason()).isEqualTo(AiDegradeReason.AI_OUTPUT_INVALID);
        }
    }

    @Test
    void agentChatMissingApiKeyIsNotConfiguredWithoutHttpCall() throws Exception {
        try (FakeServer server = new FakeServer(ex -> respond(ex, 200, chatResponse("{}", 10, 10)))) {
            OpenAiCompatibleAiProvider provider = provider(props(server.baseUrl(), "", "real-chat", "real-embed", 2000));

            AiUnavailableException ex = catchThrowableOfType(() -> provider.agentChat(agentChatCommand(null)),
                    AiUnavailableException.class);

            assertThat(ex).isNotNull();
            assertThat(ex.reason()).isEqualTo(AiDegradeReason.AI_NOT_CONFIGURED);
            assertThat(ex.getMessage()).contains("未配置真实模型").doesNotContain("sk-");
            assertThat(server.calls()).isZero();
        }
    }

    @Test
    void agentChatHttp429IsRateLimitedWithoutRetry() throws Exception {
        try (FakeServer server = new FakeServer(ex -> respond(ex, 429, "{\"error\":\"rate limit\"}"))) {
            OpenAiCompatibleAiProvider provider = provider(props(server.baseUrl()));

            AiUnavailableException ex = catchThrowableOfType(() -> provider.agentChat(agentChatCommand(null)),
                    AiUnavailableException.class);

            assertThat(ex).isNotNull();
            assertThat(ex.reason()).isEqualTo(AiDegradeReason.AI_RATE_LIMITED);
            assertThat(server.calls()).isEqualTo(1);
        }
    }

    // ------------------------------------------------------------------ 错误映射

    @Test
    void http429IsRateLimitedWithoutRetry() throws Exception {
        try (FakeServer server = new FakeServer(ex -> respond(ex, 429, "{\"error\":\"rate limit\"}"))) {
            OpenAiCompatibleAiProvider provider = provider(props(server.baseUrl()));

            AiUnavailableException ex = catchThrowableOfType(() -> provider.rerankF1(rerankCommand()),
                    AiUnavailableException.class);

            assertThat(ex).isNotNull();
            assertThat(ex.reason()).isEqualTo(AiDegradeReason.AI_RATE_LIMITED);
            assertThat(ex.getMessage()).doesNotContain(SECRET_KEY);
            assertThat(server.calls()).isEqualTo(1);
        }
    }

    @Test
    void http500TwiceIsRateLimitedAfterOneRetry() throws Exception {
        try (FakeServer server = new FakeServer(ex -> respond(ex, 500, "{\"error\":\"boom\"}"))) {
            OpenAiCompatibleAiProvider provider = provider(props(server.baseUrl()));

            AiUnavailableException ex = catchThrowableOfType(() -> provider.embed(embedCommand()),
                    AiUnavailableException.class);

            assertThat(ex).isNotNull();
            assertThat(ex.reason()).isEqualTo(AiDegradeReason.AI_RATE_LIMITED);
            assertThat(ex.getMessage()).contains("上游服务暂时不可用");
            assertThat(server.calls()).isEqualTo(2);
        }
    }

    @Test
    void http500ThenSuccessRecoversOnRetry() throws Exception {
        AtomicInteger counter = new AtomicInteger();
        try (FakeServer server = new FakeServer(ex -> {
            if (counter.incrementAndGet() == 1) {
                respond(ex, 503, "{\"error\":\"unavailable\"}");
            } else {
                respond(ex, 200, embeddingResponse(1, 1024));
            }
        })) {
            OpenAiCompatibleAiProvider provider = provider(props(server.baseUrl()));

            EmbedResult result = provider.embed(embedCommand());

            assertThat(result.vectors()).hasSize(1);
            assertThat(server.calls()).isEqualTo(2);
        }
    }

    @Test
    void http401IsNotConfiguredWithAuthMessage() throws Exception {
        try (FakeServer server = new FakeServer(ex -> respond(ex, 401, "{\"error\":\"unauthorized\"}"))) {
            OpenAiCompatibleAiProvider provider = provider(props(server.baseUrl()));

            AiUnavailableException ex = catchThrowableOfType(() -> provider.embed(embedCommand()),
                    AiUnavailableException.class);

            assertThat(ex).isNotNull();
            assertThat(ex.reason()).isEqualTo(AiDegradeReason.AI_NOT_CONFIGURED);
            assertThat(ex.getMessage()).contains("模型鉴权失败").doesNotContain(SECRET_KEY);
            assertThat(server.calls()).isEqualTo(1);
        }
    }

    @Test
    void http400IsOutputInvalid() throws Exception {
        try (FakeServer server = new FakeServer(ex -> respond(ex, 400, "{\"error\":\"bad request\"}"))) {
            OpenAiCompatibleAiProvider provider = provider(props(server.baseUrl()));

            AiUnavailableException ex = catchThrowableOfType(() -> provider.embed(embedCommand()),
                    AiUnavailableException.class);

            assertThat(ex).isNotNull();
            assertThat(ex.reason()).isEqualTo(AiDegradeReason.AI_OUTPUT_INVALID);
        }
    }

    @Test
    void missingApiKeyIsNotConfiguredWithoutHttpCall() throws Exception {
        try (FakeServer server = new FakeServer(ex -> respond(ex, 200, embeddingResponse(1, 1024)))) {
            OpenAiCompatibleAiProvider provider = provider(props(server.baseUrl(), "", "real-chat", "real-embed", 2000));

            AiUnavailableException embedEx = catchThrowableOfType(() -> provider.embed(embedCommand()),
                    AiUnavailableException.class);
            AiUnavailableException rerankEx = catchThrowableOfType(() -> provider.rerankF1(rerankCommand()),
                    AiUnavailableException.class);

            assertThat(embedEx).isNotNull();
            assertThat(embedEx.reason()).isEqualTo(AiDegradeReason.AI_NOT_CONFIGURED);
            assertThat(embedEx.getMessage()).contains("未配置真实模型").doesNotContain("sk-");
            assertThat(rerankEx).isNotNull();
            assertThat(rerankEx.reason()).isEqualTo(AiDegradeReason.AI_NOT_CONFIGURED);
            assertThat(server.calls()).isZero();
        }
    }

    @Test
    void missingModelOrBlankBaseUrlIsNotConfigured() {
        OpenAiCompatibleAiProvider noChatModel = provider(props("http://127.0.0.1:1", SECRET_KEY, "", "real-embed", 2000));
        OpenAiCompatibleAiProvider noEmbeddingModel = provider(props("http://127.0.0.1:1", SECRET_KEY, "real-chat", "", 2000));
        OpenAiCompatibleAiProvider blankBaseUrl = provider(props("", SECRET_KEY, "real-chat", "real-embed", 2000));

        assertThat(catchThrowableOfType(() -> noChatModel.rerankF1(rerankCommand()), AiUnavailableException.class).reason())
                .isEqualTo(AiDegradeReason.AI_NOT_CONFIGURED);
        assertThat(catchThrowableOfType(() -> noEmbeddingModel.embed(embedCommand()), AiUnavailableException.class).reason())
                .isEqualTo(AiDegradeReason.AI_NOT_CONFIGURED);
        assertThat(catchThrowableOfType(() -> blankBaseUrl.embed(embedCommand()), AiUnavailableException.class).reason())
                .isEqualTo(AiDegradeReason.AI_NOT_CONFIGURED);
    }

    @Test
    void readTimeoutIsMappedToAiTimeout() throws Exception {
        try (FakeServer server = new FakeServer(ex -> {
            try {
                Thread.sleep(1200);
            } catch (InterruptedException ignored) {
                Thread.currentThread().interrupt();
            }
            respond(ex, 200, embeddingResponse(1, 1024));
        })) {
            OpenAiCompatibleAiProvider provider = provider(props(server.baseUrl(), SECRET_KEY, "real-chat",
                    "real-embed", 200));

            long start = System.currentTimeMillis();
            AiUnavailableException ex = catchThrowableOfType(() -> provider.embed(embedCommand()),
                    AiUnavailableException.class);
            long elapsed = System.currentTimeMillis() - start;

            assertThat(ex).isNotNull();
            assertThat(ex.reason()).isEqualTo(AiDegradeReason.AI_TIMEOUT);
            assertThat(ex.getMessage()).doesNotContain(SECRET_KEY);
            assertThat(elapsed).isLessThan(1000);
        }
    }

    @Test
    void connectionFailureIsRateLimitedAfterRetry() {
        // 端口 1 上没有服务：连接异常 → 重试 1 次 → AI_RATE_LIMITED（上游服务暂时不可用）
        OpenAiCompatibleAiProvider provider = provider(props("http://127.0.0.1:1", SECRET_KEY, "real-chat",
                "real-embed", 300));

        AiUnavailableException ex = catchThrowableOfType(() -> provider.embed(embedCommand()),
                AiUnavailableException.class);

        assertThat(ex).isNotNull();
        assertThat(ex.reason()).isEqualTo(AiDegradeReason.AI_RATE_LIMITED);
        assertThat(ex.getMessage()).contains("上游服务暂时不可用");
    }

    @Test
    void modeAndModelIdsReflectConfiguration() {
        OpenAiCompatibleAiProvider provider = provider(props("http://127.0.0.1:1"));

        assertThat(provider.mode()).isEqualTo("REAL");
        assertThat(provider.chatModelId()).isEqualTo("real-chat");
        assertThat(provider.embeddingModelId()).isEqualTo("real-embed");
    }
}
