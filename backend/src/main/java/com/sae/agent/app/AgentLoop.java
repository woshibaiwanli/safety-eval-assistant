package com.sae.agent.app;

import com.sae.agent.domain.AgentRunState;
import com.sae.agent.domain.AgentTool;
import com.sae.agent.domain.ReActAction;
import com.sae.agent.domain.ReActDecision;
import com.sae.agent.infra.AgentLookupRepository;
import com.sae.agent.infra.AgentMessageRepository;
import com.sae.agent.infra.AgentProperties;
import com.sae.agent.infra.AgentRunRepository;
import com.sae.agent.infra.AgentSessionRepository;
import com.sae.agent.infra.AgentStepRepository;
import com.sae.ai.api.AgentChatCommand;
import com.sae.ai.api.AgentChatResult;
import com.sae.ai.api.AiGateway;
import com.sae.ai.api.ChatTurn;
import com.sae.audit.api.AuditActions;
import com.sae.audit.api.AuditCategory;
import com.sae.audit.api.AuditRecord;
import com.sae.audit.api.AuditRecorder;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

/**
 * ReAct 执行循环（m8-spec §4.5）：在 Agent 执行器 worker 线程内以发起用户身份运行一次 agent_run。
 *
 * <p>流程：</p>
 * <ol>
 *   <li>读运行（不存在/非 PENDING → 直接返回）→ PENDING→RUNNING（写入模型与提示词版本；并发重复提交只有一个能接管）；</li>
 *   <li>读输入消息与会话 → 取最近 N 条历史并排除本轮输入及其后的消息 → 组装系统提示词；</li>
 *   <li>循环：每次模型调用前检查取消 → 组装消息（含已执行步骤的决策与观察）→ 调 {@code AiGateway.agentChat} → 解码决策；</li>
 *   <li>FINAL → 写 FINAL 步骤 + ASSISTANT 消息 → finish(SUCCEEDED)；TOOL_CALL → 未知工具/参数非法/ToolInvoker 失败都转成
 *       error 观察继续循环；达到 maxSteps 后强制收尾（再调一次模型，仍请求工具 → MAX_STEPS）；</li>
 *   <li>模型失败（succeeded=false）→ 写 ERROR 步骤 → finish(FAILED, 映射后的 SAE-AI-*）；输出不合法 → 修复重试 1 次，
 *       仍不合法 → finish(FAILED, SAE-AGENT-4003)；</li>
 *   <li>任何未捕获异常 → 写 ERROR 步骤 + finish(FAILED, SAE-AGENT-5000) + log.error；</li>
 *   <li>每个终态写审计 AGENT_RUN_FINISHED（失败只 log.warn，不影响终态落库）。</li>
 * </ol>
 *
 * <p>本类不加 @Transactional：每一步独立持久化，执行过程可被 GET /api/agent/runs/{runId} 观测。</p>
 */
@Service
public class AgentLoop {

    private static final Logger log = LoggerFactory.getLogger(AgentLoop.class);

    /** 运行错误码（仅作为 agent_run.error_code，不直接返回 HTTP）。 */
    static final String CODE_QUEUE_FULL = "SAE-AGENT-4001";
    static final String CODE_PROTOCOL = "SAE-AGENT-4003";
    static final String CODE_RECOVERED = "SAE-AGENT-4004";
    static final String CODE_INTERNAL = "SAE-AGENT-5000";

    static final String REF_TYPE_RUN = "AGENT_RUN";
    private static final int THOUGHT_MAX = 2000;
    private static final int ERROR_MESSAGE_MAX = 500;
    private static final int ANSWER_SUMMARY_MAX = 120;

    private final AgentRunRepository runRepo;
    private final AgentSessionRepository sessionRepo;
    private final AgentMessageRepository messageRepo;
    private final AgentStepRepository stepRepo;
    private final AgentLookupRepository lookupRepo;
    private final ReActPromptBuilder promptBuilder;
    private final ReActConversationAssembler assembler;
    private final ReActDecisionCodec codec;
    private final ToolRegistry registry;
    private final ToolInvoker toolInvoker;
    private final AiGateway gateway;
    private final AgentProperties properties;
    private final AuditRecorder auditRecorder;
    private final ObjectMapper objectMapper;

    public AgentLoop(AgentRunRepository runRepo, AgentSessionRepository sessionRepo,
                     AgentMessageRepository messageRepo, AgentStepRepository stepRepo,
                     AgentLookupRepository lookupRepo, ReActPromptBuilder promptBuilder,
                     ReActConversationAssembler assembler, ReActDecisionCodec codec, ToolRegistry registry,
                     ToolInvoker toolInvoker, AiGateway gateway, AgentProperties properties,
                     AuditRecorder auditRecorder, ObjectMapper objectMapper) {
        this.runRepo = runRepo;
        this.sessionRepo = sessionRepo;
        this.messageRepo = messageRepo;
        this.stepRepo = stepRepo;
        this.lookupRepo = lookupRepo;
        this.promptBuilder = promptBuilder;
        this.assembler = assembler;
        this.codec = codec;
        this.registry = registry;
        this.toolInvoker = toolInvoker;
        this.gateway = gateway;
        this.properties = properties;
        this.auditRecorder = auditRecorder;
        this.objectMapper = objectMapper;
    }

    /** 执行一次运行（由 AgentRunExecutor 在 worker 线程中调用；已设置发起用户的 SecurityContext）。 */
    public void execute(long runId) {
        long startedNanos = System.nanoTime();
        AgentRunRepository.RunRow run = runRepo.findById(runId).orElse(null);
        if (run == null) {
            log.warn("Agent 运行不存在，跳过 runId={}", runId);
            return;
        }
        if (run.state() != AgentRunState.PENDING) {
            log.info("Agent 运行状态非 PENDING，跳过 runId={} state={}", runId, run.state());
            return;
        }
        String modelId = gateway.chatModelId();
        String promptVersion = promptBuilder.promptVersion();
        if (!runRepo.markRunning(runId, modelId, promptVersion)) {
            log.info("Agent 运行已被其它执行者接管或状态已变化，跳过 runId={}", runId);
            return;
        }

        int stepCount = 0;
        int totalTokens = 0;
        try {
            AgentMessageRepository.MessageRow inputMessage = run.inputMessageId() == null ? null
                    : messageRepo.findById(run.inputMessageId()).orElse(null);
            if (inputMessage == null) {
                finish(run, AgentRunState.FAILED, null, CODE_INTERNAL, "输入消息不存在，无法执行",
                        stepCount, totalTokens, null, startedNanos);
                return;
            }
            AgentSessionRepository.SessionRow session = sessionRepo.findById(run.sessionId()).orElse(null);
            if (session == null) {
                finish(run, AgentRunState.FAILED, null, CODE_INTERNAL, "会话不存在，无法执行",
                        stepCount, totalTokens, null, startedNanos);
                return;
            }
            sessionRepo.touch(session.id(), modelId);

            String input = inputMessage.content();
            String projectId = session.projectId() == null ? null : String.valueOf(session.projectId());
            List<ReActConversationAssembler.HistoryMessage> history = loadHistory(session.id(), inputMessage.id());
            int maxSteps = properties.maxSteps();
            String systemPrompt = promptBuilder.buildSystemPrompt(maxSteps, registry.catalog());

            int toolCallCount = 0;
            List<ReActConversationAssembler.ExecutedStep> executedSteps = new ArrayList<>();
            log.info("Agent 运行开始 runId={} sessionId={} actorId={} maxSteps={} historyMessages={}",
                    runId, session.id(), run.createdBy(), maxSteps, history.size());

            while (true) {
                // a. 取消检查（每次模型调用前；工具执行中不打断，工具超时有界）
                if (runRepo.isCancelRequested(runId)) {
                    finish(run, AgentRunState.CANCELLED, null, null, "用户已取消",
                            stepCount, totalTokens, null, startedNanos);
                    return;
                }
                // b. 组装消息（forceFinal：已达工具调用上限，强制收尾）
                boolean forceFinal = toolCallCount >= maxSteps;
                List<ChatTurn> messages = assembler.assemble(systemPrompt, history, input, projectId,
                        executedSteps, forceFinal);

                // c. 调模型（任何模型侧失败都不抛异常，返回 succeeded=false + degradeReason）
                ModelCall call = callModel(runId, run.createdBy(), messages);
                AgentChatResult result = call.result();
                totalTokens += call.tokens();
                if (!result.succeeded()) {
                    failByModelFailure(run, result.degradeReason(), stepCount, totalTokens, startedNanos);
                    return;
                }

                // c2. 解码决策：不合法 → 修复重试 1 次
                String rawContent = result.content();
                ReActDecision decision;
                try {
                    decision = codec.decode(rawContent);
                } catch (InvalidReActOutputException firstFailure) {
                    log.info("Agent 模型输出不合法，进行一次修复重试 runId={} 原因={}", runId, firstFailure.getMessage());
                    List<ChatTurn> repairMessages = new ArrayList<>(messages);
                    repairMessages.add(new ChatTurn("assistant", nonBlank(rawContent, "（空输出）")));
                    repairMessages.add(new ChatTurn("user", "上一次输出不合法：" + firstFailure.getMessage()
                            + "。只返回符合协议的单个 JSON，不要其他文字。"));
                    ModelCall retry = callModel(runId, run.createdBy(), repairMessages);
                    totalTokens += retry.tokens();
                    AgentChatResult retryResult = retry.result();
                    if (!retryResult.succeeded()) {
                        failByModelFailure(run, retryResult.degradeReason(), stepCount, totalTokens, startedNanos);
                        return;
                    }
                    rawContent = retryResult.content();
                    try {
                        decision = codec.decode(rawContent);
                    } catch (InvalidReActOutputException secondFailure) {
                        String errorMessage = "模型输出不合法：" + secondFailure.getMessage();
                        stepCount++;
                        stepRepo.insert(errorStep(runId, stepCount, errorMessage));
                        finish(run, AgentRunState.FAILED, null, CODE_PROTOCOL, "模型未按 ReAct 协议输出，请重试",
                                stepCount, totalTokens, null, startedNanos);
                        return;
                    }
                }

                if (decision.action() == ReActAction.FINAL) {
                    // d. 最终答复：FINAL 步骤 → ASSISTANT 消息 → finish(SUCCEEDED)
                    String answer = decision.answer();
                    stepCount++;
                    stepRepo.insert(new AgentStepRepository.NewStep(runId, stepCount,
                            clip(decision.thought(), THOUGHT_MAX), ReActAction.FINAL.name(), null, null, null,
                            null, clip(answer, ANSWER_SUMMARY_MAX), 0, null));
                    long answerMessageId = messageRepo.insert(session.id(), "ASSISTANT", answer, runId);
                    finish(run, AgentRunState.SUCCEEDED, answer, null, null, stepCount, totalTokens,
                            answerMessageId, startedNanos);
                    return;
                }

                // e. 已达最大工具调用次数仍请求工具 → MAX_STEPS
                if (decision.action() == ReActAction.TOOL_CALL && forceFinal) {
                    String argsJson = toJson(decision.arguments());
                    stepCount++;
                    stepRepo.insert(new AgentStepRepository.NewStep(runId, stepCount,
                            clip(decision.thought(), THOUGHT_MAX), ReActAction.ERROR.name(), decision.tool(),
                            safeJsonb(argsJson), null, null, null, 0, "超过最大步数仍在请求工具调用"));
                    finish(run, AgentRunState.MAX_STEPS, null, null,
                            "已达到最大步数（" + maxSteps + "），未能生成最终答案",
                            stepCount, totalTokens, null, startedNanos);
                    return;
                }

                // f. 工具调用：未知工具 / 参数非法 / 工具异常 / 超时 → error 观察（不中断循环）
                if (decision.action() == ReActAction.TOOL_CALL) {
                    String toolName = decision.tool();
                    Map<String, Object> args = decision.arguments();
                    String argsJson = toJson(args);
                    ToolOutcome outcome;
                    AgentTool tool = registry.find(toolName).orElse(null);
                    if (tool == null) {
                        String message = "未知工具：" + toolName + "（可用工具：" + String.join("、", registry.names()) + "）";
                        String errorJson = errorJson(message);
                        outcome = new ToolOutcome(false, errorJson, 0L, clip(message, 120));
                    } else {
                        outcome = toolInvoker.invoke(tool, args);
                    }
                    stepCount++;
                    Boolean success = outcome.success();
                    String stepError = success ? null : extractError(outcome.resultJson());
                    stepRepo.insert(new AgentStepRepository.NewStep(runId, stepCount,
                            clip(decision.thought(), THOUGHT_MAX), ReActAction.TOOL_CALL.name(), toolName,
                            safeJsonb(argsJson), safeJsonb(outcome.resultJson()), success,
                            clip(outcome.observationSummary(), 120),
                            (int) Math.min(Integer.MAX_VALUE, Math.max(0L, outcome.durationMs())),
                            clip(stepError, ERROR_MESSAGE_MAX)));
                    executedSteps.add(new ReActConversationAssembler.ExecutedStep(toolName, rawContent,
                            outcome.resultJson()));
                    toolCallCount++;
                    log.info("Agent 工具调用 runId={} step={} tool={} success={} durationMs={}",
                            runId, stepCount, toolName, success, outcome.durationMs());
                    continue;
                }

                // 协议解码保证只会是 TOOL_CALL / FINAL；兜底防御
                throw new IllegalStateException("未知的 ReAct 动作：" + decision.action());
            }
        } catch (Throwable t) {
            log.error("Agent 运行异常 runId=" + runId, t);
            String message = "执行异常：" + briefMessage(t);
            try {
                int seq = stepCount + 1;
                stepRepo.insert(errorStep(runId, seq, clip(message, ERROR_MESSAGE_MAX)));
                stepCount = seq;
            } catch (RuntimeException ex) {
                log.warn("记录 Agent 异常步骤失败 runId={}：{}", runId, ex.getMessage());
            }
            try {
                finish(run, AgentRunState.FAILED, null, CODE_INTERNAL, message, stepCount, totalTokens, null,
                        startedNanos);
            } catch (RuntimeException ex) {
                log.error("标记 Agent 运行失败状态也失败 runId=" + runId, ex);
                throw ex;
            }
        }
    }

    // ================================================================== 内部步骤

    private ModelCall callModel(long runId, long actorId, List<ChatTurn> messages) {
        AgentChatResult result = gateway.agentChat(new AgentChatCommand(messages, properties.maxOutputTokens(),
                actorId, REF_TYPE_RUN, String.valueOf(runId)));
        if (result == null) {
            result = new AgentChatResult(false, null, null, null, "LOW", List.of(), "AI_OUTPUT_INVALID", 0, 0, 0L);
        }
        int tokens = Math.max(0, result.promptTokens()) + Math.max(0, result.completionTokens());
        return new ModelCall(result, tokens);
    }

    /** 模型失败兜底：写 ERROR 步骤 → finish(FAILED, 映射的 SAE-AI-*)。 */
    private void failByModelFailure(AgentRunRepository.RunRow run, String degradeReason, int stepCount,
                                    int totalTokens, long startedNanos) {
        String reason = nonBlank(degradeReason, "AI_OUTPUT_INVALID");
        String errorCode = mapAiErrorCode(reason);
        String errorMessage = aiFailureMessage(reason);
        int next = stepCount + 1;
        stepRepo.insert(errorStep(run.id(), next, errorMessage));
        finish(run, AgentRunState.FAILED, null, errorCode, errorMessage, next, totalTokens, null, startedNanos);
    }

    /** 取会话最近 N 条历史消息，并排除本轮输入消息（id >= 输入消息 id 的全部消息）。 */
    private List<ReActConversationAssembler.HistoryMessage> loadHistory(long sessionId, long inputMessageId) {
        List<AgentMessageRepository.MessageRow> recent = messageRepo.listRecentBySession(
                sessionId, properties.historyMessageLimit());
        List<ReActConversationAssembler.HistoryMessage> history = new ArrayList<>();
        for (AgentMessageRepository.MessageRow message : recent) {
            if (message.id() >= inputMessageId) {
                continue;
            }
            if ("USER".equals(message.role()) || "ASSISTANT".equals(message.role())) {
                if (message.content() != null && !message.content().isBlank()) {
                    history.add(new ReActConversationAssembler.HistoryMessage(message.role(), message.content()));
                }
            }
        }
        return history;
    }

    private AgentStepRepository.NewStep errorStep(long runId, int seq, String errorMessage) {
        return new AgentStepRepository.NewStep(runId, seq, null, ReActAction.ERROR.name(), null, null, null,
                null, null, 0, clip(errorMessage, ERROR_MESSAGE_MAX));
    }

    /**
     * 写入终态 + 审计 + 结束日志（顺序执行；DB 异常向上抛出由调用方 / 执行器兜底）。
     */
    private void finish(AgentRunRepository.RunRow run, AgentRunState state, String finalAnswer, String errorCode,
                        String errorMessage, int stepCount, int totalTokens, Long answerMessageId,
                        long startedNanos) {
        runRepo.finish(run.id(), state, finalAnswer, errorCode, errorMessage, stepCount, totalTokens, answerMessageId);
        long durationMs = elapsedMs(startedNanos);
        recordAudit(run, state, stepCount, totalTokens, errorCode, durationMs);
        log.info("Agent 运行结束 runId={} state={} steps={} totalTokens={} durationMs={} errorCode={}",
                run.id(), state, stepCount, totalTokens, durationMs, errorCode);
    }

    /** 终态审计 AGENT_RUN_FINISHED（actor=run.createdBy 对应用户；失败只 log.warn 不影响主流程）。 */
    private void recordAudit(AgentRunRepository.RunRow run, AgentRunState state, int stepCount, int totalTokens,
                             String errorCode, long durationMs) {
        try {
            String actorUsername = lookupRepo.findUsername(run.createdBy()).orElse("user:" + run.createdBy());
            Map<String, Object> detail = new LinkedHashMap<>();
            detail.put("state", state.name());
            detail.put("stepCount", stepCount);
            detail.put("totalTokens", totalTokens);
            detail.put("sessionId", String.valueOf(run.sessionId()));
            detail.put("errorCode", errorCode);
            detail.put("durationMs", durationMs);
            String summary = "Agent 运行结束：状态 " + state.name() + "，步数 " + stepCount
                    + "，tokens " + totalTokens;
            auditRecorder.record(new AuditRecord(AuditCategory.BUSINESS, AuditActions.AGENT_RUN_FINISHED,
                    run.createdBy(), actorUsername, "AGENT_RUN", String.valueOf(run.id()), summary, detail));
        } catch (RuntimeException ex) {
            log.warn("写 Agent 运行审计失败 runId={}：{}", run.id(), ex.getMessage());
        }
    }

    // ================================================================== 错误码与文案

    /**
     * AI 降级原因（{@code AiDegradeReason} 枚举名）→ 运行错误码。
     * AI_TIMEOUT→SAE-AI-4001；AI_RATE_LIMITED→SAE-AI-4002；AI_OUTPUT_INVALID→SAE-AI-4003；
     * AI_BUDGET_EXCEEDED→SAE-AI-4004；AI_NOT_CONFIGURED（及模型服务不可用类 EMBEDDING_UNAVAILABLE / CIRCUIT_OPEN）→SAE-AI-4005。
     */
    static String mapAiErrorCode(String degradeReason) {
        if (degradeReason == null) {
            return CODE_INTERNAL;
        }
        return switch (degradeReason) {
            case "AI_TIMEOUT" -> "SAE-AI-4001";
            case "AI_RATE_LIMITED" -> "SAE-AI-4002";
            case "AI_OUTPUT_INVALID" -> "SAE-AI-4003";
            case "AI_BUDGET_EXCEEDED" -> "SAE-AI-4004";
            case "AI_NOT_CONFIGURED", "EMBEDDING_UNAVAILABLE", "CIRCUIT_OPEN" -> "SAE-AI-4005";
            default -> CODE_INTERNAL;
        };
    }

    /** AI 降级原因 → 中文说明（给评估员看，写入 errorMessage）。 */
    static String aiFailureMessage(String degradeReason) {
        String text = switch (degradeReason == null ? "" : degradeReason) {
            case "AI_TIMEOUT" -> "AI 模型调用超时，请稍后重试";
            case "AI_RATE_LIMITED" -> "AI 上游限流，请稍后重试";
            case "AI_OUTPUT_INVALID" -> "AI 输出不合法，请重试";
            case "AI_BUDGET_EXCEEDED" -> "AI 今日预算或调用次数已用完，请明日再试";
            case "AI_NOT_CONFIGURED" -> "未配置真实模型（REAL 模式缺 Key 或模型名），请联系管理员";
            case "CIRCUIT_OPEN" -> "AI 服务暂时不可用（熔断中），请稍后重试";
            default -> "AI 模型调用失败，请稍后重试";
        };
        return "AI 模型调用失败：" + text + "（" + nonBlank(degradeReason, "AI_OUTPUT_INVALID") + "）";
    }

    // ================================================================== 小工具

    private String toJson(Object value) {
        try {
            return objectMapper.writeValueAsString(value == null ? Map.of() : value);
        } catch (RuntimeException ex) {
            return "{}";
        }
    }

    /** 保证写入 JSONB 列的内容是合法 JSON：非法（如被截断的 JSON 文本）时包装成 JSON 字符串。 */
    private String safeJsonb(String json) {
        if (json == null) {
            return null;
        }
        try {
            objectMapper.readTree(json);
            return json;
        } catch (RuntimeException ex) {
            try {
                return objectMapper.writeValueAsString(json);
            } catch (RuntimeException ignored) {
                return null;
            }
        }
    }

    private String errorJson(String message) {
        try {
            return objectMapper.writeValueAsString(Map.of("error", message));
        } catch (RuntimeException ex) {
            return "{\"error\":\"工具调用失败\"}";
        }
    }

    private String extractError(String resultJson) {
        if (resultJson == null || resultJson.isBlank()) {
            return null;
        }
        try {
            JsonNode root = objectMapper.readTree(resultJson);
            if (root != null && root.isObject()) {
                JsonNode error = root.path("error");
                if (!error.isMissingNode() && !error.isNull()) {
                    return error.isString() ? error.asString() : error.asText();
                }
            }
        } catch (RuntimeException ignored) {
            // 非 JSON 观察：不提取 error 摘要
        }
        return null;
    }

    private static String briefMessage(Throwable t) {
        String message = t.getMessage();
        if (message == null || message.isBlank()) {
            return t.getClass().getSimpleName();
        }
        String flat = message.replace('\n', ' ').strip();
        return flat.length() <= 300 ? flat : flat.substring(0, 300) + "…";
    }

    private static String clip(String value, int max) {
        if (value == null) {
            return null;
        }
        return value.length() <= max ? value : value.substring(0, max);
    }

    private static String nonBlank(String value, String fallback) {
        return value == null || value.isBlank() ? fallback : value;
    }

    private static long elapsedMs(long startNanos) {
        return Math.max(0L, (System.nanoTime() - startNanos) / 1_000_000L);
    }

    /** 一次模型调用的结果与 token 增量。 */
    private record ModelCall(AgentChatResult result, int tokens) {
    }
}
