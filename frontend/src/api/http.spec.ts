import { describe, expect, it } from 'vitest';
import { ApiError, buildApiError, getErrorMessage, isApiError, readCookie, toApiError } from './http';

describe('http 错误归一化', () => {
  it('Problem Details 响应解析为 ApiError 全字段', () => {
    const err = buildApiError(400, 'application/problem+json;charset=UTF-8', {
      type: 'about:blank',
      title: '参数校验失败',
      status: 400,
      detail: '项目编号格式不正确',
      code: 'SAE-PROJ-1001',
      traceId: 'trace-123',
      fieldErrors: [{ field: 'code', rejectedValue: 'wf 01', reason: 'INVALID_FORMAT' }],
    });

    expect(err).toBeInstanceOf(ApiError);
    expect(isApiError(err)).toBe(true);
    expect(err.status).toBe(400);
    expect(err.code).toBe('SAE-PROJ-1001');
    expect(err.title).toBe('参数校验失败');
    expect(err.detail).toBe('项目编号格式不正确');
    expect(err.traceId).toBe('trace-123');
    expect(err.fieldErrors).toEqual([{ field: 'code', rejectedValue: 'wf 01', reason: 'INVALID_FORMAT' }]);
    expect(err.currentVersion).toBeUndefined();
  });

  it('409 版本冲突保留 currentVersion', () => {
    const err = buildApiError(409, 'application/problem+json', {
      title: '版本冲突',
      status: 409,
      detail: '资源已被修改',
      code: 'SAE-PROJ-2002',
      currentVersion: 5,
    });
    expect(err.code).toBe('SAE-PROJ-2002');
    expect(err.currentVersion).toBe(5);
  });

  it('非 Problem JSON（如 nginx 502 HTML）兜底为 SAE-SYS-5000', () => {
    const err = buildApiError(502, 'text/html', '<html><body>502 Bad Gateway</body></html>');
    expect(err.status).toBe(502);
    expect(err.code).toBe('SAE-SYS-5000');
    expect(err.detail).toContain('502');
    expect(err.traceId).toBeUndefined();
    expect(err.fieldErrors).toBeUndefined();
  });

  it('toApiError 识别 axios 错误（含响应）', () => {
    const axiosLike = Object.assign(new Error('Request failed with status code 404'), {
      isAxiosError: true,
      response: {
        status: 404,
        headers: { 'content-type': 'application/problem+json' },
        data: {
          title: '项目不存在',
          status: 404,
          detail: '项目不存在或无权访问',
          code: 'SAE-PROJ-2001',
          traceId: 'trace-404',
        },
      },
    });
    const err = toApiError(axiosLike);
    expect(err).toBeInstanceOf(ApiError);
    expect(err.status).toBe(404);
    expect(err.code).toBe('SAE-PROJ-2001');
    expect(err.traceId).toBe('trace-404');
  });

  it('toApiError 处理无响应的网络错误', () => {
    const axiosLike = Object.assign(new Error('Network Error'), { isAxiosError: true });
    const err = toApiError(axiosLike);
    expect(err.status).toBe(0);
    expect(err.code).toBe('SAE-SYS-5000');
    expect(err.isNetworkError).toBe(true);
  });

  it('toApiError 对已经归一化的 ApiError 原样返回', () => {
    const original = new ApiError({ status: 403, code: 'SAE-AUTH-3003', title: '无权限', detail: '没有权限执行该操作' });
    expect(toApiError(original)).toBe(original);
  });

  it('getErrorMessage 优先 detail，缺失时回退 title', () => {
    const withDetail = new ApiError({ status: 400, code: 'SAE-PROJ-1001', title: '参数校验失败', detail: '名称不能为空' });
    expect(getErrorMessage(withDetail)).toBe('名称不能为空');

    const withoutDetail = new ApiError({ status: 400, code: 'SAE-PROJ-1001', title: '参数校验失败', detail: '' });
    expect(getErrorMessage(withoutDetail)).toBe('参数校验失败');
  });
});

describe('readCookie', () => {
  it('读取并解码 cookie 值，缺失时返回 null', () => {
    document.cookie = 'XSRF-TOKEN=abc%2D123; path=/';
    expect(readCookie('XSRF-TOKEN')).toBe('abc-123');
    expect(readCookie('NOT-EXIST')).toBeNull();
  });
});
