import { describe, expect, it } from 'vitest';
import { ApiError } from '@/api/http';
import { mapChangePasswordError, mapLoginError } from './authErrors';

describe('authErrors 错误码映射', () => {
  it('登录错误码映射为中文文案', () => {
    expect(mapLoginError(new ApiError({ status: 401, code: 'SAE-AUTH-3005', title: 'Unauthorized', detail: 'bad credentials' })).message).toBe(
      '用户名或密码错误',
    );
    expect(mapLoginError(new ApiError({ status: 429, code: 'SAE-AUTH-3004', title: 'Too Many', detail: 'locked' })).message).toBe(
      '登录失败次数过多，请稍后再试',
    );
    expect(mapLoginError(new ApiError({ status: 403, code: 'SAE-AUTH-2001', title: 'Disabled', detail: 'disabled' })).message).toBe(
      '账号已停用，请联系管理员',
    );
  });

  it('未命中映射表时回退到 detail，并保留 traceId', () => {
    const mapped = mapLoginError(
      new ApiError({ status: 500, code: 'SAE-SYS-5000', title: '服务异常', detail: '服务暂时不可用', traceId: 'trace-9' }),
    );
    expect(mapped.message).toBe('服务暂时不可用');
    expect(mapped.traceId).toBe('trace-9');
    expect(mapped.fieldErrors).toEqual({});
  });

  it('字段级错误按 field 汇总（SAE-AUTH-1001）', () => {
    const mapped = mapLoginError(
      new ApiError({
        status: 400,
        code: 'SAE-AUTH-1001',
        title: '参数校验失败',
        detail: '请求参数不合法',
        fieldErrors: [
          { field: 'username', reason: '不能为空' },
          { field: 'password', reason: '长度不够' },
        ],
      }),
    );
    expect(mapped.message).toBe('请检查输入内容后重试');
    expect(mapped.fieldErrors).toEqual({ username: '不能为空', password: '长度不够' });
  });

  it('修改密码错误码映射', () => {
    expect(
      mapChangePasswordError(new ApiError({ status: 400, code: 'SAE-AUTH-1003', title: 'Bad Request', detail: 'old password wrong' }))
        .message,
    ).toBe('旧密码不正确');
    expect(
      mapChangePasswordError(new ApiError({ status: 400, code: 'SAE-AUTH-1002', title: 'Bad Request', detail: 'weak' })).message,
    ).toBe('新密码不符合安全策略，请按提示调整');
  });

  it('非 ApiError 输入也能归一化', () => {
    const mapped = mapLoginError(new Error('boom'));
    expect(mapped.message).toBe('boom');
  });
});
