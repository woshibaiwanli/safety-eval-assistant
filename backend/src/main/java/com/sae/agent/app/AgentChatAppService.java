package com.sae.agent.app;

import com.sae.agent.api.dto.ChatAcceptedDto;
import com.sae.agent.api.dto.ChatRequest;
import com.sae.agent.domain.AgentRunState;
import com.sae.agent.infra.AgentMessageRepository;
import com.sae.agent.infra.AgentProperties;
import com.sae.agent.infra.AgentRunRepository;
import com.sae.agent.infra.AgentSessionRepository;
import com.sae.auth.api.CurrentUser;
import com.sae.auth.api.CurrentUserProvider;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;
import com.sae.project.api.ProfileReadPort;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.RejectedExecutionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Service;

/**
 * Agent 对话入口（POST /api/agent/chat）：校验 → 会话/消息/运行落库 → 捕获 SecurityContext 提交执行器 → 202。
 *
 * <p>队列已满（执行器 reject）：把运行标为 FAILED（SAE-AGENT-4001, "执行队列已满"），并返回 503 SAE-AGENT-4001。
 * 本方法不加 @Transactional：必须先提交（自动提交）再投递线程池，避免 worker 读不到尚未提交的运行/消息。</p>
 */
@Service
public class AgentChatAppService {

    private static final Logger log = LoggerFactory.getLogger(AgentChatAppService.class);

    static final String QUEUE_FULL_CODE = "SAE-AGENT-4001";
    private static final int TITLE_MAX = 30;
    private static final String DEFAULT_TITLE = "新会话";

    private final CurrentUserProvider currentUserProvider;
    private final AgentSessionRepository sessionRepo;
    private final AgentMessageRepository messageRepo;
    private final AgentRunRepository runRepo;
    private final AgentRunExecutor runExecutor;
    private final AgentProperties properties;
    private final ProfileReadPort profileReadPort;

    public AgentChatAppService(CurrentUserProvider currentUserProvider, AgentSessionRepository sessionRepo,
                               AgentMessageRepository messageRepo, AgentRunRepository runRepo,
                               AgentRunExecutor runExecutor, AgentProperties properties,
                               ProfileReadPort profileReadPort) {
        this.currentUserProvider = currentUserProvider;
        this.sessionRepo = sessionRepo;
        this.messageRepo = messageRepo;
        this.runRepo = runRepo;
        this.runExecutor = runExecutor;
        this.properties = properties;
        this.profileReadPort = profileReadPort;
    }

    /** 发起一次对话（立即返回 202 所需的 sessionId / runId / state=PENDING）。 */
    public ChatAcceptedDto chat(ChatRequest request) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        long actorId = Long.parseLong(actor.userId());
        boolean admin = isAdmin(actor);

        if (request == null) {
            throw new ApiException(ErrorCode.AGENT_1001, "Agent 对话入参校验失败",
                    List.of(FieldErrorItem.of("body", "请求体不能为空")));
        }
        List<FieldErrorItem> errors = new ArrayList<>();
        String message = request.message() == null ? "" : request.message().trim();
        if (message.isEmpty()) {
            errors.add(new FieldErrorItem("message", request.message(), "问题内容不能为空"));
        } else if (message.length() > properties.maxInputLength()) {
            errors.add(new FieldErrorItem("message", null,
                    "问题内容不能超过 " + properties.maxInputLength() + " 个字符"));
        }
        Long sessionId = null;
        if (request.sessionId() != null && !request.sessionId().isBlank()) {
            sessionId = parseId(request.sessionId());
            if (sessionId == null) {
                errors.add(new FieldErrorItem("sessionId", request.sessionId(), "sessionId 必须为数字字符串"));
            }
        }
        Long projectId = null;
        if (request.projectId() != null && !request.projectId().isBlank()) {
            projectId = parseId(request.projectId());
            if (projectId == null) {
                errors.add(new FieldErrorItem("projectId", request.projectId(), "projectId 必须为数字字符串"));
            }
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.AGENT_1001, "Agent 对话入参校验失败", errors);
        }
        if (projectId != null && profileReadPort.findByProjectId(projectId).isEmpty()) {
            throw new ApiException(ErrorCode.AGENT_2001, "项目不存在或无权访问：" + projectId);
        }

        AgentSessionRepository.SessionRow session;
        if (sessionId != null) {
            session = sessionRepo.findById(sessionId)
                    .orElseThrow(() -> new ApiException(ErrorCode.AGENT_2001, "会话不存在或无权访问"));
            if (!admin && session.createdBy() != actorId) {
                throw new ApiException(ErrorCode.AGENT_2001, "会话不存在或无权访问");
            }
            if (projectId != null && !projectId.equals(session.projectId())) {
                // 本会话后续消息沿用新的项目上下文（提示词会把当前项目 ID 交给模型）
                sessionRepo.updateProjectId(session.id(), projectId);
            }
        } else {
            String title = buildTitle(message);
            long newSessionId = sessionRepo.insert(title, projectId, actorId);
            session = sessionRepo.findById(newSessionId)
                    .orElseThrow(() -> new IllegalStateException("新建 Agent 会话后读取失败：sessionId=" + newSessionId));
        }

        // 写入用户消息（run_id 为空：USER 消息不指向产出它的运行）→ 创建 PENDING 运行
        long userMessageId = messageRepo.insert(session.id(), "USER", message, null);
        long runId = runRepo.insert(session.id(), userMessageId, actorId);

        try {
            runExecutor.submit(runId, SecurityContextHolder.getContext());
        } catch (RejectedExecutionException ex) {
            log.warn("Agent 执行队列已满，运行标记为失败 runId={} sessionId={}", runId, session.id());
            try {
                runRepo.finish(runId, AgentRunState.FAILED, null, QUEUE_FULL_CODE, "执行队列已满", 0, 0, null);
            } catch (RuntimeException markEx) {
                log.warn("队列已满时标记运行失败也失败 runId={}：{}", runId, markEx.getMessage());
            }
            throw new ApiException(ErrorCode.AGENT_4001, "Agent 执行队列已满，请稍后重试");
        }
        log.info("Agent 运行已入队 runId={} sessionId={} actorId={}", runId, session.id(), actorId);
        return new ChatAcceptedDto(String.valueOf(session.id()), String.valueOf(runId), AgentRunState.PENDING.name());
    }

    /** 会话标题：问题前 30 字，去掉换行；空白回落为「新会话」。 */
    static String buildTitle(String message) {
        if (message == null) {
            return DEFAULT_TITLE;
        }
        String flat = message.replaceAll("[\\r\\n]+", " ").replaceAll("\\s+", " ").trim();
        if (flat.isEmpty()) {
            return DEFAULT_TITLE;
        }
        return flat.length() <= TITLE_MAX ? flat : flat.substring(0, TITLE_MAX);
    }

    private static boolean isAdmin(CurrentUser user) {
        return user.roles() != null && user.roles().contains("ADMIN");
    }

    private static Long parseId(String raw) {
        if (raw == null) {
            return null;
        }
        String text = raw.trim();
        if (!text.matches("\\d{1,18}")) {
            return null;
        }
        long value = Long.parseLong(text);
        return value <= 0 ? null : value;
    }
}
