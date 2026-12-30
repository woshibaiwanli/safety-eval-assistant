import { AxiosError, AxiosHeaders, type AxiosResponse, type InternalAxiosRequestConfig } from 'axios';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { ApiError, http } from './http';
import * as kb from './kb';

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

describe('api/kb 标准题录与版本', () => {
  it('listDocuments：GET /api/kb/documents，空过滤参数不下传', async () => {
    responder = (config) => ok(config, { items: [], page: 1, pageSize: 20, total: 0, totalPages: 0 });
    await kb.listDocuments({ page: 1, pageSize: 20, keyword: '', includeInactive: undefined });
    expect(last().method).toBe('get');
    expect(last().url).toBe('/api/kb/documents');
    expect(last().params).toEqual({ page: 1, pageSize: 20 });

    await kb.listDocuments({ page: 2, pageSize: 10, keyword: '风电', includeInactive: true });
    expect(last().params).toEqual({ page: 2, pageSize: 10, keyword: '风电', includeInactive: true });
  });

  it('createDocument：POST /api/kb/documents', async () => {
    responder = (config) => ok(config, { documentId: '1' }, 201);
    const created = await kb.createDocument({
      name: '演示标准',
      standardNo: 'SYN-001',
      sourceType: 'CUSTOM',
      issuingBody: '编制组',
      effectiveDate: '2026-01-01',
    });
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/kb/documents');
    expect(jsonBody()).toMatchObject({ name: '演示标准', standardNo: 'SYN-001', sourceType: 'CUSTOM' });
    expect(created.documentId).toBe('1');
  });

  it('getDocument / getVersion：GET 详情', async () => {
    await kb.getDocument('12');
    expect(last().url).toBe('/api/kb/documents/12');
    await kb.getVersion('34');
    expect(last().method).toBe('get');
    expect(last().url).toBe('/api/kb/versions/34');
  });

  it('updateDocument：PATCH 且带 If-Match=version', async () => {
    responder = (config) => ok(config, { documentId: '12' });
    await kb.updateDocument('12', { name: '改名', effectiveDate: '2026-02-01' }, 3);
    expect(last().method).toBe('patch');
    expect(last().url).toBe('/api/kb/documents/12');
    expect(last().headers.get('If-Match')).toBe('3');
    expect(jsonBody()).toEqual({ name: '改名', effectiveDate: '2026-02-01' });
  });

  it('createVersion：POST /api/kb/documents/{id}/versions', async () => {
    responder = (config) => ok(config, { versionId: '5' }, 201);
    await kb.createVersion('12', { versionLabel: 'V2.0', basedOnVersionId: '4', effectiveDate: '2026-06-01' });
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/kb/documents/12/versions');
    expect(jsonBody()).toEqual({ versionLabel: 'V2.0', basedOnVersionId: '4', effectiveDate: '2026-06-01' });
  });

  it('updateVersion：PATCH 且带 If-Match', async () => {
    responder = (config) => ok(config, { versionId: '5' });
    await kb.updateVersion('5', { reviewerName: '张三', reviewerDate: '2026-01-15', note: '初稿' }, 7);
    expect(last().method).toBe('patch');
    expect(last().url).toBe('/api/kb/versions/5');
    expect(last().headers.get('If-Match')).toBe('7');
    expect(jsonBody()).toEqual({ reviewerName: '张三', reviewerDate: '2026-01-15', note: '初稿' });
  });

  it('uploadVersionSource：multipart POST，表单字段名为 file', async () => {
    responder = (config) => ok(config, { fileId: '88', fileName: 'a.pdf' });
    const file = new File(['%PDF-1.4'], '标准.pdf', { type: 'application/pdf' });
    await kb.uploadVersionSource('5', file);
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/kb/versions/5/upload');
    expect(last().data).toBeInstanceOf(FormData);
    const form = last().data as FormData;
    expect(form.get('file')).toBeInstanceOf(File);
    expect((form.get('file') as File).name).toBe('标准.pdf');
  });

  it('submitParse：POST {fileId}', async () => {
    responder = (config) => ok(config, { jobId: '77', state: 'PENDING' }, 202);
    const job = await kb.submitParse('5', '88');
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/kb/versions/5/parse');
    expect(jsonBody()).toEqual({ fileId: '88' });
    expect(job.jobId).toBe('77');
  });
});

describe('api/kb 条款与发布', () => {
  it('listClauses：GET 带分页/关键字/view', async () => {
    responder = (config) => ok(config, { items: [], page: 1, pageSize: 20, total: 0, totalPages: 0 });
    await kb.listClauses('5', { page: 1, pageSize: 20, keyword: '', view: 'REVIEW' });
    expect(last().url).toBe('/api/kb/versions/5/clauses');
    expect(last().params).toEqual({ page: 1, pageSize: 20, view: 'REVIEW' });

    await kb.listClauses('5', { page: 2, pageSize: 10, keyword: '消防' });
    expect(last().params).toEqual({ page: 2, pageSize: 10, keyword: '消防' });
  });

  it('createClause：POST /api/kb/versions/{vid}/clauses', async () => {
    responder = (config) => ok(config, { clauseId: '9' }, 201);
    await kb.createClause('5', { clauseNo: '第1条', title: '总则', textContent: '正文', domainTags: ['总则'] });
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/kb/versions/5/clauses');
    expect(jsonBody()).toEqual({ clauseNo: '第1条', title: '总则', textContent: '正文', domainTags: ['总则'] });
  });

  it('updateClause：PATCH 带 If-Match', async () => {
    responder = (config) => ok(config, { clauseId: '9', version: 4 });
    await kb.updateClause('9', { clauseNo: '第1条', title: '总则', textContent: '新正文' }, 3);
    expect(last().method).toBe('patch');
    expect(last().url).toBe('/api/kb/clauses/9');
    expect(last().headers.get('If-Match')).toBe('3');
    expect(jsonBody()).toEqual({ clauseNo: '第1条', title: '总则', textContent: '新正文' });
  });

  it('deleteClause：DELETE 带 If-Match', async () => {
    responder = (config) => ok(config, undefined, 204);
    await kb.deleteClause('9', 4);
    expect(last().method).toBe('delete');
    expect(last().url).toBe('/api/kb/clauses/9');
    expect(last().headers.get('If-Match')).toBe('4');
  });

  it('splitClause / mergeClause：POST 带 If-Match', async () => {
    responder = (config) => ok(config, { clause: { clauseId: '9' }, newClause: { clauseId: '10' } });
    await kb.splitClause('9', { splitAt: 5, newClauseNo: '第1条-1', newTitle: '' }, 2);
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/kb/clauses/9/split');
    expect(last().headers.get('If-Match')).toBe('2');
    expect(jsonBody()).toEqual({ splitAt: 5, newClauseNo: '第1条-1', newTitle: '' });

    await kb.mergeClause('9', { nextClauseId: '10' }, 3);
    expect(last().url).toBe('/api/kb/clauses/9/merge');
    expect(last().headers.get('If-Match')).toBe('3');
    expect(jsonBody()).toEqual({ nextClauseId: '10' });
  });

  it('applyTags：POST /api/kb/versions/{vid}/apply-tags', async () => {
    await kb.applyTags('5', { domainTags: ['消防与应急'], industryCode: 'WIND_POWER', overwrite: true });
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/kb/versions/5/apply-tags');
    expect(jsonBody()).toEqual({ domainTags: ['消防与应急'], industryCode: 'WIND_POWER', overwrite: true });
  });

  it('publishCheck：POST 无请求体', async () => {
    await kb.publishCheck('5');
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/kb/versions/5/publish-check');
    expect(last().data).toBeUndefined();
  });

  it('publishVersion：POST 且不带 If-Match（以 checkToken 为准）', async () => {
    await kb.publishVersion('5', { checkToken: 'token-1', note: '首次发布' });
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/kb/versions/5/publish');
    expect(last().headers.get('If-Match')).toBeFalsy();
    expect(jsonBody()).toEqual({ checkToken: 'token-1', note: '首次发布' });
  });

  it('deactivatePreview / deactivateVersion / reindexVersion', async () => {
    await kb.deactivatePreview('5', { action: 'SUPERSEDE', supersededByVersionId: '6' });
    expect(last().url).toBe('/api/kb/versions/5/deactivate-preview');
    expect(jsonBody()).toEqual({ action: 'SUPERSEDE', supersededByVersionId: '6' });

    await kb.deactivateVersion('5', {
      confirmToken: 'confirm-1',
      reason: '已被新版替代',
      action: 'SUPERSEDE',
      supersededByVersionId: '6',
    });
    expect(last().url).toBe('/api/kb/versions/5/deactivate');
    expect(jsonBody()).toEqual({
      confirmToken: 'confirm-1',
      reason: '已被新版替代',
      action: 'SUPERSEDE',
      supersededByVersionId: '6',
    });

    await kb.reindexVersion('5');
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/kb/versions/5/reindex');
    expect(last().headers.get('If-Match')).toBeFalsy();
  });
});

describe('api/kb 错误转换', () => {
  it('409 乐观锁冲突转换为 ApiError 并保留 currentVersion', async () => {
    responder = (config) =>
      problem(config, 409, {
        title: '版本冲突',
        status: 409,
        detail: '条款已被他人修改，请刷新后重试',
        code: 'SAE-KB-2005',
        traceId: 'trace-kb-1',
        currentVersion: 8,
      });
    await expect(kb.updateClause('9', { title: 'x' }, 3)).rejects.toMatchObject({
      name: 'ApiError',
      status: 409,
      code: 'SAE-KB-2005',
      traceId: 'trace-kb-1',
      currentVersion: 8,
    });
    await expect(kb.updateClause('9', { title: 'x' }, 3)).rejects.toBeInstanceOf(ApiError);
  });

  it('404 草稿版本对评估员不可见 → SAE-KB-2001', async () => {
    responder = (config) =>
      problem(config, 404, {
        title: '标准不存在',
        status: 404,
        detail: '标准不存在或无权访问',
        code: 'SAE-KB-2001',
      });
    await expect(kb.getVersion('5')).rejects.toMatchObject({ status: 404, code: 'SAE-KB-2001' });
  });

  it('400 校验错误保留 fieldErrors', async () => {
    responder = (config) =>
      problem(config, 400, {
        title: '参数校验失败',
        status: 400,
        detail: '标准编号已存在',
        code: 'SAE-KB-1002',
        fieldErrors: [{ field: 'standardNo', reason: '标准编号已存在' }],
      });
    await expect(kb.createDocument({ name: 'a', standardNo: 'b', sourceType: 'OFFICIAL' })).rejects.toMatchObject({
      status: 400,
      code: 'SAE-KB-1002',
      fieldErrors: [{ field: 'standardNo', reason: '标准编号已存在' }],
    });
  });
});
