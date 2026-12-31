<script setup lang="ts">
import { computed, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ElMessageBox } from 'element-plus';
import ChangePasswordDialog from '@/components/ChangePasswordDialog.vue';
import { useAuthStore } from '@/stores/auth';
import { useMetaStore } from '@/stores/meta';
import { isStubMode } from '@/utils/aiMode';

const route = useRoute();
const router = useRouter();
const auth = useAuthStore();
const meta = useMetaStore();

interface NavItem {
  path: string;
  label: string;
  /** 内联 SVG 路径（24×24 视图） */
  icon: string;
}

/** 菜单按业务动线排序：智能助手（默认首页）→ 业务办理模块；规则库仅 ADMIN 可见 */
const navItems = computed<NavItem[]>(() => {
  const items: NavItem[] = [
    {
      path: '/agent',
      label: '智能助手',
      icon: 'M12 3l1.9 4.6L18.5 9l-4.6 1.9L12 15.5l-1.9-4.6L5.5 9l4.6-1.4L12 3Zm6.5 10.5.9 2.1 2.1.9-2.1.9-.9 2.1-.9-2.1-2.1-.9 2.1-.9.9-2.1Z',
    },
    {
      path: '/projects',
      label: '项目',
      icon: 'M3.5 7.5A1.5 1.5 0 0 1 5 6h4l1.8 2H19a1.5 1.5 0 0 1 1.5 1.5v7A1.5 1.5 0 0 1 19 18H5a1.5 1.5 0 0 1-1.5-1.5v-9Z',
    },
    {
      path: '/issues',
      label: '问题单',
      icon: 'M6 3.5h9.5L19 7v13.5H6V3.5Zm3 6h7m-7 3.5h7m-7 3.5h4.5',
    },
    {
      path: '/remediations/batch',
      label: '批量整改',
      icon: 'M4 6.5h16M4 12h10M4 17.5h7m6-1.5 2 2 3.5-4',
    },
    {
      path: '/ledger',
      label: '复核台账',
      icon: 'M5 4.5h14v15H5v-15Zm3.5 4.5h7m-7 3.5h7m-7 3.5h4',
    },
    {
      path: '/kb',
      label: '知识库',
      icon: 'M4.5 5.5A2 2 0 0 1 6.5 3.5H19v15H6.5a2 2 0 0 0-2 2v-15Zm0 13A2 2 0 0 1 6.5 16.5H19m-10.5-9h6m-6 3.5h6',
    },
  ];
  if (auth.hasRole('ADMIN')) {
    items.push({
      path: '/rules',
      label: '规则库',
      icon: 'M5 4.5h14v15H5v-15Zm3.5 4.5h7m-7 3.5h7m-7 3.5h3',
    });
    items.push({
      path: '/admin',
      label: '系统管理',
      icon: 'M12 3.5 19.5 6v5.2c0 4.2-3 7.1-7.5 9.3-4.5-2.2-7.5-5.1-7.5-9.3V6L12 3.5Zm-2.8 8.7 2 2 4.2-4.3',
    });
  }
  return items;
});

const activeNav = computed(() => {
  const path = route.path;
  if (path.startsWith('/agent')) {
    return '/agent';
  }
  if (path.startsWith('/projects')) {
    return '/projects';
  }
  // 批量整改页有自己的菜单项，优先于「问题单」匹配
  if (path.startsWith('/remediations/batch')) {
    return '/remediations/batch';
  }
  // 问题单详情/整改方案均归入「问题单」高亮
  if (path.startsWith('/issues') || path.startsWith('/remediations')) {
    return '/issues';
  }
  if (path.startsWith('/ledger')) {
    return '/ledger';
  }
  if (path.startsWith('/kb')) {
    return '/kb';
  }
  if (path.startsWith('/rules')) {
    return '/rules';
  }
  if (path.startsWith('/admin')) {
    return '/admin';
  }
  return path;
});

const ROLE_LABELS: Record<string, string> = { ADMIN: '管理员', ASSESSOR: '评估员' };
const roleText = computed(() => {
  const roles = auth.user?.roles ?? [];
  const labels = roles.map((role) => ROLE_LABELS[role] ?? role);
  return labels.length > 0 ? labels.join(' / ') : '未分配角色';
});

/** 用户头像圆内的首字母（中文取首字，英文取首字母大写） */
const avatarInitial = computed(() => {
  const name = (auth.displayName || auth.user?.username || '').trim();
  return name ? name.slice(0, 1).toUpperCase() : '?';
});

const showStubBanner = computed(() => isStubMode(meta.aiMode));

// 强制改密时对话框不可关闭：computed 的 setter 直接忽略关闭请求
const showChangePassword = ref(false);
const changePasswordVisible = computed({
  get: () => auth.mustChangePassword || showChangePassword.value,
  set: (visible: boolean) => {
    if (auth.mustChangePassword && !visible) {
      return;
    }
    showChangePassword.value = visible;
  },
});

async function handleLogout(): Promise<void> {
  try {
    await ElMessageBox.confirm('退出后需要重新登录，未保存的修改会丢失。', '退出登录', {
      confirmButtonText: '退出登录',
      cancelButtonText: '取消',
      type: 'warning',
    });
  } catch {
    // 用户取消
    return;
  }
  await auth.logout();
  await router.replace({ name: 'login' });
}

function handleCommand(command: unknown): void {
  if (command === 'change-password') {
    showChangePassword.value = true;
    return;
  }
  if (command === 'logout') {
    void handleLogout();
  }
}
</script>

<template>
  <div class="app-shell">
    <div class="app-top">
      <div
        v-if="showStubBanner"
        class="stub-banner"
        role="status"
      >
        <span class="stub-banner__dot" />
        当前为离线演示模式（STUB）：AI 结果为规则模拟，不调用真实模型
      </div>

      <header class="app-header">
        <router-link
          to="/agent"
          class="app-brand"
          aria-label="安全评估助手 首页"
        >
          <span class="app-brand__mark">
            <svg
              viewBox="0 0 48 48"
              fill="none"
              aria-hidden="true"
            >
              <path
                d="M24 4 7 10.5v12.2C7 33.6 14.2 42.4 24 45c9.8-2.6 17-11.4 17-22.3V10.5L24 4Z"
                fill="currentColor"
                fill-opacity="0.14"
                stroke="currentColor"
                stroke-width="2.6"
                stroke-linejoin="round"
              />
              <path
                d="m16.5 24.2 5.4 5.4 10-11"
                stroke="currentColor"
                stroke-width="3"
                stroke-linecap="round"
                stroke-linejoin="round"
              />
            </svg>
          </span>
          <span class="app-brand__text">安全评估助手</span>
        </router-link>

        <nav
          class="app-nav"
          aria-label="主导航"
        >
          <router-link
            v-for="item in navItems"
            :key="item.path"
            :to="item.path"
            class="app-nav__item"
            :class="{ 'is-active': activeNav === item.path }"
          >
            <svg
              class="app-nav__icon"
              viewBox="0 0 24 24"
              fill="none"
              stroke="currentColor"
              stroke-width="1.7"
              stroke-linecap="round"
              stroke-linejoin="round"
              aria-hidden="true"
            >
              <path :d="item.icon" />
            </svg>
            <span>{{ item.label }}</span>
          </router-link>
        </nav>

        <div class="app-header__user">
          <el-dropdown
            trigger="click"
            @command="handleCommand"
          >
            <button
              type="button"
              class="app-user"
            >
              <span class="app-user__avatar">{{ avatarInitial }}</span>
              <span class="app-user__info">
                <span class="app-user__name">{{ auth.displayName || '未登录' }}</span>
                <span class="app-user__role">{{ roleText }}</span>
              </span>
              <svg
                class="app-user__caret"
                viewBox="0 0 16 16"
                fill="none"
                aria-hidden="true"
              >
                <path
                  d="m4 6 4 4 4-4"
                  stroke="currentColor"
                  stroke-width="1.6"
                  stroke-linecap="round"
                  stroke-linejoin="round"
                />
              </svg>
            </button>
            <template #dropdown>
              <el-dropdown-menu>
                <el-dropdown-item
                  disabled
                >
                  {{ auth.user?.username || '—' }} · {{ roleText }}
                </el-dropdown-item>
                <el-dropdown-item
                  command="change-password"
                  divided
                >
                  修改密码
                </el-dropdown-item>
                <el-dropdown-item command="logout">
                  退出登录
                </el-dropdown-item>
              </el-dropdown-menu>
            </template>
          </el-dropdown>
        </div>
      </header>
    </div>

    <main class="app-main">
      <router-view />
    </main>

    <ChangePasswordDialog
      v-model="changePasswordVisible"
      :forced="auth.mustChangePassword"
      @logout="handleLogout"
    />
  </div>
</template>

<style scoped>
.app-shell {
  display: flex;
  flex-direction: column;
  min-height: 100vh;
  background: var(--sa-bg-page);
}

.app-top {
  position: sticky;
  top: 0;
  z-index: 100;
}

/* ---------- STUB 细条 ---------- */
.stub-banner {
  display: flex;
  align-items: center;
  justify-content: center;
  gap: 8px;
  padding: 5px 24px;
  font-size: 12px;
  line-height: 18px;
  letter-spacing: 0.01em;
  color: var(--sa-ai-text);
  background: linear-gradient(90deg, #fffbeb 0%, #fef3c7 50%, #fffbeb 100%);
  border-bottom: 1px solid var(--sa-ai-border);
}

.stub-banner__dot {
  width: 6px;
  height: 6px;
  border-radius: 50%;
  background: #f59e0b;
  box-shadow: 0 0 0 3px rgba(245, 158, 11, 0.2);
  flex-shrink: 0;
}

/* ---------- 顶部导航 ---------- */
.app-header {
  display: flex;
  align-items: center;
  gap: 20px;
  height: 60px;
  padding: 0 24px;
  background: rgba(255, 255, 255, 0.94);
  backdrop-filter: saturate(180%) blur(10px);
  border-bottom: 1px solid var(--sa-border);
  box-shadow: 0 1px 2px rgba(15, 23, 42, 0.04), 0 6px 16px -12px rgba(15, 23, 42, 0.16);
}

.app-brand {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  flex-shrink: 0;
  text-decoration: none;
  color: var(--sa-text-primary);
}

.app-brand__mark {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 34px;
  height: 34px;
  border-radius: 10px;
  color: #ffffff;
  background: linear-gradient(135deg, #3b82f6 0%, #1d4ed8 100%);
  box-shadow: 0 4px 10px -3px rgba(37, 99, 235, 0.5);
}

.app-brand__mark svg {
  width: 22px;
  height: 22px;
}

.app-brand__text {
  font-size: 16px;
  font-weight: 700;
  letter-spacing: 0.01em;
  white-space: nowrap;
}

.app-nav {
  display: flex;
  align-items: center;
  gap: 2px;
  flex: 1;
  min-width: 0;
}

.app-nav__item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 7px 12px;
  border-radius: var(--sa-radius-pill);
  font-size: 14px;
  line-height: 20px;
  color: var(--sa-text-secondary);
  text-decoration: none;
  white-space: nowrap;
  transition: color 0.16s ease, background-color 0.16s ease;
}

.app-nav__icon {
  width: 16px;
  height: 16px;
  flex-shrink: 0;
  opacity: 0.8;
}

.app-nav__item:hover {
  color: var(--sa-color-primary);
  background: var(--sa-bg-hover);
}

.app-nav__item.is-active {
  color: var(--sa-color-primary);
  background: var(--sa-color-primary-soft);
  font-weight: 600;
  box-shadow: inset 0 0 0 1px rgba(37, 99, 235, 0.16);
}

.app-nav__item.is-active .app-nav__icon {
  opacity: 1;
}

.app-header__user {
  flex-shrink: 0;
  margin-left: auto;
}

.app-user {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  padding: 5px 10px 5px 6px;
  font: inherit;
  color: inherit;
  background: transparent;
  border: 1px solid transparent;
  border-radius: var(--sa-radius-pill);
  cursor: pointer;
  outline: none;
  transition: background-color 0.16s ease, border-color 0.16s ease;
}

.app-user:hover,
.app-user:focus-visible {
  background: var(--sa-bg-subtle);
  border-color: var(--sa-border);
}

.app-user__avatar {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 32px;
  border-radius: 50%;
  font-size: 13px;
  font-weight: 700;
  color: #ffffff;
  background: linear-gradient(135deg, #60a5fa 0%, #2563eb 100%);
  box-shadow: 0 2px 6px -1px rgba(37, 99, 235, 0.45);
}

.app-user__info {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  line-height: 1.25;
}

.app-user__name {
  max-width: 120px;
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
  font-size: 13px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.app-user__role {
  font-size: 11.5px;
  color: var(--sa-text-secondary);
}

.app-user__caret {
  width: 14px;
  height: 14px;
  color: var(--sa-text-tertiary);
}

/* ---------- 主内容区 ---------- */
.app-main {
  flex: 1;
  width: 100%;
  max-width: 1440px;
  margin: 0 auto;
  padding: 24px 28px 32px;
  box-sizing: border-box;
}
</style>
