/**
 * M5 复核台账工具：行状态展示口径、导出文件名解析（Content-Disposition RFC 5987）。
 */

import type { TagType } from './kb';
import { formatIssueState } from './issue';

/** 台账行状态文本：作废 → "已作废（不计分）"，其余复用问题单状态中文映射 */
export function formatLedgerRowState(row: { issueState: string; voidedAt: string | null }): string {
  if (row.voidedAt || row.issueState === 'VOIDED') {
    return '已作废（不计分）';
  }
  return formatIssueState(row.issueState);
}

/** 台账行是否置灰展示（已作废） */
export function isLedgerRowVoided(row: { issueState: string; voidedAt: string | null }): boolean {
  return row.voidedAt !== null || row.issueState === 'VOIDED';
}

/** 台账行状态 tag 颜色：作废灰、已确认绿、其它走状态映射兜底灰 */
export function ledgerRowStateTagType(row: { issueState: string; voidedAt: string | null }): TagType {
  if (isLedgerRowVoided(row)) {
    return 'info';
  }
  return row.issueState === 'CONFIRMED' ? 'success' : 'info';
}

/** 台账行扣分展示：作废行显示 "0（不计分）"，其余数值或 — */
export function formatLedgerPoints(row: { points: number | null; voidedAt: string | null; issueState: string }): string {
  if (isLedgerRowVoided(row)) {
    return '0（不计分）';
  }
  if (row.points === null || row.points === undefined || !Number.isFinite(Number(row.points))) {
    return '—';
  }
  return `${Number(row.points)} 分`;
}

// ---------- 导出文件名解析 ----------

/** 导出文件名兜底：台账-<yyyyMMdd-HHmmss>.xlsx（与后端 Content-Disposition 口径一致） */
export function defaultLedgerExportFileName(now: Date = new Date()): string {
  const pad = (num: number): string => String(num).padStart(2, '0');
  const stamp =
    `${now.getFullYear()}${pad(now.getMonth() + 1)}${pad(now.getDate())}` +
    `-${pad(now.getHours())}${pad(now.getMinutes())}${pad(now.getSeconds())}`;
  return `台账-${stamp}.xlsx`;
}

/**
 * 从 Content-Disposition 解析导出文件名：优先 RFC 5987 filename*（UTF-8），其次普通 filename。
 * 解析不出时返回传入的兜底名。
 */
export function parseExportFileName(disposition: string | null | undefined, fallback: string): string {
  if (!disposition) {
    return fallback;
  }
  const starMatch = /filename\*\s*=\s*(?:UTF-8|utf-8)''([^;]+)/i.exec(disposition);
  if (starMatch && starMatch[1]) {
    try {
      const decoded = decodeURIComponent(starMatch[1].trim().replace(/^"|"$/g, ''));
      if (decoded) {
        return decoded;
      }
    } catch {
      // 解码失败时继续尝试普通 filename
    }
  }
  const plainMatch = /filename\s*=\s*"?([^";]+)"?/i.exec(disposition);
  if (plainMatch && plainMatch[1]) {
    return plainMatch[1].trim();
  }
  return fallback;
}

/** 日期范围筛选 → from/to（含当天，用于 date-range picker 的 value-format YYYY-MM-DD） */
export function toDateRange(from: string | null | undefined, to: string | null | undefined): [string, string] | null {
  if (!from && !to) {
    return null;
  }
  return [from ?? '', to ?? ''];
}

/** 反向：date-range picker 值 → from/to；空数组或全空返回 null（不下发参数） */
export function fromDateRange(range: [string, string] | null | undefined): { from?: string; to?: string } {
  if (!range) {
    return {};
  }
  const [from, to] = range;
  const result: { from?: string; to?: string } = {};
  if (from) {
    result.from = from;
  }
  if (to) {
    result.to = to;
  }
  return result;
}
