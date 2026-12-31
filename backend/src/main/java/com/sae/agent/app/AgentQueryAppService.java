package com.sae.agent.app;

import com.sae.agent.api.dto.CancelResultDto;
import com.sae.agent.api.dto.CreateSessionRequest;
import com.sae.agent.api.dto.MessageDto;
import com.sae.agent.api.dto.RunBriefDto;
import com.sae.agent.api.dto.RunDetailDto;
import com.sae.agent.api.dto.SessionDetailDto;
import com.sae.agent.api.dto.SessionDto;
import com.sae.agent.api.dto.StepDto;
import com.sae.agent.domain.AgentRunState;
import com.sae.agent.domain.AgentStateMachine;
import com.sae.agent.infra.AgentMessageRepository;
import com.sae.agent.infra.AgentRunRepository;
import com.sae.agent.infra.AgentSessionRepository;
import com.sae.agent.infra.AgentStepRepository;
import com.sae.auth.api.CurrentUser;
import com.sae.auth.api.CurrentUserProvider;
import com.sae.common.api.PageQuery;
import com.sae.common.api.PageResponse;
import com.sae.common.domain.ApiException;
import com.sae.common.domain.ErrorCode;
import com.sae.common.domain.FieldErrorItem;
import com.sae.project.api.ProfileReadPort;
import java.util.ArrayList;
import java.util.List;
import org.springframework.stereotype.Service;
import tools.jackson.databind.ObjectMapper;

/**
 * Agent 查询与取消用例：工具目录、会话新建/列表/详情、运行详情（含 ReAct 步骤）、取消。
 *
 * <p>权限：全部需登录（由 Security 层保证）；非 ADMIN 仅可访问本人会话/运行，越权与不存在统一 404 SAE-AGENT-2001。
 * 时间统一 +08:00（仓储层已转换）；ID 一律字符串。</p>
 */
@Service
public class AgentQueryAppService {

    private static final String DEFAULT_TITLE = "新会话";
    private static final int TITLE_MAX = 200;
    private static final int SESSION_RUNS_LIMIT = 10;

    private final CurrentUserProvider currentUserProvider;
    private final AgentSessionRepository sessionRepo;
    private final AgentMessageRepository messageRepo;
    private final AgentRunRepository runRepo;
    private final AgentStepRepository stepRepo;
    private final ProfileReadPort profileReadPort;
    private final ObjectMapper objectMapper;

    public AgentQueryAppService(CurrentUserProvider currentUserProvider, AgentSessionRepository sessionRepo,
                                AgentMessageRepository messageRepo, AgentRunRepository runRepo,
                                AgentStepRepository stepRepo, ProfileReadPort profileReadPort,
                                ObjectMapper objectMapper) {
        this.currentUserProvider = currentUserProvider;
        this.sessionRepo = sessionRepo;
        this.messageRepo = messageRepo;
        this.runRepo = runRepo;
        this.stepRepo = stepRepo;
        this.profileReadPort = profileReadPort;
        this.objectMapper = objectMapper;
    }

    // ================================================================== 会话

    /** POST /api/agent/sessions：新建会话（title 缺省「新会话」；projectId 不存在 → 404 AGENT_2001）。 */
    public SessionDto createSession(CreateSessionRequest request) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        long actorId = Long.parseLong(actor.userId());
        CreateSessionRequest req = request == null ? new CreateSessionRequest(null, null) : request;

        List<FieldErrorItem> errors = new ArrayList<>();
        String title = req.title() == null ? "" : req.title().trim();
        if (title.isEmpty()) {
            title = DEFAULT_TITLE;
        } else if (title.length() > TITLE_MAX) {
            errors.add(new FieldErrorItem("title", null, "会话标题不能超过 200 个字符"));
        }
        Long projectId = null;
        if (req.projectId() != null && !req.projectId().isBlank()) {
            projectId = parseId(req.projectId());
            if (projectId == null) {
                errors.add(new FieldErrorItem("projectId", req.projectId(), "projectId 必须为数字字符串"));
            }
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.AGENT_1001, "新建会话入参校验失败", errors);
        }
        if (projectId != null && profileReadPort.findByProjectId(projectId).isEmpty()) {
            throw new ApiException(ErrorCode.AGENT_2001, "项目不存在或无权访问：" + projectId);
        }
        long sessionId = sessionRepo.insert(title, projectId, actorId);
        AgentSessionRepository.SessionRow row = sessionRepo.findById(sessionId)
                .orElseThrow(() -> new IllegalStateException("新建 Agent 会话后读取失败：sessionId=" + sessionId));
        return toSessionDto(row);
    }

    /** GET /api/agent/sessions?page&pageSize&mine：非 ADMIN 强制 mine；ADMIN 缺省看全部。 */
    public PageResponse<SessionDto> listSessions(Integer page, Integer pageSize, Boolean mine) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        long actorId = Long.parseLong(actor.userId());
        PageQuery query = parsePage(page, pageSize);
        boolean onlyMine = !isAdmin(actor) || Boolean.TRUE.equals(mine);
        Long ownerId = onlyMine ? actorId : null;

        long total = sessionRepo.countByOwner(ownerId);
        List<AgentSessionRepository.SessionRow> rows = total == 0
                ? List.of()
                : sessionRepo.listByOwner(ownerId, query.pageSize(), query.offset());
        List<SessionDto> items = new ArrayList<>(rows.size());
        for (AgentSessionRepository.SessionRow row : rows) {
            items.add(toSessionDto(row));
        }
        return PageResponse.of(items, query, total);
    }

    /** GET /api/agent/sessions/{id}：{session, messages, runs(最近 10 条)}。 */
    public SessionDetailDto getSessionDetail(String sessionIdRaw) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        long sessionId = requireId(sessionIdRaw, "sessionId");
        AgentSessionRepository.SessionRow session = sessionRepo.findById(sessionId)
                .orElseThrow(() -> new ApiException(ErrorCode.AGENT_2001, "会话不存在或无权访问"));
        if (!canAccess(actor, session.createdBy())) {
            throw new ApiException(ErrorCode.AGENT_2001, "会话不存在或无权访问");
        }

        List<MessageDto> messages = new ArrayList<>();
        for (AgentMessageRepository.MessageRow row : messageRepo.listBySession(sessionId)) {
            messages.add(new MessageDto(String.valueOf(row.id()), row.role(), row.content(),
                    row.runId() == null ? null : String.valueOf(row.runId()), row.createdAt()));
        }
        List<RunBriefDto> runs = new ArrayList<>();
        for (AgentRunRepository.RunRow run : runRepo.listBySession(sessionId, SESSION_RUNS_LIMIT)) {
            runs.add(toRunBrief(run));
        }
        return new SessionDetailDto(toSessionDto(session), messages, runs);
    }

    // ================================================================== 运行

    /** GET /api/agent/runs/{runId}：运行详情 + 步骤（seq 升序）。 */
    public RunDetailDto getRunDetail(String runIdRaw) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        long runId = requireId(runIdRaw, "runId");
        AgentRunRepository.RunRow run = runRepo.findById(runId)
                .orElseThrow(() -> new ApiException(ErrorCode.AGENT_2001, "运行不存在或无权访问"));
        AgentSessionRepository.SessionRow session = sessionRepo.findById(run.sessionId()).orElse(null);
        if (session == null || (!canAccess(actor, session.createdBy()) && !canAccess(actor, run.createdBy()))) {
            throw new ApiException(ErrorCode.AGENT_2001, "运行不存在或无权访问");
        }

        String input = null;
        if (run.inputMessageId() != null) {
            input = messageRepo.findById(run.inputMessageId()).map(AgentMessageRepository.MessageRow::content)
                    .orElse(null);
        }
        List<AgentStepRepository.StepRow> stepRows = stepRepo.listByRun(runId);
        List<StepDto> steps = new ArrayList<>(stepRows.size());
        for (AgentStepRepository.StepRow step : stepRows) {
            steps.add(new StepDto(
                    step.seq(),
                    step.thought(),
                    step.action(),
                    step.toolName(),
                    parseJsonValue(step.toolArgumentsJson()),
                    step.toolSuccess(),
                    parseJsonValue(step.toolResultJson()),
                    step.observationSummary(),
                    step.durationMs(),
                    step.errorMessage(),
                    step.createdAt()));
        }
        int stepCount = Math.max(run.stepCount(), steps.size());
        return new RunDetailDto(
                String.valueOf(run.id()),
                String.valueOf(run.sessionId()),
                run.state().name(),
                input,
                run.finalAnswer(),
                run.errorCode(),
                run.errorMessage(),
                run.modelId(),
                run.promptVersion(),
                stepCount,
                run.totalTokens(),
                run.cancelRequested(),
                steps,
                run.createdAt(),
                run.startedAt(),
                run.finishedAt());
    }

    /**
     * POST /api/agent/runs/{runId}/cancel：PENDING/RUNNING → cancel_requested=true（幂等 200）；
     * 终态 → 409 SAE-AGENT-2002。实际取消在执行循环的下一次模型调用前生效。
     */
    public CancelResultDto cancelRun(String runIdRaw) {
        CurrentUser actor = currentUserProvider.requireCurrent();
        long runId = requireId(runIdRaw, "runId");
        AgentRunRepository.RunRow run = runRepo.findById(runId)
                .orElseThrow(() -> new ApiException(ErrorCode.AGENT_2001, "运行不存在或无权访问"));
        AgentSessionRepository.SessionRow session = sessionRepo.findById(run.sessionId()).orElse(null);
        if (session == null || (!canAccess(actor, session.createdBy()) && !canAccess(actor, run.createdBy()))) {
            throw new ApiException(ErrorCode.AGENT_2001, "运行不存在或无权访问");
        }
        if (run.state().isTerminal() || !AgentStateMachine.canCancel(run.state())) {
            throw new ApiException(ErrorCode.AGENT_2002, "运行已结束，无法取消（当前状态：" + run.state().name() + "）");
        }
        if (run.cancelRequested()) {
            // 幂等：已请求过取消，直接返回当前状态
            return new CancelResultDto(String.valueOf(runId), run.state().name(), true);
        }
        int updated = runRepo.requestCancel(runId);
        if (updated == 0) {
            // 并发：读取与更新之间运行已进入终态（或已请求取消）→ 以最新状态为准
            AgentRunRepository.RunRow latest = runRepo.findById(runId)
                    .orElseThrow(() -> new ApiException(ErrorCode.AGENT_2001, "运行不存在或无权访问"));
            if (latest.state().isTerminal()) {
                throw new ApiException(ErrorCode.AGENT_2002, "运行已结束，无法取消（当前状态：" + latest.state().name() + "）");
            }
            return new CancelResultDto(String.valueOf(runId), latest.state().name(), true);
        }
        return new CancelResultDto(String.valueOf(runId), run.state().name(), true);
    }

    // ================================================================== 转换与校验

    private SessionDto toSessionDto(AgentSessionRepository.SessionRow row) {
        return new SessionDto(
                String.valueOf(row.id()),
                row.title(),
                row.projectId() == null ? null : String.valueOf(row.projectId()),
                row.modelId(),
                row.messageCount(),
                String.valueOf(row.createdBy()),
                row.createdAt(),
                row.updatedAt());
    }

    private RunBriefDto toRunBrief(AgentRunRepository.RunRow run) {
        return new RunBriefDto(
                String.valueOf(run.id()),
                run.state().name(),
                run.stepCount(),
                run.errorCode(),
                run.errorMessage(),
                run.createdAt(),
                run.finishedAt());
    }

    /** JSON 文本 → JSON 值（对象/数组/标量）；null 或非法 JSON 返回 null。 */
    private Object parseJsonValue(String json) {
        if (json == null || json.isBlank()) {
            return null;
        }
        try {
            return objectMapper.readTree(json);
        } catch (RuntimeException ex) {
            return null;
        }
    }

    private static boolean canAccess(CurrentUser actor, long ownerId) {
        return isAdmin(actor) || Long.parseLong(actor.userId()) == ownerId;
    }

    private static boolean isAdmin(CurrentUser actor) {
        return actor.roles() != null && actor.roles().contains("ADMIN");
    }

    private static long requireId(String raw, String field) {
        Long id = parseId(raw);
        if (id == null) {
            throw new ApiException(ErrorCode.AGENT_1001, "Agent 入参不合法：" + field + " 必须为数字字符串",
                    List.of(new FieldErrorItem(field, raw, "必须为数字字符串")));
        }
        return id;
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

    /** 分页参数校验（与项目约定一致：page ≥ 1；pageSize 1–50；失败 400 SAE-AGENT-1001 + fieldErrors）。 */
    private static PageQuery parsePage(Integer page, Integer pageSize) {
        int p = page == null ? 1 : page;
        int size = pageSize == null ? PageQuery.DEFAULT_PAGE_SIZE : pageSize;
        List<FieldErrorItem> errors = new ArrayList<>();
        if (p < 1) {
            errors.add(new FieldErrorItem("page", p, "page 必须大于等于 1"));
        }
        if (size < 1 || size > PageQuery.MAX_PAGE_SIZE) {
            errors.add(new FieldErrorItem("pageSize", size, "pageSize 取值范围为 1–" + PageQuery.MAX_PAGE_SIZE));
        }
        if (!errors.isEmpty()) {
            throw new ApiException(ErrorCode.AGENT_1001, "Agent 分页参数不合法", errors);
        }
        return new PageQuery(p, size);
    }
}
