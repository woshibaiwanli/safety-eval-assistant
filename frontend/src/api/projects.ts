import { request } from './http';
import type { EnterpriseProfile, PageResult, Project } from '@/types';

export interface ProjectListQuery {
  page: number;
  pageSize: number;
  keyword?: string;
  industry?: string;
}

export interface CreateProjectPayload {
  name: string;
  code: string;
  industry: string;
  scopeNote?: string;
  startDate?: string | null;
  endDate?: string | null;
}

export interface UpdateProjectPayload {
  name?: string;
  industry?: string;
  scopeNote?: string;
  startDate?: string | null;
  endDate?: string | null;
}

export interface EnterpriseProfilePayload {
  companyName: string;
  industry: string;
  businessTypes: string[];
  scaleNote: string;
  posts: string[];
  equipments: string[];
  systemElements: string[];
  remark: string;
}

function projectUrl(id: string): string {
  return `/api/projects/${encodeURIComponent(id)}`;
}

export function listProjects(query: ProjectListQuery): Promise<PageResult<Project>> {
  const params: Record<string, string | number> = {
    page: query.page,
    pageSize: query.pageSize,
  };
  if (query.keyword) {
    params.keyword = query.keyword;
  }
  if (query.industry) {
    params.industry = query.industry;
  }
  return request<PageResult<Project>>({ url: '/api/projects', method: 'GET', params });
}

export function createProject(payload: CreateProjectPayload): Promise<Project> {
  return request<Project>({ url: '/api/projects', method: 'POST', data: payload });
}

export function getProject(id: string): Promise<Project> {
  return request<Project>({ url: projectUrl(id), method: 'GET' });
}

/** 带 version 的资源更新必须带 If-Match，version 显式传入避免漏锁 */
export function updateProject(id: string, payload: UpdateProjectPayload, version: number): Promise<Project> {
  return request<Project>({
    url: projectUrl(id),
    method: 'PATCH',
    data: payload,
    headers: { 'If-Match': String(version) },
  });
}

export function getEnterpriseProfile(projectId: string): Promise<EnterpriseProfile> {
  return request<EnterpriseProfile>({ url: `${projectUrl(projectId)}/enterprise-profile`, method: 'GET' });
}

export function saveEnterpriseProfile(
  projectId: string,
  payload: EnterpriseProfilePayload,
  version: number,
): Promise<EnterpriseProfile> {
  return request<EnterpriseProfile>({
    url: `${projectUrl(projectId)}/enterprise-profile`,
    method: 'PUT',
    data: payload,
    headers: { 'If-Match': String(version) },
  });
}
