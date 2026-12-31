/**
 * M9 系统管理（用户管理 / AI 调用记录 / 审计日志）接口类型。
 * 字段严格对齐后端 DTO：
 * - auth/api/dto/{UserDto,CreateUserRequest,UpdateUserRequest,ResetPasswordRequest,UserListQuery}.java
 * - audit/api/AuditEventDto.java、ai/api/dto/{AiCallDto,AiCallDetailDto}.java
 * JSON 驼峰；ID 为字符串；时间为带偏移的 ISO-8601（+08:00）；分页体为 PageResult<T>。
 */

/** 角色（后端 auth/domain/Role）：单租户内部工具只分两类 */
export type UserRole = 'ADMIN' | 'ASSESSOR';

/** 账号状态（后端 auth/domain/UserStatus）：DISABLED 停用后登录被拒，旧会话立即失效 */
export type UserStatus = 'ACTIVE' | 'DISABLED';

/** AI 用途码（后端 ai/api/AiPurpose，与 ai_call_log.purpose 白名单一致） */
export type AiPurpose =
  | 'F1_MATCH'
  | 'F2_INTERPRET'
  | 'F3_EXTRACT'
  | 'F3_NORMALIZE'
  | 'F3_FOLLOWUP'
  | 'F4_SINGLE'
  | 'EMBED_QUERY'
  | 'EMBED_DOC'
  | 'AGENT_CHAT';

/** AI 调用状态（后端 ai_call_log.status：SUCCEEDED / FAILED / TIMEOUT / RUNNING / REJECTED_INSUFFICIENT_EVIDENCE） */
export type AiCallStatus =
  | 'SUCCEEDED'
  | 'FAILED'
  | 'TIMEOUT'
  | 'RUNNING'
  | 'REJECTED_INSUFFICIENT_EVIDENCE';

/** 审计事件大类（后端 audit/api/AuditCategory） */
export type AuditCategory = 'SECURITY' | 'BUSINESS' | 'SYSTEM';

// ---------- 用户管理（/api/admin/users） ----------

/** 用户出参（UserDto；永不包含密码哈希，不含 version） */
export interface UserItem {
  id: string;
  username: string;
  displayName: string;
  /** 后端为单元素数组："ADMIN" 或 "ASSESSOR" */
  roles: UserRole[];
  status: UserStatus;
  mustChangePassword: boolean;
  createdAt: string;
  updatedAt: string;
}

/** 新建用户请求体（CreateUserRequest）：initialPassword 为临时密码，新用户首次登录必须改密 */
export interface CreateUserPayload {
  username: string;
  displayName: string;
  /** 必须且只能包含一个角色 */
  roles: UserRole[];
  initialPassword: string;
}

/** 修改用户请求体（UpdateUserRequest，PATCH）：字段省略表示不改；roles 只允许一个元素 */
export interface UpdateUserPayload {
  displayName?: string;
  roles?: UserRole[];
  status?: UserStatus;
}

/** 管理员重置密码请求体（ResetPasswordRequest）：新密码须满足密码策略 */
export interface ResetPasswordPayload {
  newPassword: string;
}

/** GET /api/admin/users 查询参数（空值不下传） */
export interface UserListQuery {
  page?: number;
  pageSize?: number;
  keyword?: string;
  role?: UserRole | '';
  status?: UserStatus | '';
}

// ---------- 审计日志（/api/audit-events） ----------

/** 审计事件出参（AuditEventDto）；detail 为写入时的 JSON（Map），可能为 null */
export interface AuditEventItem {
  id: string;
  eventCategory: AuditCategory | string;
  eventType: string;
  /** 操作人 ID（后端 Long，前端统一按字符串展示/兜底） */
  actorId: string | null;
  actorUsername: string | null;
  targetType: string | null;
  targetId: string | null;
  summary: string;
  detail: unknown;
  traceId: string | null;
  createdAt: string;
}

/** GET /api/audit-events 查询参数（空值不下传；from/to 为 YYYY-MM-DD 自然日，含端点） */
export interface AuditListQuery {
  page?: number;
  pageSize?: number;
  category?: AuditCategory | '';
  eventType?: string;
  actorId?: string;
  targetType?: string;
  targetId?: string;
  from?: string;
  to?: string;
}

// ---------- AI 调用记录（/api/ai/calls） ----------

/** AI 调用记录列表项（AiCallDto；不含请求/响应摘录，避免列表接口带出大字段） */
export interface AiCallItem {
  aiCallId: string;
  purpose: AiPurpose | string;
  /** 调用人 ID（后端 Long；管理员可见全部，非管理员仅可见本人） */
  actorId: string | null;
  modelName: string | null;
  promptKey: string | null;
  promptVersion: string | null;
  status: AiCallStatus | string;
  cacheHit: boolean;
  retryCount: number;
  promptTokens: number;
  completionTokens: number;
  totalTokens: number;
  durationMs: number;
  errorCode: string | null;
  refType: string | null;
  refId: string | null;
  createdAt: string;
}

/** AI 调用记录详情（AiCallDetailDto）：列表项全部字段 + 请求/响应摘录、错误信息、traceId */
export interface AiCallDetail extends AiCallItem {
  requestExcerpt: string | null;
  responseExcerpt: string | null;
  errorMessage: string | null;
  traceId: string | null;
}

/** GET /api/ai/calls 查询参数（空值不下传） */
export interface AiCallListQuery {
  page?: number;
  pageSize?: number;
  purpose?: AiPurpose | '';
  status?: AiCallStatus | '';
}
