import { request } from './http';
import type { PageResult } from '@/types';
import type {
  AiCallDetail,
  AiCallItem,
  AiCallListQuery,
  AuditEventItem,
  AuditListQuery,
  CreateUserPayload,
  ResetPasswordPayload,
  UpdateUserPayload,
  UserItem,
  UserListQuery,
} from '@/types/system';

/**
 * M9 系统管理接口（仅 ADMIN，后端 @PreAuthorize 拦截）：
 * 用户管理 /api/admin/users、审计日志 /api/audit-events、AI 调用记录 /api/ai/calls。
 * 约定：空字符串 / undefined 的查询参数一律不下传；错误由 api/http.ts 拦截器归一化为 ApiError，此处不吞错。
 */

type QueryParams = Record<string, string | number>;

function userUrl(id: string): string {
  return `/api/admin/users/${encodeURIComponent(id)}`;
}

/** 用户列表：GET /api/admin/users?page&pageSize&keyword&role&status → PageResult<UserItem> */
export function listUsers(query: UserListQuery = {}): Promise<PageResult<UserItem>> {
  const params: QueryParams = {};
  if (query.page !== undefined) {
    params.page = query.page;
  }
  if (query.pageSize !== undefined) {
    params.pageSize = query.pageSize;
  }
  const keyword = query.keyword?.trim();
  if (keyword) {
    params.keyword = keyword;
  }
  if (query.role) {
    params.role = query.role;
  }
  if (query.status) {
    params.status = query.status;
  }
  return request<PageResult<UserItem>>({ url: '/api/admin/users', method: 'GET', params });
}

/**
 * 新建用户：POST /api/admin/users → 201 UserItem。
 * initialPassword 为临时密码（须满足密码策略），新用户首次登录必须改密；用户名重复 → 409 SAE-AUTH-2004。
 */
export function createUser(payload: CreateUserPayload): Promise<UserItem> {
  return request<UserItem>({ url: '/api/admin/users', method: 'POST', data: payload });
}

/** 修改用户（显示名 / 角色 / 状态）：PATCH /api/admin/users/{id} → UserItem；字段省略表示不改 */
export function updateUser(id: string, payload: UpdateUserPayload): Promise<UserItem> {
  return request<UserItem>({ url: userUrl(id), method: 'PATCH', data: payload });
}

/**
 * 重置用户密码：POST /api/admin/users/{id}/reset-password {newPassword} → 204 无响应体。
 * 重置后该用户旧会话立即失效且下次登录必须改密；新密码不合策略 → 400 SAE-AUTH-1002。
 */
export async function resetUserPassword(id: string, newPassword: string): Promise<void> {
  const payload: ResetPasswordPayload = { newPassword };
  await request<void>({ url: `${userUrl(id)}/reset-password`, method: 'POST', data: payload });
}

/** 审计日志：GET /api/audit-events?page&pageSize&category&eventType&actorId&targetType&targetId&from&to */
export function listAuditEvents(query: AuditListQuery = {}): Promise<PageResult<AuditEventItem>> {
  const params: QueryParams = {};
  if (query.page !== undefined) {
    params.page = query.page;
  }
  if (query.pageSize !== undefined) {
    params.pageSize = query.pageSize;
  }
  if (query.category) {
    params.category = query.category;
  }
  const eventType = query.eventType?.trim();
  if (eventType) {
    params.eventType = eventType;
  }
  const actorId = query.actorId?.trim();
  if (actorId) {
    params.actorId = actorId;
  }
  const targetType = query.targetType?.trim();
  if (targetType) {
    params.targetType = targetType;
  }
  const targetId = query.targetId?.trim();
  if (targetId) {
    params.targetId = targetId;
  }
  if (query.from) {
    params.from = query.from;
  }
  if (query.to) {
    params.to = query.to;
  }
  return request<PageResult<AuditEventItem>>({ url: '/api/audit-events', method: 'GET', params });
}

/** AI 调用记录列表：GET /api/ai/calls?page&pageSize&purpose&status → PageResult<AiCallItem>（不含摘录） */
export function listAiCalls(query: AiCallListQuery = {}): Promise<PageResult<AiCallItem>> {
  const params: QueryParams = {};
  if (query.page !== undefined) {
    params.page = query.page;
  }
  if (query.pageSize !== undefined) {
    params.pageSize = query.pageSize;
  }
  if (query.purpose) {
    params.purpose = query.purpose;
  }
  if (query.status) {
    params.status = query.status;
  }
  return request<PageResult<AiCallItem>>({ url: '/api/ai/calls', method: 'GET', params });
}

/** AI 调用记录详情：GET /api/ai/calls/{aiCallId} → AiCallDetail（含请求/响应摘录、错误信息、traceId） */
export function getAiCall(aiCallId: string): Promise<AiCallDetail> {
  return request<AiCallDetail>({ url: `/api/ai/calls/${encodeURIComponent(aiCallId)}`, method: 'GET' });
}
