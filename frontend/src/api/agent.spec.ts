import { AxiosError, AxiosHeaders, type AxiosResponse, type InternalAxiosRequestConfig } from 'axios';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { ApiError, http } from './http';
import * as agent from './agent';
import type { AgentSessionDetailResponse, RunDetailDto, SessionDto, ToolDefinition } from '@/types/agent';

interface Captured {
  url?: string;
  method?: string;
  params?: Record<string, unknown>;
  data?: unknown;
  headers: AxiosHeaders;
}

const captured: Captured[] = [];
let responder: (config: InternalAxiosRequestConfig) => AxiosResponse = (config) => ok(config, {});
const originalAdapter = http.defaults.adapter;

function ok<T>(config: InternalAxiosRequestConfig, data: T, status = 200): AxiosResponse<T> {
  return { data, status, statusText: 'OK', headers: new AxiosHeaders(), config };
}

function problem(config: InternalAxiosRequestConfig, status: number, body: Record<string, unknown>): AxiosResponse {
  return {
    data: body,
    status,
    statusText: 'ERROR',
    headers: new AxiosHeaders({ 'content-type': 'application/problem+json' }),
    config,
  };
}

function last(): Captured {
  return captured[captured.length - 1];
}

function jsonBody(target: Captured = last()): Record<string, unknown> {
  return typeof target.data === 'string' ? (JSON.parse(target.data) as Record<string, unknown>) : {};
}

const toolList: { items: ToolDefinition[] } = {
  items: [
    {
      name: 'kb_search',
      description: '检索已发布标准条款',
      parameters: [
        { name: 'query', type: 'STRING', required: true, description: '检索关键词', enumValues: null },
        { name: 'topK', type: 'INTEGER', required: false, description: '返回条数', enumValues: null },
      ],
    },
  ],
};

const sessionDto: SessionDto = {
  sessionId: '21',
  title: '机舱灭火器压力表超压该怎么办？',
  projectId: '3',
  modelId: 'qwen-flash-2025-07-28',
  messageCount: 2,
  createdBy: '1',
  createdAt: '2026-12-31T09:00:00+08:00',
  updatedAt: '2026-12-31T09:00:05+08:00',
};

const runDetail: RunDetailDto = {
  runId: '99',
  sessionId: '21',
  state: 'SUCCEEDED',
  input: '机舱灭火器压力表超压该怎么办？',
  answer: '根据已发布标准检索结果，最相关的条款是 SYN-LXFD-04-001，以上为 AI 草稿，需人工复核。',
  errorCode: null,
  errorMessage: null,
  modelId: 'qwen-flash-2025-07-28',
  promptVersion: 'agent-react@v1',
  stepCount: 2,
  totalTokens: 320,
  cancelRequested: false,
  steps: [
    {
      seq: 1,
      thought: '先检索相关条款',
      action: 'TOOL_CALL',
      toolName: 'kb_search',
      toolArguments: { query: '灭火器压力表超压', topK: 3 },
      toolResult: { aiStatus: 'GENERATED_DRAFT', items: [] },
      toolSuccess: true,
      observationSummary: '检索到 1 条候选条款',
      durationMs: 120,
      errorMessage: null,
      createdAt: '2026-12-31T09:00:01+08:00',
    },
    {
      seq: 2,
      thought: '已获得观察，整理答复',
      action: 'FINAL',
      toolName: null,
      toolArguments: null,
      toolResult: null,
      toolSuccess: null,
      observationSummary: '根据已发布标准检索结果……',
      durationMs: 0,
      errorMessage: null,
      createdAt: '2026-12-31T09:00:05+08:00',
    },
  ],
  createdAt: '2026-12-31T09:00:00+08:00',
  startedAt: '2026-12-31T09:00:00+08:00',
  finishedAt: '2026-12-31T09:00:05+08:00',
};

const sessionDetail: AgentSessionDetailResponse = {
  session: sessionDto,
  messages: [
    { messageId: '101', role: 'USER', content: '机舱灭火器压力表超压该怎么办？', runId: null, createdAt: '2026-12-31T09:00:00+08:00' },
    { messageId: '102', role: 'ASSISTANT', content: runDetail.answer ?? '', runId: '99', createdAt: '2026-12-31T09:00:05+08:00' },
  ],
  runs: [{ runId: '99', state: 'SUCCEEDED', stepCount: 2, totalTokens: 320 }],
};

beforeEach(() => {
  captured.length = 0;
  responder = (config) => ok(config, {});
  document.cookie = 'XSRF-TOKEN=test-csrf; path=/';
  http.defaults.adapter = async (config) => {
    captured.push({
      url: config.url,
      method: config.method,
      params: config.params as Record<string, unknown> | undefined,
      data: config.data,
      headers: config.headers,
    });
    const response = responder(config);
    if (response.status >= 400) {
      throw new AxiosError(
        `Request failed with status code ${response.status}`,
        'ERR_BAD_REQUEST',
        config,
        null,
        response,
      );
    }
    return response;
  };
});

afterEach(() => {
  http.defaults.adapter = originalAdapter;
});

describe('api/agent 工具与会话', () => {
  it('listAgentTools：GET /api/agent/tools', async () => {
    responder = (config) => ok(config, toolList);
    const result = await agent.listAgentTools();
    expect(last().method).toBe('get');
    expect(last().url).toBe('/api/agent/tools');
    expect(result.items).toHaveLength(1);
    expect(result.items[0].name).toBe('kb_search');
    expect(result.items[0].parameters[0]).toMatchObject({ name: 'query', required: true });
  });

  it('createAgentSession：POST /api/agent/sessions，缺省传空对象', async () => {
    responder = (config) => ok(config, sessionDto, 201);
    const created = await agent.createAgentSession();
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/agent/sessions');
    expect(jsonBody()).toEqual({});
    expect(created.sessionId).toBe('21');

    await agent.createAgentSession({ title: '新会话', projectId: '3' });
    expect(jsonBody()).toEqual({ title: '新会话', projectId: '3' });
  });

  it('listAgentSessions：GET /api/agent/sessions，空条件不下传', async () => {
    responder = (config) => ok(config, { items: [sessionDto], page: 1, pageSize: 50, total: 1, totalPages: 1 });
    const result = await agent.listAgentSessions({ page: 1, pageSize: 50 });
    expect(last().method).toBe('get');
    expect(last().url).toBe('/api/agent/sessions');
    expect(last().params).toEqual({ page: 1, pageSize: 50 });
    expect(result.items[0].title).toContain('灭火器');

    await agent.listAgentSessions({ mine: true });
    expect(last().params).toEqual({ mine: true });

    await agent.listAgentSessions();
    expect(last().params).toEqual({});
  });

  it('getAgentSession：GET /api/agent/sessions/{id}', async () => {
    responder = (config) => ok(config, sessionDetail);
    const detail = await agent.getAgentSession('21');
    expect(last().method).toBe('get');
    expect(last().url).toBe('/api/agent/sessions/21');
    expect(detail.messages).toHaveLength(2);
    expect(detail.runs).toHaveLength(1);
  });
});

describe('api/agent 对话与运行', () => {
  it('agentChat：POST /api/agent/chat 202，仅传有值字段', async () => {
    responder = (config) => ok(config, { sessionId: '21', runId: '99', state: 'PENDING' }, 202);
    const accepted = await agent.agentChat({ message: '机舱灭火器压力表超压该怎么办？' });
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/agent/chat');
    expect(jsonBody()).toEqual({ message: '机舱灭火器压力表超压该怎么办？' });
    expect(accepted).toEqual({ sessionId: '21', runId: '99', state: 'PENDING' });

    await agent.agentChat({ sessionId: '21', message: '继续追问', projectId: '3' });
    expect(jsonBody()).toEqual({ sessionId: '21', message: '继续追问', projectId: '3' });
  });

  it('agentChat：空 sessionId/projectId 不进入请求体', async () => {
    responder = (config) => ok(config, { sessionId: '21', runId: '99', state: 'PENDING' }, 202);
    await agent.agentChat({ sessionId: '', message: '跨项目问题', projectId: '' });
    expect(jsonBody()).toEqual({ message: '跨项目问题' });
  });

  it('getAgentRun：GET /api/agent/runs/{runId}', async () => {
    responder = (config) => ok(config, runDetail);
    const run = await agent.getAgentRun('99');
    expect(last().method).toBe('get');
    expect(last().url).toBe('/api/agent/runs/99');
    expect(run.state).toBe('SUCCEEDED');
    expect(run.steps[0]).toMatchObject({ seq: 1, action: 'TOOL_CALL', toolName: 'kb_search', toolSuccess: true });
  });

  it('cancelAgentRun：POST /api/agent/runs/{runId}/cancel', async () => {
    responder = (config) => ok(config, { runId: '99', state: 'RUNNING', cancelRequested: true });
    const resp = await agent.cancelAgentRun('99');
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/agent/runs/99/cancel');
    expect(jsonBody()).toEqual({});
    expect(resp.cancelRequested).toBe(true);
  });
});

describe('api/agent 错误转换', () => {
  it('404 SAE-AGENT-2001 保留 detail（会话不存在/越权）', async () => {
    responder = (config) =>
      problem(config, 404, {
        title: '资源不存在',
        status: 404,
        detail: '会话不存在或无权访问',
        code: 'SAE-AGENT-2001',
      });
    const err = await agent.getAgentSession('404').catch((e: unknown) => e);
    expect(err).toBeInstanceOf(ApiError);
    expect((err as ApiError).status).toBe(404);
    expect((err as ApiError).code).toBe('SAE-AGENT-2001');
    expect((err as ApiError).detail).toBe('会话不存在或无权访问');
  });

  it('503 SAE-AGENT-4001 队列已满透传 detail', async () => {
    responder = (config) =>
      problem(config, 503, {
        title: '服务繁忙',
        status: 503,
        detail: '执行队列已满，请稍后重试',
        code: 'SAE-AGENT-4001',
      });
    const err = await agent.agentChat({ message: '现在台账扣分合计是多少？' }).catch((e: unknown) => e);
    expect(err).toBeInstanceOf(ApiError);
    expect((err as ApiError).status).toBe(503);
    expect((err as ApiError).code).toBe('SAE-AGENT-4001');
    expect((err as ApiError).detail).toBe('执行队列已满，请稍后重试');
  });

  it('409 SAE-AGENT-2002（终态不可取消）', async () => {
    responder = (config) =>
      problem(config, 409, {
        title: '状态冲突',
        status: 409,
        detail: '运行已结束，无法取消',
        code: 'SAE-AGENT-2002',
      });
    const err = await agent.cancelAgentRun('99').catch((e: unknown) => e);
    expect(err).toBeInstanceOf(ApiError);
    expect((err as ApiError).status).toBe(409);
    expect((err as ApiError).code).toBe('SAE-AGENT-2002');
  });
});
