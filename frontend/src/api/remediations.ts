import { http, request } from './http';
import type { AxiosResponse } from 'axios';
import type { PageResult } from '@/types';
import type {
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
