import { request } from './http';
import type { PageResult } from '@/types';
import type { Job } from '@/types/job';
import type {
  FeedbackCreated,
  FeedbackItem,
  FeedbackListQuery,
  FeedbackRequest,
  IndexRequestPayload,
  IndexStatus,
  SearchRequestPayload,
  SearchResponse,
} from '@/types/retrieval';

/**
 * 检索为同步接口（含向量化与 AI 重排），后端最坏情况要等一次模型超时 + 重试，
 * 因此单独把超时放宽到 60s，避免默认 20s 在网络较慢时被前端提前中断。
 */
export const RETRIEVAL_TIMEOUT = 60_000;

/** 标准匹配（F1）：POST /api/retrieval/search */
export function searchClauses(payload: SearchRequestPayload): Promise<SearchResponse> {
  return request<SearchResponse>({
    url: '/api/retrieval/search',
    method: 'POST',
    data: payload,
    timeout: RETRIEVAL_TIMEOUT,
  });
}

/** 检索测试台（ADMIN）：POST /api/retrieval/test，响应额外带 rawScores */
export function testSearch(payload: SearchRequestPayload): Promise<SearchResponse> {
  return request<SearchResponse>({
    url: '/api/retrieval/test',
    method: 'POST',
    data: payload,
    timeout: RETRIEVAL_TIMEOUT,
  });
}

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

/** 提交候选反馈：POST /api/retrieval/feedback → 201 {feedbackId, state} */
export function submitFeedback(payload: FeedbackRequest): Promise<FeedbackCreated> {
  return request<FeedbackCreated>({
    url: '/api/retrieval/feedback',
    method: 'POST',
    data: payload,
  });
}

/** 反馈列表：GET /api/retrieval/feedback（ASSESSOR 恒为本人；ADMIN 默认全部） */
export function listFeedback(query: FeedbackListQuery = {}): Promise<PageResult<FeedbackItem>> {
  const params: Record<string, string | number | boolean> = {};
  if (query.mine !== undefined) {
    params.mine = query.mine;
  }
  if (query.state) {
    params.state = query.state;
  }
  if (query.page !== undefined) {
    params.page = query.page;
  }
  if (query.pageSize !== undefined) {
    params.pageSize = query.pageSize;
  }
  return request<PageResult<FeedbackItem>>({
    url: '/api/retrieval/feedback',
    method: 'GET',
    params,
  });
}
