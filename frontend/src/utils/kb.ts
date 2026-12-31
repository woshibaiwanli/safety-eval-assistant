import type { Anchor, KbClause, Mandatory, StandardDocument, StandardVersion } from '@/types/kb';

/** el-tag 支持的语义类型（只用这四种，保持视觉一致） */
export type TagType = 'info' | 'success' | 'warning' | 'danger';

interface Labeled {
  label: string;
  type: TagType;
}

const SOURCE_TYPE_MAP: Record<string, string> = {
  OFFICIAL: '官方标准',
  CUSTOM: '自定义标准',
};

const VERSION_STATUS_MAP: Record<string, Labeled> = {
  DRAFT: { label: '草稿', type: 'info' },
  EFFECTIVE: { label: '已发布', type: 'success' },
  REPEALED: { label: '已废止', type: 'danger' },
  SUPERSEDED: { label: '已被替代', type: 'warning' },
};

const PARSE_STATE_MAP: Record<string, Labeled> = {
  NOT_PARSED: { label: '未解析', type: 'info' },
  QUEUED: { label: '排队中', type: 'warning' },
  PARSING: { label: '解析中', type: 'warning' },
  PARSED: { label: '已解析', type: 'success' },
  FAILED: { label: '解析失败', type: 'danger' },
};

const MANDATORY_MAP: Record<string, Labeled> = {
  MANDATORY: { label: '强制', type: 'danger' },
  RECOMMENDED: { label: '推荐', type: 'warning' },
  UNSPECIFIED: { label: '未标注', type: 'info' },
};

const CLAUSE_STATUS_MAP: Record<string, Labeled> = {
  DRAFT: { label: '草稿', type: 'info' },
  CURRENT: { label: '现行', type: 'success' },
  INVALID: { label: '已失效', type: 'danger' },
};

const DEACTIVATE_ACTION_MAP: Record<string, string> = {
  DEPRECATE: '废止',
  SUPERSEDE: '替代',
};

/** 条款/版本生效状态（effectStatus：现行/已废止/已被替代/草稿/未生效） */
const EFFECT_STATUS_MAP: Record<string, Labeled> = {
  EFFECTIVE: { label: '现行', type: 'success' },
  REPEALED: { label: '已废止', type: 'danger' },
  SUPERSEDED: { label: '已被替代', type: 'warning' },
  DRAFT: { label: '草稿', type: 'info' },
  NOT_EFFECTIVE: { label: '未生效', type: 'info' },
};

/** 生效状态中文标签；空值返回 —，未知值原样返回 */
export function formatEffectStatus(status: string | null | undefined): string {
  if (!status) {
    return '—';
  }
  return EFFECT_STATUS_MAP[status]?.label ?? status;
}

/** 生效状态对应的 el-tag 类型；未知值回落 info */
export function effectStatusTagType(status: string | null | undefined): TagType {
  if (!status) {
    return 'info';
  }
  return EFFECT_STATUS_MAP[status]?.type ?? 'info';
}

/** 发布校验项（blocker / warning）与停用提示的中文说明 */
const CHECK_CODE_MAP: Record<string, string> = {
  NO_CLAUSES: '没有条款',
  BLANK_CLAUSE_NO: '条款号为空',
  DUPLICATE_CLAUSE_NO: '条款号重复',
  EMPTY_CONTENT: '正文为空',
  MISSING_DOMAIN_TAGS: '缺少领域标签',
  MISSING_REVIEWER: '缺少核对人/核对日期',
  MISSING_EFFECTIVE_DATE: '缺少实施日期',
  CUSTOM_UNVERIFIED: '自定义标准未官方核验',
  NO_ANCHORS: '缺少原文锚点',
  UNSPECIFIED_MANDATORY: '未标注强制/推荐属性',
  DEACTIVATE_INACTIVE: '版本已不是生效中的当前版本',
};

function lookupLabeled(map: Record<string, Labeled>, code: string | null | undefined): Labeled {
  if (!code) {
    return { label: '未知', type: 'info' };
  }
  return map[code] ?? { label: code, type: 'info' };
}

export function formatSourceType(sourceType: string | null | undefined): string {
  if (!sourceType) {
    return '—';
  }
  return SOURCE_TYPE_MAP[sourceType] ?? sourceType;
}

export function sourceTypeTagType(sourceType: string | null | undefined): TagType {
  return sourceType === 'OFFICIAL' ? 'success' : 'warning';
}

/** 版本状态：草稿/已发布/已废止/已被替代 */
export function formatVersionStatus(status: string | null | undefined): string {
  return lookupLabeled(VERSION_STATUS_MAP, status).label;
}

export function versionStatusTagType(status: string | null | undefined): TagType {
  return lookupLabeled(VERSION_STATUS_MAP, status).type;
}

/**
 * 文档状态：优先看 effectStatus；
 * NOT_EFFECTIVE 时再区分“草稿 / 已停用”（lifecycleState=DISABLED 表示曾发布后被停用且无替代）。
 */
export function formatDocumentStatus(effectStatus: string | null | undefined, lifecycleState?: string | null): string {
  if (effectStatus === 'EFFECTIVE') {
    return '已发布';
  }
  if (effectStatus === 'REPEALED') {
    return '已废止';
  }
  if (effectStatus === 'SUPERSEDED') {
    return '已被替代';
  }
  if (lifecycleState === 'DISABLED') {
    return '已停用';
  }
  if (lifecycleState === 'PUBLISHED') {
    return '已发布';
  }
  return '草稿';
}

export function documentStatusTagType(effectStatus: string | null | undefined, lifecycleState?: string | null): TagType {
  if (effectStatus === 'EFFECTIVE' || (lifecycleState === 'PUBLISHED' && effectStatus !== 'REPEALED' && effectStatus !== 'SUPERSEDED')) {
    return 'success';
  }
  if (effectStatus === 'REPEALED') {
    return 'danger';
  }
  if (effectStatus === 'SUPERSEDED') {
    return 'warning';
  }
  return 'info';
}

/** 文档列表/详情可直接使用的状态文案（lifecycleState 与 effectStatus 组合） */
export function documentStatusText(doc: Pick<StandardDocument, 'effectStatus' | 'lifecycleState'>): string {
  return formatDocumentStatus(doc.effectStatus, doc.lifecycleState);
}

export function documentStatusType(doc: Pick<StandardDocument, 'effectStatus' | 'lifecycleState'>): TagType {
  return documentStatusTagType(doc.effectStatus, doc.lifecycleState);
}

export function formatParseState(state: string | null | undefined): string {
  return lookupLabeled(PARSE_STATE_MAP, state).label;
}

export function parseStateTagType(state: string | null | undefined): TagType {
  return lookupLabeled(PARSE_STATE_MAP, state).type;
}

export function formatMandatory(mandatory: string | null | undefined): string {
  return lookupLabeled(MANDATORY_MAP, mandatory).label;
}

export function mandatoryTagType(mandatory: string | null | undefined): TagType {
  return lookupLabeled(MANDATORY_MAP, mandatory).type;
}

export function formatClauseStatus(status: string | null | undefined): string {
  return lookupLabeled(CLAUSE_STATUS_MAP, status).label;
}

export function clauseStatusTagType(status: string | null | undefined): TagType {
  return lookupLabeled(CLAUSE_STATUS_MAP, status).type;
}

export function formatDeactivateAction(action: string | null | undefined): string {
  if (!action) {
    return '—';
  }
  return DEACTIVATE_ACTION_MAP[action] ?? action;
}

/** 发布校验项/提示码 → 中文短标签；未知码原样返回 */
export function formatCheckCode(code: string | null | undefined): string {
  if (!code) {
    return '未知校验项';
  }
  return CHECK_CODE_MAP[code] ?? code;
}

export function isParseBusy(state: string | null | undefined): boolean {
  return state === 'QUEUED' || state === 'PARSING';
}

/** 把锚点页码压缩成“第 3 页 / 第 1、2 页”，无锚点返回 — */
export function formatAnchorPages(anchors: Anchor[] | null | undefined): string {
  if (!anchors || anchors.length === 0) {
    return '—';
  }
  const pages = Array.from(new Set(anchors.map((item) => item.page).filter((page) => Number.isFinite(page)))).sort(
    (a, b) => a - b,
  );
  if (pages.length === 0) {
    return '—';
  }
  return `第 ${pages.join('、')} 页`;
}

/** 锚点明细（只读展示）：第 3 页 · 字符 120–486 · 路径 */
export function formatAnchorDetail(anchor: Anchor): string {
  const path = anchor.clauseNoPath ? ` · ${anchor.clauseNoPath}` : '';
  return `第 ${anchor.page} 页 · 字符 ${anchor.charStart}–${anchor.charEnd}${path}`;
}

/** 版本列表/卡片用：草稿展示实时条款数，已发布版本优先展示发布时条款数 */
export function formatClauseCountText(
  version: Pick<StandardVersion, 'publishedClauseCount' | 'clauseCount' | 'effectStatus'>,
): string {
  if (version.effectStatus === 'DRAFT') {
    return String(version.clauseCount ?? 0);
  }
  const value = version.publishedClauseCount ?? version.clauseCount;
  return value === null || value === undefined ? '—' : String(value);
}

/** 条款正文摘要（列表用），保留原文字符、不改变内容仅截断展示 */
export function summarizeClauseText(text: string | null | undefined, max = 60): string {
  const value = text ?? '';
  if (!value) {
    return '—';
  }
  const flat = value.replace(/\s+/g, ' ').trim();
  if (!flat) {
    return '—';
  }
  return flat.length > max ? `${flat.slice(0, max)}…` : flat;
}

/** 收集若干条款上的领域标签（去重、保持出现顺序），用于批量标签与编辑时的候选项 */
export function collectDomainTags(clauses: Pick<KbClause, 'domainTags'>[], seed: string[] = []): string[] {
  const seen = new Set<string>();
  const result: string[] = [];
  const push = (tag: string): void => {
    const value = tag.trim();
    if (value && !seen.has(value)) {
      seen.add(value);
      result.push(value);
    }
  };
  seed.forEach(push);
  clauses.forEach((clause) => (clause.domainTags ?? []).forEach(push));
  return result;
}

/** 清洗标签列表：trim、去空、去重，保持顺序（与后端清理口径一致） */
export function cleanTags(tags: string[] | null | undefined): string[] {
  const seen = new Set<string>();
  const result: string[] = [];
  for (const raw of tags ?? []) {
    const value = String(raw ?? '').trim();
    if (value && !seen.has(value)) {
      seen.add(value);
      result.push(value);
    }
  }
  return result;
}

export const MANDATORY_OPTIONS: { value: Mandatory; label: string }[] = [
  { value: 'MANDATORY', label: '强制' },
  { value: 'RECOMMENDED', label: '推荐' },
  { value: 'UNSPECIFIED', label: '未标注' },
];
