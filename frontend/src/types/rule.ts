/** 评分规则库接口类型（对应 M2 契约 §4.4 RuleDto / ImportResultDto）。 */

export type RuleLevel = 'GENERAL' | 'SERIOUS' | 'CRITICAL';

export type ScoringUnit = 'PER_ITEM' | 'PER_PLACE' | 'PER_POINT' | 'PER_TIME' | 'PER_PERSON';

export type CalcMode = 'FIXED' | 'RANGE' | 'STEP';

export type RuleState = 'DRAFT' | 'PUBLISHED' | 'DISABLED';

export type RuleImportAction = 'CREATE' | 'UPDATE_DRAFT' | 'NEW_VERSION' | 'UNCHANGED' | 'ERROR';

/** 阶梯分档：to 为 null 表示无上限（仅最后一档允许） */
export interface StepTier {
  from: number;
  to: number | null;
  points: number;
}

/** 规则（RuleDto） */
export interface ScoringRule {
  ruleId: string;
  ruleCode: string;
  ruleVersion: number;
  title: string;
  ruleText: string;
  level: RuleLevel;
  issueType: string;
  standardVersionId: string | null;
  clauseId: string | null;
  scoringUnit: ScoringUnit;
  calcMode: CalcMode;
  unitPoints: number | null;
  rangeMin: number | null;
  rangeMax: number | null;
  stepTiers: StepTier[] | null;
  maxPoints: number | null;
  stackable: boolean;
  state: RuleState;
  isCurrent: boolean;
  effectiveFrom: string | null;
  effectiveTo: string | null;
  sourceNote: string;
  reviewedBy: string | null;
  reviewedAt: string | null;
  publishedBy: string | null;
  publishedAt: string | null;
  version: number;
  createdAt: string;
  updatedAt: string;
}

/** 规则新建/编辑提交体（PATCH 时全部可编辑字段都传，null 表示清空） */
export interface RulePayload {
  ruleCode?: string;
  title: string;
  level: RuleLevel;
  issueType: string;
  ruleText: string;
  scoringUnit: ScoringUnit;
  calcMode: CalcMode;
  unitPoints: number | null;
  rangeMin: number | null;
  rangeMax: number | null;
  stepTiers: StepTier[] | null;
  maxPoints: number | null;
  stackable: boolean;
  effectiveFrom: string | null;
  effectiveTo: string | null;
  sourceNote: string;
  clauseId: string | null;
  standardVersionId: string | null;
}

export interface RuleImportSummary {
  totalRows: number;
  create: number;
  updateDraft: number;
  newVersion: number;
  unchanged: number;
  errors: number;
}

export interface RuleImportChange {
  field: string;
  before: unknown;
  after: unknown;
}

export interface RuleImportRow {
  rowNo: number;
  ruleCode: string;
  action: RuleImportAction;
  ruleId: string | null;
  ruleVersion: number | null;
  changes: RuleImportChange[];
  messages: string[];
}

export interface RuleImportError {
  rowNo: number;
  column: string;
  field: string;
  message: string;
}

export interface RuleImportAppliedRule {
  ruleId: string;
  ruleCode: string;
  ruleVersion: number;
  action: RuleImportAction;
}

/** POST /api/rules/import 的返回体（ImportResultDto） */
export interface RuleImportResult {
  commit: boolean;
  canCommit: boolean;
  summary: RuleImportSummary;
  rows: RuleImportRow[];
  errors: RuleImportError[];
  rules: RuleImportAppliedRule[];
}
