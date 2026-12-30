import type { RuleLevel, ScoringRule, ScoringUnit, StepTier } from '@/types/rule';
import type { TagType } from './kb';

export interface RuleOption<T extends string = string> {
  value: T;
  label: string;
  type?: TagType;
}

export const RULE_LEVEL_OPTIONS: { value: RuleLevel; label: string; type: TagType }[] = [
  { value: 'GENERAL', label: '一般', type: 'info' },
  { value: 'SERIOUS', label: '严重', type: 'warning' },
  { value: 'CRITICAL', label: '重大', type: 'danger' },
];

export const SCORING_UNIT_OPTIONS: { value: ScoringUnit; label: string; short: string }[] = [
  { value: 'PER_ITEM', label: '每具', short: '具' },
  { value: 'PER_PLACE', label: '每处', short: '处' },
  { value: 'PER_POINT', label: '每项', short: '项' },
  { value: 'PER_TIME', label: '每次', short: '次' },
  { value: 'PER_PERSON', label: '每人', short: '人' },
];

export const CALC_MODE_OPTIONS: { value: 'FIXED' | 'RANGE' | 'STEP'; label: string }[] = [
  { value: 'FIXED', label: '固定分' },
  { value: 'RANGE', label: '区间分' },
  { value: 'STEP', label: '阶梯分' },
];

const RULE_STATE_MAP: Record<string, { label: string; type: TagType }> = {
  DRAFT: { label: '草稿', type: 'info' },
  PUBLISHED: { label: '已发布', type: 'success' },
  DISABLED: { label: '已停用', type: 'warning' },
};

const IMPORT_ACTION_MAP: Record<string, { label: string; type: TagType }> = {
  CREATE: { label: '新建', type: 'success' },
  UPDATE_DRAFT: { label: '更新草稿', type: 'warning' },
  NEW_VERSION: { label: '新建版本', type: 'info' },
  UNCHANGED: { label: '无变化', type: 'info' },
  ERROR: { label: '错误', type: 'danger' },
};

function findOption<T extends string>(
  options: readonly { value: T; label: string }[],
  value: string | null | undefined,
): { value: T; label: string } | null {
  if (!value) {
    return null;
  }
  const found = options.find((item) => item.value === value);
  return found ?? null;
}

export function formatRuleLevel(level: string | null | undefined): string {
  const option = findOption(RULE_LEVEL_OPTIONS, level);
  return option ? option.label : level || '—';
}

export function ruleLevelTagType(level: string | null | undefined): TagType {
  const option = RULE_LEVEL_OPTIONS.find((item) => item.value === level);
  return option ? option.type : 'info';
}

export function formatScoringUnit(unit: string | null | undefined): string {
  const option = findOption(SCORING_UNIT_OPTIONS, unit);
  return option ? option.label : unit || '—';
}

export function shortScoringUnit(unit: string | null | undefined): string {
  if (!unit) {
    return '';
  }
  const option = SCORING_UNIT_OPTIONS.find((item) => item.value === unit);
  return option ? option.short : unit;
}

export function formatCalcMode(mode: string | null | undefined): string {
  const option = findOption(CALC_MODE_OPTIONS, mode);
  return option ? option.label : mode || '—';
}

export function formatRuleState(state: string | null | undefined): string {
  if (!state) {
    return '—';
  }
  return RULE_STATE_MAP[state]?.label ?? state;
}

export function ruleStateTagType(state: string | null | undefined): TagType {
  if (!state) {
    return 'info';
  }
  return RULE_STATE_MAP[state]?.type ?? 'info';
}

export function formatRuleImportAction(action: string | null | undefined): string {
  if (!action) {
    return '—';
  }
  return IMPORT_ACTION_MAP[action]?.label ?? action;
}

export function ruleImportActionTagType(action: string | null | undefined): TagType {
  if (!action) {
    return 'info';
  }
  return IMPORT_ACTION_MAP[action]?.type ?? 'info';
}

/** 数字展示：去掉无意义的尾随 0（1.00 → 1，1.50 → 1.5），非数字原样返回 */
export function formatPoints(value: number | string | null | undefined): string {
  if (value === null || value === undefined || value === '') {
    return '—';
  }
  const num = typeof value === 'number' ? value : Number(value);
  if (!Number.isFinite(num)) {
    return String(value);
  }
  return String(Math.round(num * 100) / 100);
}

/** 阶梯分档摘要：1–2 次: 2 分；3 次及以上: 4 分 */
export function formatStepTiers(tiers: StepTier[] | null | undefined, unitShort = ''): string {
  if (!tiers || tiers.length === 0) {
    return '未配置阶梯';
  }
  const unit = unitShort ? ` ${unitShort}` : '';
  const parts = tiers.map((tier) => {
    if (tier.to === null || tier.to === undefined) {
      return `${tier.from}${unit}及以上: ${formatPoints(tier.points)} 分`;
    }
    const range = tier.from === tier.to ? `${tier.from}${unit}` : `${tier.from}–${tier.to}${unit}`;
    return `${range}: ${formatPoints(tier.points)} 分`;
  });
  return parts.join('；');
}

/**
 * 规则计算方式表达式摘要（列表与详情共用）：
 * FIXED：1 分/具（上限 2 分）；RANGE：1–2 分/具（上限 2 分）；STEP：1–2 次: 2 分；3 次及以上: 4 分
 */
export function formatRuleFormula(
  rule: Pick<ScoringRule, 'calcMode' | 'unitPoints' | 'rangeMin' | 'rangeMax' | 'stepTiers' | 'maxPoints' | 'scoringUnit'>,
): string {
  const short = shortScoringUnit(rule.scoringUnit);
  const perUnit = short ? `/${short}` : '';
  const cap = rule.maxPoints !== null && rule.maxPoints !== undefined ? `（上限 ${formatPoints(rule.maxPoints)} 分）` : '';
  if (rule.calcMode === 'FIXED') {
    if (rule.unitPoints === null || rule.unitPoints === undefined) {
      return '未设置单位分值';
    }
    return `${formatPoints(rule.unitPoints)} 分${perUnit}${cap}`;
  }
  if (rule.calcMode === 'RANGE') {
    if (rule.rangeMin === null || rule.rangeMin === undefined || rule.rangeMax === null || rule.rangeMax === undefined) {
      return '未设置区间';
    }
    return `${formatPoints(rule.rangeMin)}–${formatPoints(rule.rangeMax)} 分${perUnit}${cap}`;
  }
  if (rule.calcMode === 'STEP') {
    return formatStepTiers(rule.stepTiers, short);
  }
  return '—';
}

/**
 * 解析阶梯文本语法：`1-2:1;3-:2`（分号分隔，to 为空或 `+` 表示无上限）。
 * 解析失败抛出带中文原因的 Error，供表单内联提示。
 */
export function parseStepTiersText(raw: string): StepTier[] {
  const text = (raw ?? '').trim();
  if (!text) {
    throw new Error('请输入阶梯表达式，例如 1-2:1;3-:2');
  }
  const parts = text
    .split(/[;；\n]/)
    .map((part) => part.trim())
    .filter((part) => part.length > 0);
  if (parts.length === 0) {
    throw new Error('请输入阶梯表达式，例如 1-2:1;3-:2');
  }
  const tiers: StepTier[] = [];
  for (const part of parts) {
    // 写法一：`from-to:points`，to 留空表示无上限（如 3-:2）
    const dash = /^(\d+)\s*-\s*(\d*)\s*[:：]\s*(\d+(?:\.\d+)?)$/.exec(part);
    if (dash) {
      const from = Number(dash[1]);
      const toText = dash[2];
      const to = toText === '' ? null : Number(toText);
      tiers.push({ from, to, points: Number(dash[3]) });
      continue;
    }
    // 写法二：`from+:points` 表示无上限（如 3+:2）
    const plus = /^(\d+)\s*\+\s*[:：]\s*(\d+(?:\.\d+)?)$/.exec(part);
    if (plus) {
      tiers.push({ from: Number(plus[1]), to: null, points: Number(plus[2]) });
      continue;
    }
    throw new Error(`无法解析阶梯“${part}”，请使用 1-2:1 或 3-:2 的形式`);
  }
  return tiers;
}

/** 阶梯数组 → 文本语法（编辑回填用） */
export function formatStepTiersText(tiers: StepTier[] | null | undefined): string {
  if (!tiers || tiers.length === 0) {
    return '';
  }
  return tiers
    .map((tier) => `${tier.from}-${tier.to === null || tier.to === undefined ? '' : tier.to}:${formatPoints(tier.points)}`)
    .join(';');
}

/** 字段名 → 中文列名（导入变更明细里展示 field 时使用） */
export const RULE_FIELD_LABELS: Record<string, string> = {
  ruleCode: '规则编码',
  title: '规则名称',
  ruleText: '规则原文',
  level: '等级',
  issueType: '问题类型',
  scoringUnit: '计分单位',
  calcMode: '计算方式',
  unitPoints: '单位分值',
  rangeMin: '区间下限',
  rangeMax: '区间上限',
  stepTiers: '阶梯分档',
  maxPoints: '单条上限',
  stackable: '可叠加',
  effectiveFrom: '生效起始',
  effectiveTo: '生效截止',
  sourceNote: '来源说明',
  clauseId: '关联条款',
  standardVersionId: '标准版本',
};

export function formatRuleFieldName(field: string): string {
  return RULE_FIELD_LABELS[field] ?? field;
}

/** 导入结果 changes 的 before/after 值展示（只做展示，不参与写回） */
export function formatImportValue(field: string, value: unknown): string {
  if (value === null || value === undefined || value === '') {
    return '（空）';
  }
  if (field === 'level') {
    return formatRuleLevel(String(value));
  }
  if (field === 'scoringUnit') {
    return formatScoringUnit(String(value));
  }
  if (field === 'calcMode') {
    return formatCalcMode(String(value));
  }
  if (field === 'stepTiers' && Array.isArray(value)) {
    return formatStepTiers(value as StepTier[]);
  }
  if (field === 'stackable') {
    return value === true ? '是' : '否';
  }
  if (Array.isArray(value)) {
    return value
      .map((item) => (item && typeof item === 'object' ? JSON.stringify(item) : String(item)))
      .join('、');
  }
  if (typeof value === 'object') {
    return JSON.stringify(value);
  }
  return String(value);
}
