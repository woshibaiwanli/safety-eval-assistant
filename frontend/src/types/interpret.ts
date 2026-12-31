/**
 * M4 条款解读（F2）模块的接口类型。
 * 字段与 `.workbuddy/tmp/m4-spec.md` §5 的 InterpretResponse DTO 一一对应：
 * JSON 驼峰、ID 一律字符串、时间为带偏移的 ISO-8601；枚举值为大写下划线。
 * 硬约束：解读结果不承载任何分值/分数/扣分/等级数值字段。
 */

import type { AiAnchor, AiEnvelope } from './retrieval';

/** 要求点来源标签：ORIGINAL=源自条款原文；INFERENCE=由标题/上下文推演 */
export type RequirementSourceLabel = 'ORIGINAL' | 'INFERENCE';

/** 核查清单类型：资料核查 / 现场核查 / 人员访谈 */
export type ChecklistType = 'DOCUMENT' | 'SITE' | 'PERSON';

/** 高频问题来源：RULE_KB=规则库/知识库已有；AI_INFERENCE=AI 推演 */
export type IssueSource = 'RULE_KB' | 'AI_INFERENCE';

/** 条款原文与适用范围（后端从知识库回填，quote 为条款全文） */
export interface InterpretClause {
  clauseId: string;
  clauseNo: string;
  title: string;
  standardNo: string;
  standardName: string;
  standardVersionId: string;
  versionLabel: string;
  effectStatus: string;
  effectiveDate: string | null;
  publishedAt: string | null;
  mandatory: string;
  isCustomUnverified: boolean;
  /** 条款全文（逐字） */
  quote: string;
  anchors: AiAnchor[];
}

/** 解读时结合的企业档案摘要（无项目/无档案时为 null） */
export interface InterpretProfile {
  projectId: string;
  profileId: string;
  profileVersion: number;
  companyName: string;
  industry: string;
}

/** 要求点：带来源标签；ORIGINAL 的 quote 为条款原文子串（后端 QuoteChecker 已校验） */
export interface RequirementPoint {
  text: string;
  sourceLabel: RequirementSourceLabel | string;
  quote: string | null;
  /** 本期恒为 null（预留锚点） */
  anchor: null;
}

/** 核查清单条目（对象/动作/证据/判定要点/抽样方法） */
export interface ChecklistItem {
  type: ChecklistType | string;
  object: string;
  action: string;
  evidence: string;
  judgment: string;
  sampling: string;
}

/** 高频问题与误区（不虚构案例与统计；ruleCode 仅 RULE_KB 来源时可能存在） */
export interface CommonIssue {
  text: string;
  source: IssueSource | string;
  ruleCode: string | null;
}

/** 责任角色建议 */
export interface Responsibility {
  role: string;
  reason: string;
}

/** 结构化解读主体（ai.aiStatus=NOT_GENERATED 时为 null） */
export interface Interpretation {
  applicableScope: string;
  requirementPoints: RequirementPoint[];
  checklist: ChecklistItem[];
  commonIssues: CommonIssue[];
  responsibilities: Responsibility[];
  uncertainties: string[];
}

/** 关联的已发布评分规则摘要（ruleVersion 为字符串版本号，与 F1 的数字不同口径） */
export interface InterpretLinkedRule {
  ruleId: string;
  ruleCode: string;
  ruleVersion: string;
  title: string;
  level: string;
  summary: string;
}

/** POST /api/ai/clause-interpret 响应体 */
export interface InterpretResponse {
  clause: InterpretClause;
  profile: InterpretProfile | null;
  /** true = 未结合企业业态的通用版解读 */
  genericVersion: boolean;
  interpretation: Interpretation | null;
  linkedRules: InterpretLinkedRule[];
  ai: AiEnvelope;
  tookMs: number;
}

/** POST /api/ai/clause-interpret 请求体 */
export interface InterpretRequest {
  clauseId: string;
  projectId?: string;
  /** ≤500 字（去空白后） */
  supplement?: string;
}

/** POST /api/interpret/notes 请求体 */
export interface CreateNoteRequest {
  projectId?: string;
  clauseId: string;
  /** 去空白后 1–5000 字 */
  content: string;
  /** 本次解读的 aiCallId（可选，便于溯源） */
  aiCallId?: string;
  /** 是否通用版解读，缺省 false */
  generic?: boolean;
  /** 提示词版本，缺省 f2-interpret@v1 */
  promptVersion?: string;
}

/** POST /api/interpret/notes 响应体（201） */
export interface NoteCreated {
  noteId: string;
  createdAt: string;
}

/** GET /api/interpret/notes 列表项 */
export interface InterpretNote {
  noteId: string;
  projectId: string | null;
  clauseId: string;
  standardVersionId: string | null;
  profileId: string | null;
  generic: boolean;
  promptVersion: string | null;
  content: string;
  /** 创建人 userId（字符串） */
  createdBy: string;
  createdAt: string;
}

/** GET /api/interpret/notes 查询参数 */
export interface NoteListQuery {
  projectId?: string;
  clauseId?: string;
  mine?: boolean;
  page?: number;
  pageSize?: number;
}
