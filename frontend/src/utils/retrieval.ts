import type { FieldError } from '@/types';
import type { Mandatory } from '@/types/kb';
import type {
  AiDegradeReasonCode,
  AiStatusCode,
  Confidence,
  FeedbackReason,
  InsufficientReasonCode,
  Relevance,
  RetrievalSource,
  RetrievalTiming,
  SearchFilters,
  SearchRequestPayload,
  SearchResponse,
} from '@/types/retrieval';
import type { TagType } from './kb';

/** 与 utils/kb.ts 同口径：el-tag 只用这四种语义类型 */
export type { TagType };

// ---------- 常量 ----------

/** topK 默认 5，可选 3 / 5 / 8（后端允许 1–8，前端只暴露三档） */
export const DEFAULT_TOP_K = 5;
export const TOP_K_OPTIONS: readonly number[] = [3, 5, 8];

/** 高级筛选默认值：includeCustomUnverified 默认勾选（演示库为合成自定义标准，需参与检索） */
export function createDefaultSearchFilters(): SearchFilters {
  return {
    mandatoryOnly: false,
    includeHistory: false,
    includeCustomUnverified: true,
  };
}

/** 反馈原因选项（顺序即界面展示顺序） */
export const FEEDBACK_REASON_OPTIONS: { value: FeedbackReason; label: string; hint: string }[] = [
  { value: 'NOT_RELEVANT', label: '不相关', hint: '该条款与我的问题无关' },
  { value: 'CROSS_INDUSTRY', label: '跨行业', hint: '条款属于其他行业，不适用于本项目' },
  { value: 'WRONG_CLAUSE_NO', label: '条款号错', hint: '展示的条款号与实际标准不一致' },
  { value: 'QUOTE_MISMATCH', label: '原文不符', hint: '引用的原文与标准原文不一致' },
];

/** 无依据空态里前端支持的建议动作 code（其余 code 按钮置灰） */
export const SUPPORTED_SUGGESTED_ACTIONS: readonly string[] = [
  'ADD_KEYWORDS',
  'MANUAL_PICK_CLAUSE',
  'UPLOAD_STANDARD',
  'ENABLE_HISTORY',
  'RETRY',
];

// ---------- AI 状态 / 相关度 / 置信度 / 来源 ----------

const AI_STATUS_MAP: Record<string, { label: string; type: TagType }> = {
  NOT_GENERATED: { label: '未生成', type: 'info' },
  GENERATED_DRAFT: { label: 'AI 生成草稿', type: 'warning' },
  INSUFFICIENT_EVIDENCE: { label: '依据不足', type: 'info' },
};

export function formatAiStatus(status: AiStatusCode | string | null | undefined): string {
  if (!status) {
    return '—';
  }
  return AI_STATUS_MAP[status]?.label ?? status;
}

export function aiStatusTagType(status: AiStatusCode | string | null | undefined): TagType {
  if (!status) {
    return 'info';
  }
  return AI_STATUS_MAP[status]?.type ?? 'info';
}

const RELEVANCE_MAP: Record<string, { label: string; type: TagType }> = {
  STRONG: { label: '强相关', type: 'success' },
  WEAK: { label: '弱相关', type: 'warning' },
  NONE: { label: '不相关', type: 'info' },
};

export function formatRelevance(relevance: Relevance | string | null | undefined): string {
  if (!relevance) {
    return '—';
  }
  return RELEVANCE_MAP[relevance]?.label ?? relevance;
}

export function relevanceTagType(relevance: Relevance | string | null | undefined): TagType {
  if (!relevance) {
    return 'info';
  }
  return RELEVANCE_MAP[relevance]?.type ?? 'info';
}

/** 相关度即候选的“严重程度/优先级”视觉分级：STRONG 绿 / WEAK 橙 / NONE 灰 */
export function severityTagType(relevance: Relevance | string | null | undefined): TagType {
  return relevanceTagType(relevance);
}

const CONFIDENCE_MAP: Record<string, { label: string; type: TagType }> = {
  HIGH: { label: '高', type: 'success' },
  MEDIUM: { label: '中', type: 'warning' },
  LOW: { label: '低', type: 'danger' },
};

export function formatConfidence(confidence: Confidence | string | null | undefined): string {
  if (!confidence) {
    return '—';
  }
  return CONFIDENCE_MAP[confidence]?.label ?? confidence;
}

export function confidenceTagType(confidence: Confidence | string | null | undefined): TagType {
  if (!confidence) {
    return 'info';
  }
  return CONFIDENCE_MAP[confidence]?.type ?? 'info';
}

const SOURCE_MAP: Record<string, { label: string; type: TagType }> = {
  KEYWORD: { label: '关键词', type: 'info' },
  VECTOR: { label: '语义', type: 'info' },
  BOTH: { label: '关键词+语义', type: 'success' },
};

export function formatSource(source: RetrievalSource | string | null | undefined): string {
  if (!source) {
    return '—';
  }
  return SOURCE_MAP[source]?.label ?? source;
}

export function sourceTagType(source: RetrievalSource | string | null | undefined): TagType {
  if (!source) {
    return 'info';
  }
  return SOURCE_MAP[source]?.type ?? 'info';
}

/** 条款/版本生效状态（检索候选上的 effectStatus 语义：现行/已废止/已被替代） */
const EFFECT_STATUS_MAP: Record<string, { label: string; type: TagType }> = {
  EFFECTIVE: { label: '现行', type: 'success' },
  REPEALED: { label: '已废止', type: 'danger' },
  SUPERSEDED: { label: '已被替代', type: 'warning' },
  DRAFT: { label: '草稿', type: 'info' },
  NOT_EFFECTIVE: { label: '未生效', type: 'info' },
};

export function formatEffectStatus(status: string | null | undefined): string {
  if (!status) {
    return '—';
  }
  return EFFECT_STATUS_MAP[status]?.label ?? status;
}

export function effectStatusTagType(status: string | null | undefined): TagType {
  if (!status) {
    return 'info';
  }
  return EFFECT_STATUS_MAP[status]?.type ?? 'info';
}

/** 强制属性中文标签（复用 utils/kb 的口径，独立导出便于检索页单测） */
const MANDATORY_LABEL_MAP: Record<string, string> = {
  MANDATORY: '强制',
  RECOMMENDED: '推荐',
  UNSPECIFIED: '未标注',
};

export function formatMandatoryLabel(mandatory: Mandatory | string | null | undefined): string {
  if (!mandatory) {
    return '未标注';
  }
  return MANDATORY_LABEL_MAP[mandatory] ?? mandatory;
}

export function mandatoryTagTypeOf(mandatory: Mandatory | string | null | undefined): TagType {
  if (mandatory === 'MANDATORY') {
    return 'danger';
  }
  if (mandatory === 'RECOMMENDED') {
    return 'warning';
  }
  return 'info';
}

// ---------- 拒答 / 降级 / 告警 ----------

const INSUFFICIENT_REASON_MAP: Record<string, string> = {
  NO_CANDIDATES: '未检索到候选条款',
  NO_KEYWORD_AND_LOW_SEMANTIC: '无关键词命中且语义相近度低',
  LOW_EVIDENCE_SCORE: '证据分低于阈值',
  RERANK_NONE: '模型判定均不相关',
  RERANK_WEAK_LOW: '仅弱相关且置信度低',
};

export function formatInsufficientReason(reason: InsufficientReasonCode | string | null | undefined): string {
  if (!reason) {
    return '—';
  }
  return INSUFFICIENT_REASON_MAP[reason] ?? `原因未识别（${reason}）`;
}

const DEGRADE_REASON_MAP: Record<string, string> = {
  EMBEDDING_UNAVAILABLE: '向量服务不可用，本次仅按关键词检索，可能漏检',
  AI_TIMEOUT: '模型响应超时，已保留检索结果，可重试',
  AI_RATE_LIMITED: '模型调用被限流，请稍后重试',
  AI_OUTPUT_INVALID: '模型输出格式不合法，已重试仍未通过',
  AI_BUDGET_EXCEEDED: '今日调用额度已用完，仅展示检索结果',
  AI_NOT_CONFIGURED: '未配置模型（Stub 模式），结果仅供流程验证',
  INSUFFICIENT_EVIDENCE: '未在已发布标准库中找到足够可靠的依据',
  CIRCUIT_OPEN: '模型连续失败，已熔断保护，稍后自动恢复',
};

export function formatDegradeReason(reason: AiDegradeReasonCode | string | null | undefined): string {
  if (!reason) {
    return '服务降级（原因未知）';
  }
  return DEGRADE_REASON_MAP[reason] ?? `服务降级（原因未识别：${reason}）`;
}

const WARNING_LABEL_MAP: Record<string, string> = {
  INJECTION_SUSPECTED: '疑似指令注入',
  CUSTOM_UNVERIFIED: '自定义标准未官方核验',
  DEGRADED: '检索降级',
  LOW_CONFIDENCE: '置信度较低',
  FACT_UNSOURCED: '事实无出处',
  FACT_NOT_SOURCED: '事实无出处',
};

export function formatWarningCode(code: string | null | undefined): string {
  if (!code) {
    return '提示';
  }
  return WARNING_LABEL_MAP[code] ?? code;
}

/** 告警条颜色：注入类红色，其余降级/低置信黄色，未知码灰色 */
export function warningAlertType(code: string | null | undefined): 'error' | 'warning' | 'info' {
  if (code === 'INJECTION_SUSPECTED') {
    return 'error';
  }
  if (code === 'CUSTOM_UNVERIFIED' || code === 'DEGRADED' || code === 'LOW_CONFIDENCE') {
    return 'warning';
  }
  return 'info';
}

/** 告警标签（el-tag 不认 error，注入类映射为 danger） */
export function warningTagType(code: string | null | undefined): TagType {
  const alertType = warningAlertType(code);
  if (alertType === 'error') {
    return 'danger';
  }
  return alertType === 'warning' ? 'warning' : 'info';
}

// ---------- 反馈 / 建议动作 ----------

const FEEDBACK_REASON_MAP: Record<string, string> = {
  NOT_RELEVANT: '不相关',
  CROSS_INDUSTRY: '跨行业',
  WRONG_CLAUSE_NO: '条款号错',
  QUOTE_MISMATCH: '原文不符',
};

export function formatFeedbackReason(reason: FeedbackReason | string | null | undefined): string {
  if (!reason) {
    return '—';
  }
  return FEEDBACK_REASON_MAP[reason] ?? reason;
}

const FEEDBACK_STATE_MAP: Record<string, { label: string; type: TagType }> = {
  PENDING: { label: '待处理', type: 'info' },
  ACCEPTED: { label: '已采纳', type: 'success' },
  REJECTED: { label: '已驳回', type: 'danger' },
};

export function formatFeedbackState(state: string | null | undefined): string {
  if (!state) {
    return '—';
  }
  return FEEDBACK_STATE_MAP[state]?.label ?? state;
}

export function feedbackStateTagType(state: string | null | undefined): TagType {
  if (!state) {
    return 'info';
  }
  return FEEDBACK_STATE_MAP[state]?.type ?? 'info';
}

const SUGGESTED_ACTION_LABEL_MAP: Record<string, string> = {
  ADD_KEYWORDS: '补充关键词',
  MANUAL_PICK_CLAUSE: '手动选择条款',
  UPLOAD_STANDARD: '上传标准',
  ENABLE_HISTORY: '包含历史版本重试',
  RETRY: '重试',
  MARK_MANUAL_REVIEW: '转人工核定',
};

/**
 * 建议动作中文文案：优先用内置 code→文案表（行为由 code 决定），
 * 未知 code 回退到后端给的 label，再回退到原始 code。
 */
export function suggestedActionLabel(code: string | null | undefined, fallbackLabel?: string | null): string {
  if (!code) {
    return fallbackLabel || '—';
  }
  const mapped = SUGGESTED_ACTION_LABEL_MAP[code];
  if (mapped) {
    return mapped;
  }
  return fallbackLabel || code;
}

export function isSupportedSuggestedAction(code: string | null | undefined): boolean {
  return typeof code === 'string' && SUPPORTED_SUGGESTED_ACTIONS.includes(code);
}

// ---------- 数值 / 文本格式化 ----------

/** 0–1 的比例 → 百分比文本（最多 1 位小数，整数不带 .0） */
export function formatPercent(score: number | string | null | undefined): string {
  if (score === null || score === undefined || score === '') {
    return '—';
  }
  const num = typeof score === 'number' ? score : Number(score);
  if (!Number.isFinite(num)) {
    return '—';
  }
  const percent = Math.round(num * 1000) / 10;
  return `${percent}%`;
}

/** 分数格式化（默认 4 位小数，与后端 round4 对齐）；非法值返回 — */
export function formatScore(value: number | string | null | undefined, digits = 4): string {
  if (value === null || value === undefined || value === '') {
    return '—';
  }
  const num = typeof value === 'number' ? value : Number(value);
  if (!Number.isFinite(num)) {
    return '—';
  }
  return num.toFixed(digits);
}

/** 毫秒格式化：整数毫秒，非法值返回 — */
export function formatMs(value: number | null | undefined): string {
  if (value === null || value === undefined || !Number.isFinite(value)) {
    return '—';
  }
  return `${Math.round(value)} ms`;
}

/** 兼容 rank 列（null → —） */
export function formatRank(value: number | null | undefined): string {
  if (value === null || value === undefined || !Number.isFinite(value)) {
    return '—';
  }
  return `#${value}`;
}

/** 长文本压缩展示（用于最近检索/表格摘要），保留原文字符仅截断 */
export function truncateText(text: string | null | undefined, max = 40): string {
  const value = (text ?? '').replace(/\s+/g, ' ').trim();
  if (!value) {
    return '—';
  }
  return value.length > max ? `${value.slice(0, max)}…` : value;
}

// ---------- 等待态 / 判定 ----------

/**
 * 分阶段 loading 文案：0–3s 正在检索；3–10s 仍在检索；>10s 提示 AI 说明较慢。
 * 边界：elapsedMs < 3000 → 第一阶段；< 10000 → 第二阶段；其余第三阶段。
 */
export function stageLoadingText(elapsedMs: number): string {
  const ms = Number.isFinite(elapsedMs) && elapsedMs > 0 ? elapsedMs : 0;
  if (ms < 3000) {
    return '正在检索已发布条款…';
  }
  if (ms < 10000) {
    return '仍在检索，请稍候…';
  }
  return 'AI 说明生成较慢，可继续等待…';
}

/** 是否走无依据拒答空态：insufficientEvidence 或 aiStatus=INSUFFICIENT_EVIDENCE 任一成立 */
export function isInsufficient(
  resp: Pick<SearchResponse, 'insufficientEvidence' | 'ai'> | null | undefined,
): boolean {
  if (!resp) {
    return false;
  }
  return resp.insufficientEvidence === true || resp.ai?.aiStatus === 'INSUFFICIENT_EVIDENCE';
}

// ---------- 请求体构造 / 字段错误 ----------

export interface SearchPayloadInput {
  query: string;
  filters?: SearchFilters | null;
  topK?: number | null;
  projectId?: string | null;
  libraryIds?: string[] | null;
}

/**
 * 组装检索请求体：
 * - 三个布尔筛选恒显式下发（includeCustomUnverified 缺省 true，与后端缺省口径一致）；
 * - industry/domain 为空串时不下发；projectId 为空不下发；
 * - libraryIds 空数组不下发（后端把显式 [] 判 400，省略才表示全部库）。
 */
export function buildSearchPayload(input: SearchPayloadInput): SearchRequestPayload {
  const f = input.filters ?? {};
  const industry = (f.industry ?? '').trim();
  const domain = (f.domain ?? '').trim();
  const filters: SearchFilters = {
    mandatoryOnly: f.mandatoryOnly === true,
    includeHistory: f.includeHistory === true,
    includeCustomUnverified: f.includeCustomUnverified !== false,
  };
  if (industry) {
    filters.industry = industry;
  }
  if (domain) {
    filters.domain = domain;
  }
  const payload: SearchRequestPayload = {
    query: (input.query ?? '').trim(),
    filters,
  };
  if (input.topK !== null && input.topK !== undefined) {
    payload.topK = input.topK;
  }
  const projectId = (input.projectId ?? '').trim();
  if (projectId) {
    payload.projectId = projectId;
  }
  if (input.libraryIds && input.libraryIds.length > 0) {
    payload.libraryIds = [...input.libraryIds];
  }
  return payload;
}

const FIELD_LABEL_MAP: Record<string, string> = {
  query: '问题描述',
  topK: '返回条数（topK）',
  libraryIds: '标准库范围',
  projectId: '项目',
  'filters.industry': '行业',
  'filters.domain': '专业领域',
  'filters.mandatoryOnly': '仅强制条款',
  'filters.includeHistory': '包含历史版本',
  'filters.includeCustomUnverified': '包含未核验自定义标准',
};

export function formatRetrievalFieldName(field: string): string {
  return FIELD_LABEL_MAP[field] ?? field;
}

/** 把 fieldErrors 归并为 { field: reason }（同字段多条用；拼接） */
export function groupFieldErrors(fieldErrors: FieldError[] | null | undefined): Record<string, string> {
  const result: Record<string, string> = {};
  for (const item of fieldErrors ?? []) {
    const field = (item.field ?? '').trim();
    if (!field) {
      continue;
    }
    const reason = (item.reason ?? '').trim() || '输入不合法';
    result[field] = result[field] ? `${result[field]}；${reason}` : reason;
  }
  return result;
}

/** 后端 fieldErrors → 一行中文错误文案（用于非字段定位的兜底提示） */
export function formatFieldErrorText(fieldErrors: FieldError[] | null | undefined): string {
  const grouped = groupFieldErrors(fieldErrors);
  return Object.entries(grouped)
    .map(([field, reason]) => `${formatRetrievalFieldName(field)}：${reason}`)
    .join('；');
}

// ---------- 耗时分解条 ----------

export interface TimingSegment {
  key: 'normalizeMs' | 'keywordMs' | 'vectorMs' | 'rerankMs';
  label: string;
  ms: number;
  percent: number;
}

const TIMING_ITEMS: { key: TimingSegment['key']; label: string }[] = [
  { key: 'normalizeMs', label: '查询归一化' },
  { key: 'keywordMs', label: '关键词召回' },
  { key: 'vectorMs', label: '向量召回' },
  { key: 'rerankMs', label: 'AI 重排' },
];

/** 把 timing 转成耗时条分段（百分比按 totalMs 计算；totalMs 缺失时按分项求和） */
export function buildTimingSegments(timing: RetrievalTiming | null | undefined): TimingSegment[] {
  if (!timing) {
    return [];
  }
  const sum = TIMING_ITEMS.reduce((acc, item) => {
    const raw = Number(timing[item.key] ?? 0);
    return acc + (Number.isFinite(raw) && raw > 0 ? raw : 0);
  }, 0);
  const total = Number.isFinite(timing.totalMs) && timing.totalMs > 0 ? timing.totalMs : sum;
  return TIMING_ITEMS.map((item) => {
    const raw = Number(timing[item.key] ?? 0);
    const ms = Number.isFinite(raw) && raw > 0 ? raw : 0;
    const percent = total > 0 ? Math.round((ms / total) * 1000) / 10 : 0;
    return { key: item.key, label: item.label, ms, percent };
  });
}

// ---------- 最近检索（localStorage，失败时静默降级） ----------

export const RECENT_SEARCH_STORAGE_KEY = 'sae.match.recent';
export const RECENT_SEARCH_LIMIT = 5;

export interface RecentSearch {
  query: string;
  at: string;
  projectId?: string | null;
  topK?: number;
}

function storageAvailable(): boolean {
  return typeof localStorage !== 'undefined';
}

export function loadRecentSearches(): RecentSearch[] {
  if (!storageAvailable()) {
    return [];
  }
  try {
    const raw = localStorage.getItem(RECENT_SEARCH_STORAGE_KEY);
    if (!raw) {
      return [];
    }
    const parsed: unknown = JSON.parse(raw);
    if (!Array.isArray(parsed)) {
      return [];
    }
    const list: RecentSearch[] = [];
    for (const item of parsed) {
      if (typeof item !== 'object' || item === null) {
        continue;
      }
      const record = item as Record<string, unknown>;
      const query = typeof record.query === 'string' ? record.query.trim() : '';
      if (!query) {
        continue;
      }
      const entry: RecentSearch = {
        query,
        at: typeof record.at === 'string' ? record.at : '',
      };
      if (typeof record.projectId === 'string' && record.projectId) {
        entry.projectId = record.projectId;
      }
      if (typeof record.topK === 'number' && Number.isFinite(record.topK)) {
        entry.topK = record.topK;
      }
      list.push(entry);
      if (list.length >= RECENT_SEARCH_LIMIT) {
        break;
      }
    }
    return list;
  } catch {
    return [];
  }
}

/** 追加一条最近检索（同 query 去重并置顶，最多 5 条），返回新列表 */
export function saveRecentSearch(entry: RecentSearch, existing?: RecentSearch[]): RecentSearch[] {
  const query = (entry.query ?? '').trim();
  const base = existing ?? loadRecentSearches();
  if (!query) {
    return base;
  }
  const next: RecentSearch[] = [{ ...entry, query }, ...base.filter((item) => item.query !== query)].slice(
    0,
    RECENT_SEARCH_LIMIT,
  );
  if (storageAvailable()) {
    try {
      localStorage.setItem(RECENT_SEARCH_STORAGE_KEY, JSON.stringify(next));
    } catch {
      // 隐私模式/配额满：仅内存生效，不阻断检索
    }
  }
  return next;
}

export function clearRecentSearches(): void {
  if (!storageAvailable()) {
    return;
  }
  try {
    localStorage.removeItem(RECENT_SEARCH_STORAGE_KEY);
  } catch {
    // 忽略
  }
}
