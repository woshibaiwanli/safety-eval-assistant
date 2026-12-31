import { request } from './http';
import type { PageResult } from '@/types';
import type {
  AgentSessionCreatePayload,
  AgentSessionDetailResponse,
  AgentSessionListQuery,
  AgentToolListResponse,
  CancelRunResponse,
  ChatAcceptedResponse,
  ChatRequest,
  RunDetailDto,
  SessionDto,
} from '@/types/agent';

/**
 * M8 智能助手（Agent）接口。
 * 全部接口需登录；非 ADMIN 仅能访问本人会话/运行，越权或不存在统一 404 SAE-AGENT-2001。
 */

function sessionUrl(id: string): string {
  return `/api/agent/sessions/${encodeURIComponent(id)}`;
}

function runUrl(runId: string): string {
  return `/api/agent/runs/${encodeURIComponent(runId)}`;
}

/** 可用工具清单：GET /api/agent/tools（按 name 排序） */
export function listAgentTools(): Promise<AgentToolListResponse> {
  return request<AgentToolListResponse>({ url: '/api/agent/tools', method: 'GET' });
}

/**
 * 新建会话：POST /api/agent/sessions {title?, projectId?} → 201 SessionDto。
 * title 缺省 "新会话"；projectId 不存在 → 404 SAE-AGENT-2001。
 */
export function createAgentSession(payload: AgentSessionCreatePayload = {}): Promise<SessionDto> {
  return request<SessionDto>({ url: '/api/agent/sessions', method: 'POST', data: payload });
}

/**
 * 会话列表：GET /api/agent/sessions?page&pageSize&mine → PageResponse<SessionDto>（updated_at desc）。
 * 非 ADMIN 强制 mine；空条件不下传。
 */
export function listAgentSessions(query: AgentSessionListQuery = {}): Promise<PageResult<SessionDto>> {
  const params: Record<string, string | number | boolean> = {};
  if (query.page !== undefined) {
    params.page = query.page;
  }
  if (query.pageSize !== undefined) {
    params.pageSize = query.pageSize;
  }
  if (query.mine !== undefined) {
    params.mine = query.mine;
  }
  return request<PageResult<SessionDto>>({ url: '/api/agent/sessions', method: 'GET', params });
}

/** 会话详情：GET /api/agent/sessions/{id} → {session, messages, runs(最近 10)} */
export function getAgentSession(id: string): Promise<AgentSessionDetailResponse> {
  return request<AgentSessionDetailResponse>({ url: sessionUrl(id), method: 'GET' });
}

/**
 * 发起对话：POST /api/agent/chat {sessionId?, message, projectId?} → 202 {sessionId, runId, state:"PENDING"}。
 * 无 sessionId 时后端新建会话（title=message 前 30 字）；队列已满 → 503 SAE-AGENT-4001。
 * 立即返回，后续用 getAgentRun(runId) 轮询运行状态。
 */
export function agentChat(payload: ChatRequest): Promise<ChatAcceptedResponse> {
  const data: ChatRequest = { message: payload.message };
  if (payload.sessionId) {
    data.sessionId = payload.sessionId;
  }
  if (payload.projectId) {
    data.projectId = payload.projectId;
  }
  return request<ChatAcceptedResponse>({ url: '/api/agent/chat', method: 'POST', data });
}

/** 运行详情（含 ReAct 步骤）：GET /api/agent/runs/{runId} */
export function getAgentRun(runId: string): Promise<RunDetailDto> {
  return request<RunDetailDto>({ url: runUrl(runId), method: 'GET' });
}

/**
 * 取消运行：POST /api/agent/runs/{runId}/cancel。
 * PENDING/RUNNING → 200 {runId, state, cancelRequested:true}（已请求过幂等 200）；终态 → 409 SAE-AGENT-2002。
 */
export function cancelAgentRun(runId: string): Promise<CancelRunResponse> {
  return request<CancelRunResponse>({ url: `${runUrl(runId)}/cancel`, method: 'POST', data: {} });
}
