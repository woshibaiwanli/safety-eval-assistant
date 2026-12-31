package com.sae.agent.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.sae.agent.domain.AgentRunState;
import com.sae.agent.domain.AgentTool;
import com.sae.agent.domain.ToolParameter;
import com.sae.agent.infra.AgentLookupRepository;
import com.sae.agent.infra.AgentMessageRepository;
import com.sae.agent.infra.AgentMessageRepository.MessageRow;
import com.sae.agent.infra.AgentProperties;
import com.sae.agent.infra.AgentRunRepository;
import com.sae.agent.infra.AgentRunRepository.RunRow;
import com.sae.agent.infra.AgentSessionRepository;
import com.sae.agent.infra.AgentSessionRepository.SessionRow;
import com.sae.agent.infra.AgentStepRepository;
import com.sae.agent.infra.AgentStepRepository.NewStep;
import com.sae.ai.api.AgentChatCommand;
import com.sae.ai.api.AgentChatResult;
import com.sae.ai.api.AiGateway;
import com.sae.ai.api.ChatTurn;
import com.sae.audit.api.AuditActions;
import com.sae.audit.api.AuditCategory;
import com.sae.audit.api.AuditRecord;
import com.sae.audit.api.AuditRecorder;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import tools.jackson.databind.ObjectMapper;

/**
 * AgentLoop 单元测试（Mockito 模拟仓储与 AiGateway，覆盖集成测试难以触达的分支）：
 * 修复重试成功 / 重试仍不合法（SAE-AGENT-4003） / 模型失败码映射 / 未知工具观察 / MAX_STEPS / 取消 / 非 PENDING 跳过 / 兜底异常。
 */
class AgentLoopTest {

    private static final long RUN_ID = 1L;
    private static final long SESSION_ID = 10L;
    private static final long INPUT_MESSAGE_ID = 100L;
    private static final long ACTOR_ID = 7L;
    private static final long ANSWER_MESSAGE_ID = 1001L;

    private AgentRunRepository runRepo;
    private AgentSessionRepository sessionRepo;
    private AgentMessageRepository messageRepo;
    private AgentStepRepository stepRepo;
    private AgentLookupRepository lookupRepo;
    private AiGateway gateway;
    private AuditRecorder auditRecorder;
    private final ObjectMapper objectMapper = new ObjectMapper();
    private ToolInvoker toolInvoker;
    private List<NewStep> insertedSteps;

    @BeforeEach
    void setUp() {
        runRepo = mock(AgentRunRepository.class);
        sessionRepo = mock(AgentSessionRepository.class);
        messageRepo = mock(AgentMessageRepository.class);
        stepRepo = mock(AgentStepRepository.class);
        lookupRepo = mock(AgentLookupRepository.class);
        gateway = mock(AiGateway.class);
        auditRecorder = mock(AuditRecorder.class);
        insertedSteps = new ArrayList<>();
        toolInvoker = new ToolInvoker(objectMapper, 2000L);

        OffsetDateTime now = OffsetDateTime.now();
        RunRow pendingRun = new RunRow(RUN_ID, SESSION_ID, AgentRunState.PENDING, INPUT_MESSAGE_ID, null, null,
                null, null, null, null, 0, 0, false, null, null, ACTOR_ID, now);
        SessionRow session = new SessionRow(SESSION_ID, "测试会话", null, ACTOR_ID, null, 1, now, now);
        MessageRow input = new MessageRow(INPUT_MESSAGE_ID, SESSION_ID, "USER", "现在台账扣分合计是多少？", null, now);

        when(runRepo.findById(RUN_ID)).thenReturn(Optional.of(pendingRun));
        when(runRepo.markRunning(eq(RUN_ID), anyString(), anyString())).thenReturn(true);
        when(runRepo.isCancelRequested(RUN_ID)).thenReturn(false);
        when(sessionRepo.findById(SESSION_ID)).thenReturn(Optional.of(session));
        when(messageRepo.findById(INPUT_MESSAGE_ID)).thenReturn(Optional.of(input));
        when(messageRepo.listRecentBySession(eq(SESSION_ID), anyInt())).thenReturn(List.of(input));
        when(messageRepo.insert(eq(SESSION_ID), eq("ASSISTANT"), anyString(), eq(RUN_ID))).thenReturn(ANSWER_MESSAGE_ID);
        when(lookupRepo.findUsername(ACTOR_ID)).thenReturn(Optional.of("admin"));
        when(gateway.chatModelId()).thenReturn("stub-chat-v0");
        org.mockito.Mockito.doAnswer(inv -> {
            insertedSteps.add(inv.getArgument(0));
            return null;
        }).when(stepRepo).insert(any(NewStep.class));
    }

    @AfterEach
    void tearDown() {
        toolInvoker.shutdown();
    }

    private AgentLoop loop(int maxSteps, List<AgentTool> tools) {
        AgentProperties properties = new AgentProperties(maxSteps, 8, 2, 32, 20000L, 2000, 1200);
        ToolRegistry registry = new ToolRegistry(tools);
        ReActPromptBuilder promptBuilder = new ReActPromptBuilder();
        ReActConversationAssembler assembler = new ReActConversationAssembler(properties);
        ReActDecisionCodec codec = new ReActDecisionCodec(objectMapper);
        return new AgentLoop(runRepo, sessionRepo, messageRepo, stepRepo, lookupRepo, promptBuilder, assembler, codec,
                registry, toolInvoker, gateway, properties, auditRecorder, objectMapper);
    }

    private static AgentChatResult ok(String content, int promptTokens, int completionTokens) {
        return new AgentChatResult(true, "call-1", "stub-chat-v0", content, "MEDIUM", List.of(), null,
                promptTokens, completionTokens, 5L);
    }

    private static AgentChatResult failed(String degradeReason) {
        return new AgentChatResult(false, "call-x", "stub-chat-v0", null, "LOW", List.of(), degradeReason, 0, 0, 1L);
    }

    private static AgentTool fakeTool(String name) {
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
                return List.of();
            }

            @Override
            public Object execute(Map<String, Object> arguments) {
                return Map.of("ok", true);
            }
        };
    }

    private AuditRecord capturedAudit() {
        ArgumentCaptor<AuditRecord> captor = ArgumentCaptor.forClass(AuditRecord.class);
        verify(auditRecorder).record(captor.capture());
        return captor.getValue();
    }

    // ================================================================== 修复重试

    @Test
    void invalidOutputIsRepairedOnceAndRunSucceeds() {
        String invalid = "我觉得应该检索一下条款";
        String valid = "{\"thought\":\"整理答复\",\"action\":\"final\",\"answer\":\"扣分合计 0 分。AI 生成，需评估员复核。\"}";
        when(gateway.agentChat(any())).thenReturn(ok(invalid, 10, 5), ok(valid, 12, 6));

        loop(6, List.of(fakeTool("kb_search"))).execute(RUN_ID);

        ArgumentCaptor<AgentChatCommand> cmdCaptor = ArgumentCaptor.forClass(AgentChatCommand.class);
        verify(gateway, times(2)).agentChat(cmdCaptor.capture());
        AgentChatCommand first = cmdCaptor.getAllValues().get(0);
        assertThat(first.maxOutputTokens()).isEqualTo(1200);
        assertThat(first.actorId()).isEqualTo(ACTOR_ID);
        assertThat(first.refType()).isEqualTo("AGENT_RUN");
        assertThat(first.refId()).isEqualTo(String.valueOf(RUN_ID));
        assertThat(first.messages()).extracting(ChatTurn::role).containsExactly("system", "user");
        assertThat(first.messages().get(1).content()).startsWith("用户问题：现在台账扣分合计是多少？");

        List<ChatTurn> repairMessages = cmdCaptor.getAllValues().get(1).messages();
        assertThat(repairMessages).hasSize(4);
        assertThat(repairMessages.get(2)).isEqualTo(new ChatTurn("assistant", invalid));
        assertThat(repairMessages.get(3).role()).isEqualTo("user");
        assertThat(repairMessages.get(3).content()).startsWith("上一次输出不合法：").contains("只返回符合协议的单个 JSON");

        assertThat(insertedSteps).hasSize(1);
        NewStep finalStep = insertedSteps.get(0);
        assertThat(finalStep.seq()).isEqualTo(1);
        assertThat(finalStep.action()).isEqualTo("FINAL");
        assertThat(finalStep.observationSummary()).contains("扣分合计 0 分");
        verify(messageRepo).insert(SESSION_ID, "ASSISTANT", "扣分合计 0 分。AI 生成，需评估员复核。", RUN_ID);
        verify(runRepo).finish(eq(RUN_ID), eq(AgentRunState.SUCCEEDED), eq("扣分合计 0 分。AI 生成，需评估员复核。"),
                isNull(), isNull(), eq(1), eq(33), eq(ANSWER_MESSAGE_ID));

        AuditRecord audit = capturedAudit();
        assertThat(audit.category()).isEqualTo(AuditCategory.BUSINESS);
        assertThat(audit.type()).isEqualTo(AuditActions.AGENT_RUN_FINISHED);
        assertThat(audit.actorId()).isEqualTo(ACTOR_ID);
        assertThat(audit.actorUsername()).isEqualTo("admin");
        assertThat(audit.targetType()).isEqualTo("AGENT_RUN");
        assertThat(audit.targetId()).isEqualTo("1");
        assertThat(audit.detail()).containsEntry("state", "SUCCEEDED").containsEntry("stepCount", 1)
                .containsEntry("totalTokens", 33).containsEntry("errorCode", null);
    }

    @Test
    void invalidOutputTwiceFailsWithAgent4003() {
        when(gateway.agentChat(any())).thenReturn(ok("不是 JSON", 10, 5), ok("{\"action\":\"final\"}", 8, 4));

        loop(6, List.of(fakeTool("kb_search"))).execute(RUN_ID);

        verify(gateway, times(2)).agentChat(any());
        assertThat(insertedSteps).hasSize(1);
        NewStep errorStep = insertedSteps.get(0);
        assertThat(errorStep.action()).isEqualTo("ERROR");
        assertThat(errorStep.seq()).isEqualTo(1);
        assertThat(errorStep.errorMessage()).startsWith("模型输出不合法：").contains("answer 字段");
        verify(messageRepo, never()).insert(anyLong(), anyString(), anyString(), any());
        verify(runRepo).finish(eq(RUN_ID), eq(AgentRunState.FAILED), isNull(), eq("SAE-AGENT-4003"),
                eq("模型未按 ReAct 协议输出，请重试"), eq(1), eq(27), isNull());
        assertThat(capturedAudit().detail()).containsEntry("state", "FAILED").containsEntry("errorCode", "SAE-AGENT-4003");
    }

    @Test
    void repairAttemptModelFailureIsReportedWithMappedAiCode() {
        when(gateway.agentChat(any())).thenReturn(ok("不是 JSON", 10, 5), failed("AI_NOT_CONFIGURED"));

        loop(6, List.of(fakeTool("kb_search"))).execute(RUN_ID);

        verify(gateway, times(2)).agentChat(any());
        assertThat(insertedSteps).hasSize(1);
        assertThat(insertedSteps.get(0).action()).isEqualTo("ERROR");
        assertThat(insertedSteps.get(0).errorMessage()).contains("未配置真实模型").contains("AI_NOT_CONFIGURED");
        verify(runRepo).finish(eq(RUN_ID), eq(AgentRunState.FAILED), isNull(), eq("SAE-AI-4005"), anyString(),
                eq(1), eq(15), isNull());
        assertThat(capturedAudit().detail()).containsEntry("errorCode", "SAE-AI-4005");
    }

    // ================================================================== 模型失败码映射

    @Test
    void modelFailureMapsDegradeReasonsToAiErrorCodes() {
        assertThat(AgentLoop.mapAiErrorCode("AI_TIMEOUT")).isEqualTo("SAE-AI-4001");
        assertThat(AgentLoop.mapAiErrorCode("AI_RATE_LIMITED")).isEqualTo("SAE-AI-4002");
        assertThat(AgentLoop.mapAiErrorCode("AI_OUTPUT_INVALID")).isEqualTo("SAE-AI-4003");
        assertThat(AgentLoop.mapAiErrorCode("AI_BUDGET_EXCEEDED")).isEqualTo("SAE-AI-4004");
        assertThat(AgentLoop.mapAiErrorCode("AI_NOT_CONFIGURED")).isEqualTo("SAE-AI-4005");
        assertThat(AgentLoop.mapAiErrorCode("CIRCUIT_OPEN")).isEqualTo("SAE-AI-4005");
        assertThat(AgentLoop.mapAiErrorCode("EMBEDDING_UNAVAILABLE")).isEqualTo("SAE-AI-4005");
        assertThat(AgentLoop.mapAiErrorCode("UNKNOWN")).isEqualTo("SAE-AGENT-5000");
        assertThat(AgentLoop.mapAiErrorCode(null)).isEqualTo("SAE-AGENT-5000");
    }

    @Test
    void modelFailureWithoutRetryFailsRunWithAiCode() {
        when(gateway.agentChat(any())).thenReturn(failed("AI_TIMEOUT"));

        loop(6, List.of(fakeTool("kb_search"))).execute(RUN_ID);

        verify(gateway, times(1)).agentChat(any());
        assertThat(insertedSteps).hasSize(1);
        assertThat(insertedSteps.get(0).action()).isEqualTo("ERROR");
        assertThat(insertedSteps.get(0).errorMessage()).contains("AI 模型调用超时").contains("AI_TIMEOUT");
        verify(runRepo).finish(eq(RUN_ID), eq(AgentRunState.FAILED), isNull(), eq("SAE-AI-4001"), anyString(),
                eq(1), eq(0), isNull());
        assertThat(capturedAudit().detail()).containsEntry("state", "FAILED");
    }

    // ================================================================== 工具路径

    @Test
    void unknownToolBecomesErrorObservationAndLoopContinuesToFinal() {
        String toolCall = "{\"thought\":\"想查天气\",\"action\":\"tool_call\",\"tool\":\"weather_query\",\"arguments\":{\"city\":\"北京\"}}";
        String finalJson = "{\"thought\":\"如实说明\",\"action\":\"final\",\"answer\":\"当前没有查询天气的工具，无法回答。AI 生成，需评估员复核。\"}";
        when(gateway.agentChat(any())).thenReturn(ok(toolCall, 20, 10), ok(finalJson, 30, 10));

        loop(6, List.of(fakeTool("kb_search"))).execute(RUN_ID);

        ArgumentCaptor<AgentChatCommand> cmdCaptor = ArgumentCaptor.forClass(AgentChatCommand.class);
        verify(gateway, times(2)).agentChat(cmdCaptor.capture());
        List<ChatTurn> second = cmdCaptor.getAllValues().get(1).messages();
        // [system, user, assistant(决策), user(观察), ]
        ChatTurn observation = second.get(second.size() - 1);
        assertThat(observation.role()).isEqualTo("user");
        assertThat(observation.content()).startsWith("观察(第1步 weather_query): {\"error\":\"未知工具：weather_query");
        assertThat(observation.content()).contains("kb_search");

        assertThat(insertedSteps).hasSize(2);
        NewStep toolStep = insertedSteps.get(0);
        assertThat(toolStep.seq()).isEqualTo(1);
        assertThat(toolStep.action()).isEqualTo("TOOL_CALL");
        assertThat(toolStep.toolName()).isEqualTo("weather_query");
        assertThat(toolStep.toolSuccess()).isFalse();
        assertThat(toolStep.errorMessage()).startsWith("未知工具：weather_query");
        assertThat(toolStep.toolArgumentsJson()).contains("\"city\":\"北京\"");
        NewStep finalStep = insertedSteps.get(1);
        assertThat(finalStep.seq()).isEqualTo(2);
        assertThat(finalStep.action()).isEqualTo("FINAL");
        verify(runRepo).finish(eq(RUN_ID), eq(AgentRunState.SUCCEEDED),
                eq("当前没有查询天气的工具，无法回答。AI 生成，需评估员复核。"), isNull(), isNull(), eq(2), eq(70),
                eq(ANSWER_MESSAGE_ID));
    }

    @Test
    void knownToolIsInvokedAndObservationReturnedToModel() {
        String toolCall = "{\"action\":\"tool_call\",\"tool\":\"demo_tool\",\"arguments\":{}}";
        String finalJson = "{\"action\":\"final\",\"answer\":\"完成。AI 生成，需评估员复核。\"}";
        when(gateway.agentChat(any())).thenReturn(ok(toolCall, 10, 5), ok(finalJson, 10, 5));

        loop(6, List.of(fakeTool("demo_tool"))).execute(RUN_ID);

        ArgumentCaptor<AgentChatCommand> cmdCaptor = ArgumentCaptor.forClass(AgentChatCommand.class);
        verify(gateway, times(2)).agentChat(cmdCaptor.capture());
        List<ChatTurn> second = cmdCaptor.getAllValues().get(1).messages();
        assertThat(second.get(second.size() - 1).content()).isEqualTo("观察(第1步 demo_tool): {\"ok\":true}");

        assertThat(insertedSteps).hasSize(2);
        NewStep toolStep = insertedSteps.get(0);
        assertThat(toolStep.action()).isEqualTo("TOOL_CALL");
        assertThat(toolStep.toolName()).isEqualTo("demo_tool");
        assertThat(toolStep.toolSuccess()).isTrue();
        assertThat(toolStep.toolResultJson()).isEqualTo("{\"ok\":true}");
        assertThat(toolStep.toolArgumentsJson()).isEqualTo("{}");
        assertThat(toolStep.errorMessage()).isNull();
        // 仅在 FINAL 时写一条 ASSISTANT 消息（工具调用阶段不写）
        verify(messageRepo, times(1)).insert(SESSION_ID, "ASSISTANT", "完成。AI 生成，需评估员复核。", RUN_ID);
        verify(runRepo).finish(eq(RUN_ID), eq(AgentRunState.SUCCEEDED), eq("完成。AI 生成，需评估员复核。"),
                isNull(), isNull(), eq(2), eq(30), eq(ANSWER_MESSAGE_ID));
    }

    @Test
    void reachingMaxStepsAndStillRequestingToolEndsWithMaxSteps() {
        String toolCall = "{\"thought\":\"继续检索\",\"action\":\"tool_call\",\"tool\":\"kb_search\",\"arguments\":{\"query\":\"灭火器\"}}";
        when(gateway.agentChat(any())).thenReturn(ok(toolCall, 10, 5));

        loop(1, List.of(fakeTool("kb_search"))).execute(RUN_ID);

        ArgumentCaptor<AgentChatCommand> cmdCaptor = ArgumentCaptor.forClass(AgentChatCommand.class);
        verify(gateway, times(2)).agentChat(cmdCaptor.capture());
        List<ChatTurn> second = cmdCaptor.getAllValues().get(1).messages();
        assertThat(second.get(second.size() - 1).content())
                .isEqualTo("系统提示：已达最大工具调用次数（1），请立即基于以上观察输出 final 决策，不要再调用工具。");

        assertThat(insertedSteps).hasSize(2);
        assertThat(insertedSteps.get(0).action()).isEqualTo("TOOL_CALL");
        NewStep errorStep = insertedSteps.get(1);
        assertThat(errorStep.action()).isEqualTo("ERROR");
        assertThat(errorStep.toolName()).isEqualTo("kb_search");
        assertThat(errorStep.errorMessage()).isEqualTo("超过最大步数仍在请求工具调用");
        verify(runRepo).finish(eq(RUN_ID), eq(AgentRunState.MAX_STEPS), isNull(), isNull(),
                eq("已达到最大步数（1），未能生成最终答案"), eq(2), eq(30), isNull());
        assertThat(capturedAudit().detail()).containsEntry("state", "MAX_STEPS");
    }

    @Test
    void forcedFinalCanStillProduceFinalAnswer() {
        String toolCall = "{\"action\":\"tool_call\",\"tool\":\"kb_search\",\"arguments\":{}}";
        String finalJson = "{\"action\":\"final\",\"answer\":\"基于已有观察的答复。AI 生成，需评估员复核。\"}";
        when(gateway.agentChat(any())).thenReturn(ok(toolCall, 10, 5), ok(finalJson, 10, 5));

        loop(1, List.of(fakeTool("kb_search"))).execute(RUN_ID);

        verify(runRepo).finish(eq(RUN_ID), eq(AgentRunState.SUCCEEDED), eq("基于已有观察的答复。AI 生成，需评估员复核。"),
                isNull(), isNull(), eq(2), eq(30), eq(ANSWER_MESSAGE_ID));
        assertThat(insertedSteps).extracting(NewStep::action).containsExactly("TOOL_CALL", "FINAL");
    }

    // ================================================================== 取消 / 跳过 / 兜底

    @Test
    void cancelRequestedBeforeModelCallEndsCancelled() {
        when(runRepo.isCancelRequested(RUN_ID)).thenReturn(true);

        loop(6, List.of(fakeTool("kb_search"))).execute(RUN_ID);

        verify(gateway, never()).agentChat(any());
        assertThat(insertedSteps).isEmpty();
        verify(runRepo).finish(eq(RUN_ID), eq(AgentRunState.CANCELLED), isNull(), isNull(), eq("用户已取消"),
                eq(0), eq(0), isNull());
        assertThat(capturedAudit().detail()).containsEntry("state", "CANCELLED");
    }

    @Test
    void nonPendingRunIsSkipped() {
        OffsetDateTime now = OffsetDateTime.now();
        RunRow running = new RunRow(RUN_ID, SESSION_ID, AgentRunState.RUNNING, INPUT_MESSAGE_ID, null, null,
                null, null, null, null, 0, 0, false, now, null, ACTOR_ID, now);
        when(runRepo.findById(RUN_ID)).thenReturn(Optional.of(running));

        loop(6, List.of(fakeTool("kb_search"))).execute(RUN_ID);

        verify(runRepo, never()).markRunning(anyLong(), any(), any());
        verify(gateway, never()).agentChat(any());
        verify(runRepo, never()).finish(anyLong(), any(), any(), any(), any(), anyInt(), anyInt(), any());
    }

    @Test
    void runNotClaimedByMarkRunningIsSkipped() {
        when(runRepo.markRunning(eq(RUN_ID), anyString(), anyString())).thenReturn(false);

        loop(6, List.of(fakeTool("kb_search"))).execute(RUN_ID);

        verify(gateway, never()).agentChat(any());
        verify(runRepo, never()).finish(anyLong(), any(), any(), any(), any(), anyInt(), anyInt(), any());
    }

    @Test
    void unexpectedExceptionFromGatewayFailsWithAgent5000() {
        when(gateway.agentChat(any())).thenThrow(new IllegalStateException("网络层异常"));

        loop(6, List.of(fakeTool("kb_search"))).execute(RUN_ID);

        assertThat(insertedSteps).hasSize(1);
        NewStep errorStep = insertedSteps.get(0);
        assertThat(errorStep.action()).isEqualTo("ERROR");
        assertThat(errorStep.errorMessage()).startsWith("执行异常：").contains("网络层异常");
        verify(runRepo).finish(eq(RUN_ID), eq(AgentRunState.FAILED), isNull(), eq("SAE-AGENT-5000"),
                eq("执行异常：网络层异常"), eq(1), eq(0), isNull());
        assertThat(capturedAudit().detail()).containsEntry("state", "FAILED").containsEntry("errorCode", "SAE-AGENT-5000");
    }
}
