import type { TagType } from './kb';
import type { AiCallStatus, AiPurpose, AuditCategory, UserRole, UserStatus } from '@/types/system';

/** 下拉项 / 标签映射的通用形态：value 为后端枚举码，label 为中文名，type 用于 el-tag 颜色 */
export interface SystemOption<T extends string = string> {
  value: T;
  label: string;
  type?: TagType;
}

/** 角色：ADMIN 管理员 / ASSESSOR 评估员 */
export const USER_ROLES: SystemOption<UserRole>[] = [
  { value: 'ADMIN', label: '管理员', type: 'warning' },
  { value: 'ASSESSOR', label: '评估员', type: 'info' },
];

/** 账号状态：ACTIVE 启用 / DISABLED 停用 */
export const USER_STATUSES: SystemOption<UserStatus>[] = [
  { value: 'ACTIVE', label: '启用', type: 'success' },
  { value: 'DISABLED', label: '停用', type: 'info' },
];

/** AI 用途码（与后端 AiPurpose 枚举一一对应） */
export const AI_PURPOSES: SystemOption<AiPurpose>[] = [
  { value: 'F1_MATCH', label: '条款匹配' },
  { value: 'F2_INTERPRET', label: '条款解读' },
  { value: 'F3_EXTRACT', label: '要素抽取' },
  { value: 'F3_NORMALIZE', label: '文本规范化' },
  { value: 'F3_FOLLOWUP', label: '追问润色' },
  { value: 'F4_SINGLE', label: '整改方案' },
  { value: 'EMBED_QUERY', label: '查询向量化' },
  { value: 'EMBED_DOC', label: '文档向量化' },
  { value: 'AGENT_CHAT', label: '智能助手对话' },
];

/** AI 调用状态（与 ai_call_log.status 白名单一致；RUNNING 为查询接口允许的在途状态） */
export const AI_CALL_STATUSES: SystemOption<AiCallStatus>[] = [
  { value: 'SUCCEEDED', label: '成功', type: 'success' },
  { value: 'FAILED', label: '失败', type: 'danger' },
  { value: 'TIMEOUT', label: '超时', type: 'warning' },
  { value: 'RUNNING', label: '运行中', type: 'warning' },
  { value: 'REJECTED_INSUFFICIENT_EVIDENCE', label: '证据不足未调用模型', type: 'info' },
];

/** 审计事件大类：SECURITY 安全 / BUSINESS 业务 / SYSTEM 系统 */
export const AUDIT_CATEGORIES: SystemOption<AuditCategory>[] = [
  { value: 'SECURITY', label: '安全', type: 'warning' },
  { value: 'BUSINESS', label: '业务', type: 'success' },
  { value: 'SYSTEM', label: '系统', type: 'info' },
];

const DASH = '—';

function findOption<T extends string>(
  options: readonly SystemOption<T>[],
  value: string | null | undefined,
): SystemOption<T> | null {
  if (!value) {
    return null;
  }
  return options.find((item) => item.value === value) ?? null;
}

function formatOption<T extends string>(options: readonly SystemOption<T>[], value: string | null | undefined): string {
  const found = findOption(options, value);
  if (found) {
    return found.label;
  }
  return value ? value : DASH;
}

function optionTagType<T extends string>(options: readonly SystemOption<T>[], value: string | null | undefined): TagType {
  const found = findOption(options, value);
  return found?.type ?? 'info';
}

/** 角色中文名：未知值原样返回，空值 — */
export function formatUserRole(role: string | null | undefined): string {
  return formatOption(USER_ROLES, role);
}

export function userRoleTagType(role: string | null | undefined): TagType {
  return optionTagType(USER_ROLES, role);
}

/** 账号状态中文名 */
export function formatUserStatus(status: string | null | undefined): string {
  return formatOption(USER_STATUSES, status);
}

export function userStatusTagType(status: string | null | undefined): TagType {
  return optionTagType(USER_STATUSES, status);
}

/** AI 用途中文名 */
export function formatAiPurpose(purpose: string | null | undefined): string {
  return formatOption(AI_PURPOSES, purpose);
}

/** AI 调用状态中文名 */
export function formatAiCallStatus(status: string | null | undefined): string {
  return formatOption(AI_CALL_STATUSES, status);
}

export function aiCallStatusTagType(status: string | null | undefined): TagType {
  return optionTagType(AI_CALL_STATUSES, status);
}

/** 审计大类中文名 */
export function formatAuditCategory(category: string | null | undefined): string {
  return formatOption(AUDIT_CATEGORIES, category);
}

export function auditCategoryTagType(category: string | null | undefined): TagType {
  return optionTagType(AUDIT_CATEGORIES, category);
}

/** 整数加千分位（不依赖运行环境 locale，保证测试与展示一致） */
function withThousands(value: number): string {
  const text = String(Math.trunc(Math.abs(value)));
  const grouped = text.replace(/\B(?=(\d{3})+(?!\d))/g, ',');
  return value < 0 ? `-${grouped}` : grouped;
}

/** token 数展示：整数千分位；空值/非法值 — */
export function formatTokens(value: number | string | null | undefined): string {
  if (value === null || value === undefined || value === '') {
    return DASH;
  }
  const num = typeof value === 'number' ? value : Number(value);
  if (!Number.isFinite(num)) {
    return DASH;
  }
  return withThousands(num);
}

/** 耗时展示：<1000ms 显示 "850 ms"；≥1000ms 显示 "1.23 s"；空值/非法值 — */
export function formatDurationMs(value: number | string | null | undefined): string {
  if (value === null || value === undefined || value === '') {
    return DASH;
  }
  const num = typeof value === 'number' ? value : Number(value);
  if (!Number.isFinite(num) || num < 0) {
    return DASH;
  }
  if (num < 1000) {
    return `${Math.round(num)} ms`;
  }
  return `${(num / 1000).toFixed(2)} s`;
}

/** 操作人展示：优先用户名，其次 ID（后端 Long 可能以数字返回，统一转字符串），都空则 — */
export function formatAuditActor(actor: {
  actorUsername?: string | null;
  actorId?: string | number | null;
}): string {
  if (actor.actorUsername) {
    return actor.actorUsername;
  }
  if (actor.actorId === null || actor.actorId === undefined || actor.actorId === '') {
    return DASH;
  }
  return String(actor.actorId);
}

/**
 * 审计 detail / AI 摘录的 JSON 美化（2 空格缩进）。
 * - null/undefined → —
 * - 字符串：若本身是 JSON 文本则解析后美化，否则原样返回（如纯文本摘要）
 * - 对象/数组：序列化；序列化失败（循环引用等）退化为 String(value)
 */
export function prettyJson(value: unknown): string {
  if (value === null || value === undefined) {
    return DASH;
  }
  if (typeof value === 'string') {
    const trimmed = value.trim();
    if (!trimmed) {
      return DASH;
    }
    try {
      return JSON.stringify(JSON.parse(trimmed), null, 2) ?? trimmed;
    } catch {
      return value;
    }
  }
  if (typeof value === 'number' || typeof value === 'boolean') {
    return String(value);
  }
  try {
    return JSON.stringify(value, null, 2) ?? String(value);
  } catch {
    return String(value);
  }
}
