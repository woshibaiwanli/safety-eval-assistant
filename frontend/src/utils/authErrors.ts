import { isApiError, toApiError } from '@/api/http';

/** 登录接口错误码 → 用户可读文案（分支只按 code） */
export const LOGIN_ERROR_MESSAGES: Record<string, string> = {
  'SAE-AUTH-3005': '用户名或密码错误',
  'SAE-AUTH-3004': '登录失败次数过多，请稍后再试',
  'SAE-AUTH-2001': '账号已停用，请联系管理员',
  'SAE-AUTH-1001': '请检查输入内容后重试',
};

/** 修改密码接口错误码 → 文案 */
export const CHANGE_PASSWORD_ERROR_MESSAGES: Record<string, string> = {
  'SAE-AUTH-1003': '旧密码不正确',
  'SAE-AUTH-1002': '新密码不符合安全策略，请按提示调整',
};

export interface MappedError {
  /** 表单上方展示的整体文案 */
  message: string;
  /** 字段级错误：field → reason 中文提示 */
  fieldErrors: Record<string, string>;
  /** 便于用户报障时反馈 */
  traceId?: string;
}

function collectFieldErrors(err: unknown): Record<string, string> {
  const result: Record<string, string> = {};
  if (!isApiError(err) || !err.fieldErrors) {
    return result;
  }
  for (const item of err.fieldErrors) {
    if (item.field) {
      result[item.field] = item.reason || '输入不合法';
    }
  }
  return result;
}

function mapByTable(err: unknown, table: Record<string, string>, fallback: string): MappedError {
  const apiError = toApiError(err);
  const message = table[apiError.code] ?? (apiError.detail || apiError.title || fallback);
  return {
    message,
    fieldErrors: collectFieldErrors(err),
    traceId: apiError.traceId,
  };
}

export function mapLoginError(err: unknown): MappedError {
  return mapByTable(err, LOGIN_ERROR_MESSAGES, '登录失败，请稍后重试');
}

export function mapChangePasswordError(err: unknown): MappedError {
  return mapByTable(err, CHANGE_PASSWORD_ERROR_MESSAGES, '修改密码失败，请稍后重试');
}
