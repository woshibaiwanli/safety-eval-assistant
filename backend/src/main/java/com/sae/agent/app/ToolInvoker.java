package com.sae.agent.app;

import com.sae.agent.domain.AgentTool;
import com.sae.agent.domain.AgentToolException;
import com.sae.common.domain.ApiException;
import com.sae.agent.infra.AgentProperties;
import jakarta.annotation.PreDestroy;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import tools.jackson.databind.ObjectMapper;

/**
 * 工具调用器：参数校验 → 在独立有界线程池内带超时执行 → 结果序列化（截断 6000 字）→ 统一转为 {@link ToolOutcome}。
 *
 * <p>任何异常（参数不合法 / 工具业务异常 / ApiException（如 404 条款不存在）/ 超时 / 线程池拒绝 / 序列化失败）
 * 都不会向外抛出，而是转为 {@code {"error":"中文原因"}} 观察，让 ReAct 循环继续（模型可改参重试或如实说明）。</p>
 *
 * <p>超时：{@code Future.get(toolTimeoutMs, MILLISECONDS)}；超时后 {@code cancel(true)} 中断工具线程。
 * 工具线程池为独立的守护线程池（前缀 {@code agent-tool-}），避免慢工具占满 Agent 执行线程。
 * 调用前把当前线程的安全上下文 Authentication 复制到工具线程（工具以发起用户身份执行），结束后清理。</p>
 */
@Component
public class ToolInvoker {

    private static final Logger log = LoggerFactory.getLogger(ToolInvoker.class);

    /** 结果 JSON 最大长度（超出追加「…(截断)」）。 */
    static final int RESULT_MAX_CHARS = 6000;
    /** 观察摘要最大长度。 */
    static final int SUMMARY_MAX_CHARS = 120;
    static final String TRUNCATED_SUFFIX = "…(截断)";
    private static final int TOOL_QUEUE_CAPACITY = 64;
    private static final int MIN_TOOL_THREADS = 4;

    private final ObjectMapper objectMapper;
    private final long timeoutMs;
    private final ThreadPoolExecutor pool;

    /** Spring 构造：超时与并行度取自 sae.agent.*。 */
    @Autowired
    public ToolInvoker(ObjectMapper objectMapper, AgentProperties properties) {
        this(objectMapper, properties.toolTimeoutMs(), Math.max(MIN_TOOL_THREADS, properties.workerPoolSize() * 2),
                TOOL_QUEUE_CAPACITY);
    }

    /** 单测/自定义超时构造：并行度 4、队列 64。 */
    public ToolInvoker(ObjectMapper objectMapper, long timeoutMs) {
        this(objectMapper, timeoutMs, MIN_TOOL_THREADS, TOOL_QUEUE_CAPACITY);
    }

    private ToolInvoker(ObjectMapper objectMapper, long timeoutMs, int threads, int queueCapacity) {
        if (timeoutMs <= 0) {
            throw new IllegalArgumentException("工具执行超时必须大于 0 毫秒，当前为 " + timeoutMs);
        }
        this.objectMapper = objectMapper;
        this.timeoutMs = timeoutMs;
        AtomicInteger counter = new AtomicInteger(1);
        ThreadFactory threadFactory = runnable -> {
            Thread thread = new Thread(runnable, "agent-tool-" + counter.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        };
        this.pool = new ThreadPoolExecutor(threads, threads, 60L, TimeUnit.SECONDS,
                new LinkedBlockingQueue<>(queueCapacity), threadFactory, new ThreadPoolExecutor.AbortPolicy());
    }

    /**
     * 校验参数并执行工具；任何失败都转为 error 观察（不抛异常）。
     *
     * @param tool 目标工具
     * @param args 模型给出的原始参数（可为 null）
     */
    public ToolOutcome invoke(AgentTool tool, Map<String, Object> args) {
        long startNanos = System.nanoTime();
        if (tool == null) {
            return errorOutcome("未指定工具", startNanos);
        }
        Map<String, Object> normalized;
        try {
            normalized = ToolArgumentValidator.validate(tool.parameters(), args);
        } catch (AgentToolException ex) {
            return errorOutcome(ex.getMessage(), startNanos);
        }

        // 工具在独立线程池执行：把当前（Agent worker 线程）的安全上下文 Authentication 复制到工具线程，
        // 保证工具内调用的 RetrievalPort / InterpretPort / LedgerStatsPort 能以「发起用户」身份执行。
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();
        Future<Object> future;
        try {
            future = pool.submit(() -> {
                SecurityContext toolContext = SecurityContextHolder.createEmptyContext();
                if (authentication != null) {
                    toolContext.setAuthentication(authentication);
                }
                SecurityContextHolder.setContext(toolContext);
                try {
                    return tool.execute(normalized);
                } finally {
                    SecurityContextHolder.clearContext();
                }
            });
        } catch (RejectedExecutionException ex) {
            log.warn("Agent 工具线程池已满，拒绝执行 tool={}", tool.name());
            return errorOutcome("工具执行队列已满，请稍后重试", startNanos);
        }

        Object result;
        try {
            result = future.get(timeoutMs, TimeUnit.MILLISECONDS);
        } catch (TimeoutException ex) {
            future.cancel(true);
            log.warn("Agent 工具执行超时 tool={} timeoutMs={}", tool.name(), timeoutMs);
            return errorOutcome("工具执行超时（>" + formatTimeout() + "）", startNanos);
        } catch (InterruptedException ex) {
            future.cancel(true);
            Thread.currentThread().interrupt();
            return errorOutcome("工具执行被中断", startNanos);
        } catch (ExecutionException ex) {
            Throwable cause = ex.getCause() == null ? ex : ex.getCause();
            String message = failureMessage(cause);
            if (cause instanceof AgentToolException || cause instanceof ApiException) {
                log.info("Agent 工具业务失败 tool={} message={}", tool.name(), message);
            } else {
                log.warn("Agent 工具执行异常 tool={} message={}", tool.name(), message, cause);
            }
            return errorOutcome(message, startNanos);
        } catch (RejectedExecutionException ex) {
            return errorOutcome("工具执行队列已满，请稍后重试", startNanos);
        }

        String json;
        try {
            json = result == null ? "null" : objectMapper.writeValueAsString(result);
        } catch (RuntimeException ex) {
            log.warn("Agent 工具结果序列化失败 tool={} message={}", tool.name(), ex.getMessage());
            return errorOutcome("工具结果序列化失败", startNanos);
        }
        if (json == null) {
            json = "null";
        }
        json = truncate(json, RESULT_MAX_CHARS);
        long durationMs = elapsedMs(startNanos);
        return new ToolOutcome(true, json, durationMs, summary(json));
    }

    /** 关闭工具线程池（中断空闲/运行中的工具线程）。 */
    @PreDestroy
    public void shutdown() {
        pool.shutdownNow();
    }

    private ToolOutcome errorOutcome(String message, long startNanos) {
        String safe = message == null || message.isBlank() ? "工具执行失败" : message;
        String errorJson = errorJson(safe);
        return new ToolOutcome(false, errorJson, elapsedMs(startNanos), summary(errorJson));
    }

    private String errorJson(String message) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("error", message);
        try {
            return objectMapper.writeValueAsString(body);
        } catch (RuntimeException ex) {
            // 理论上不会发生（仅字符串）；兜底为合法 JSON
            return "{\"error\":\"工具执行失败\"}";
        }
    }

    private static String failureMessage(Throwable cause) {
        String message = cause.getMessage();
        if (cause instanceof AgentToolException || cause instanceof ApiException) {
            return message == null || message.isBlank() ? "工具执行失败" : message;
        }
        if (message == null || message.isBlank()) {
            return "工具执行异常：" + cause.getClass().getSimpleName();
        }
        String flat = message.replace('\n', ' ').strip();
        if (flat.length() > 300) {
            flat = flat.substring(0, 300) + "…";
        }
        return "工具执行异常：" + flat;
    }

    private String formatTimeout() {
        return timeoutMs % 1000 == 0 ? (timeoutMs / 1000) + "s" : timeoutMs + "ms";
    }

    static String truncate(String json, int maxChars) {
        if (json.length() <= maxChars) {
            return json;
        }
        return json.substring(0, maxChars) + TRUNCATED_SUFFIX;
    }

    static String summary(String text) {
        if (text == null) {
            return "";
        }
        String flat = text.replace('\n', ' ').strip();
        return flat.length() <= SUMMARY_MAX_CHARS ? flat : flat.substring(0, SUMMARY_MAX_CHARS);
    }

    private static long elapsedMs(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }
}
