import { request } from './http';
import type { PageResult } from '@/types';
import type {
  IssueConfirmResponse,
  IssueCreatePayload,
  IssueDto,
  IssueListQuery,
  IssuePatchPayload,
  IssueScoreManualPayload,
  IssueSupplementPayload,
  IssueTimelineItem,
  SupplementAnswer,
} from '@/types/issue';

/**
 * AI 抽取为同步接口，与检索同口径：后端最坏情况要等一次模型超时 + 重试，
 * 单独放宽到 60s，避免默认 20s 被前端提前中断。
 */
export const ISSUE_AI_TIMEOUT = 60_000;

/** 生成幂等键（确认/作废/复制用）；非安全上下文退化为时间戳 + 随机串 */
export function newIdempotencyKey(): string {
  try {
    if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
      return crypto.randomUUID();
    }
  } catch {
    // 退化为下方时间戳方案
  }
  return `idem-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 12)}`;
}

function issueUrl(id: string): string {
  return `/api/issues/${encodeURIComponent(id)}`;
}

function withIdempotency(headers: Record<string, string>, key?: string): Record<string, string> {
  if (key) {
    return { ...headers, 'Idempotency-Key': key };
  }
  return headers;
}

/** 新建问题单：POST /api/issues → 201 IssueDto（state=DRAFT） */
export function createIssue(payload: IssueCreatePayload): Promise<IssueDto> {
  return request<IssueDto>({ url: '/api/issues', method: 'POST', data: payload });
}

/** 同步执行 AI 抽取：POST /api/issues/{id}/extract → IssueDto */
export function extractIssue(id: string): Promise<IssueDto> {
  return request<IssueDto>({ url: `${issueUrl(id)}/extract`, method: 'POST', timeout: ISSUE_AI_TIMEOUT });
}

/** 追问回答（可只填部分）：POST /api/issues/{id}/supplement → IssueDto */
export function supplementIssue(id: string, payload: IssueSupplementPayload): Promise<IssueDto> {
  return request<IssueDto>({ url: `${issueUrl(id)}/supplement`, method: 'POST', data: payload });
}

/** 问题单列表：GET /api/issues?state&projectId&mine&q&page&pageSize（state 支持逗号分隔多值） */
export function listIssues(query: IssueListQuery): Promise<PageResult<IssueDto>> {
  const params: Record<string, string | number | boolean> = {};
  if (query.state) {
    params.state = query.state;
  }
  if (query.projectId) {
    params.projectId = query.projectId;
  }
  if (query.mine !== undefined) {
    params.mine = query.mine;
  }
  if (query.q) {
    params.q = query.q;
  }
  if (query.page !== undefined) {
    params.page = query.page;
  }
  if (query.pageSize !== undefined) {
    params.pageSize = query.pageSize;
  }
  return request<PageResult<IssueDto>>({ url: '/api/issues', method: 'GET', params });
}

/** 问题单详情：GET /api/issues/{id} */
export function getIssue(id: string): Promise<IssueDto> {
  return request<IssueDto>({ url: issueUrl(id), method: 'GET' });
}

/** 编辑问题单：PATCH 带 If-Match（规范文本/条款/规则/数量等变更触发重算） */
export function patchIssue(id: string, payload: IssuePatchPayload, version: number): Promise<IssueDto> {
  return request<IssueDto>({
    url: issueUrl(id),
    method: 'PATCH',
    data: payload,
    headers: { 'If-Match': String(version) },
  });
}

/** 人工核定扣分（RANGE 区间选择 / 覆盖调分）：POST /api/issues/{id}/score/manual */
export function scoreManualIssue(id: string, payload: IssueScoreManualPayload): Promise<IssueDto> {
  return request<IssueDto>({ url: `${issueUrl(id)}/score/manual`, method: 'POST', data: payload });
}

/** 提交复核：POST /api/issues/{id}/submit-review → PENDING_REVIEW */
export function submitReviewIssue(id: string): Promise<IssueDto> {
  return request<IssueDto>({ url: `${issueUrl(id)}/submit-review`, method: 'POST' });
}

/** 确认入台账：POST /api/issues/{id}/confirm（可选 Idempotency-Key，24h 重放） */
export function confirmIssue(id: string, idempotencyKey?: string): Promise<IssueConfirmResponse> {
  return request<IssueConfirmResponse>({
    url: `${issueUrl(id)}/confirm`,
    method: 'POST',
    headers: withIdempotency({}, idempotencyKey),
  });
}

/** 驳回：POST /api/issues/{id}/reject {reason}（仅 PENDING_REVIEW） */
export function rejectIssue(id: string, reason: string): Promise<IssueDto> {
  return request<IssueDto>({ url: `${issueUrl(id)}/reject`, method: 'POST', data: { reason } });
}

/** 作废：POST /api/issues/{id}/void {reason}（仅 CONFIRMED；可选 Idempotency-Key） */
export function voidIssue(id: string, reason: string, idempotencyKey?: string): Promise<IssueDto> {
  return request<IssueDto>({
    url: `${issueUrl(id)}/void`,
    method: 'POST',
    data: { reason },
    headers: withIdempotency({}, idempotencyKey),
  });
}

/** 复制为新草稿：POST /api/issues/{id}/copy → 201 新 IssueDto（可选 Idempotency-Key） */
export function copyIssue(id: string, idempotencyKey?: string): Promise<IssueDto> {
  return request<IssueDto>({
    url: `${issueUrl(id)}/copy`,
    method: 'POST',
    headers: withIdempotency({}, idempotencyKey),
  });
}

/** 后补证据：POST /api/issues/{id}/evidence {items:[{description}]}（1..10，每条 ≤200 字） */
export function addIssueEvidence(id: string, items: SupplementAnswer[] | { description: string }[]): Promise<IssueDto> {
  return request<IssueDto>({ url: `${issueUrl(id)}/evidence`, method: 'POST', data: { items } });
}

/** 时间轴：GET /api/issues/{id}/timeline（audit_event 聚合 + ai_call_log） */
export function getIssueTimeline(id: string): Promise<IssueTimelineItem[]> {
  return request<IssueTimelineItem[]>({ url: `${issueUrl(id)}/timeline`, method: 'GET' });
}
