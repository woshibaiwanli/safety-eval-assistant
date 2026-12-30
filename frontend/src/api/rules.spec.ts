import { AxiosError, AxiosHeaders, type AxiosResponse, type InternalAxiosRequestConfig } from 'axios';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { ApiError, http } from './http';
import * as rules from './rules';
import type { RulePayload } from '@/types/rule';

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

const basePayload: RulePayload = {
  title: '灭火器未定期检查',
  level: 'GENERAL',
  issueType: 'FIRE_EQUIPMENT',
  ruleText: '每发现 1 具计 1 分',
  scoringUnit: 'PER_ITEM',
  calcMode: 'FIXED',
  unitPoints: 1,
  rangeMin: null,
  rangeMax: null,
  stepTiers: null,
  maxPoints: 2,
  stackable: false,
  effectiveFrom: null,
  effectiveTo: null,
  sourceNote: '',
  clauseId: null,
  standardVersionId: null,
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

describe('api/rules 列表与增删改', () => {
  it('listRules：GET /api/rules，空过滤条件不下传', async () => {
    responder = (config) => ok(config, { items: [], page: 1, pageSize: 20, total: 0, totalPages: 0 });
    await rules.listRules({ page: 1, pageSize: 20, keyword: '', state: undefined, level: undefined });
    expect(last().method).toBe('get');
    expect(last().url).toBe('/api/rules');
    expect(last().params).toEqual({ page: 1, pageSize: 20 });

    await rules.listRules({ page: 3, pageSize: 10, keyword: '灭火器', state: 'DRAFT', level: 'SERIOUS' });
    expect(last().params).toEqual({ page: 3, pageSize: 10, keyword: '灭火器', state: 'DRAFT', level: 'SERIOUS' });
  });

  it('createRule：POST /api/rules', async () => {
    responder = (config) => ok(config, { ruleId: '1' }, 201);
    const created = await rules.createRule({ ...basePayload, ruleCode: 'R-FIRE-001' });
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/rules');
    expect(jsonBody()).toMatchObject({ ruleCode: 'R-FIRE-001', calcMode: 'FIXED', unitPoints: 1 });
    expect(created.ruleId).toBe('1');
  });

  it('getRule：GET /api/rules/{id}', async () => {
    await rules.getRule('7');
    expect(last().method).toBe('get');
    expect(last().url).toBe('/api/rules/7');
  });

  it('updateRule：PATCH 带 If-Match 且提交全部可编辑字段', async () => {
    responder = (config) => ok(config, { ruleId: '7' });
    await rules.updateRule('7', { ...basePayload, rangeMin: null, stepTiers: null }, 4);
    expect(last().method).toBe('patch');
    expect(last().url).toBe('/api/rules/7');
    expect(last().headers.get('If-Match')).toBe('4');
    const body = jsonBody();
    expect(body.title).toBe('灭火器未定期检查');
    expect(body.unitPoints).toBe(1);
    expect(body.stepTiers).toBeNull();
    expect('ruleCode' in body).toBe(false);
  });

  it('deleteRule：DELETE 带 If-Match', async () => {
    responder = (config) => ok(config, undefined, 204);
    await rules.deleteRule('7', 5);
    expect(last().method).toBe('delete');
    expect(last().url).toBe('/api/rules/7');
    expect(last().headers.get('If-Match')).toBe('5');
  });

  it('newRuleVersion：POST 不带 If-Match', async () => {
    responder = (config) => ok(config, { ruleId: '8', ruleVersion: 2 }, 201);
    await rules.newRuleVersion('7');
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/rules/7/new-version');
    expect(last().headers.get('If-Match')).toBeFalsy();
  });

  it('publishRule / disableRule：POST 带 If-Match', async () => {
    responder = (config) => ok(config, { ruleId: '7' });
    await rules.publishRule('7', 6);
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/rules/7/publish');
    expect(last().headers.get('If-Match')).toBe('6');

    await rules.disableRule('7', 7);
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/rules/7/disable');
    expect(last().headers.get('If-Match')).toBe('7');
  });

  it('importRules：POST /api/rules/import {fileId, commit}', async () => {
    responder = (config) =>
      ok(config, { commit: false, canCommit: true, summary: { totalRows: 1 }, rows: [], errors: [], rules: [] });
    await rules.importRules({ fileId: '33', commit: false });
    expect(last().method).toBe('post');
    expect(last().url).toBe('/api/rules/import');
    expect(jsonBody()).toEqual({ fileId: '33', commit: false });

    await rules.importRules({ fileId: '33', commit: true });
    expect(jsonBody()).toEqual({ fileId: '33', commit: true });
  });

  it('fetchRuleTemplateBlob：GET 模板并使用 blob 响应类型', async () => {
    const blob = new Blob(['xlsx-bytes']);
    responder = (config) => ok(config, blob);
    const result = await rules.fetchRuleTemplateBlob();
    expect(result).toBe(blob);
    expect(last().method).toBe('get');
    expect(last().url).toBe('/api/rules/import-template');
    expect(last().responseType).toBe('blob');
  });
});

describe('api/rules 错误转换', () => {
  it('400 RULE-1001 保留 fieldErrors', async () => {
    responder = (config) =>
      problem(config, 400, {
        title: '参数校验失败',
        status: 400,
        detail: '规则校验未通过',
        code: 'SAE-RULE-1001',
        fieldErrors: [
          { field: 'unitPoints', reason: 'FIXED 必须填写单位分值' },
          { field: 'title', reason: '规则名称不能为空' },
        ],
      });
    await expect(rules.createRule({ ...basePayload, ruleCode: 'R-X-001' })).rejects.toMatchObject({
      status: 400,
      code: 'SAE-RULE-1001',
      fieldErrors: [
        { field: 'unitPoints', reason: 'FIXED 必须填写单位分值' },
        { field: 'title', reason: '规则名称不能为空' },
      ],
    });
  });

  it('409 RULE-2002 乐观锁冲突保留 currentVersion', async () => {
    responder = (config) =>
      problem(config, 409, {
        title: '版本冲突',
        status: 409,
        detail: '规则已被他人修改，请刷新后重试',
        code: 'SAE-RULE-2002',
        currentVersion: 3,
      });
    const err = await rules.publishRule('7', 2).catch((e: unknown) => e);
    expect(err).toBeInstanceOf(ApiError);
    expect((err as ApiError).code).toBe('SAE-RULE-2002');
    expect((err as ApiError).currentVersion).toBe(3);
  });
});
