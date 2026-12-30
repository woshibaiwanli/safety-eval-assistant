import { computed, ref } from 'vue';
import { defineStore } from 'pinia';
import * as authApi from '@/api/auth';
import { isApiError } from '@/api/http';
import type { CurrentUser, Role } from '@/types';

export const useAuthStore = defineStore('auth', () => {
  const user = ref<CurrentUser | null>(null);
  const loaded = ref(false);

  const isAuthenticated = computed(() => user.value !== null);
  const mustChangePassword = computed(() => user.value?.mustChangePassword === true);
  const displayName = computed(() => user.value?.displayName || user.value?.username || '');

  function hasRole(role: Role): boolean {
    return user.value?.roles.includes(role) ?? false;
  }

  /** 重新获取 CSRF token：登录/登出/改密后后端会更换 session，旧 token 立即失效 */
  async function refreshCsrf(): Promise<void> {
    try {
      await authApi.fetchCsrf();
    } catch {
      // 失败不阻断主流程：后续写操作命中 3002 时由拦截器自动重取并重放
    }
  }

  /** 拉取当前用户；401 表示未登录，不抛给 UI */
  async function fetchMe(): Promise<void> {
    try {
      user.value = await authApi.fetchMe();
    } catch (err) {
      if (isApiError(err) && err.status === 401) {
        user.value = null;
      } else {
        console.warn('[auth] 获取当前用户失败', err);
        user.value = null;
      }
    } finally {
      loaded.value = true;
    }
  }

  async function login(payload: authApi.LoginPayload): Promise<CurrentUser> {
    const current = await authApi.login(payload);
    user.value = current;
    loaded.value = true;
    // 登录会更换 session 与 CSRF token，必须重取
    await refreshCsrf();
    return current;
  }

  /** 无论接口成败都清空本地状态并重取 CSRF，避免残留会话 */
  async function logout(): Promise<void> {
    try {
      await authApi.logout();
    } catch (err) {
      console.warn('[auth] 退出登录接口异常，已清理本地状态', err);
    } finally {
      user.value = null;
      loaded.value = true;
      await refreshCsrf();
    }
  }

  /** 改密成功后 sessionEpoch+1，必须重取 CSRF 并刷新用户信息 */
  async function changePassword(payload: authApi.ChangePasswordPayload): Promise<void> {
    await authApi.changePassword(payload);
    await refreshCsrf();
    await fetchMe();
  }

  /** 401 处理器调用：只清本地状态，不发起请求 */
  function resetLocal(): void {
    user.value = null;
    loaded.value = true;
  }

  return {
    user,
    loaded,
    isAuthenticated,
    mustChangePassword,
    displayName,
    hasRole,
    refreshCsrf,
    fetchMe,
    login,
    logout,
    changePassword,
    resetLocal,
  };
});
