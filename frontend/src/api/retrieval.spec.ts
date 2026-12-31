import { AxiosError, AxiosHeaders, type AxiosResponse, type InternalAxiosRequestConfig } from 'axios';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { ApiError, http } from './http';
import * as retrieval from './retrieval';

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

describe('api/retrieval 索引状态与重建', () => {
  it('getRetrievalStatus：GET /api/retrieval/status，无请求体', async () => {
    responder = (config) =>
      ok(config, {
        aiMode: 'STUB',
        embeddingModelId: 'stub-embed-v1',
        chatModelId: 'stub-chat-v0',
        documents: 1,
        versions: 1,
        clauses: 44,
        chunks: 44,
        indexedChunks: 44,
        glossaryTerms: 12,
      });
    const status = await retrieval.getRetrievalStatus();
    expect(last().method).toBe('get');
    expect(last().url).toBe('/api/retrieval/status');
    expect(last().data).toBeUndefined();
    expect(status.indexedChunks).toBe(44);
    expect(status.aiMode).toBe('STUB');
  });

  it('requestIndex：POST /api/retrieval/index，body {all:true}，未传幂等键时请求头不出现 Idempotency-Key', async () => {
    responder = (config) => ok(config, { jobId: '77', type: 'KB_INDEX', state: 'PENDING' }, 202);
    const job = await retrieval.requestIndex({ all: true });
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/retrieval/index');
    expect(jsonBody()).toEqual({ all: true });
    expect(last().headers.get('Idempotency-Key') ?? null).toBeNull();
    expect(job.jobId).toBe('77');
    expect(job.state).toBe('PENDING');
  });

  it('requestIndex：带 Idempotency-Key 与 versionId 时原样下发', async () => {
    responder = (config) => ok(config, { jobId: '78', type: 'KB_INDEX', state: 'PENDING' }, 202);
    await retrieval.requestIndex({ versionId: '5' }, 'ui-1700000000000');
    expect(jsonBody()).toEqual({ versionId: '5' });
    expect(last().headers.get('Idempotency-Key')).toBe('ui-1700000000000');
  });
});

describe('api/retrieval 错误转换', () => {
  it('403 非 ADMIN 访问索引状态 → SAE-AUTH-3003 并保留 traceId', async () => {
    responder = (config) =>
      problem(config, 403, {
        title: '无权限',
        status: 403,
        detail: '需要管理员权限',
        code: 'SAE-AUTH-3003',
        traceId: 'trace-ret-403',
      });
    const error = await retrieval.getRetrievalStatus().catch((err: unknown) => err);
    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({ status: 403, code: 'SAE-AUTH-3003', traceId: 'trace-ret-403' });
  });

  it('409 版本不可建索引 → SAE-KB-2003 并保留 detail', async () => {
    responder = (config) =>
      problem(config, 409, {
        title: '状态冲突',
        status: 409,
        detail: '该版本不是已发布的现行版本，不能建索引',
        code: 'SAE-KB-2003',
      });
    await expect(retrieval.requestIndex({ versionId: '5' })).rejects.toMatchObject({
      status: 409,
      code: 'SAE-KB-2003',
      detail: '该版本不是已发布的现行版本，不能建索引',
    });
  });
});
