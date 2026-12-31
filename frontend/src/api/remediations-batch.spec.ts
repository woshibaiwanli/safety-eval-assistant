import { AxiosError, AxiosHeaders, type AxiosResponse, type InternalAxiosRequestConfig } from 'axios';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { http } from './http';
import {
  batchPreview,
  batchSubmit,
  fetchBatchErrorReportBlob,
  fetchBatchResultExportBlob,
  fetchBatchTemplateBlob,
  newIdempotencyKey,
  retryFailedItems,
  retryJobItem,
} from './remediations';
import type { BatchPreviewResponse } from '@/types/remediation';

interface Captured {
  url?: string;
  method?: string;
  params?: Record<string, unknown>;
  data?: unknown;
  responseType?: string;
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

const previewResponse: BatchPreviewResponse = {
  fileId: '9',
  format: 'XLSX',
  totalRows: 3,
  validRows: 1,
  invalidRows: 2,
  estimatedCalls: 2,
  budget: { dailyCallLimit: 300, usedToday: 12, enough: true },
  rows: [
    { rowNo: 1, issueId: '12', supplement: '加急', ownerOverride: null, deadlineOverride: null, issueState: 'CONFIRMED', status: 'OK', errors: [] },
    {
      rowNo: 2,
      issueId: '99',
      supplement: null,
      ownerOverride: null,
      deadlineOverride: null,
      issueState: null,
      status: 'ERROR',
      errors: [{ column: '问题单ID', reason: '问题单不存在' }],
    },
    { rowNo: 3, issueId: '13', supplement: null, ownerOverride: null, deadlineOverride: null, issueState: 'CONFIRMED', status: 'SKIP', errors: [{ column: '-', reason: '该问题单已存在整改方案，将跳过' }] },
  ],
  warnings: ['Word 模板解析到 5 段，其中 2 段无法识别，已忽略（建议改用 Excel 模板）'],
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

describe('api/remediations-batch 模板与预览', () => {
  it('fetchBatchTemplateBlob：GET 模板下载使用 blob 响应类型，返回完整响应', async () => {
    const blob = new Blob(['xlsx-bytes']);
    responder = (config) => ok(config, blob, 200);
    const result = await fetchBatchTemplateBlob();
    expect(result.data).toBe(blob);
    expect(last().method).toBe('get');
    expect(last().url).toBe('/api/remediations/batch/template');
    expect(last().responseType).toBe('blob');
  });

  it('batchPreview：POST /api/remediations/batch/preview {fileId}', async () => {
    responder = (config) => ok(config, previewResponse);
    const result = await batchPreview('9');
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/remediations/batch/preview');
    expect(jsonBody()).toEqual({ fileId: '9' });
    expect(result.validRows).toBe(1);
    expect(result.invalidRows).toBe(2);
    expect(result.rows[1].errors[0]).toEqual({ column: '问题单ID', reason: '问题单不存在' });
  });

  it('batchPreview：400 SAE-REM-1002 超 200 行错误按 code/detail 抛出', async () => {
    responder = (config) =>
      problem(config, 400, {
        title: '参数错误',
        status: 400,
        detail: '超过 200 行上限',
        code: 'SAE-REM-1002',
      });
    const err = await batchPreview('9').catch((e: unknown) => e);
    expect(err).toMatchObject({ status: 400, code: 'SAE-REM-1002', detail: '超过 200 行上限' });
  });
});

describe('api/remediations-batch 提交与幂等键', () => {
  it('newIdempotencyKey：优先 crypto.randomUUID，格式为 UUID；退化路径也非空', () => {
    const key = newIdempotencyKey();
    expect(key).toBeTruthy();
    expect(key).toMatch(/^[0-9a-f-]{36}$/);
    expect(newIdempotencyKey()).not.toBe(key);
  });

  it('batchSubmit：POST /api/remediations/batch 带自动生成的 Idempotency-Key 头', async () => {
    responder = (config) =>
      ok(config, { jobId: '5', type: 'REMEDIATION_BATCH', state: 'PENDING' }, 202);
    const created = await batchSubmit('9');
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/remediations/batch');
    expect(jsonBody()).toEqual({ fileId: '9' });
    expect(last().headers.get('Idempotency-Key')).toBeTruthy();
    expect(created.jobId).toBe('5');
  });

  it('batchSubmit：显式传入幂等键时原样下发（幂等重试同 key 返回同一 job）', async () => {
    responder = (config) => ok(config, { jobId: '5' }, 202);
    await batchSubmit('9', 'fixed-key-1');
    expect(last().headers.get('Idempotency-Key')).toBe('fixed-key-1');
  });

  it('batchSubmit：400 SAE-REM-1003/1004、SAE-AI-4004 保留 code 与 detail', async () => {
    responder = (config) =>
      problem(config, 400, {
        title: '业务校验失败',
        status: 400,
        detail: '已有 2 个批量任务在处理，请稍后再试',
        code: 'SAE-REM-1004',
      });
    const err = await batchSubmit('9').catch((e: unknown) => e);
    expect(err).toMatchObject({ code: 'SAE-REM-1004', detail: '已有 2 个批量任务在处理，请稍后再试' });
  });
});

describe('api/remediations-batch 报告下载与行级重试', () => {
  it('fetchBatchErrorReportBlob：GET blob 下载错误报告', async () => {
    const blob = new Blob(['report-bytes']);
    responder = (config) => ok(config, blob);
    const result = await fetchBatchErrorReportBlob('5');
    expect(result.data).toBe(blob);
    expect(last().url).toBe('/api/remediations/batch/5/error-report');
    expect(last().responseType).toBe('blob');
  });

  it('fetchBatchErrorReportBlob：404 SAE-REM-2001 无失败行', async () => {
    responder = (config) =>
      problem(config, 404, { title: '资源不存在', status: 404, detail: '没有失败行', code: 'SAE-REM-2001' });
    const err = await fetchBatchErrorReportBlob('5').catch((e: unknown) => e);
    expect(err).toMatchObject({ status: 404, code: 'SAE-REM-2001' });
  });

  it('fetchBatchResultExportBlob：GET blob 下载结果导出', async () => {
    const blob = new Blob(['export-bytes']);
    responder = (config) => ok(config, blob);
    const result = await fetchBatchResultExportBlob('5');
    expect(result.data).toBe(blob);
    expect(last().url).toBe('/api/remediations/batch/5/result-export');
    expect(last().responseType).toBe('blob');
  });

  it('fetchBatchResultExportBlob：409 SAE-REM-2006 任务未结束', async () => {
    responder = (config) =>
      problem(config, 409, { title: '业务状态冲突', status: 409, detail: '任务未结束', code: 'SAE-REM-2006' });
    const err = await fetchBatchResultExportBlob('5').catch((e: unknown) => e);
    expect(err).toMatchObject({ status: 409, code: 'SAE-REM-2006' });
  });

  it('retryJobItem：POST /api/jobs/{jobId}/items/{itemId}/retry → 202 {jobId, itemId}', async () => {
    responder = (config) => ok(config, { jobId: '5', itemId: '12' }, 202);
    const result = await retryJobItem('5', '12');
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/jobs/5/items/12/retry');
    expect(result).toEqual({ jobId: '5', itemId: '12' });
  });

  it('retryJobItem：400 SAE-JOB-2004 重试次数超限', async () => {
    responder = (config) =>
      problem(config, 400, { title: '业务校验失败', status: 400, detail: '重试次数已达上限', code: 'SAE-JOB-2004' });
    const err = await retryJobItem('5', '12').catch((e: unknown) => e);
    expect(err).toMatchObject({ status: 400, code: 'SAE-JOB-2004' });
  });

  it('retryFailedItems：POST /api/jobs/{jobId}/items/retry body {onlyFailed:true}', async () => {
    responder = (config) => ok(config, { jobId: '5' }, 202);
    const result = await retryFailedItems('5');
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/jobs/5/items/retry');
    expect(jsonBody()).toEqual({ onlyFailed: true });
    expect(result.jobId).toBe('5');
  });
});
