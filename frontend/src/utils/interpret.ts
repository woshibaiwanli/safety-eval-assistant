/**
 * M4 条款解读（F2）的展示映射与工具函数。
 * 降级原因 / 告警 / 建议动作文案直接复用 retrieval 的映射口径；
 * 本文件只补充解读专属的来源标签、核查清单类型与通用版判定逻辑。
 */

import type { ChecklistItem, ChecklistType, InterpretResponse, RequirementPoint } from '@/types/interpret';
import type { TagType } from './kb';
import { formatDegradeReason, formatWarningCode, warningAlertType } from './retrieval';

/** 解读页与检索页共用同一套降级/告警文案 */
export { formatDegradeReason, formatWarningCode, warningAlertType };

// ---------- 要求点来源标签 ----------

const SOURCE_LABEL_MAP: Record<string, { label: string; type: TagType }> = {
  ORIGINAL: { label: '原文', type: 'success' },
  INFERENCE: { label: '推演', type: 'warning' },
};

/** 要求点来源标签文案（未知值原样返回） */
export function formatSourceLabel(sourceLabel: string | null | undefined): string {
  if (!sourceLabel) {
    return '原文';
  }
  return SOURCE_LABEL_MAP[sourceLabel]?.label ?? sourceLabel;
}

export function sourceLabelTagType(sourceLabel: string | null | undefined): TagType {
  if (!sourceLabel) {
    return 'success';
  }
  return SOURCE_LABEL_MAP[sourceLabel]?.type ?? 'info';
}

/** 是否展示 quote 引用块：有 quote 且非空才算（INFERENCE 无 quote） */
export function hasQuote(point: Pick<RequirementPoint, 'quote'> | null | undefined): boolean {
  return typeof point?.quote === 'string' && point.quote.trim().length > 0;
}

// ---------- 高频问题来源标签 ----------

const ISSUE_SOURCE_MAP: Record<string, { label: string; type: TagType }> = {
  RULE_KB: { label: '规则库/知识库已有', type: 'success' },
  AI_INFERENCE: { label: 'AI 推演（待评估员判断）', type: 'warning' },
};

export function formatIssueSource(source: string | null | undefined): string {
  if (!source) {
    return '—';
  }
  return ISSUE_SOURCE_MAP[source]?.label ?? source;
}

export function issueSourceTagType(source: string | null | undefined): TagType {
  if (!source) {
    return 'info';
  }
  return ISSUE_SOURCE_MAP[source]?.type ?? 'info';
}

// ---------- 核查清单类型与分组 ----------

const CHECKLIST_TYPE_MAP: Record<string, { label: string; order: number }> = {
  DOCUMENT: { label: '资料核查', order: 0 },
  SITE: { label: '现场核查', order: 1 },
  PERSON: { label: '人员访谈', order: 2 },
};

/** 核查清单类型中文标签（未知值原样返回） */
export function formatChecklistType(type: string | null | undefined): string {
  if (!type) {
    return '—';
  }
  return CHECKLIST_TYPE_MAP[type]?.label ?? type;
}

/** 三类核查的固定展示顺序 */
export const CHECKLIST_TYPE_ORDER: readonly ChecklistType[] = ['DOCUMENT', 'SITE', 'PERSON'];

export interface ChecklistGroup {
  type: ChecklistType | string;
  label: string;
  items: ChecklistItem[];
}

/**
 * 把 checklist 按类型分组，按 资料→现场→人员 的固定顺序输出；
 * 未知类型追加在末尾（label 用原值）；空数组返回空分组列表。
 */
export function groupChecklist(items: ChecklistItem[] | null | undefined): ChecklistGroup[] {
  const byType = new Map<string, ChecklistItem[]>();
  for (const item of items ?? []) {
    if (!item || typeof item !== 'object') {
      continue;
    }
    const key = item.type ?? '';
    const bucket = byType.get(key);
    if (bucket) {
      bucket.push(item);
    } else {
      byType.set(key, [item]);
    }
  }
  const groups: ChecklistGroup[] = [];
  for (const type of CHECKLIST_TYPE_ORDER) {
    const bucket = byType.get(type);
    if (bucket && bucket.length > 0) {
      groups.push({ type, label: formatChecklistType(type), items: bucket });
      byType.delete(type);
    }
  }
  // 兜底：未知类型按出现顺序追加
  for (const [type, bucket] of byType) {
    groups.push({ type, label: formatChecklistType(type), items: bucket });
  }
  return groups;
}

// ---------- 通用版 / 告警判定 ----------

/** 通用版横幅文案（与后端 GENERIC_VERSION 告警 message 同口径） */
export const GENERIC_VERSION_BANNER = '未结合企业业态，核查重点为通用版';

/** 是否展示通用版横幅：genericVersion=true 或 warnings 含 GENERIC_VERSION */
export function isGenericVersion(
  resp: Pick<InterpretResponse, 'genericVersion' | 'ai'> | null | undefined,
): boolean {
  if (!resp) {
    return false;
  }
  if (resp.genericVersion === true) {
    return true;
  }
  return (resp.ai?.warnings ?? []).some((warning) => warning.code === 'GENERIC_VERSION');
}

/** 是否展示「未官方核验」提示（clause.isCustomUnverified 或 CUSTOM_UNVERIFIED 告警） */
export function isCustomUnverified(resp: InterpretResponse | null | undefined): boolean {
  if (!resp) {
    return false;
  }
  if (resp.clause?.isCustomUnverified === true) {
    return true;
  }
  return (resp.ai?.warnings ?? []).some((warning) => warning.code === 'CUSTOM_UNVERIFIED');
}

/** 是否展示「标准版本已非现行有效」提示（DEPRECATED 告警） */
export function isDeprecated(resp: InterpretResponse | null | undefined): boolean {
  if (!resp) {
    return false;
  }
  return (resp.ai?.warnings ?? []).some((warning) => warning.code === 'DEPRECATED');
}

/** 解读是否未生成（aiStatus=NOT_GENERATED）：展示降级原因与重试按钮 */
export function isNotGenerated(resp: InterpretResponse | null | undefined): boolean {
  return resp?.ai?.aiStatus === 'NOT_GENERATED';
}

/** 是否支持重试：后端 suggestedActions 含 RETRY */
export function canRetry(resp: InterpretResponse | null | undefined): boolean {
  return (resp?.ai?.suggestedActions ?? []).some((action) => action.code === 'RETRY');
}

/** 是否展示「暂无关联评分规则，不自动给分」空态 */
export function hasLinkedRules(resp: InterpretResponse | null | undefined): boolean {
  return (resp?.linkedRules ?? []).length > 0;
}

// ---------- 文本格式化 ----------

/** 长文本压缩展示（条款原文折叠预览等） */
export function truncateText(text: string | null | undefined, max = 40): string {
  const value = (text ?? '').replace(/\s+/g, ' ').trim();
  if (!value) {
    return '—';
  }
  return value.length > max ? `${value.slice(0, max)}…` : value;
}

/** 生成解读前的入参校验：clauseId 必须为非空数字字符串，返回中文错误文案（空串=通过） */
export function validateClauseId(clauseId: string | null | undefined): string {
  const value = (clauseId ?? '').trim();
  if (!value) {
    return '请先选择要解读的条款，或粘贴数字条款 ID';
  }
  if (!/^\d+$/.test(value)) {
    return '条款 ID 必须为数字';
  }
  return '';
}

/** 补充说明校验：去空白后 ≤500 字，返回中文错误文案（空串=通过） */
export function validateSupplement(supplement: string | null | undefined): string {
  const value = (supplement ?? '').trim();
  if (value.length > 500) {
    return `补充说明去空白后不超过 500 个字（当前 ${value.length} 个）`;
  }
  return '';
}

/** 笔记内容校验：去空白后 1–5000 字，返回中文错误文案（空串=通过） */
export function validateNoteContent(content: string | null | undefined): string {
  const value = (content ?? '').trim();
  if (!value) {
    return '请填写笔记内容';
  }
  if (value.length > 5000) {
    return `笔记内容去空白后不超过 5000 个字（当前 ${value.length} 个）`;
  }
  return '';
}

/** 组装解读请求体：空串字段不下发（projectId 留空 = 通用版） */
export function buildInterpretPayload(input: {
  clauseId: string;
  projectId?: string | null;
  supplement?: string | null;
}): { clauseId: string; projectId?: string; supplement?: string } {
  const clauseId = (input.clauseId ?? '').trim();
  const payload: { clauseId: string; projectId?: string; supplement?: string } = { clauseId };
  const projectId = (input.projectId ?? '').trim();
  if (projectId) {
    payload.projectId = projectId;
  }
  const supplement = (input.supplement ?? '').trim();
  if (supplement) {
    payload.supplement = supplement;
  }
  return payload;
}
