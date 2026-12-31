import { request } from './http';
import type { Job } from '@/types/job';
import type { IndexRequestPayload, IndexStatus } from '@/types/kb';

/** 索引状态（ADMIN）：GET /api/retrieval/status */
export function getRetrievalStatus(): Promise<IndexStatus> {
  return request<IndexStatus>({
    url: '/api/retrieval/status',
    method: 'GET',
  });
}

/**
 * 提交索引重建任务（ADMIN）：POST /api/retrieval/index → 202 JobDto。
 * 可选 Idempotency-Key：同 key 重复提交由后端返回同一个任务。
 */
export function requestIndex(payload: IndexRequestPayload, idempotencyKey?: string): Promise<Job> {
  const headers: Record<string, string> = {};
  if (idempotencyKey) {
    headers['Idempotency-Key'] = idempotencyKey;
  }
  return request<Job>({
    url: '/api/retrieval/index',
    method: 'POST',
    data: payload,
    headers,
  });
}
