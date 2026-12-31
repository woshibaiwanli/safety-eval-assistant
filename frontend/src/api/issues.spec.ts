import { AxiosError, AxiosHeaders, type AxiosResponse, type InternalAxiosRequestConfig } from 'axios';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { ApiError, http } from './http';
import * as issues from './issues';
import type { IssueDto } from '@/types/issue';

interface Captured {
  url?: string;
  method?: string;
  params?: Record<string, unknown>;
  data?: unknown;
  responseType?: string;
  timeout?: number;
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

const issueDto: IssueDto = {
  issueId: '12',
  projectId: '3',
  state: 'DRAFT',
  evidenceStatus: 'PENDING_EVIDENCE',
  inputText: '风机机舱里有两具灭火器好久没检查了，压力表超压了。',
  slots: [],
  followups: [],
  normalizedText: null,
  placeholders: [],
  clause: null,
  rule: null,
  quantity: null,
  unit: null,
  points: null,
  pointsState: 'PENDING_SUPPLEMENT',
  calculation: null,
  missing: [],
  evidence: [],
  pendingEvidence: [],
  sourceIssueId: null,
  rejectReason: null,
  voidReason: null,
  confirmedAt: null,
  version: 1,
  createdBy: '1',
  createdAt: '2026-12-31T09:00:00+08:00',
  updatedAt: '2026-12-31T09:00:00+08:00',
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
      responseType: config.responseType,
      timeout: config.timeout,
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

describe('api/issues 创建/抽取/追问', () => {
  it('createIssue：POST /api/issues {projectId, inputText}', async () => {
    responder = (config) => ok(config, issueDto, 201);
    const created = await issues.createIssue({ projectId: '3', inputText: '风机机舱里有两具灭火器' });
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/issues');
    expect(jsonBody()).toEqual({ projectId: '3', inputText: '风机机舱里有两具灭火器' });
    expect(created.issueId).toBe('12');
  });

  it('extractIssue：POST /api/issues/{id}/extract，AI 同步超时放宽到 60s', async () => {
    responder = (config) => ok(config, { ...issueDto, state: 'PENDING_FACTS' });
    await issues.extractIssue('12');
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/issues/12/extract');
    expect(last().timeout).toBe(issues.ISSUE_AI_TIMEOUT);
    expect(issues.ISSUE_AI_TIMEOUT).toBe(60_000);
  });

  it('supplementIssue：POST /api/issues/{id}/supplement {answers, saveAsDraft}', async () => {
    responder = (config) => ok(config, { ...issueDto, state: 'AI_GENERATED' });
    await issues.supplementIssue('12', {
      answers: [
        { field: 'time', value: '2026-12-31' },
        { field: 'quantity', value: '2', unit: '具' },
      ],
      saveAsDraft: true,
    });
    expect(last().url).toBe('/api/issues/12/supplement');
    expect(jsonBody()).toEqual({
      answers: [
        { field: 'time', value: '2026-12-31' },
        { field: 'quantity', value: '2', unit: '具' },
      ],
      saveAsDraft: true,
    });
  });
});

describe('api/issues 查询/编辑', () => {
  it('listIssues：GET /api/issues，空条件不下传', async () => {
    responder = (config) => ok(config, { items: [], page: 1, pageSize: 10, total: 0, totalPages: 0 });
    await issues.listIssues({ page: 1, pageSize: 10 });
    expect(last().method).toBe('get');
    expect(last().url).toBe('/api/issues');
    expect(last().params).toEqual({ page: 1, pageSize: 10 });

    await issues.listIssues({
      state: 'PENDING_FACTS,AI_GENERATED',
      projectId: '3',
      mine: true,
      q: '灭火器',
      page: 2,
      pageSize: 20,
    });
    expect(last().params).toEqual({
      state: 'PENDING_FACTS,AI_GENERATED',
      projectId: '3',
      mine: true,
      q: '灭火器',
      page: 2,
      pageSize: 20,
    });
  });

  it('getIssue：GET /api/issues/{id}', async () => {
    await issues.getIssue('12');
    expect(last().method).toBe('get');
    expect(last().url).toBe('/api/issues/12');
  });

  it('patchIssue：PATCH 带 If-Match，slots 键 = 槽 key', async () => {
    responder = (config) => ok(config, { ...issueDto, version: 2 });
    await issues.patchIssue('12', { normalizedText: '新文本', clauseId: '88', slots: { time: { value: '2026-12-31' } } }, 1);
    expect(last().method).toBe('patch');
    expect(last().url).toBe('/api/issues/12');
    expect(last().headers.get('If-Match')).toBe('1');
    expect(jsonBody()).toEqual({
      normalizedText: '新文本',
      clauseId: '88',
      slots: { time: { value: '2026-12-31' } },
    });
  });

  it('getIssueTimeline：GET /api/issues/{id}/timeline', async () => {
    responder = (config) => ok(config, [{ at: '2026-12-31T09:00:00+08:00', type: 'ISSUE_CREATED', actor: '评估员', summary: '创建' }]);
    const timeline = await issues.getIssueTimeline('12');
    expect(last().url).toBe('/api/issues/12/timeline');
    expect(timeline).toHaveLength(1);
  });
});

describe('api/issues 复核操作', () => {
  it('submitReviewIssue：POST 不带 If-Match', async () => {
    responder = (config) => ok(config, { ...issueDto, state: 'PENDING_REVIEW' });
    await issues.submitReviewIssue('12');
    expect(last().url).toBe('/api/issues/12/submit-review');
    expect(last().headers.get('If-Match')).toBeFalsy();
  });

  it('confirmIssue：携带 Idempotency-Key 头', async () => {
    responder = (config) => ok(config, { ...issueDto, state: 'CONFIRMED', ledgerId: '5', pendingEvidence: ['现场照片'] });
    const result = await issues.confirmIssue('12', 'uuid-123');
    expect(last().url).toBe('/api/issues/12/confirm');
    expect(last().headers.get('Idempotency-Key')).toBe('uuid-123');
    expect(result.ledgerId).toBe('5');
  });

  it('confirmIssue：不传幂等键则不带该头', async () => {
    await issues.confirmIssue('12');
    expect(last().headers.get('Idempotency-Key')).toBeFalsy();
  });

  it('rejectIssue / voidIssue：理由进 body；void 支持幂等键', async () => {
    await issues.rejectIssue('12', '条款挂错了');
    expect(last().url).toBe('/api/issues/12/reject');
    expect(jsonBody()).toEqual({ reason: '条款挂错了' });

    await issues.voidIssue('12', '重复录入', 'uuid-456');
    expect(last().url).toBe('/api/issues/12/void');
    expect(jsonBody()).toEqual({ reason: '重复录入' });
    expect(last().headers.get('Idempotency-Key')).toBe('uuid-456');
  });

  it('copyIssue：POST /api/issues/{id}/copy 带幂等键', async () => {
    responder = (config) => ok(config, { ...issueDto, issueId: '13', state: 'DRAFT', sourceIssueId: '12' }, 201);
    const copied = await issues.copyIssue('12', 'uuid-789');
    expect(last().url).toBe('/api/issues/12/copy');
    expect(last().headers.get('Idempotency-Key')).toBe('uuid-789');
    expect(copied.sourceIssueId).toBe('12');
  });

  it('addIssueEvidence：POST /api/issues/{id}/evidence {items}', async () => {
    await issues.addIssueEvidence('12', [{ description: '现场照片 2 张' }]);
    expect(last().url).toBe('/api/issues/12/evidence');
    expect(jsonBody()).toEqual({ items: [{ description: '现场照片 2 张' }] });
  });
});

describe('api/issues 错误转换与幂等键', () => {
  it('409 ISSUE_2002 保留 detail（状态机不允许）', async () => {
    responder = (config) =>
      problem(config, 409, {
        title: '业务状态冲突',
        status: 409,
        detail: '未匹配到已发布条款，请人工选择',
        code: 'SAE-ISSUE-2002',
      });
    const err = await issues.submitReviewIssue('12').catch((e: unknown) => e);
    expect(err).toBeInstanceOf(ApiError);
    expect((err as ApiError).code).toBe('SAE-ISSUE-2002');
    expect((err as ApiError).detail).toBe('未匹配到已发布条款，请人工选择');
  });

  it('409 乐观锁冲突保留 currentVersion', async () => {
    responder = (config) =>
      problem(config, 409, {
        title: '版本冲突',
        status: 409,
        detail: '问题单已被他人修改',
        code: 'SAE-ISSUE-2003',
        currentVersion: 4,
      });
    const err = await issues.patchIssue('12', { normalizedText: 'x' }, 1).catch((e: unknown) => e);
    expect((err as ApiError).code).toBe('SAE-ISSUE-2003');
    expect((err as ApiError).currentVersion).toBe(4);
  });

  it('newIdempotencyKey：每次生成不同 UUID 形态', () => {
    const a = issues.newIdempotencyKey();
    const b = issues.newIdempotencyKey();
    expect(a).not.toBe(b);
    expect(a.length).toBeGreaterThan(10);
  });
});
