import { http, request } from './http';
import { saveBlob } from './files';
import type { PageResult } from '@/types';
import type { RuleImportResult, RuleLevel, RulePayload, RuleState, ScoringRule } from '@/types/rule';

export interface RuleListQuery {
  page: number;
  pageSize: number;
  keyword?: string;
  state?: RuleState;
  level?: RuleLevel;
  /** M5 问题单挂用规则：按条款过滤已发布现行规则 */
  clauseId?: string;
}

export function listRules(query: RuleListQuery): Promise<PageResult<ScoringRule>> {
  const params: Record<string, string | number> = {
    page: query.page,
    pageSize: query.pageSize,
  };
  if (query.keyword) {
    params.keyword = query.keyword;
  }
  if (query.state) {
    params.state = query.state;
  }
  if (query.level) {
    params.level = query.level;
  }
  if (query.clauseId) {
    params.clauseId = query.clauseId;
  }
  return request<PageResult<ScoringRule>>({ url: '/api/rules', method: 'GET', params });
}

export function createRule(payload: RulePayload): Promise<ScoringRule> {
  return request<ScoringRule>({ url: '/api/rules', method: 'POST', data: payload });
}

export function getRule(ruleId: string): Promise<ScoringRule> {
  return request<ScoringRule>({ url: `/api/rules/${encodeURIComponent(ruleId)}`, method: 'GET' });
}

/** 规则 PATCH：提交全部可编辑字段，null 表示清空；必须带 If-Match */
export function updateRule(ruleId: string, payload: RulePayload, version: number): Promise<ScoringRule> {
  return request<ScoringRule>({
    url: `/api/rules/${encodeURIComponent(ruleId)}`,
    method: 'PATCH',
    data: payload,
    headers: { 'If-Match': String(version) },
  });
}

export function deleteRule(ruleId: string, version: number): Promise<void> {
  return request<void>({
    url: `/api/rules/${encodeURIComponent(ruleId)}`,
    method: 'DELETE',
    headers: { 'If-Match': String(version) },
  });
}

/** 基于已有规则新建草稿版本（ruleVersion = max + 1） */
export function newRuleVersion(ruleId: string): Promise<ScoringRule> {
  return request<ScoringRule>({
    url: `/api/rules/${encodeURIComponent(ruleId)}/new-version`,
    method: 'POST',
  });
}

export function publishRule(ruleId: string, version: number): Promise<ScoringRule> {
  return request<ScoringRule>({
    url: `/api/rules/${encodeURIComponent(ruleId)}/publish`,
    method: 'POST',
    headers: { 'If-Match': String(version) },
  });
}

export function disableRule(ruleId: string, version: number): Promise<ScoringRule> {
  return request<ScoringRule>({
    url: `/api/rules/${encodeURIComponent(ruleId)}/disable`,
    method: 'POST',
    headers: { 'If-Match': String(version) },
  });
}

export interface RuleImportPayload {
  fileId: string;
  commit: boolean;
}

/** 导入预览（commit=false）或确认导入（commit=true）；fileId 来自 POST /api/files?kind=RULE_IMPORT */
export function importRules(payload: RuleImportPayload): Promise<RuleImportResult> {
  return request<RuleImportResult>({ url: '/api/rules/import', method: 'POST', data: payload });
}

/** 只取模板二进制，便于单测与后续自定义保存文件名 */
export async function fetchRuleTemplateBlob(): Promise<Blob> {
  const response = await http.get<Blob>('/api/rules/import-template', { responseType: 'blob' });
  return response.data;
}

/** 下载规则导入模板（.xlsx） */
export async function downloadRuleTemplate(): Promise<void> {
  const blob = await fetchRuleTemplateBlob();
  saveBlob(blob, 'rule-import-template.xlsx');
}
