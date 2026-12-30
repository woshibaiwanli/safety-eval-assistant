import { request } from './http';
import type { CurrentUser } from '@/types';

export interface CsrfResponse {
  token: string;
  headerName: string;
  cookieName: string;
}

export interface LoginPayload {
  username: string;
  password: string;
}

export interface ChangePasswordPayload {
  oldPassword: string;
  newPassword: string;
}

export function fetchCsrf(): Promise<CsrfResponse> {
  return request<CsrfResponse>({ url: '/api/auth/csrf', method: 'GET' });
}

export function login(payload: LoginPayload): Promise<CurrentUser> {
  return request<CurrentUser>({ url: '/api/auth/login', method: 'POST', data: payload });
}

export function fetchMe(): Promise<CurrentUser> {
  return request<CurrentUser>({ url: '/api/auth/me', method: 'GET' });
}

export function changePassword(payload: ChangePasswordPayload): Promise<void> {
  return request<void>({ url: '/api/auth/change-password', method: 'POST', data: payload });
}

export function logout(): Promise<void> {
  return request<void>({ url: '/api/auth/logout', method: 'POST' });
}
