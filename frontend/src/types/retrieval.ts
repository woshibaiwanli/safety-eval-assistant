/**
 * M3 检索模块（F1 标准匹配 / 检索测试台）的接口类型。
 * 字段与 `.workbuddy/tmp/m3-spec.md` §3.4 / §3.5 的 DTO 一一对应：
 * JSON 驼峰、ID 一律字符串、时间为带偏移的 ISO-8601；枚举值为大写下划线。
 */

import type { Mandatory } from '@/types/kb';

/** AI 产物状态（三值，永不承载人工业务态） */
export type AiStatusCode = 'GENERATED_DRAFT' | 'INSUFFICIENT_EVIDENCE' | 'NOT_GENERATED';

/** AI 降级原因（8 个枚举码） */
export type AiDegradeReasonCode =
  | 'EMBEDDING_UNAVAILABLE'
  | 'AI_TIMEOUT'
  | 'AI_RATE_LIMITED'
  | 'AI_OUTPUT_INVALID'
  | 'AI_BUDGET_EXCEEDED'
  | 'AI_NOT_CONFIGURED'
  | 'INSUFFICIENT_EVIDENCE'
  | 'CIRCUIT_OPEN';

/** 无依据拒答原因（5 个枚举码） */
export type InsufficientReasonCode =
  | 'NO_CANDIDATES'
  | 'NO_KEYWORD_AND_LOW_SEMANTIC'
  | 'LOW_EVIDENCE_SCORE'
  | 'RERANK_NONE'
  | 'RERANK_WEAK_LOW';

/** AI 重排给出的相关度 */
export type Relevance = 'STRONG' | 'WEAK' | 'NONE';

/** 置信度 */
export type Confidence = 'HIGH' | 'MEDIUM' | 'LOW';

/** 候选被哪一路召回 */
export type RetrievalSource = 'KEYWORD' | 'VECTOR' | 'BOTH';

/** 反馈原因（与 retrieval_feedback 的 CHECK 约束一致） */
export type FeedbackReason = 'NOT_RELEVANT' | 'CROSS_INDUSTRY' | 'WRONG_CLAUSE_NO' | 'QUOTE_MISMATCH';

/** 反馈处理状态 */
export type FeedbackState = 'PENDING' | 'ACCEPTED' | 'REJECTED';

/** 引文 / 条款锚点（page 1 基；charStart/charEnd 为页内 0 基偏移，end 开区间） */
export interface AiAnchor {
  page: number;
  charStart: number;
  charEnd: number;
  clauseNoPath: string;
  fileId: string | null;
}

/** 候选条款上的锚点与 AiAnchor 同构 */
export type RetrievalAnchor = AiAnchor;

/** 告警信息（code 取自 M0 冻结集合） */
export interface AiWarning {
  code: string;
  message: string;
}

/** 建议动作（由后端确定性生成，code 决定前端行为，label 仅用于展示） */
export interface AiSuggestedAction {
  code: string;
  label: string;
  params?: Record<string, unknown> | null;
}

/** 引文（quote 由后端回填原文） */
export interface AiCitation {
  clauseId: string;
  standardVersionId: string;
  version: string;
  standardNo: string;
  clauseNo: string;
  quote: string;
  anchors: AiAnchor[];
  statusAtCitation: string;
  currentStatus: string;
}

/** 缺失字段 / 追问项（F1 恒为空数组） */
export interface AiMissingField {
  field: string;
  question: string;
  why: string;
  requiredFor: string;
  inputType: string;
  options: string[];
}

/** 统一 AI 响应信封（F1–F4 共用） */
export interface AiEnvelope {
  aiStatus: AiStatusCode;
  aiCallId: string | null;
  purpose: string | null;
  promptVersion: string | null;
  modelId: string | null;
  confidence: Confidence | string | null;
  citations: AiCitation[];
  missingFields: AiMissingField[];
  warnings: AiWarning[];
  suggestedActions: AiSuggestedAction[];
  degraded: boolean;
  degradeReason: AiDegradeReasonCode | string | null;
  generatedAt: string | null;
}

/** 检索筛选条件（全部可空；includeCustomUnverified 缺省为 true） */
export interface SearchFilters {
  industry?: string;
  domain?: string;
  mandatoryOnly?: boolean;
  includeHistory?: boolean;
  includeCustomUnverified?: boolean;
}

/** POST /api/retrieval/search 与 /test 的请求体 */
export interface SearchRequestPayload {
  query: string;
  /** 可选；省略 = 全部已发布库；显式空数组会被后端判 400，前端不要发送空数组 */
  libraryIds?: string[];
  projectId?: string;
  topK?: number;
  filters?: SearchFilters;
}

/** 候选的分数构成（用于诊断与检索测试台） */
export interface ScoreBreakdown {
  rrf: number;
  keywordRank: number | null;
  vectorRank: number | null;
  keywordHits: number;
  matchedTerms: string[];
  cosine: number | null;
  clauseEvidence: number;
}

/** 关联的已发布评分规则摘要 */
export interface LinkedRule {
  ruleId: string;
  ruleCode: string;
  ruleVersion: number;
  title: string;
  level: string;
  summary: string;
}

/** 候选条款（SearchItem） */
export interface SearchItem {
  clauseId: string;
  standardVersionId: string;
  documentId: string;
  standardNo: string;
  standardName: string;
  versionLabel: string;
  clauseNo: string;
  title: string;
  clauseLevel: number;
  mandatory: Mandatory | string;
  effectStatus: string;
  isCustomUnverified: boolean;
  industryCode: string;
  domainTags: string[];
  anchors: RetrievalAnchor[];
  /** 代表切片原文（不截断） */
  quote: string;
  chunkId: string;
  /** 代表切片的 RRF 融合分（4 位小数） */
  score: number;
  scoreBreakdown: ScoreBreakdown;
  source: RetrievalSource;
  relevance: Relevance | null;
  confidence: Confidence | null;
  matchReason: string | null;
  linkedRules: LinkedRule[];
}

/** 检索范围统计 */
export interface SearchScope {
  documents: number;
  versions: number;
  clauses: number;
  chunks: number;
  indexedChunks: number;
}

/** 耗时分解（毫秒） */
export interface RetrievalTiming {
  normalizeMs: number;
  keywordMs: number;
  vectorMs: number;
  rerankMs: number;
  totalMs: number;
}

/** /test 返回的原始分数行（前 candidateLimit 条候选，按候选顺序） */
export interface RawScore {
  clauseId: string;
  clauseNo: string;
  chunkId: string;
  rrf: number;
  keywordRank: number | null;
  vectorRank: number | null;
  cosine: number | null;
  keywordHits: number;
  matchedTerms: string[];
  clauseEvidence: number;
}

/** rawScores 数组的别名（与契约中的 SearchRawScores 命名对齐） */
export type SearchRawScores = RawScore[];

/** POST /api/retrieval/search 与 /test 的响应体 */
export interface SearchResponse {
  query: string;
  ai: AiEnvelope;
  items: SearchItem[];
  topScore: number;
  threshold: number;
  insufficientEvidence: boolean;
  insufficientReason: InsufficientReasonCode | string | null;
  top1Cosine: number;
  keywordHitCount: number;
  evidenceScore: number;
  searchScope: SearchScope;
  expandedTerms: string[];
  retrievalLogId: string;
  degraded: boolean;
  degradeReason: AiDegradeReasonCode | string | null;
  tookMs: number;
  timing: RetrievalTiming;
  /** 仅 /test 返回；/search 恒为 null */
  rawScores: RawScore[] | null;
}

/** GET /api/retrieval/status（ADMIN） */
export interface IndexStatus {
  aiMode: string;
  embeddingModelId: string;
  chatModelId: string;
  documents: number;
  versions: number;
  clauses: number;
  chunks: number;
  indexedChunks: number;
  glossaryTerms: number;
}

/** POST /api/retrieval/index 请求体：指定版本或全部（缺省等同 all=true） */
export interface IndexRequestPayload {
  versionId?: string;
  all?: boolean;
}

/** POST /api/retrieval/feedback 请求体 */
export interface FeedbackRequest {
  retrievalLogId?: string | null;
  clauseId: string;
  reason: FeedbackReason;
  note?: string;
}

/** POST /api/retrieval/feedback 响应体（201） */
export interface FeedbackCreated {
  feedbackId: string;
  state: FeedbackState;
}

/** GET /api/retrieval/feedback 列表项 */
export interface FeedbackItem {
  feedbackId: string;
  retrievalLogId: string | null;
  clauseId: string;
  reason: FeedbackReason;
  note: string;
  state: FeedbackState;
  createdBy: string;
  createdAt: string;
  handledAt: string | null;
}

/** GET /api/retrieval/feedback 查询参数 */
export interface FeedbackListQuery {
  mine?: boolean;
  state?: FeedbackState | '';
  page?: number;
  pageSize?: number;
}
