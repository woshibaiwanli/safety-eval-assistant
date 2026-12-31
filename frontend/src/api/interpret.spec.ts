import { AxiosError, AxiosHeaders, type AxiosResponse, type InternalAxiosRequestConfig } from 'axios';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { ApiError, http } from './http';
import * as interpret from './interpret';

interface Captured {
  url?: string;
  method?: string;
  params?: Record<string, unknown>;
  data?: unknown;
  headers: AxiosHeaders;
  timeout?: number;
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

beforeEach(() => {
  captured.length = 0;
  responder = (config) => ok(config, {});
  // 预置 CSRF cookie，避免请求拦截器为了取 token 额外发一次 /api/auth/csrf
  document.cookie = 'XSRF-TOKEN=test-csrf; path=/';
  http.defaults.adapter = async (config) => {
    captured.push({
      url: config.url,
      method: config.method,
      params: config.params as Record<string, unknown> | undefined,
      data: config.data,
      headers: config.headers,
      timeout: config.timeout,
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

describe('api/interpret 条款解读', () => {
  it('interpretClause：POST /api/ai/clause-interpret，原样下发请求体并放宽超时到 60s', async () => {
    responder = (config) => ok(config, { clause: { clauseId: '5' }, genericVersion: false, tookMs: 120 });
    const payload = { clauseId: '5', projectId: '1', supplement: '重点看台账' };
    const result = await interpret.interpretClause(payload);
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/ai/clause-interpret');
    expect(jsonBody()).toEqual(payload);
    expect(last().timeout).toBe(interpret.INTERPRET_TIMEOUT);
    expect(last().timeout).toBe(60_000);
    expect(last().headers.get('X-XSRF-TOKEN')).toBe('test-csrf');
    expect(result.clause.clauseId).toBe('5');
    expect(result.tookMs).toBe(120);
  });

  it('interpretClause：不带可选字段时只下发 clauseId', async () => {
    await interpret.interpretClause({ clauseId: '12' });
    expect(jsonBody()).toEqual({ clauseId: '12' });
  });

  it('400 入参非法 → SAE-INT-1001 并保留 fieldErrors', async () => {
    responder = (config) =>
      problem(config, 400, {
        title: '解读入参非法',
        status: 400,
        detail: 'clauseId 必须为数字字符串',
        code: 'SAE-INT-1001',
        fieldErrors: [{ field: 'clauseId', reason: '必须为数字字符串', rejectedValue: 'abc' }],
      });
    const error = await interpret.interpretClause({ clauseId: 'abc' }).catch((err: unknown) => err);
    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({
      status: 400,
      code: 'SAE-INT-1001',
      fieldErrors: [{ field: 'clauseId', reason: '必须为数字字符串' }],
    });
  });

  it('404 条款不存在 → SAE-INT-2001', async () => {
    responder = (config) =>
      problem(config, 404, {
        title: '不存在',
        status: 404,
        detail: '条款不存在或不可解读',
        code: 'SAE-INT-2001',
      });
    await expect(interpret.interpretClause({ clauseId: '999999' })).rejects.toMatchObject({
      status: 404,
      code: 'SAE-INT-2001',
      detail: '条款不存在或不可解读',
    });
  });
});

describe('api/interpret 解读笔记', () => {
  it('createNote：POST /api/interpret/notes，201 返回 {noteId, createdAt}', async () => {
    responder = (config) => ok(config, { noteId: '9', createdAt: '2026-12-31T10:00:00+08:00' }, 201);
    const payload = { clauseId: '5', projectId: '1', content: '台账检查周期为每月', generic: false };
    const created = await interpret.createNote(payload);
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/interpret/notes');
    expect(jsonBody()).toEqual(payload);
    expect(created).toEqual({ noteId: '9', createdAt: '2026-12-31T10:00:00+08:00' });
  });

  it('createNote：400 内容为空/超长 → SAE-INT-1001', async () => {
    responder = (config) =>
      problem(config, 400, {
        title: '笔记入参非法',
        status: 400,
        detail: 'content 去空白后需为 1–5000 字',
        code: 'SAE-INT-1001',
      });
    await expect(interpret.createNote({ clauseId: '5', content: '   ' })).rejects.toMatchObject({
      status: 400,
      code: 'SAE-INT-1001',
    });
  });

  it('listNotes：GET /api/interpret/notes，只下传有值的参数', async () => {
    responder = (config) => ok(config, { items: [], page: 1, pageSize: 5, total: 0, totalPages: 0 });
    await interpret.listNotes();
    expect(last().method).toBe('get');
    expect(last().url).toBe('/api/interpret/notes');
    expect(last().params).toEqual({});

    await interpret.listNotes({ projectId: '1', clauseId: '5', mine: true, page: 2, pageSize: 5 });
    expect(last().params).toEqual({ projectId: '1', clauseId: '5', mine: true, page: 2, pageSize: 5 });

    // 空串参数不下传
    await interpret.listNotes({ projectId: '', clauseId: '' });
    expect(last().params).toEqual({});
  });

  it('listNotes：404 项目不存在 → SAE-INT-2001', async () => {
    responder = (config) =>
      problem(config, 404, {
        title: '不存在',
        status: 404,
        detail: '项目不存在',
        code: 'SAE-INT-2001',
      });
    await expect(interpret.listNotes({ projectId: '999' })).rejects.toMatchObject({
      status: 404,
      code: 'SAE-INT-2001',
    });
  });
});
