/**
 * M1 手写最小类型，字段与后端契约（Problem Details / CurrentUser / Project / EnterpriseProfile）对齐。
 * TODO: M3 起由 openapi-typescript 从 docs/api/openapi.yaml 生成后替换为别名。
 */

/** 角色：M1 实际一人一个角色 */
export type Role = 'ADMIN' | 'ASSESSOR';

export interface CurrentUser {
  userId: string;
  username: string;
  displayName: string;
  roles: Role[];
  mustChangePassword: boolean;
  sessionEpoch: number;
}

export interface Project {
  id: string;
  name: string;
  code: string;
  industry: string;
  scopeNote: string;
  startDate: string | null;
  endDate: string | null;
  enterpriseProfileId: string;
  enterpriseProfileVersion: number;
  version: number;
  createdAt: string;
  updatedAt: string;
}

export interface EnterpriseProfile {
  id: string;
  projectId: string;
  companyName: string;
  industry: string;
  businessTypes: string[];
  scaleNote: string;
  posts: string[];
  equipments: string[];
  systemElements: string[];
  remark: string;
  missingFields: string[];
  version: number;
  updatedAt: string;
}

export interface PageResult<T> {
  items: T[];
  page: number;
  pageSize: number;
  total: number;
  totalPages: number;
}

/** Problem Details 里的字段级错误 */
export interface FieldError {
  field: string;
  rejectedValue?: unknown;
  reason: string;
}

/** RFC 7807 扩展体（后端统一错误契约） */
export interface ProblemDetails {
  type?: string;
  title?: string;
  status?: number;
  detail?: string;
  instance?: string;
  code?: string;
  traceId?: string;
  fieldErrors?: FieldError[];
  /** 仅 409 版本冲突时出现 */
  currentVersion?: number;
}

export interface DictionaryItem {
  code: string;
  label: string;
}

/** GET /api/meta/dictionaries 的返回结构（M1 只做最小镜像，暂不展示业务字典） */
export interface Dictionaries {
  issueStates: DictionaryItem[];
  scoreStates: DictionaryItem[];
  aiStatuses: DictionaryItem[];
  levels: DictionaryItem[];
  fieldSources: DictionaryItem[];
  purposes: DictionaryItem[];
  degradeReasons: DictionaryItem[];
  suggestedActions: DictionaryItem[];
  timeLimits: DictionaryItem[];
}
