import { describe, expect, it } from 'vitest';
import {
  BATCH_TEMPLATE_FILE_NAME,
  batchRowStatusTagType,
  defaultBatchErrorReportFileName,
  defaultBatchResultExportFileName,
  formatBatchRowErrors,
  formatBatchRowStatus,
} from './remediation';

describe('utils/remediation 批量行状态映射', () => {
  it('formatBatchRowStatus：OK=可处理、ERROR=错误、SKIP=跳过', () => {
    expect(formatBatchRowStatus('OK')).toBe('可处理');
    expect(formatBatchRowStatus('ERROR')).toBe('错误');
    expect(formatBatchRowStatus('SKIP')).toBe('跳过');
  });

  it('formatBatchRowStatus：空值返回 —，未知状态原样返回', () => {
    expect(formatBatchRowStatus(null)).toBe('—');
    expect(formatBatchRowStatus(undefined)).toBe('—');
    expect(formatBatchRowStatus('')).toBe('—');
    expect(formatBatchRowStatus('UNKNOWN_STATE')).toBe('UNKNOWN_STATE');
  });

  it('batchRowStatusTagType：OK 绿 / ERROR 红 / SKIP 黄 / 空·未知灰', () => {
    expect(batchRowStatusTagType('OK')).toBe('success');
    expect(batchRowStatusTagType('ERROR')).toBe('danger');
    expect(batchRowStatusTagType('SKIP')).toBe('warning');
    expect(batchRowStatusTagType(null)).toBe('info');
    expect(batchRowStatusTagType(undefined)).toBe('info');
    expect(batchRowStatusTagType('OTHER')).toBe('info');
  });
});

describe('utils/remediation 批量行错误原因', () => {
  it('formatBatchRowErrors：多条用分号拼接列名与原因', () => {
    expect(
      formatBatchRowErrors([
        { column: '问题单ID', reason: '问题单不存在' },
        { column: '覆盖时限', reason: '时限格式不正确' },
      ]),
    ).toBe('问题单ID：问题单不存在；覆盖时限：时限格式不正确');
  });

  it('formatBatchRowErrors：空或缺失返回 —', () => {
    expect(formatBatchRowErrors([])).toBe('—');
    expect(formatBatchRowErrors(null)).toBe('—');
    expect(formatBatchRowErrors(undefined)).toBe('—');
  });
});

describe('utils/remediation 批量文件名兜底', () => {
  it('错误报告与结果导出文件名带 jobId 与 xlsx 后缀', () => {
    expect(defaultBatchErrorReportFileName('5')).toBe('批量整改错误报告-5.xlsx');
    expect(defaultBatchResultExportFileName('5')).toBe('批量整改结果-5.xlsx');
    expect(defaultBatchErrorReportFileName('')).toBe('批量整改错误报告-未知.xlsx');
  });

  it('模板文件名常量', () => {
    expect(BATCH_TEMPLATE_FILE_NAME).toBe('批量整改导入模板.xlsx');
  });
});
