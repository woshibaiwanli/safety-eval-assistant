/**
 * M5 问题单工具：状态/来源/扣分状态/证据状态/严重等级的中文映射与 el-tag 颜色，
 * 以及规范文本占位符切分、状态机判定。与 m5-spec §B1/§B5 口径一致。
 */

import type { TagType } from './kb';

// ---------- 问题单状态 ----------

const ISSUE_STATE_MAP: Record<string, { label: string; type: TagType }> = {
  DRAFT: { label: '草稿', type: 'info' },
  PENDING_FACTS: { label: '待补事实', type: 'warning' },
  AI_GENERATED: { label: '已生成', type: 'success' },
  PENDING_REVIEW: { label: '待复核', type: 'warning' },
  CONFIRMED: { label: '已确认', type: 'success' },
  REJECTED: { label: '已驳回', type: 'danger' },
  VOIDED: { label: '已作废', type: 'info' },
};

export function formatIssueState(state: string | null | undefined): string {
  if (!state) {
    return '—';
  }
  return ISSUE_STATE_MAP[state]?.label ?? state;
}

export function issueStateTagType(state: string | null | undefined): TagType {
  if (!state) {
    return 'info';
  }
  return ISSUE_STATE_MAP[state]?.type ?? 'info';
}

/** 状态筛选选项（顺序即界面展示顺序） */
export const ISSUE_STATE_OPTIONS: { value: string; label: string }[] = Object.entries(ISSUE_STATE_MAP).map(
  ([value, item]) => ({ value, label: item.label }),
);

/** "我的待补充"分组：待补事实 + 已生成（尚未复核的两态） */
export const ISSUE_STATE_TODO_VALUE = 'PENDING_FACTS,AI_GENERATED';

// ---------- 槽位来源徽标 ----------

const SLOT_SOURCE_MAP: Record<string, { label: string; type: TagType }> = {
  USER_INPUT: { label: '用户填写', type: 'info' },
  FOLLOW_UP: { label: '追问回答', type: 'success' },
  ENTERPRISE_PROFILE: { label: '企业档案', type: 'warning' },
};

export function formatSlotSource(source: string | null | undefined): string {
  if (!source) {
    return '未填写';
  }
  return SLOT_SOURCE_MAP[source]?.label ?? source;
}

export function slotSourceTagType(source: string | null | undefined): TagType {
  if (!source) {
    return 'info';
  }
  return SLOT_SOURCE_MAP[source]?.type ?? 'info';
}

// ---------- 扣分状态 ----------

const POINTS_STATE_MAP: Record<string, { label: string; type: TagType }> = {
  CALCULATED: { label: '已计算', type: 'success' },
  PENDING_MANUAL: { label: '待人工选择', type: 'warning' },
  PENDING_SUPPLEMENT: { label: '待补数量/规则', type: 'warning' },
  MANUAL_ADJUSTED: { label: '人工核定', type: 'info' },
};

export function formatPointsState(state: string | null | undefined): string {
  if (!state) {
    return '—';
  }
  return POINTS_STATE_MAP[state]?.label ?? state;
}

export function pointsStateTagType(state: string | null | undefined): TagType {
  if (!state) {
    return 'info';
  }
  return POINTS_STATE_MAP[state]?.type ?? 'info';
}

// ---------- 证据状态 ----------

const EVIDENCE_STATUS_MAP: Record<string, { label: string; type: TagType }> = {
  PENDING_EVIDENCE: { label: '证据待补', type: 'warning' },
  COMPLETE: { label: '证据齐全', type: 'success' },
};

export function formatEvidenceStatus(status: string | null | undefined): string {
  if (!status) {
    return '—';
  }
  return EVIDENCE_STATUS_MAP[status]?.label ?? status;
}

export function evidenceStatusTagType(status: string | null | undefined): TagType {
  if (!status) {
    return 'info';
  }
  return EVIDENCE_STATUS_MAP[status]?.type ?? 'info';
}

// ---------- 严重等级（M5 字典：GENERAL/IMPORTANT/SEVERE） ----------

const SEVERITY_MAP: Record<string, { label: string; type: TagType }> = {
  GENERAL: { label: '一般', type: 'info' },
  IMPORTANT: { label: '较重', type: 'warning' },
  SEVERE: { label: '严重', type: 'danger' },
};

export function formatSeverity(severity: string | null | undefined): string {
  if (!severity) {
    return '—';
  }
  return SEVERITY_MAP[severity]?.label ?? severity;
}

export function severityTagType(severity: string | null | undefined): TagType {
  if (!severity) {
    return 'info';
  }
  return SEVERITY_MAP[severity]?.type ?? 'info';
}

/** 严重等级筛选选项 */
export const SEVERITY_OPTIONS: { value: string; label: string }[] = Object.entries(SEVERITY_MAP).map(
  ([value, item]) => ({ value, label: item.label }),
);

// ---------- 问题类型（演示字典） ----------

const ISSUE_TYPE_MAP: Record<string, string> = {
  COMPLIANCE: '合规类',
  MANAGEMENT: '管理类',
  SITE: '现场类',
};

export function formatIssueType(type: string | null | undefined): string {
  if (!type) {
    return '—';
  }
  return ISSUE_TYPE_MAP[type] ?? type;
}

// ---------- 占位符切分（规范文本高亮） ----------

export interface NormalizedSegment {
  text: string;
  /** 该段是否为【待补充：X】占位符 */
  placeholder: boolean;
}

/** 按【待补充：…】切分规范文本，供前端高亮渲染；空文本返回空数组 */
export function splitNormalizedSegments(text: string | null | undefined): NormalizedSegment[] {
  const value = text ?? '';
  if (!value) {
    return [];
  }
  const segments: NormalizedSegment[] = [];
  const regex = /【待补充：[^】]*】/g;
  let lastIndex = 0;
  let match: RegExpExecArray | null = regex.exec(value);
  while (match !== null) {
    if (match.index > lastIndex) {
      segments.push({ text: value.slice(lastIndex, match.index), placeholder: false });
    }
    segments.push({ text: match[0], placeholder: true });
    lastIndex = match.index + match[0].length;
    match = regex.exec(value);
  }
  if (lastIndex < value.length) {
    segments.push({ text: value.slice(lastIndex), placeholder: false });
  }
  return segments;
}

// ---------- 状态机判定（按钮显隐用，与 §B1 各端点的 state 约束一致） ----------

/** 提交复核：仅 DRAFT / PENDING_FACTS / AI_GENERATED */
export function canSubmitReview(state: string | null | undefined): boolean {
  return state === 'DRAFT' || state === 'PENDING_FACTS' || state === 'AI_GENERATED';
}

/** 确认 / 驳回：仅 PENDING_REVIEW */
export function canConfirmOrReject(state: string | null | undefined): boolean {
  return state === 'PENDING_REVIEW';
}

/** 作废：仅 CONFIRMED（终态） */
export function canVoid(state: string | null | undefined): boolean {
  return state === 'CONFIRMED';
}

/** 复制为新草稿：CONFIRMED / REJECTED */
export function canCopy(state: string | null | undefined): boolean {
  return state === 'CONFIRMED' || state === 'REJECTED';
}

/** 生成整改方案：AI_GENERATED（草稿参考）或 CONFIRMED（正式） */
export function canGenerateRemediation(state: string | null | undefined): boolean {
  return state === 'AI_GENERATED' || state === 'CONFIRMED';
}

/** 是否属于未定稿（可继续编辑要素/追问） */
export function isEditableState(state: string | null | undefined): boolean {
  return canSubmitReview(state);
}

// ---------- 追问表单 ----------

/** 追问表单的本地值：field → {value, unit?}；空串表示未填 */
export interface FollowupFormValue {
  value: string;
  unit?: string;
}

/**
 * 把追问表单值转为 supplement 的 answers：跳过未填项（支持只填部分提交）。
 * 值 trim 后为空即视为未填。
 */
export function buildSupplementAnswers(form: Record<string, FollowupFormValue>): { field: string; value: string; unit?: string }[] {
  const answers: { field: string; value: string; unit?: string }[] = [];
  for (const [field, item] of Object.entries(form)) {
    const value = (item?.value ?? '').trim();
    if (!value) {
      continue;
    }
    const answer: { field: string; value: string; unit?: string } = { field, value };
    const unit = (item?.unit ?? '').trim();
    if (unit) {
      answer.unit = unit;
    }
    answers.push(answer);
  }
  return answers;
}

/** 后补证据对话框输入 → items（按行拆分，去空行，每条 ≤200 字截断） */
export function buildEvidenceItems(raw: string): { description: string }[] {
  return raw
    .split(/\r?\n/)
    .map((line) => line.trim())
    .filter((line) => line.length > 0)
    .map((line) => ({ description: line.slice(0, 200) }));
}

// ---------- 扣分展示 ----------

/** 扣分展示：RANGE 且 points 为空但区间可用 → "min–max 分（需人工选择）"；否则数值或 — */
export function formatPointsDisplay(
  points: number | null | undefined,
  rule: { lower: number | null; upper: number | null; scoreMode?: string } | null | undefined,
): string {
  if (points !== null && points !== undefined && Number.isFinite(Number(points))) {
    return `${Number(points)} 分`;
  }
  if (rule?.scoreMode === 'RANGE' && rule.lower !== null && rule.upper !== null) {
    return `${rule.lower}–${rule.upper} 分（需人工选择）`;
  }
  return '待计算';
}
