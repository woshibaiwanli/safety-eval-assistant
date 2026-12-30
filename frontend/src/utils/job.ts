import type { Job, JobState } from '@/types/job';
import type { TagType } from './kb';

const JOB_STATE_MAP: Record<string, { label: string; type: TagType }> = {
  PENDING: { label: '排队中', type: 'info' },
  RUNNING: { label: '执行中', type: 'warning' },
  SUCCEEDED: { label: '已完成', type: 'success' },
  PARTIAL: { label: '部分成功', type: 'warning' },
  FAILED: { label: '失败', type: 'danger' },
  CANCELLED: { label: '已取消', type: 'info' },
};

const JOB_TYPE_MAP: Record<string, string> = {
  KB_PARSE: '标准解析',
  KB_REINDEX: '重建切片',
  KB_INDEX: '切片索引',
  EMBEDDING_BACKFILL: '向量回填',
  REMEDIATION_BATCH: '整改批处理',
};

/** 终态：轮询到这些状态后停止 */
const TERMINAL_STATES: JobState[] = ['SUCCEEDED', 'PARTIAL', 'FAILED', 'CANCELLED'];

export function formatJobState(state: string | null | undefined): string {
  if (!state) {
    return '—';
  }
  return JOB_STATE_MAP[state]?.label ?? state;
}

export function jobStateTagType(state: string | null | undefined): TagType {
  if (!state) {
    return 'info';
  }
  return JOB_STATE_MAP[state]?.type ?? 'info';
}

export function isJobTerminal(state: string | null | undefined): boolean {
  return TERMINAL_STATES.includes(state as JobState);
}

export function isJobSucceeded(state: string | null | undefined): boolean {
  return state === 'SUCCEEDED' || state === 'PARTIAL';
}

export function formatJobType(type: string | null | undefined): string {
  if (!type) {
    return '—';
  }
  return JOB_TYPE_MAP[type] ?? type;
}

/** 进度百分比：total 未知或为 0 时返回 0；对终态成功但进度缺失的按 100 展示由调用方决定 */
export function jobProgressPercent(job: Pick<Job, 'progressDone' | 'progressTotal'> | null | undefined): number {
  if (!job || !job.progressTotal || job.progressTotal <= 0) {
    return 0;
  }
  const percent = Math.floor((job.progressDone / job.progressTotal) * 100);
  return Math.max(0, Math.min(100, percent));
}
