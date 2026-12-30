import axios, { type AxiosRequestConfig, type InternalAxiosRequestConfig } from 'axios';
import type { FieldError, ProblemDetails } from '@/types';

/** 普通请求超时；AI 同步接口在 M3+ 单独放宽 */
export const REQUEST_TIMEOUT = 20_000;
export const SYSTEM_ERROR_CODE = 'SAE-SYS-5000';
/** CSRF token 失效（后端重取 token 后旧值作废） */
export const CSRF_EXPIRED_CODE = 'SAE-AUTH-3002';
export const CSRF_HEADER = 'X-XSRF-TOKEN';
export const CSRF_COOKIE = 'XSRF-TOKEN';

const CSRF_URL = '/api/auth/csrf';
const AUTH_EXEMPT_URLS = ['/api/auth/me', '/api/auth/login'];

/** 统一的接口错误（由 Problem Details 归一化而来） */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly title: string;
  readonly detail: string;
  readonly traceId?: string;
  readonly fieldErrors?: FieldError[];
  readonly currentVersion?: number;
  readonly isNetworkError: boolean;

  constructor(init: {
    status: number;
    code: string;
    title: string;
    detail: string;
    traceId?: string;
    fieldErrors?: FieldError[];
    currentVersion?: number;
    isNetworkError?: boolean;
  }) {
    super(init.detail || init.title);
    this.name = 'ApiError';
    this.status = init.status;
    this.code = init.code;
    this.title = init.title;
    this.detail = init.detail;
    this.traceId = init.traceId;
    this.fieldErrors = init.fieldErrors;
    this.currentVersion = init.currentVersion;
    this.isNetworkError = init.isNetworkError === true;
  }
}

export function isApiError(err: unknown): err is ApiError {
  return err instanceof ApiError;
}

function isRecord(value: unknown): value is Record<string, unknown> {
  return typeof value === 'object' && value !== null;
}

function toFieldErrors(raw: unknown): FieldError[] | undefined {
  if (!Array.isArray(raw)) {
    return undefined;
  }
  const list: FieldError[] = [];
  for (const item of raw) {
    if (!isRecord(item)) {
      continue;
    }
    const field = typeof item.field === 'string' ? item.field : '';
    const reason = typeof item.reason === 'string' ? item.reason : '';
    if (!field && !reason) {
      continue;
    }
    list.push({ field, reason, rejectedValue: item.rejectedValue });
  }
  return list.length > 0 ? list : undefined;
}

function fallbackDetail(status: number): string {
  if (status === 0) {
    return '网络异常或服务不可用，请检查网络连接后重试';
  }
  if (status === 404) {
    return '请求的资源不存在';
  }
  if (status === 403) {
    return '没有权限执行该操作';
  }
  return `服务暂时不可用（HTTP ${status}），请稍后重试`;
}

/**
 * 把一次失败响应归一化为 ApiError。
 * 非 Problem JSON（如 nginx 502 HTML、空响应）一律兜底为 SAE-SYS-5000，避免页面上出现原始 HTML。
 */
export function buildApiError(status: number, contentType: string | undefined, data: unknown): ApiError {
  const contentTypeText = typeof contentType === 'string' ? contentType.toLowerCase() : '';
  const isProblemContentType = contentTypeText.includes('application/problem+json');
  const looksLikeProblem =
    isRecord(data) && typeof data.code === 'string' && ('title' in data || 'status' in data);

  if ((isProblemContentType || looksLikeProblem) && isRecord(data)) {
    const body = data as ProblemDetails;
    const code = typeof body.code === 'string' && body.code ? body.code : SYSTEM_ERROR_CODE;
    const title = typeof body.title === 'string' && body.title ? body.title : '请求失败';
    const detail = typeof body.detail === 'string' && body.detail ? body.detail : title;
    return new ApiError({
      status: typeof body.status === 'number' ? body.status : status,
      code,
      title,
      detail,
      traceId: typeof body.traceId === 'string' ? body.traceId : undefined,
      fieldErrors: toFieldErrors(body.fieldErrors),
      currentVersion: typeof body.currentVersion === 'number' ? body.currentVersion : undefined,
    });
  }

  return new ApiError({
    status,
    code: SYSTEM_ERROR_CODE,
    title: '服务异常',
    detail: fallbackDetail(status),
  });
}

/** 任意异常 → ApiError（页面只处理 ApiError 一种形态） */
export function toApiError(err: unknown): ApiError {
  if (isApiError(err)) {
    return err;
  }
  if (axios.isAxiosError(err)) {
    const response = err.response;
    if (response) {
      const contentType = response.headers ? String(response.headers['content-type'] ?? '') : '';
      return buildApiError(response.status, contentType, response.data);
    }
    return new ApiError({
      status: 0,
      code: SYSTEM_ERROR_CODE,
      title: '网络异常',
      detail: fallbackDetail(0),
      isNetworkError: true,
    });
  }
  const detail = err instanceof Error && err.message ? err.message : '发生未知错误，请稍后重试';
  return new ApiError({ status: 0, code: SYSTEM_ERROR_CODE, title: '客户端异常', detail });
}

/** 页面展示用的错误文案：优先 detail，其次 title */
export function getErrorMessage(err: unknown): string {
  const apiError = toApiError(err);
  return apiError.detail || apiError.title || '操作失败，请稍后重试';
}

/** 读取浏览器 cookie（CSRF token 为非 HttpOnly，JS 可读） */
export function readCookie(name: string): string | null {
  if (typeof document === 'undefined' || !document.cookie) {
    return null;
  }
  const prefix = `${name}=`;
  for (const part of document.cookie.split(';')) {
    const item = part.trim();
    if (item.startsWith(prefix)) {
      const raw = item.slice(prefix.length);
      try {
        return decodeURIComponent(raw);
      } catch {
        return raw;
      }
    }
  }
  return null;
}

function generateRequestId(): string {
  try {
    if (typeof crypto !== 'undefined' && typeof crypto.randomUUID === 'function') {
      return crypto.randomUUID();
    }
  } catch {
    // 非安全上下文下 randomUUID 不可用，退化为时间戳 + 随机串
  }
  return `${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`;
}

function isWriteMethod(method: string | undefined): boolean {
  return ['post', 'put', 'patch', 'delete'].includes((method ?? '').toLowerCase());
}

/** 401 处理器由应用层注册，避免 http.ts 直接依赖 store/router 造成循环依赖 */
type UnauthorizedHandler = () => void;
let unauthorizedHandler: UnauthorizedHandler | null = null;

export function setUnauthorizedHandler(handler: UnauthorizedHandler | null): void {
  unauthorizedHandler = handler;
}

function notifyUnauthorized(): void {
  if (!unauthorizedHandler) {
    return;
  }
  try {
    unauthorizedHandler();
  } catch {
    // 回调异常不应影响原始错误抛出
  }
}

function isAuthExemptUrl(url: string): boolean {
  return AUTH_EXEMPT_URLS.some((exempt) => url.startsWith(exempt));
}

export const http = axios.create({
  // 同源部署 + dev 代理，baseURL 留空
  baseURL: '',
  withCredentials: true,
  timeout: REQUEST_TIMEOUT,
});

/** 重新获取 CSRF token（公开接口，会同时写 XSRF-TOKEN cookie） */
export async function refreshCsrfToken(): Promise<void> {
  await http.request({ url: CSRF_URL, method: 'GET' });
}

interface RetriableConfig extends InternalAxiosRequestConfig {
  csrfRetried?: boolean;
}

http.interceptors.request.use(async (config) => {
  config.headers.set('X-Request-Id', generateRequestId());
  if (isWriteMethod(config.method)) {
    let token = readCookie(CSRF_COOKIE);
    if (!token) {
      // cookie 缺失时先取一次，避免登录后第一个写操作必 403
      try {
        await refreshCsrfToken();
        token = readCookie(CSRF_COOKIE);
      } catch {
        // 取不到则交给响应拦截器按 3002 兜底
      }
    }
    if (token) {
      config.headers.set(CSRF_HEADER, token);
    }
  }
  return config;
});

http.interceptors.response.use(
  (response) => response,
  async (error: unknown) => {
    if (!axios.isAxiosError(error) || !error.response) {
      return Promise.reject(toApiError(error));
    }
    const { status, headers, data } = error.response;
    const contentType = headers ? String(headers['content-type'] ?? '') : '';
    const apiError = buildApiError(status, contentType, data);
    const config = error.config as RetriableConfig | undefined;
    const url = config?.url ?? '';

    // 403 + CSRF 失效：取新 token 后重放原请求 1 次（防死循环）
    if (status === 403 && apiError.code === CSRF_EXPIRED_CODE && config && !config.csrfRetried) {
      config.csrfRetried = true;
      try {
        await refreshCsrfToken();
      } catch {
        // 取 token 失败则原样抛出，由页面提示
        return Promise.reject(apiError);
      }
      return http.request(config);
    }

    if (status === 401 && !isAuthExemptUrl(url)) {
      notifyUnauthorized();
    }
    return Promise.reject(apiError);
  },
);

/** 各 api 模块统一走这里：成功分支直接返回响应体（后端无 {code,msg,data} 包装） */
export async function request<T>(config: AxiosRequestConfig): Promise<T> {
  const response = await http.request<T>(config);
  return response.data;
}
