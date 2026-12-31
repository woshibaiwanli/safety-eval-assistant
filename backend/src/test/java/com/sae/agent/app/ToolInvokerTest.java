package com.sae.agent.app;

import static org.assertj.core.api.Assertions.assertThat;

import com.sae.agent.domain.AgentTool;
import com.sae.agent.domain.AgentToolException;
import com.sae.agent.domain.ToolParameter;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/** ToolInvoker 单测：成功 / 参数校验失败 / 业务异常 / ApiException / 通用异常 / 超时 / 结果截断 / 超时后线程池仍可用。 */
class ToolInvokerTest {

    private final ObjectMapper mapper = new ObjectMapper();

    private static AgentTool tool(String name, List<ToolParameter> params, java.util.function.Function<Map<String, Object>, Object> body) {
        return new AgentTool() {
            @Override
            public String name() {
                return name;
            }

            @Override
            public String description() {
                return "测试工具";
            }

            @Override
            public List<ToolParameter> parameters() {
                return params;
            }

            @Override
            public Object execute(Map<String, Object> arguments) {
                return body.apply(arguments);
            }
        };
    }

    @Test
    void successReturnsJsonDurationAndSummary() throws Exception {
        AtomicReference<Map<String, Object>> received = new AtomicReference<>();
        AgentTool tool = tool("kb_search", List.of(ToolParameter.str("query", true, "检索词"),
                ToolParameter.integer("topK", false, "条数")), args -> {
            received.set(args);
            Map<String, Object> result = new LinkedHashMap<>();
            result.put("aiStatus", "GENERATED_DRAFT");
            result.put("items", List.of(Map.of("clauseNo", "SYN-LXFD-04-001")));
            return result;
        });
        ToolInvoker invoker = new ToolInvoker(mapper, 2000L);
        try {
            Map<String, Object> args = new LinkedHashMap<>();
            args.put("query", "  灭火器检查  ");
            args.put("topK", "3");
            args.put("unknown", "ignored");

            ToolOutcome outcome = invoker.invoke(tool, args);

            assertThat(outcome.success()).isTrue();
            assertThat(outcome.durationMs()).isGreaterThanOrEqualTo(0);
            assertThat(received.get()).containsEntry("query", "灭火器检查").containsEntry("topK", 3)
                    .doesNotContainKey("unknown");
            JsonNode json = mapper.readTree(outcome.resultJson());
            assertThat(json.path("aiStatus").asString()).isEqualTo("GENERATED_DRAFT");
            assertThat(json.path("items").get(0).path("clauseNo").asString()).isEqualTo("SYN-LXFD-04-001");
            assertThat(outcome.observationSummary()).isEqualTo(outcome.resultJson());
        } finally {
            invoker.shutdown();
        }
    }

    @Test
    void validationFailureBecomesErrorObservationWithoutExecutingTool() throws Exception {
        AtomicInteger calls = new AtomicInteger();
        AgentTool tool = tool("kb_search", List.of(ToolParameter.str("query", true, "检索词")), args -> {
            calls.incrementAndGet();
            return Map.of("ok", true);
        });
        ToolInvoker invoker = new ToolInvoker(mapper, 2000L);
        try {
            ToolOutcome outcome = invoker.invoke(tool, Map.of());

            assertThat(outcome.success()).isFalse();
            assertThat(calls.get()).isZero();
            assertThat(errorOf(outcome)).isEqualTo("参数 query 不能为空");
            assertThat(outcome.observationSummary()).contains("参数 query 不能为空");
            assertThat(outcome.durationMs()).isGreaterThanOrEqualTo(0);
        } finally {
            invoker.shutdown();
        }
    }

    @Test
    void agentToolExceptionBecomesErrorObservationWithOriginalMessage() throws Exception {
        AgentTool tool = tool("rule_lookup", List.of(), args -> {
            throw new AgentToolException("条款不存在或未发布");
        });
        ToolInvoker invoker = new ToolInvoker(mapper, 2000L);
        try {
            ToolOutcome outcome = invoker.invoke(tool, Map.of());

            assertThat(outcome.success()).isFalse();
            assertThat(errorOf(outcome)).isEqualTo("条款不存在或未发布");
        } finally {
            invoker.shutdown();
        }
    }

    @Test
    void apiExceptionBecomesErrorObservationWithDetailMessage() throws Exception {
        AgentTool tool = tool("clause_interpret", List.of(), args -> {
            throw new ApiException(ErrorCode.INT_2001, "条款不存在或不可解读：999");
        });
        ToolInvoker invoker = new ToolInvoker(mapper, 2000L);
        try {
            ToolOutcome outcome = invoker.invoke(tool, Map.of());

            assertThat(outcome.success()).isFalse();
            assertThat(errorOf(outcome)).isEqualTo("条款不存在或不可解读：999");
        } finally {
            invoker.shutdown();
        }
    }

    @Test
    void unexpectedExceptionBecomesChineseErrorObservation() throws Exception {
        AgentTool tool = tool("ledger_stats", List.of(), args -> {
            throw new IllegalStateException("数据库连接失败");
        });
        ToolInvoker invoker = new ToolInvoker(mapper, 2000L);
        try {
            ToolOutcome outcome = invoker.invoke(tool, Map.of());

            assertThat(outcome.success()).isFalse();
            assertThat(errorOf(outcome)).contains("工具执行异常").contains("数据库连接失败");
        } finally {
            invoker.shutdown();
        }
    }

    @Test
    void securityContextIsPropagatedToToolThreadAndClearedAfterwards() throws Exception {
        AtomicReference<String> seenPrincipal = new AtomicReference<>();
        AtomicReference<Boolean> sawContextInToolThread = new AtomicReference<>();
        AgentTool tool = tool("ctx_tool", List.of(), args -> {
            var auth = org.springframework.security.core.context.SecurityContextHolder.getContext().getAuthentication();
            sawContextInToolThread.set(auth != null);
            seenPrincipal.set(auth == null ? null : String.valueOf(auth.getPrincipal()));
            return Map.of("ok", true);
        });
        ToolInvoker invoker = new ToolInvoker(mapper, 2000L);
        try {
            var auth = org.springframework.security.authentication.UsernamePasswordAuthenticationToken
                    .authenticated("用户-张三", null, List.of());
            var context = org.springframework.security.core.context.SecurityContextHolder.createEmptyContext();
            context.setAuthentication(auth);
            org.springframework.security.core.context.SecurityContextHolder.setContext(context);
            try {
                ToolOutcome outcome = invoker.invoke(tool, Map.of());
                assertThat(outcome.success()).isTrue();
            } finally {
                org.springframework.security.core.context.SecurityContextHolder.clearContext();
            }
            assertThat(sawContextInToolThread.get()).isTrue();
            assertThat(seenPrincipal.get()).isEqualTo("用户-张三");
            // 工具线程执行结束后已清理上下文
            ToolOutcome second = invoker.invoke(tool, Map.of());
            assertThat(second.success()).isTrue();
            assertThat(seenPrincipal.get()).isNull();
        } finally {
            invoker.shutdown();
        }
    }

    @Test
    void nullToolBecomesErrorObservation() throws Exception {
        ToolInvoker invoker = new ToolInvoker(mapper, 2000L);
        try {
            ToolOutcome outcome = invoker.invoke(null, Map.of());
            assertThat(outcome.success()).isFalse();
            assertThat(errorOf(outcome)).contains("未指定工具");
        } finally {
            invoker.shutdown();
        }
    }

    @Test
    void timeoutReturnsErrorObservationAndPoolRemainsUsable() throws Exception {
        AtomicInteger invocations = new AtomicInteger();
        AgentTool slow = tool("slow_tool", List.of(), args -> {
            invocations.incrementAndGet();
            try {
                Thread.sleep(3000);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new AgentToolException("已中断");
            }
            return Map.of("ok", true);
        });
        AgentTool fast = tool("fast_tool", List.of(), args -> Map.of("ok", true));
        ToolInvoker invoker = new ToolInvoker(mapper, 100L);
        try {
            long start = System.nanoTime();
            ToolOutcome outcome = invoker.invoke(slow, Map.of());
            long elapsedMs = (System.nanoTime() - start) / 1_000_000L;

            assertThat(outcome.success()).isFalse();
            assertThat(errorOf(outcome)).contains("工具执行超时").contains("100ms");
            assertThat(elapsedMs).isLessThan(2000L);
            assertThat(invocations.get()).isEqualTo(1);

            // 超时后线程池仍可正常执行其它工具
            ToolOutcome next = invoker.invoke(fast, Map.of());
            assertThat(next.success()).isTrue();
            assertThat(next.resultJson()).isEqualTo("{\"ok\":true}");
        } finally {
            invoker.shutdown();
        }
    }

    @Test
    void toolFinishingWithinTimeoutSucceeds() throws Exception {
        AgentTool slow = tool("slow_tool", List.of(), args -> {
            try {
                Thread.sleep(50);
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
            }
            return Map.of("ok", true);
        });
        ToolInvoker invoker = new ToolInvoker(mapper, 2000L);
        try {
            ToolOutcome ok = invoker.invoke(slow, Map.of());
            assertThat(ok.success()).isTrue();
            assertThat(ok.resultJson()).isEqualTo("{\"ok\":true}");
        } finally {
            invoker.shutdown();
        }
    }

    @Test
    void longResultIsTruncatedAt6000CharsWithSuffix() throws Exception {
        AgentTool tool = tool("big_tool", List.of(), args -> Map.of("data", "x".repeat(10000)));
        ToolInvoker invoker = new ToolInvoker(mapper, 2000L);
        try {
            ToolOutcome outcome = invoker.invoke(tool, Map.of());

            assertThat(outcome.success()).isTrue();
            assertThat(outcome.resultJson()).hasSize(6000 + "…(截断)".length());
            assertThat(outcome.resultJson()).endsWith("…(截断)");
            assertThat(outcome.observationSummary()).hasSize(120);
        } finally {
            invoker.shutdown();
        }
    }

    @Test
    void nullResultSerializesToNullLiteral() throws Exception {
        AgentTool tool = tool("null_tool", List.of(), args -> null);
        ToolInvoker invoker = new ToolInvoker(mapper, 2000L);
        try {
            ToolOutcome outcome = invoker.invoke(tool, Map.of());
            assertThat(outcome.success()).isTrue();
            assertThat(outcome.resultJson()).isEqualTo("null");
        } finally {
            invoker.shutdown();
        }
    }

    @Test
    void nonSerializableResultBecomesErrorObservation() throws Exception {
        AgentTool tool = tool("bad_tool", List.of(), args -> new Object() {
            @SuppressWarnings("unused")
            public String getBoom() {
                throw new IllegalStateException("getter 序列化失败");
            }
        });
        ToolInvoker invoker = new ToolInvoker(mapper, 2000L);
        try {
            ToolOutcome outcome = invoker.invoke(tool, Map.of());
            assertThat(outcome.success()).isFalse();
            assertThat(errorOf(outcome)).contains("序列化失败");
        } finally {
            invoker.shutdown();
        }
    }

    private String errorOf(ToolOutcome outcome) throws Exception {
        JsonNode json = mapper.readTree(outcome.resultJson());
        assertThat(json.has("error")).isTrue();
        return json.path("error").asString();
    }
}
