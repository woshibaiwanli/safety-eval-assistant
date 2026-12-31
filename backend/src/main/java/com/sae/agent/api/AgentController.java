package com.sae.agent.api;

import com.sae.agent.api.dto.CancelResultDto;
import com.sae.agent.api.dto.ChatAcceptedDto;
import com.sae.agent.api.dto.ChatRequest;
import com.sae.agent.api.dto.CreateSessionRequest;
import com.sae.agent.api.dto.RunDetailDto;
import com.sae.agent.api.dto.SessionDetailDto;
import com.sae.agent.api.dto.SessionDto;
import com.sae.agent.api.dto.ToolListDto;
import com.sae.agent.app.AgentChatAppService;
import com.sae.agent.app.AgentQueryAppService;
import com.sae.agent.app.ToolRegistry;
import com.sae.common.api.PageResponse;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Agent 接口（m8-spec §4.6；全部登录即可访问，未登录 401 SAE-AUTH-3001；非 ADMIN 仅本人会话/运行，越权与不存在统一 404 SAE-AGENT-2001）：
 *
 * <ul>
 *   <li>GET  /api/agent/tools → 200 {items:[{name, description, parameters:[…]}]}（按 name 排序）；</li>
 *   <li>POST /api/agent/sessions → 201 SessionDto（title 缺省「新会话」；projectId 不存在 → 404 AGENT_2001）；</li>
 *   <li>GET  /api/agent/sessions?page&amp;pageSize&amp;mine → 200 PageResponse&lt;SessionDto&gt;（updated_at desc）；</li>
 *   <li>GET  /api/agent/sessions/{id} → 200 {session, messages, runs(最近 10)}；</li>
 *   <li>POST /api/agent/chat → 202 {sessionId, runId, state:"PENDING"}（队列已满 503 SAE-AGENT-4001）；</li>
 *   <li>GET  /api/agent/runs/{runId} → 200 RunDetailDto（含 ReAct 步骤）；</li>
 *   <li>POST /api/agent/runs/{runId}/cancel → 200 {runId, state, cancelRequested:true}（终态 409 SAE-AGENT-2002）。</li>
 * </ul>
 *
 * <p>入参校验在应用层完成（失败 400 SAE-AGENT-1001 + fieldErrors）；控制器不做业务判断。</p>
 */
@RestController
@RequestMapping("/api/agent")
public class AgentController {

    private final ToolRegistry toolRegistry;
    private final AgentChatAppService chatAppService;
    private final AgentQueryAppService queryAppService;

    public AgentController(ToolRegistry toolRegistry, AgentChatAppService chatAppService,
                           AgentQueryAppService queryAppService) {
        this.toolRegistry = toolRegistry;
        this.chatAppService = chatAppService;
        this.queryAppService = queryAppService;
    }

    /** 可用工具清单（登录即可；按 name 排序）。 */
    @GetMapping("/tools")
    public ToolListDto tools() {
        return new ToolListDto(toolRegistry.catalog());
    }

    /** 新建会话（登录即可）→ 201 SessionDto。 */
    @PostMapping("/sessions")
    public ResponseEntity<SessionDto> createSession(@RequestBody(required = false) CreateSessionRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED).body(queryAppService.createSession(request));
    }

    /** 会话列表（登录即可）：非 ADMIN 强制 mine；ADMIN 缺省看全部。 */
    @GetMapping("/sessions")
    public PageResponse<SessionDto> listSessions(@RequestParam(required = false) Integer page,
                                                 @RequestParam(required = false) Integer pageSize,
                                                 @RequestParam(required = false) Boolean mine) {
        return queryAppService.listSessions(page, pageSize, mine);
    }

    /** 会话详情（登录即可）：{session, messages, runs(最近 10 条)}。 */
    @GetMapping("/sessions/{id}")
    public SessionDetailDto getSession(@PathVariable("id") String sessionId) {
        return queryAppService.getSessionDetail(sessionId);
    }

    /** 发起对话（登录即可）→ 202 {sessionId, runId, state:"PENDING"}；异步执行，用 GET /runs/{runId} 轮询。 */
    @PostMapping("/chat")
    public ResponseEntity<ChatAcceptedDto> chat(@RequestBody(required = false) ChatRequest request) {
        return ResponseEntity.accepted().body(chatAppService.chat(request));
    }

    /** 运行详情（登录即可；含 ReAct 步骤）。 */
    @GetMapping("/runs/{runId}")
    public RunDetailDto getRun(@PathVariable String runId) {
        return queryAppService.getRunDetail(runId);
    }

    /** 取消运行（登录即可）：PENDING/RUNNING → 200；已请求幂等 200；终态 → 409 SAE-AGENT-2002。 */
    @PostMapping("/runs/{runId}/cancel")
    public CancelResultDto cancelRun(@PathVariable String runId) {
        return queryAppService.cancelRun(runId);
    }
}
