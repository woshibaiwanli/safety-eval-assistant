import { describe, expect, it } from 'vitest';
import {
  defaultLedgerExportFileName,
  formatLedgerPoints,
  formatLedgerRowState,
  fromDateRange,
  isLedgerRowVoided,
  ledgerRowStateTagType,
  parseExportFileName,
  toDateRange,
} from './ledger';

describe('utils/ledger 台账行展示', () => {
  it('作废行显示"已作废（不计分）"且置灰', () => {
    const voided = { issueState: 'VOIDED', voidedAt: '2026-12-31T10:00:00+08:00' };
    const confirmed = { issueState: 'CONFIRMED', voidedAt: null };
    expect(formatLedgerRowState(voided)).toBe('已作废（不计分）');
    expect(formatLedgerRowState(confirmed)).toBe('已确认');
    expect(isLedgerRowVoided(voided)).toBe(true);
    expect(isLedgerRowVoided(confirmed)).toBe(false);
    expect(ledgerRowStateTagType(voided)).toBe('info');
    expect(ledgerRowStateTagType(confirmed)).toBe('success');
  });

  it('仅 issueState=VOIDED 但无 voidedAt 也视为作废', () => {
    expect(isLedgerRowVoided({ issueState: 'VOIDED', voidedAt: null })).toBe(true);
  });

  it('扣分展示：作废 0（不计分）、正常带单位、空为 —', () => {
    expect(formatLedgerPoints({ points: 3.5, voidedAt: null, issueState: 'CONFIRMED' })).toBe('3.5 分');
    expect(formatLedgerPoints({ points: 2, voidedAt: '2026-12-31T10:00:00+08:00', issueState: 'VOIDED' })).toBe(
      '0（不计分）',
    );
    expect(formatLedgerPoints({ points: null, voidedAt: null, issueState: 'CONFIRMED' })).toBe('—');
  });
});

describe('utils/ledger 导出文件名解析', () => {
  it('默认文件名：台账-<yyyyMMdd-HHmmss>.xlsx', () => {
    const name = defaultLedgerExportFileName(new Date(2026, 11, 31, 9, 5, 3));
    expect(name).toBe('台账-20261231-090503.xlsx');
  });

  it('优先 RFC 5987 filename*（UTF-8 解码）', () => {
    const encoded = encodeURIComponent('台账-20261231-090503.xlsx');
    const name = parseExportFileName(`attachment; filename="export.xlsx"; filename*=UTF-8''${encoded}`, 'fallback.xlsx');
    expect(name).toBe('台账-20261231-090503.xlsx');
  });

  it('无 filename* 时回退普通 filename（含引号）', () => {
    expect(parseExportFileName('attachment; filename="ledger.xlsx"', 'fallback.xlsx')).toBe('ledger.xlsx');
    expect(parseExportFileName('attachment; filename=ledger.xlsx', 'fallback.xlsx')).toBe('ledger.xlsx');
  });

  it('空头或解析失败时返回兜底名', () => {
    expect(parseExportFileName('', 'fallback.xlsx')).toBe('fallback.xlsx');
    expect(parseExportFileName(null, 'fallback.xlsx')).toBe('fallback.xlsx');
    expect(parseExportFileName('attachment', 'fallback.xlsx')).toBe('fallback.xlsx');
  });

  it('filename* 解码失败回退普通 filename', () => {
    // %ZZ 为非法百分号编码
    const disposition = `attachment; filename*=UTF-8''%ZZ; filename="ok.xlsx"`;
    expect(parseExportFileName(disposition, 'fallback.xlsx')).toBe('ok.xlsx');
  });
});

describe('utils/ledger 日期范围参数', () => {
  it('toDateRange：两侧为空返回 null', () => {
    expect(toDateRange('', '')).toBeNull();
    expect(toDateRange(null, undefined)).toBeNull();
    expect(toDateRange('2026-01-01', '')).toEqual(['2026-01-01', '']);
  });

  it('fromDateRange：空值不下发参数', () => {
    expect(fromDateRange(null)).toEqual({});
    expect(fromDateRange(['', ''])).toEqual({});
    expect(fromDateRange(['2026-01-01', '2026-01-31'])).toEqual({ from: '2026-01-01', to: '2026-01-31' });
    expect(fromDateRange(['2026-01-01', ''])).toEqual({ from: '2026-01-01' });
  });
});
