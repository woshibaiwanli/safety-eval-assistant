import { http, request } from './http';
import type { AxiosResponse } from 'axios';
import type { PageResult } from '@/types';
import type { Job } from '@/types/job';
import type {
  BatchPreviewResponse,
  RemediationCreatePayload,
  RemediationDto,
  RemediationListQuery,
  RemediationPatchPayload,
} from '@/types/remediation';

/** AI 生成整改方案为同步接口，与抽取同口径放宽到 60s */
export const REMEDIATION_AI_TIMEOUT = 60_000;

function remediationUrl(id: string): string {
  return `/api/remediations/${encodeURIComponent(id)}`;
}

/**
 * 生成整改方案：POST /api/remediations {issueId, mode?} → 201 RemediationDto。
 * 同一 issue 已有未删除方案 → 409 SAE-REM-2002（"该问题已存在整改方案"）。
 */
export function createRemediation(payload: RemediationCreatePayload): Promise<RemediationDto> {
  return request<RemediationDto>({
    url: '/api/remediations',
    method: 'POST',
    data: payload,
    timeout: REMEDIATION_AI_TIMEOUT,
  });
}

/** 整改方案列表：GET /api/remediations?projectId&mine&page&pageSize */
export function listRemediations(query: RemediationListQuery): Promise<PageResult<RemediationDto>> {
  const params: Record<string, string | number | boolean> = {};
  if (query.projectId) {
    params.projectId = query.projectId;
  }
  if (query.mine !== undefined) {
    params.mine = query.mine;
  }
  if (query.page !== undefined) {
    params.page = query.page;
  }
  if (query.pageSize !== undefined) {
    params.pageSize = query.pageSize;
  }
  return request<PageResult<RemediationDto>>({ url: '/api/remediations', method: 'GET', params });
}

/** 整改方案详情：GET /api/remediations/{id}（含版本列表） */
export function getRemediation(id: string): Promise<RemediationDto> {
  return request<RemediationDto>({ url: remediationUrl(id), method: 'GET' });
}

/** 编辑整改方案：PATCH 带 If-Match（措施数组整体替换，写新版本） */
export function patchRemediation(id: string, payload: RemediationPatchPayload, version: number): Promise<RemediationDto> {
  return request<RemediationDto>({
    url: remediationUrl(id),
    method: 'PATCH',
    data: payload,
    headers: { 'If-Match': String(version) },
  });
}

/**
 * 导出整改方案 docx（blob）：POST /api/remediations/{id}/export。
 * issue 已作废 → 409 SAE-REM-2003；返回完整响应，文件名从 Content-Disposition 解析。
 */
export async function fetchRemediationExportBlob(id: string): Promise<AxiosResponse<Blob>> {
  return http.post<Blob>(`${remediationUrl(id)}/export`, undefined, { responseType: 'blob' });
}

// ---------- M6 批量整改（F4-2） ----------

function batchJobUrl(jobId: string): string {
  return `/api/remediations/batch/${encodeURIComponent(jobId)}`;
}

/** 生成幂等键（UUID）：批量提交的 Idempotency-Key 头必填 */
export function newIdempotencyKey(): string {
  try {
    if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
      return crypto.randomUUID();
    }
  } catch {
    // 非安全上下文下 randomUUID 不可用，退化为时间戳 + 随机串
  }
  return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`;
}

/**
 * 下载批量整改 Excel 模板（blob）：GET /api/remediations/batch/template。
 * 列：问题单ID | 补充说明 | 覆盖责任部门 | 覆盖时限。
 */
export async function fetchBatchTemplateBlob(): Promise<AxiosResponse<Blob>> {
  return http.get<Blob>('/api/remediations/batch/template', { responseType: 'blob' });
}

/**
 * 批量预览：POST /api/remediations/batch/preview {fileId} → 200 BatchPreviewResponse。
 * 同步解析 + 逐行校验，不写库不生成；空文件/无表头 → 400 SAE-REM-1001，
 * 超 200 行 → 400 SAE-REM-1002，docx 无有效段落 → 400 SAE-REM-1001。
 */
export function batchPreview(fileId: string): Promise<BatchPreviewResponse> {
  return request<BatchPreviewResponse>({
    url: '/api/remediations/batch/preview',
    method: 'POST',
    data: { fileId },
  });
}

/**
 * 提交批量任务：POST /api/remediations/batch {fileId} + Idempotency-Key 头（自动生成 UUID）→ 202 JobDto。
 * 存在 ERROR 行 → 400 SAE-REM-1003；并发 RUNNING 批量任务 ≥2 → 400 SAE-REM-1004；
 * 预计调用超当日预算 → 400 SAE-AI-4004。同 key 重复提交返回同一 job。
 */
export function batchSubmit(fileId: string, idempotencyKey: string = newIdempotencyKey()): Promise<Job> {
  return request<Job>({
    url: '/api/remediations/batch',
    method: 'POST',
    data: { fileId },
    headers: { 'Idempotency-Key': idempotencyKey },
  });
}

/**
 * 下载批量任务错误报告 xlsx（blob）：GET /api/remediations/batch/{jobId}/error-report。
 * 无失败行 → 404 SAE-REM-2001。
 */
export async function fetchBatchErrorReportBlob(jobId: string): Promise<AxiosResponse<Blob>> {
  return http.get<Blob>(`${batchJobUrl(jobId)}/error-report`, { responseType: 'blob' });
}

/**
 * 下载批量任务结果导出 xlsx（blob）：GET /api/remediations/batch/{jobId}/result-export。
 * 任务未结束 → 409 SAE-REM-2006。
 */
export async function fetchBatchResultExportBlob(jobId: string): Promise<AxiosResponse<Blob>> {
  return http.get<Blob>(`${batchJobUrl(jobId)}/result-export`, { responseType: 'blob' });
}

/**
 * 行级重试：POST /api/jobs/{jobId}/items/{itemId}/retry → 202 {jobId, itemId}。
 * 仅 FAILED/SKIPPED 行可重试；attempt 超 3 → 400 SAE-JOB-2004。
 */
export function retryJobItem(jobId: string, itemId: string): Promise<{ jobId: string; itemId: string }> {
  return request<{ jobId: string; itemId: string }>({
    url: `/api/jobs/${encodeURIComponent(jobId)}/items/${encodeURIComponent(itemId)}/retry`,
    method: 'POST',
    data: {},
  });
}

/**
 * 批量重试全部失败行：POST /api/jobs/{jobId}/items/retry body {onlyFailed:true} → 202。
 * 约束同单行重试。
 */
export function retryFailedItems(jobId: string): Promise<{ jobId: string; itemId?: string }> {
  return request<{ jobId: string; itemId?: string }>({
    url: `/api/jobs/${encodeURIComponent(jobId)}/items/retry`,
    method: 'POST',
    data: { onlyFailed: true },
  });
}
