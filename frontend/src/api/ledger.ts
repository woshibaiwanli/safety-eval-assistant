import { http, request } from './http';
import type { AxiosResponse } from 'axios';
import type { PageResult } from '@/types';
import type { LedgerDto, LedgerListQuery, LedgerStats } from '@/types/ledger';

/** 台账：任何登录用户可读 */

function buildLedgerParams(query: LedgerListQuery): Record<string, string | number | boolean> {
  const params: Record<string, string | number | boolean> = {};
  if (query.projectId) {
    params.projectId = query.projectId;
  }
  if (query.from) {
    params.from = query.from;
  }
  if (query.to) {
    params.to = query.to;
  }
  if (query.type) {
    params.type = query.type;
  }
  if (query.severity) {
    params.severity = query.severity;
  }
  if (query.includeVoided !== undefined) {
    params.includeVoided = query.includeVoided;
  }
  if (query.q) {
    params.q = query.q;
  }
  return params;
}

/** 台账列表：GET /api/ledger（默认 includeVoided=false，作废条统计里始终显示） */
export function listLedger(query: LedgerListQuery): Promise<PageResult<LedgerDto>> {
  const params = buildLedgerParams(query);
  if (query.page !== undefined) {
    params.page = query.page;
  }
  if (query.pageSize !== undefined) {
    params.pageSize = query.pageSize;
  }
  return request<PageResult<LedgerDto>>({ url: '/api/ledger', method: 'GET', params });
}

/** 台账统计：GET /api/ledger/stats（同筛选，无分页） */
export function getLedgerStats(query: LedgerListQuery): Promise<LedgerStats> {
  return request<LedgerStats>({ url: '/api/ledger/stats', method: 'GET', params: buildLedgerParams(query) });
}

/**
 * 导出台账 xlsx（blob）：POST /api/ledger/export，body 为同筛选条件。
 * 行数 >1000 → 400 SAE-LEDGER-1002（"超过 1000 行，请缩小筛选范围"）。
 * 返回完整响应：文件名从 Content-Disposition（RFC 5987）解析，二进制取 data。
 */
export async function fetchLedgerExportBlob(query: LedgerListQuery): Promise<AxiosResponse<Blob>> {
  return http.post<Blob>('/api/ledger/export', buildLedgerParams(query), { responseType: 'blob' });
}

