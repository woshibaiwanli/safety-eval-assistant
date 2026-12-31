import { AxiosError, AxiosHeaders, type AxiosResponse, type InternalAxiosRequestConfig } from 'axios';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { ApiError, http } from './http';
import * as system from './system';
import type { AiCallDetail, AiCallItem, AuditEventItem, UserItem } from '@/types/system';

interface Captured {
  url?: string;
  method?: string;
  params?: Record<string, unknown>;
  data?: unknown;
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

const userItem: UserItem = {
  id: '7',
  username: 'zhangsan',
  displayName: '张三',
  roles: ['ASSESSOR'],
  status: 'ACTIVE',
  mustChangePassword: true,
  createdAt: '2026-12-30T09:00:00+08:00',
  updatedAt: '2026-12-30T09:00:00+08:00',
};

const auditItem: AuditEventItem = {
  id: '501',
  eventCategory: 'BUSINESS',
  eventType: 'USER_CREATED',
  actorId: '1',
  actorUsername: 'admin',
  targetType: 'USER',
  targetId: '7',
  summary: '新建用户 zhangsan（ASSESSOR）',
  detail: { username: 'zhangsan', roles: ['ASSESSOR'] },
  traceId: 'trace-501',
  createdAt: '2026-12-30T09:00:00+08:00',
};

const aiCallItem: AiCallItem = {
  aiCallId: '9b1c2f7e-1a2b-4c3d-8e9f-0a1b2c3d4e5f',
  purpose: 'AGENT_CHAT',
  actorId: '1',
  modelName: 'qwen-flash-2025-07-28',
  promptKey: 'agent-react',
  promptVersion: 'agent-react@v1',
  status: 'SUCCEEDED',
  cacheHit: false,
  retryCount: 0,
  promptTokens: 1200,
  completionTokens: 300,
  totalTokens: 1500,
  durationMs: 1234,
  errorCode: null,
  refType: 'AGENT_RUN',
  refId: '99',
  createdAt: '2026-12-30T09:00:00+08:00',
};

const aiCallDetail: AiCallDetail = {
  ...aiCallItem,
  requestExcerpt: '{"messages":[]}',
  responseExcerpt: '{"content":"..."}',
  errorMessage: null,
  traceId: 'trace-ai-1',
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

describe('api/system 用户管理', () => {
  it('listUsers：GET /api/admin/users，参数为 page/pageSize/keyword/role/status', async () => {
    responder = (config) => ok(config, { items: [userItem], page: 1, pageSize: 10, total: 1, totalPages: 1 });
    const result = await system.listUsers({
      page: 1,
      pageSize: 10,
      keyword: '  张三  ',
      role: 'ASSESSOR',
      status: 'ACTIVE',
    });
    expect(last().method).toBe('get');
    expect(last().url).toBe('/api/admin/users');
    expect(last().params).toEqual({ page: 1, pageSize: 10, keyword: '张三', role: 'ASSESSOR', status: 'ACTIVE' });
    expect(result.items).toHaveLength(1);
    expect(result.items[0]).toMatchObject({ id: '7', username: 'zhangsan', roles: ['ASSESSOR'] });
  });

  it('listUsers：空字符串/纯空白/undefined 参数不下传', async () => {
    responder = (config) => ok(config, { items: [], page: 1, pageSize: 10, total: 0, totalPages: 0 });
    await system.listUsers({ page: 1, pageSize: 10, keyword: '   ', role: '', status: '' });
    expect(last().params).toEqual({ page: 1, pageSize: 10 });

    await system.listUsers();
    expect(last().params).toEqual({});
  });

  it('createUser：POST /api/admin/users，提交 roles 单元素数组与初始密码', async () => {
    responder = (config) => ok(config, userItem, 201);
    const created = await system.createUser({
      username: 'zhangsan',
      displayName: '张三',
      roles: ['ASSESSOR'],
      initialPassword: 'Temp#Passw0rd2026',
    });
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/admin/users');
    expect(jsonBody()).toEqual({
      username: 'zhangsan',
      displayName: '张三',
      roles: ['ASSESSOR'],
      initialPassword: 'Temp#Passw0rd2026',
    });
    expect(created.mustChangePassword).toBe(true);
  });

  it('updateUser：PATCH /api/admin/users/{id}，仅提交变更字段', async () => {
    responder = (config) => ok(config, { ...userItem, displayName: '张三丰', status: 'DISABLED' });
    const updated = await system.updateUser('7', { displayName: '张三丰', status: 'DISABLED' });
    expect(last().method).toBe('patch');
    expect(last().url).toBe('/api/admin/users/7');
    expect(jsonBody()).toEqual({ displayName: '张三丰', status: 'DISABLED' });
    expect(updated.displayName).toBe('张三丰');
    expect(updated.status).toBe('DISABLED');
  });

  it('resetUserPassword：POST /api/admin/users/{id}/reset-password，204 无响应体返回 void', async () => {
    responder = (config) => ok(config, undefined, 204);
    const result = await system.resetUserPassword('7', 'New#Passw0rd2026');
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/admin/users/7/reset-password');
    expect(jsonBody()).toEqual({ newPassword: 'New#Passw0rd2026' });
    expect(result).toBeUndefined();
  });
});

describe('api/system 审计日志与 AI 调用记录', () => {
  it('listAuditEvents：GET /api/audit-events，全量筛选参数透传', async () => {
    responder = (config) => ok(config, { items: [auditItem], page: 2, pageSize: 20, total: 21, totalPages: 2 });
    const result = await system.listAuditEvents({
      page: 2,
      pageSize: 20,
      category: 'BUSINESS',
      eventType: ' USER_CREATED ',
      targetType: ' USER ',
      targetId: ' 7 ',
      from: '2026-12-01',
      to: '2026-12-31',
    });
    expect(last().method).toBe('get');
    expect(last().url).toBe('/api/audit-events');
    expect(last().params).toEqual({
      page: 2,
      pageSize: 20,
      category: 'BUSINESS',
      eventType: 'USER_CREATED',
      targetType: 'USER',
      targetId: '7',
      from: '2026-12-01',
      to: '2026-12-31',
    });
    expect(result.total).toBe(21);
    expect(result.items[0]).toMatchObject({ id: '501', eventType: 'USER_CREATED', actorUsername: 'admin' });
  });

  it('listAuditEvents：空筛选条件不下传（含空文本与空日期）', async () => {
    responder = (config) => ok(config, { items: [], page: 1, pageSize: 20, total: 0, totalPages: 0 });
    await system.listAuditEvents({
      page: 1,
      pageSize: 20,
      category: '',
      eventType: '  ',
      targetType: '',
      targetId: '',
      from: '',
      to: '',
    });
    expect(last().params).toEqual({ page: 1, pageSize: 20 });

    await system.listAuditEvents();
    expect(last().params).toEqual({});
  });

  it('listAiCalls：GET /api/ai/calls，purpose/status 透传且空值不下传', async () => {
    responder = (config) => ok(config, { items: [aiCallItem], page: 1, pageSize: 20, total: 1, totalPages: 1 });
    const result = await system.listAiCalls({ page: 1, pageSize: 20, purpose: 'AGENT_CHAT', status: 'SUCCEEDED' });
    expect(last().method).toBe('get');
    expect(last().url).toBe('/api/ai/calls');
    expect(last().params).toEqual({ page: 1, pageSize: 20, purpose: 'AGENT_CHAT', status: 'SUCCEEDED' });
    expect(result.items[0].totalTokens).toBe(1500);

    await system.listAiCalls({ page: 1, pageSize: 20, purpose: '', status: '' });
    expect(last().params).toEqual({ page: 1, pageSize: 20 });
  });

  it('getAiCall：GET /api/ai/calls/{aiCallId}，返回含摘录的详情', async () => {
    responder = (config) => ok(config, aiCallDetail);
    const detail = await system.getAiCall(aiCallItem.aiCallId);
    expect(last().method).toBe('get');
    expect(last().url).toBe(`/api/ai/calls/${aiCallItem.aiCallId}`);
    expect(last().params).toBeUndefined();
    expect(detail.requestExcerpt).toBe('{"messages":[]}');
    expect(detail.traceId).toBe('trace-ai-1');
  });
});

describe('api/system 错误转换', () => {
  it('409 SAE-AUTH-2004 用户名已存在：透传 detail 与 fieldErrors', async () => {
    responder = (config) =>
      problem(config, 409, {
        title: '资源冲突',
        status: 409,
        detail: '用户名已存在：zhangsan',
        code: 'SAE-AUTH-2004',
        fieldErrors: [{ field: 'username', rejectedValue: 'zhangsan', reason: 'DUPLICATE' }],
      });
    const err = await system
      .createUser({ username: 'zhangsan', displayName: '张三', roles: ['ASSESSOR'], initialPassword: 'Temp#Passw0rd2026' })
      .catch((e: unknown) => e);
    expect(err).toBeInstanceOf(ApiError);
    expect((err as ApiError).status).toBe(409);
    expect((err as ApiError).code).toBe('SAE-AUTH-2004');
    expect((err as ApiError).detail).toBe('用户名已存在：zhangsan');
    expect((err as ApiError).fieldErrors?.[0]).toMatchObject({ field: 'username', reason: 'DUPLICATE' });
  });

  it('400 SAE-AUTH-1002 密码不合策略：保留 detail 与字段原因', async () => {
    responder = (config) =>
      problem(config, 400, {
        title: '密码不符合安全策略',
        status: 400,
        detail: '新密码不符合安全策略：长度至少 12 个字符',
        code: 'SAE-AUTH-1002',
        fieldErrors: [{ field: 'newPassword', reason: '长度至少 12 个字符' }],
      });
    const err = await system.resetUserPassword('7', 'short').catch((e: unknown) => e);
    expect(err).toBeInstanceOf(ApiError);
    expect((err as ApiError).status).toBe(400);
    expect((err as ApiError).code).toBe('SAE-AUTH-1002');
    expect((err as ApiError).detail).toBe('新密码不符合安全策略：长度至少 12 个字符');
    expect((err as ApiError).fieldErrors?.[0]?.field).toBe('newPassword');
  });

  it('404 SAE-AI-4006 调用记录不存在或无权访问：透传 detail', async () => {
    responder = (config) =>
      problem(config, 404, {
        title: '资源不存在',
        status: 404,
        detail: 'AI 调用记录不存在或无权访问',
        code: 'SAE-AI-4006',
      });
    const err = await system.getAiCall('not-a-uuid').catch((e: unknown) => e);
    expect(err).toBeInstanceOf(ApiError);
    expect((err as ApiError).status).toBe(404);
    expect((err as ApiError).code).toBe('SAE-AI-4006');
    expect((err as ApiError).detail).toBe('AI 调用记录不存在或无权访问');
  });
});
