/**
 * M5 单条整改方案工具：模式/来源映射、导出文件名解析（复用台账口径）。
 */

import type { TagType } from './kb';

// ---------- 方案模式 ----------

const REMEDIATION_MODE_MAP: Record<string, { label: string; type: TagType }> = {
  LIVE: { label: '正式', type: 'success' },
  DRAFT_REFERENCE: { label: '草稿参考（未入台账）', type: 'warning' },
};

export function formatRemediationMode(mode: string | null | undefined): string {
  if (!mode) {
    return '—';
  }
  return REMEDIATION_MODE_MAP[mode]?.label ?? mode;
}

export function remediationModeTagType(mode: string | null | undefined): TagType {
  if (!mode) {
    return 'info';
  }
  return REMEDIATION_MODE_MAP[mode]?.type ?? 'info';
}

/** 是否草稿参考模式（页面顶部横幅用） */
export function isDraftReference(draftReference: boolean | undefined, mode: string | null | undefined): boolean {
  return draftReference === true || mode === 'DRAFT_REFERENCE';
}

// ---------- 措施来源徽标（只读展示） ----------

const MEASURE_SOURCE_MAP: Record<string, { label: string; type: TagType }> = {
  BASED_ON_FACT: { label: '基于事实', type: 'info' },
  AI_SUGGESTION: { label: 'AI 建议', type: 'warning' },
};

export function formatMeasureSource(source: string | null | undefined): string {
  if (!source) {
    return '基于事实';
  }
  return MEASURE_SOURCE_MAP[source]?.label ?? source;
}

export function measureSourceTagType(source: string | null | undefined): TagType {
  if (!source) {
    return 'info';
  }
  return MEASURE_SOURCE_MAP[source]?.type ?? 'info';
}

// ---------- 措施块 ----------

/** 三个措施块的 key（与后端字段名一致） */
export type MeasureBlockKey = 'corrective' | 'preventive' | 'extraMeasures';

export const MEASURE_BLOCK_TITLES: Record<MeasureBlockKey, string> = {
  corrective: '纠正措施',
  preventive: '预防措施',
  extraMeasures: '附加措施',
};

// ---------- 导出文件名 ----------

/** 导出文件名兜底：整改方案-<issueId>-v<currentVersion>.docx */
export function defaultRemediationExportFileName(issueId: string, version: number | null | undefined): string {
  return `整改方案-${issueId || '未知'}-v${version ?? 1}.docx`;
}

// ---------- M6 批量整改 ----------

/** 批量预览行状态：OK=可处理、ERROR=错误、SKIP=跳过 */
const BATCH_ROW_STATUS_MAP: Record<string, { label: string; type: TagType }> = {
  OK: { label: '可处理', type: 'success' },
  ERROR: { label: '错误', type: 'danger' },
  SKIP: { label: '跳过', type: 'warning' },
};

/** 批量行状态中文文案（未知状态原样返回） */
export function formatBatchRowStatus(status: string | null | undefined): string {
  if (!status) {
    return '—';
  }
  return BATCH_ROW_STATUS_MAP[status]?.label ?? status;
}

/** 批量行状态徽标颜色 */
export function batchRowStatusTagType(status: string | null | undefined): TagType {
  if (!status) {
    return 'info';
  }
  return BATCH_ROW_STATUS_MAP[status]?.type ?? 'info';
}

/** 批量预览行错误原因拼接（多条用分号连接） */
export function formatBatchRowErrors(errors: { column: string; reason: string }[] | null | undefined): string {
  if (!errors || errors.length === 0) {
    return '—';
  }
  return errors.map((item) => `${item.column}：${item.reason}`).join('；');
}

/** 错误报告下载文件名兜底：批量整改错误报告-<jobId>.xlsx */
export function defaultBatchErrorReportFileName(jobId: string): string {
  return `批量整改错误报告-${jobId || '未知'}.xlsx`;
}

/** 结果导出下载文件名兜底：批量整改结果-<jobId>.xlsx */
export function defaultBatchResultExportFileName(jobId: string): string {
  return `批量整改结果-${jobId || '未知'}.xlsx`;
}

/** Excel 模板下载文件名兜底 */
export const BATCH_TEMPLATE_FILE_NAME = '批量整改导入模板.xlsx';
