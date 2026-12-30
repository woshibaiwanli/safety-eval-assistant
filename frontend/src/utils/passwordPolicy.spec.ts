import { describe, expect, it } from 'vitest';
import { countCharClasses, evaluatePasswordRules, validatePassword } from './passwordPolicy';

describe('passwordPolicy 前端校验', () => {
  it('字符类别统计', () => {
    expect(countCharClasses('abcdefgh')).toBe(1);
    expect(countCharClasses('abcdefgh1234')).toBe(2);
    expect(countCharClasses('Abcdefgh1234')).toBe(3);
    expect(countCharClasses('Abcdefgh1234!')).toBe(4);
  });

  it('长度边界：11 不通过，12 通过', () => {
    const base = 'Abcdefgh12'; // 10 位，3 类字符
    expect(validatePassword({ newPassword: `${base}x` }).valid).toBe(false); // 11 位
    expect(validatePassword({ newPassword: `${base}xy` }).valid).toBe(true); // 12 位
  });

  it('72 位通过，73 位不通过', () => {
    const ok = `A1b${'x'.repeat(69)}`; // 72 位，3 类字符
    expect(ok.length).toBe(72);
    expect(validatePassword({ newPassword: ok }).valid).toBe(true);

    const tooLong = `A1b${'x'.repeat(70)}`; // 73 位
    expect(tooLong.length).toBe(73);
    const result = validatePassword({ newPassword: tooLong });
    expect(result.valid).toBe(false);
    expect(result.errors.join()).toContain('长度');
  });

  it('至少 3 类字符', () => {
    const onlyTwoClasses = 'abcdefgh1234';
    expect(validatePassword({ newPassword: onlyTwoClasses }).valid).toBe(false);
    const threeClasses = 'Abcdefgh1234';
    expect(validatePassword({ newPassword: threeClasses }).valid).toBe(true);
  });

  it('不能与用户名相同（忽略大小写）', () => {
    const result = validatePassword({ newPassword: 'Operator#2026', username: 'operator#2026' });
    expect(result.valid).toBe(false);
    expect(result.errors.join()).toContain('用户名');
  });

  it('不能与旧密码相同', () => {
    const result = validatePassword({ newPassword: 'Abcdefgh1234', oldPassword: 'Abcdefgh1234' });
    expect(result.valid).toBe(false);
    expect(result.errors.join()).toContain('旧密码');
  });

  it('两次输入需一致', () => {
    const result = validatePassword({
      newPassword: 'Abcdefgh1234',
      confirmPassword: 'Abcdefgh12345',
    });
    expect(result.valid).toBe(false);
    expect(result.errors.join()).toContain('一致');
  });

  it('规则列表按输入实时返回通过状态', () => {
    const rules = evaluatePasswordRules({ newPassword: 'Abcdefgh1234', confirmPassword: 'Abcdefgh1234' });
    expect(rules.map((rule) => rule.key)).toEqual(['length', 'classes', 'notUsername', 'notOld', 'confirm']);
    expect(rules.every((rule) => rule.passed)).toBe(true);
  });
});
