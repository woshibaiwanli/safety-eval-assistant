import { describe, expect, it } from 'vitest';
import {
  formatJobState,
  formatJobType,
  isJobSucceeded,
  isJobTerminal,
  jobProgressPercent,
  jobStateTagType,
} from './job';

describe('job 状态映射', () => {
  it('六种任务状态的中文与标签颜色', () => {
    expect(formatJobState('PENDING')).toBe('排队中');
    expect(formatJobState('RUNNING')).toBe('执行中');
    expect(formatJobState('SUCCEEDED')).toBe('已完成');
    expect(formatJobState('PARTIAL')).toBe('部分成功');
    expect(formatJobState('FAILED')).toBe('失败');
    expect(formatJobState('CANCELLED')).toBe('已取消');
    expect(formatJobState(null)).toBe('—');
    expect(jobStateTagType('SUCCEEDED')).toBe('success');
    expect(jobStateTagType('FAILED')).toBe('danger');
    expect(jobStateTagType('RUNNING')).toBe('warning');
  });

  it('终态判断与成功判断', () => {
    expect(isJobTerminal('PENDING')).toBe(false);
    expect(isJobTerminal('RUNNING')).toBe(false);
    expect(isJobTerminal('SUCCEEDED')).toBe(true);
    expect(isJobTerminal('PARTIAL')).toBe(true);
    expect(isJobTerminal('FAILED')).toBe(true);
    expect(isJobTerminal('CANCELLED')).toBe(true);
    expect(isJobTerminal(undefined)).toBe(false);
    expect(isJobSucceeded('SUCCEEDED')).toBe(true);
    expect(isJobSucceeded('PARTIAL')).toBe(true);
    expect(isJobSucceeded('FAILED')).toBe(false);
  });

  it('任务类型中文', () => {
    expect(formatJobType('KB_PARSE')).toBe('标准解析');
    expect(formatJobType('KB_REINDEX')).toBe('重建切片');
    expect(formatJobType('UNKNOWN')).toBe('UNKNOWN');
    expect(formatJobType(null)).toBe('—');
  });

  it('进度百分比：total 为 0 时返回 0，区间内取整并夹在 0..100', () => {
    expect(jobProgressPercent(null)).toBe(0);
    expect(jobProgressPercent({ progressDone: 10, progressTotal: 0 })).toBe(0);
    expect(jobProgressPercent({ progressDone: 30, progressTotal: 100 })).toBe(30);
    expect(jobProgressPercent({ progressDone: 1, progressTotal: 3 })).toBe(33);
    expect(jobProgressPercent({ progressDone: 120, progressTotal: 100 })).toBe(100);
    expect(jobProgressPercent({ progressDone: -5, progressTotal: 100 })).toBe(0);
  });
});
