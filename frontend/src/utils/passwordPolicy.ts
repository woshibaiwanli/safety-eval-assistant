/** 密码策略的前端体验校验（仅提示，最终以后端 SAE-AUTH-1002 为准） */

export const PASSWORD_MIN_LENGTH = 12;
export const PASSWORD_MAX_LENGTH = 72;

export interface PasswordRuleState {
  key: 'length' | 'classes' | 'notUsername' | 'notOld' | 'confirm';
  label: string;
  passed: boolean;
}

export interface PasswordPolicyInput {
  newPassword: string;
  username?: string;
  oldPassword?: string;
  confirmPassword?: string;
}

/** 字符类别计数：大写 / 小写 / 数字 / 符号 */
export function countCharClasses(value: string): number {
  let classes = 0;
  if (/[A-Z]/.test(value)) classes += 1;
  if (/[a-z]/.test(value)) classes += 1;
  if (/[0-9]/.test(value)) classes += 1;
  if (/[^A-Za-z0-9]/.test(value)) classes += 1;
  return classes;
}

function charLength(value: string): number {
  return Array.from(value).length;
}

function byteLength(value: string): number {
  if (typeof TextEncoder === 'undefined') {
    return charLength(value);
  }
  return new TextEncoder().encode(value).length;
}

/** 逐条给出规则是否通过，供表单实时提示 */
export function evaluatePasswordRules(input: PasswordPolicyInput): PasswordRuleState[] {
  const password = input.newPassword ?? '';
  const lengthOk = charLength(password) >= PASSWORD_MIN_LENGTH && byteLength(password) <= PASSWORD_MAX_LENGTH;
  const classesOk = countCharClasses(password) >= 3;
  const username = (input.username ?? '').trim().toLowerCase();
  const notUsername = password.length > 0 && password.toLowerCase() !== username;
  const oldPassword = input.oldPassword ?? '';
  const notOld = password.length > 0 && (oldPassword.length === 0 || password !== oldPassword);
  const confirmOk =
    input.confirmPassword === undefined
      ? true
      : password.length > 0 && password === input.confirmPassword;

  return [
    { key: 'length', label: `长度 ${PASSWORD_MIN_LENGTH}–${PASSWORD_MAX_LENGTH} 个字符`, passed: lengthOk },
    { key: 'classes', label: '至少包含大写、小写、数字、符号中的 3 类', passed: classesOk },
    { key: 'notUsername', label: '不能与用户名相同', passed: notUsername },
    { key: 'notOld', label: '不能与旧密码相同', passed: notOld },
    { key: 'confirm', label: '两次输入的新密码一致', passed: confirmOk },
  ];
}

/** 汇总校验结果；valid 为 true 时前端才放行提交 */
export function validatePassword(input: PasswordPolicyInput): { valid: boolean; errors: string[] } {
  const errors = evaluatePasswordRules(input)
    .filter((rule) => !rule.passed)
    .map((rule) => rule.label);
  return { valid: errors.length === 0, errors };
}
