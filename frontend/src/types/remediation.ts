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

// ---------- M6 批量整改（F4-2） ----------

/** 批量预览行状态：OK=可处理、ERROR=错误、SKIP=跳过（该问题单已有方案） */
export type BatchRowStatus = 'OK' | 'ERROR' | 'SKIP';

/** 预览行校验错误（列名 + 原因） */
export interface BatchPreviewRowError {
  column: string;
  reason: string;
}

/** 批量预览单行：对应 xlsx/docx 的一行数据与校验结果 */
export interface BatchPreviewRow {
  rowNo: number;
  issueId: string | null;
  supplement: string | null;
  ownerOverride: string | null;
  deadlineOverride: string | null;
  /** 问题单当前状态（ERROR/SKIP 行可能缺失） */
  issueState: string | null;
  status: BatchRowStatus | string;
  errors: BatchPreviewRowError[];
}

/** 当日 AI 调用预算快照 */
export interface BatchPreviewBudget {
  dailyCallLimit: number;
  usedToday: number;
  enough: boolean;
}

/** POST /api/remediations/batch/preview 响应：同步解析 + 逐行校验（不写库不生成） */
export interface BatchPreviewResponse {
  fileId: string;
  /** XLSX | DOCX */
  format: string;
  totalRows: number;
  validRows: number;
  invalidRows: number;
  /** 每行一次 AI 调用的预计总量 */
  estimatedCalls: number;
  budget: BatchPreviewBudget;
  rows: BatchPreviewRow[];
  /** docx 段落识别告警等非阻断提示 */
  warnings: string[];
}

/** 批量任务完成后的 result 统计（job.result） */
export interface BatchJobResult {
  succeeded: number;
  failed: number;
  skipped: number;
  total: number;
}
