/**
 * 校验 redirect 参数，只允许站内相对路径，防开放重定向。
 * 不合法时返回 null，由调用方回落到默认落地页。
 */
export function safeRedirect(raw: unknown): string | null {
  if (typeof raw !== 'string') {
    return null;
  }
  const value = raw.trim();
  if (!value.startsWith('/') || value.startsWith('//')) {
    return null;
  }
  // 反斜杠会被部分浏览器当作协议相对 URL 解析
  if (value.includes('\\') || /^\/\s*\/+/.test(value)) {
    return null;
  }
  if (value.startsWith('/login')) {
    return null;
  }
  return value;
}
