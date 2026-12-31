/**
 * M5 复核台账模块接口类型，字段与 `.workbuddy/tmp/m5-spec.md` §B3 的 LedgerDto / StatsDto 对应。
 */

/** 问题类型（演示字典三类） */
export type IssueType = 'COMPLIANCE' | 'MANAGEMENT' | 'SITE';

/** 严重等级（与问题单 severity 一致） */
export type Severity = 'GENERAL' | 'IMPORTANT' | 'SEVERE';

/** 台账行（LedgerDto） */
export interface LedgerDto {
  ledgerId: string;
  issueId: string;
  issueState: string;
  projectId: string;
  confirmedAt: string;
  voidedAt: string | null;
  voidReason: string | null;
  issueType: IssueType | string | null;
  severity: Severity | string | null;
  clauseNo: string | null;
  ruleCode: string | null;
  points: number | null;
  pointsState: string;
  evidenceStatus: string;
  normalizedText: string | null;
}

/** GET /api/ledger 查询参数；默认 includeVoided=false */
export interface LedgerListQuery {
  projectId?: string;
  from?: string;
  to?: string;
  type?: string;
  severity?: string;
  includeVoided?: boolean;
  q?: string;
  page?: number;
  pageSize?: number;
}

/** POST /api/ledger/export 请求体（同筛选，无分页） */
export interface LedgerExportPayload {
  projectId?: string;
  from?: string;
  to?: string;
  type?: string;
  severity?: string;
  includeVoided?: boolean;
  q?: string;
}

/** GET /api/ledger/stats 响应 */
export interface LedgerStats {
  confirmedCount: number;
  voidedCount: number;
  /** 不含作废 */
  totalDeduction: number;
  totalDeductionIncludingVoided: number;
  /** 台账中 points_state=PENDING_MANUAL 条数（不含作废） */
  pendingManualCount: number;
  /** 台账中 evidence_status=PENDING_EVIDENCE 条数（不含作废） */
  pendingEvidenceCount: number;
  byType: LedgerStatBucket[];
  bySeverity: LedgerStatBucket[];
  byClause: LedgerClauseBucket[];
}

export interface LedgerStatBucket {
  type: string;
  count: number;
  points: number;
}

export interface LedgerClauseBucket {
  clauseNo: string;
  count: number;
  points: number;
}
