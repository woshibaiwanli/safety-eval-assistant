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

describe('api/retrieval 检索与测试', () => {
  it('searchClauses：POST /api/retrieval/search，原样下发请求体并放宽超时', async () => {
    responder = (config) =>
      ok(config, {
        query: '灭火器超压',
        ai: { aiStatus: 'GENERATED_DRAFT' },
        items: [],
        retrievalLogId: '12',
      });
    const payload = {
      query: '灭火器超压',
      topK: 5,
      projectId: '3',
      filters: { industry: 'WIND_POWER', includeCustomUnverified: true },
    };
    const response = await retrieval.searchClauses(payload);
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/retrieval/search');
    expect(jsonBody()).toEqual(payload);
    expect(last().timeout).toBe(retrieval.RETRIEVAL_TIMEOUT);
    expect(last().timeout).toBe(60_000);
    expect(last().headers.get('X-XSRF-TOKEN')).toBe('test-csrf');
    expect(response.retrievalLogId).toBe('12');
  });

  it('testSearch：POST /api/retrieval/test（ADMIN），返回 rawScores', async () => {
    responder = (config) =>
      ok(config, {
        query: 'SYN-LXFD-04-001',
        items: [],
        rawScores: [{ clauseId: '1', clauseNo: 'SYN-LXFD-04-001', rrf: 0.0325 }],
      });
    const result = await retrieval.testSearch({ query: 'SYN-LXFD-04-001', filters: { includeHistory: false } });
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/retrieval/test');
    expect(jsonBody()).toEqual({ query: 'SYN-LXFD-04-001', filters: { includeHistory: false } });
    expect(last().timeout).toBe(retrieval.RETRIEVAL_TIMEOUT);
    expect(result.rawScores).toHaveLength(1);
  });
});

describe('api/retrieval 索引状态与重建', () => {
  it('getRetrievalStatus：GET /api/retrieval/status', async () => {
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

  it('requestIndex：POST /api/retrieval/index，body {all:true}，不带 Idempotency-Key 时不出现在请求头', async () => {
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

describe('api/retrieval 反馈', () => {
  it('submitFeedback：POST /api/retrieval/feedback，201 返回 {feedbackId, state}', async () => {
    responder = (config) => ok(config, { feedbackId: '31', state: 'PENDING' }, 201);
    const created = await retrieval.submitFeedback({
      retrievalLogId: '12',
      clauseId: '9',
      reason: 'NOT_RELEVANT',
      note: '与问题无关',
    });
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/retrieval/feedback');
    expect(jsonBody()).toEqual({
      retrievalLogId: '12',
      clauseId: '9',
      reason: 'NOT_RELEVANT',
      note: '与问题无关',
    });
    expect(created).toEqual({ feedbackId: '31', state: 'PENDING' });

    await retrieval.submitFeedback({ clauseId: '9', reason: 'QUOTE_MISMATCH' });
    expect(jsonBody()).toEqual({ clauseId: '9', reason: 'QUOTE_MISMATCH' });
  });

  it('listFeedback：GET /api/retrieval/feedback，只下传有值的参数', async () => {
    responder = (config) => ok(config, { items: [], page: 1, pageSize: 20, total: 0, totalPages: 0 });
    await retrieval.listFeedback();
    expect(last().method).toBe('get');
    expect(last().url).toBe('/api/retrieval/feedback');
    expect(last().params).toEqual({});

    await retrieval.listFeedback({ mine: true, state: 'PENDING', page: 2, pageSize: 10 });
    expect(last().params).toEqual({ mine: true, state: 'PENDING', page: 2, pageSize: 10 });

    await retrieval.listFeedback({ mine: false, state: '' });
    expect(last().params).toEqual({ mine: false });
  });
});

describe('api/retrieval 错误转换', () => {
  it('400 校验错误 → SAE-RET-1001 并保留 fieldErrors', async () => {
    responder = (config) =>
      problem(config, 400, {
        title: '检索入参非法',
        status: 400,
        detail: 'query 长度需为 2–500 个字符',
        code: 'SAE-RET-1001',
        traceId: 'trace-ret-1',
        fieldErrors: [{ field: 'query', reason: 'query 长度需为 2–500 个字符', rejectedValue: 'a' }],
      });
    const error = await retrieval.searchClauses({ query: 'a' }).catch((err: unknown) => err);
    expect(error).toBeInstanceOf(ApiError);
    expect(error).toMatchObject({
      status: 400,
      code: 'SAE-RET-1001',
      traceId: 'trace-ret-1',
      fieldErrors: [{ field: 'query', reason: 'query 长度需为 2–500 个字符', rejectedValue: 'a' }],
    });
  });

  it('403 非 ADMIN 访问 /test → SAE-AUTH-3003', async () => {
    responder = (config) =>
      problem(config, 403, {
        title: '无权限',
        status: 403,
        detail: '需要管理员权限',
        code: 'SAE-AUTH-3003',
      });
    await expect(retrieval.testSearch({ query: '灭火器' })).rejects.toMatchObject({
      status: 403,
      code: 'SAE-AUTH-3003',
    });
  });

  it('409 版本不可建索引 → SAE-KB-2003；404 反馈目标不存在 → SAE-RET-2001', async () => {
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

    responder = (config) =>
      problem(config, 404, {
        title: '不存在',
        status: 404,
        detail: '条款不存在',
        code: 'SAE-RET-2001',
      });
    await expect(retrieval.submitFeedback({ clauseId: '999999', reason: 'NOT_RELEVANT' })).rejects.toMatchObject({
      status: 404,
      code: 'SAE-RET-2001',
    });
  });
});
