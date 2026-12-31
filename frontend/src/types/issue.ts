/**
 * M5 问题单模块（F3）接口类型，字段与 `.workbuddy/tmp/m5-spec.md` §B1 的 IssueDto 一一对应：
 * JSON 驼峰、ID 一律字符串、时间为带偏移的 ISO-8601；枚举值为大写下划线。
 */

/** 问题单状态（与 issue.state CHECK 约束一致） */
export type IssueState =
  | 'DRAFT'
  | 'PENDING_FACTS'
  | 'AI_GENERATED'
  | 'PENDING_REVIEW'
  | 'CONFIRMED'
  | 'REJECTED'
  | 'VOIDED';

/** 证据状态 */
export type EvidenceStatus = 'PENDING_EVIDENCE' | 'COMPLETE';

/** 扣分状态 */
export type PointsState = 'CALCULATED' | 'PENDING_MANUAL' | 'PENDING_SUPPLEMENT' | 'MANUAL_ADJUSTED';

/** 槽位来源 */
export type SlotSource = 'USER_INPUT' | 'FOLLOW_UP' | 'ENTERPRISE_PROFILE';

/** 追问输入类型 */
export type FollowupInputType = 'DATE' | 'TEXT' | 'NUMBER' | 'SELECT';

/** 六要素槽位（缺失槽 value/source 为 null） */
export interface IssueSlot {
  key: string;
  label: string;
  value: string | null;
  unit: string | null;
  source: SlotSource | string | null;
  explicit: boolean;
}

/** 追问项（SELECT 时 options 为逗号分隔字符串，可空） */
export interface IssueFollowup {
  field: string;
  label: string;
  why: string;
  inputType: FollowupInputType | string;
  required: boolean;
  options: string | null;
}

/** 已挂用的条款摘要 */
export interface IssueClauseRef {
  clauseId: string;
  clauseNo: string;
  title: string;
  standardNo: string;
  versionLabel: string;
  effectStatus: string;
}

/** 已挂用的评分规则摘要 */
export interface IssueRuleRef {
  ruleId: string;
  ruleCode: string;
  ruleVersion: number;
  title: string;
  unit: string;
  scoreMode: string;
  unitPrice: number | null;
  lower: number | null;
  upper: number | null;
  cap: number | null;
  level: string;
  severity: string;
}

/** 证据条目 */
export interface IssueEvidence {
  no: number;
  description: string;
  addedAt: string;
}

/** 问题单详情（IssueDto） */
export interface IssueDto {
  issueId: string;
  projectId: string;
  state: IssueState | string;
  evidenceStatus: EvidenceStatus | string;
  inputText: string;
  slots: IssueSlot[];
  followups: IssueFollowup[];
  normalizedText: string | null;
  placeholders: string[];
  clause: IssueClauseRef | null;
  rule: IssueRuleRef | null;
  quantity: number | null;
  unit: string | null;
  points: number | null;
  pointsState: PointsState | string;
  calculation: string | null;
  missing: string[];
  evidence: IssueEvidence[];
  pendingEvidence: string[];
  sourceIssueId: string | null;
  rejectReason: string | null;
  voidReason: string | null;
  confirmedAt: string | null;
  version: number;
  createdBy: string;
  createdAt: string;
  updatedAt: string;
}

/** GET /api/issues 查询参数；state 支持逗号分隔多值 */
export interface IssueListQuery {
  state?: string;
  projectId?: string;
  mine?: boolean;
  q?: string;
  page?: number;
  pageSize?: number;
}

/** POST /api/issues 请求体 */
export interface IssueCreatePayload {
  projectId: string;
  inputText: string;
}

/** POST /api/issues/{id}/supplement 的单项回答 */
export interface SupplementAnswer {
  field: string;
  value: string;
  unit?: string;
}

/** POST /api/issues/{id}/supplement 请求体 */
export interface IssueSupplementPayload {
  answers: SupplementAnswer[];
  saveAsDraft?: boolean;
}

/** PATCH /api/issues/{id} 请求体；slots 键 = 槽 key，人工填写 → source=USER_INPUT */
export interface IssuePatchPayload {
  slots?: Record<string, { value?: string | null; unit?: string | null }>;
  normalizedText?: string;
  clauseId?: string | null;
  ruleId?: string | null;
  quantity?: number | null;
  unit?: string | null;
}

/** POST /api/issues/{id}/score/manual 请求体；RANGE 用 selectedPoints，须在区间内 */
export interface IssueScoreManualPayload {
  points?: number | null;
  selectedPoints?: number | null;
  reason: string;
}

/** POST /api/issues/{id}/confirm 响应：IssueDto + 台账回执 */
export interface IssueConfirmResponse extends IssueDto {
  ledgerId: string;
  pendingEvidence: string[];
  /** Idempotency-Key 命中重放时为 true */
  replayed?: boolean;
}

/** 时间轴条目（audit_event 聚合 + ai_call_log） */
export interface IssueTimelineItem {
  at: string;
  type: string;
  actor: string;
  summary: string;
  before?: string | null;
  after?: string | null;
}
