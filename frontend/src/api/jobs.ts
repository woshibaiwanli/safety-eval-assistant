import { request } from './http';
import type { Job } from '@/types/job';
import type { PageResult } from '@/types';

export interface JobListQuery {
  page: number;
  pageSize: number;
  state?: string;
  type?: string;
}

export function getJob(jobId: string): Promise<Job> {
  return request<Job>({ url: `/api/jobs/${encodeURIComponent(jobId)}`, method: 'GET' });
}

export function listJobs(query: JobListQuery): Promise<PageResult<Job>> {
  const params: Record<string, string | number> = {
    page: query.page,
    pageSize: query.pageSize,
  };
  if (query.state) {
    params.state = query.state;
  }
  if (query.type) {
    params.type = query.type;
  }
  return request<PageResult<Job>>({ url: '/api/jobs', method: 'GET', params });
}

export function cancelJob(jobId: string, reason?: string): Promise<Job> {
  return request<Job>({
    url: `/api/jobs/${encodeURIComponent(jobId)}/cancel`,
    method: 'POST',
    data: reason ? { reason } : {},
  });
}
