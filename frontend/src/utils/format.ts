/** ISO-8601 时间戳 → 本地可读时间（YYYY-MM-DD HH:mm），异常输入原样返回 */
export function formatDateTime(value: string | null | undefined): string {
  if (!value) {
    return '—';
  }
  const date = new Date(value);
  if (Number.isNaN(date.getTime())) {
    return value;
  }
  const pad = (num: number): string => String(num).padStart(2, '0');
  const y = date.getFullYear();
  const m = pad(date.getMonth() + 1);
  const d = pad(date.getDate());
  const hh = pad(date.getHours());
  const mm = pad(date.getMinutes());
  return `${y}-${m}-${d} ${hh}:${mm}`;
}

/** 项目时间范围展示：起止都可空 */
export function formatDateRange(start: string | null | undefined, end: string | null | undefined): string {
  if (!start && !end) {
    return '未设置';
  }
  return `${start ?? '未设置'} ~ ${end ?? '未设置'}`;
}

/** 长文本列表摘要，用于表格里压缩展示 */
export function summarize(text: string | null | undefined, max = 40): string {
  const value = (text ?? '').trim();
  if (!value) {
    return '—';
  }
  return value.length > max ? `${value.slice(0, max)}…` : value;
}
