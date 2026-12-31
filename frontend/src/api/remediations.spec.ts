import { AxiosError, AxiosHeaders, type AxiosResponse, type InternalAxiosRequestConfig } from 'axios';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { http } from './http';
import * as remediations from './remediations';
import type { RemediationDto } from '@/types/remediation';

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

const measure = {
  action: '对机舱灭火器立即泄压并复检',
  object: '灭火器',
  degree: '',
  owner: '【待确认责任部门】',
  deadline: '立即（24 小时内）',
  verification: '复查现场并留存整改后记录/照片',
  sourceLabel: 'BASED_ON_FACT',
};

const remediationDto: RemediationDto = {
  remediationId: '21',
  issueId: '12',
  projectId: '3',
  mode: 'DRAFT_REFERENCE',
  draftReference: true,
  issue: {
    state: 'AI_GENERATED',
    normalizedText: '机舱内灭火器共 2 具压力表超压',
    clauseNo: '6.3.2',
    ruleCode: 'R-FIRE-001',
    points: 2,
    severity: 'IMPORTANT',
  },
  corrective: [measure],
  preventive: [],
  extraMeasures: [],
  currentVersion: 1,
  versions: [{ version: 1, changeNote: null, createdAt: '2026-12-31T09:00:00+08:00', createdBy: '1' }],
  aiCallId: 'call-1',
  promptVersion: 'f4-remediate@v1',
  modelId: 'stub',
  exportedAt: null,
  exportedVersion: null,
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

describe('api/remediations 生成/查询', () => {
  it('createRemediation：POST /api/remediations {issueId, mode?}，AI 同步超时放宽到 60s', async () => {
    responder = (config) => ok(config, remediationDto, 201);
    const created = await remediations.createRemediation({ issueId: '12' });
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/remediations');
    expect(jsonBody()).toEqual({ issueId: '12' });
    expect(last().timeout).toBe(remediations.REMEDIATION_AI_TIMEOUT);
    expect(created.remediationId).toBe('21');

    await remediations.createRemediation({ issueId: '12', mode: 'DRAFT_REFERENCE' });
    expect(jsonBody()).toEqual({ issueId: '12', mode: 'DRAFT_REFERENCE' });
  });

  it('getRemediation：GET /api/remediations/{id}', async () => {
    await remediations.getRemediation('21');
    expect(last().method).toBe('get');
    expect(last().url).toBe('/api/remediations/21');
  });

  it('listRemediations：GET /api/remediations，空条件不下传', async () => {
    responder = (config) => ok(config, { items: [], page: 1, pageSize: 10, total: 0, totalPages: 0 });
    await remediations.listRemediations({ page: 1, pageSize: 10 });
    expect(last().params).toEqual({ page: 1, pageSize: 10 });

    await remediations.listRemediations({ projectId: '3', mine: true, page: 2, pageSize: 20 });
    expect(last().params).toEqual({ projectId: '3', mine: true, page: 2, pageSize: 20 });
  });
});

describe('api/remediations 编辑/导出', () => {
  it('patchRemediation：PATCH 带 If-Match，措施数组整体替换', async () => {
    responder = (config) => ok(config, { ...remediationDto, currentVersion: 2, version: 2 });
    const updated = await remediations.patchRemediation(
      '21',
      {
        corrective: [measure],
        preventive: [],
        extraMeasures: [],
        changeNote: '责任人改为安全部',
      },
      1,
    );
    expect(last().method).toBe('patch');
    expect(last().url).toBe('/api/remediations/21');
    expect(last().headers.get('If-Match')).toBe('1');
    expect(jsonBody()).toEqual({
      corrective: [measure],
      preventive: [],
      extraMeasures: [],
      changeNote: '责任人改为安全部',
    });
    expect(updated.currentVersion).toBe(2);
  });

  it('fetchRemediationExportBlob：POST 导出并使用 blob 响应类型，返回完整响应', async () => {
    const blob = new Blob(['docx-bytes']);
    responder = (config) => ok(config, blob);
    const result = await remediations.fetchRemediationExportBlob('21');
    expect(result.data).toBe(blob);
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/remediations/21/export');
    expect(last().responseType).toBe('blob');
  });
});

describe('api/remediations 错误转换', () => {
  it('409 SAE-REM-2002：同一问题已有整改方案', async () => {
    responder = (config) =>
      problem(config, 409, {
        title: '业务状态冲突',
        status: 409,
        detail: '该问题已存在整改方案',
        code: 'SAE-REM-2002',
      });
    const err = await remediations.createRemediation({ issueId: '12' }).catch((e: unknown) => e);
    expect(err).toMatchObject({ status: 409, code: 'SAE-REM-2002', detail: '该问题已存在整改方案' });
  });

  it('409 SAE-REM-2003：问题已作废不参与导出', async () => {
    responder = (config) =>
      problem(config, 409, {
        title: '业务状态冲突',
        status: 409,
        detail: '问题单已作废，不参与导出',
        code: 'SAE-REM-2003',
      });
    const err = await remediations.fetchRemediationExportBlob('21').catch((e: unknown) => e);
    expect(err).toMatchObject({ status: 409, code: 'SAE-REM-2003' });
  });

  it('409 乐观锁冲突保留 currentVersion', async () => {
    responder = (config) =>
      problem(config, 409, {
        title: '版本冲突',
        status: 409,
        detail: '整改方案已被他人修改',
        code: 'SAE-REM-2002',
        currentVersion: 3,
      });
    const err = await remediations
      .patchRemediation('21', { corrective: [], preventive: [], extraMeasures: [] }, 1)
      .catch((e: unknown) => e);
    expect(err).toMatchObject({ code: 'SAE-REM-2002', currentVersion: 3 });
  });
});
