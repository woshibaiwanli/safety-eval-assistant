/**
 * M5 单条整改方案（F4-1）接口类型，字段与 `.workbuddy/tmp/m5-spec.md` §B4 的 RemediationDto 对应。
 */

/** 方案模式：正式 / 草稿参考（未入台账） */
export type RemediationMode = 'LIVE' | 'DRAFT_REFERENCE';

/** 措施来源 */
export type MeasureSource = 'BASED_ON_FACT' | 'AI_SUGGESTION';

/** 单条措施（F4Measure），三个措施块共用结构 */
export interface RemediationMeasure {
  action: string;
  object: string;
  degree?: string | null;
  owner: string;
  deadline: string;
  verification: string;
  sourceLabel?: MeasureSource | string | null;
}

/** 版本历史条目 */
export interface RemediationVersionInfo {
  version: number;
  changeNote: string | null;
  createdAt: string;
  createdBy: string;
}

/** 关联问题单的摘要（快照） */
export interface RemediationIssueSummary {
  state: string;
  normalizedText: string | null;
  clauseNo: string | null;
  ruleCode: string | null;
  points: number | null;
  severity: string | null;
}

/** 整改方案详情（RemediationDto） */
export interface RemediationDto {
  remediationId: string;
  issueId: string;
  projectId: string;
  mode: RemediationMode | string;
  draftReference: boolean;
  issue: RemediationIssueSummary;
  corrective: RemediationMeasure[];
  preventive: RemediationMeasure[];
  extraMeasures: RemediationMeasure[];
  currentVersion: number;
  versions: RemediationVersionInfo[];
  aiCallId: string | null;
  promptVersion: string | null;
  modelId: string | null;
  exportedAt: string | null;
  exportedVersion: number | null;
  version: number;
  createdBy: string;
  createdAt: string;
  updatedAt: string;
}

/** POST /api/remediations 请求体；mode 缺省由问题单状态推导 */
export interface RemediationCreatePayload {
  issueId: string;
  mode?: RemediationMode;
}

/** GET /api/remediations 查询参数 */
export interface RemediationListQuery {
  projectId?: string;
  mine?: boolean;
  page?: number;
  pageSize?: number;
}

/** PATCH /api/remediations/{id} 请求体：数组整体替换 + 变更说明 */
export interface RemediationPatchPayload {
  corrective: RemediationMeasure[];
  preventive: RemediationMeasure[];
  extraMeasures: RemediationMeasure[];
  changeNote?: string;
}
