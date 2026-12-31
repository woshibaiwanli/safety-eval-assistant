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

/** 菜单：标准匹配/问题单/复核台账所有登录角色可见；规则库、检索测试仅 ADMIN 可见 */
const navItems = computed(() => {
  const items = [
    { path: '/workbench', label: '工作台' },
    { path: '/agent', label: '智能助手' },
    { path: '/projects', label: '项目' },
    { path: '/match', label: '标准匹配' },
    { path: '/interpret', label: '条款解读' },
    { path: '/issues', label: '问题单' },
    { path: '/ledger', label: '复核台账' },
    { path: '/remediations/batch', label: '批量整改' },
    { path: '/kb', label: '知识库' },
  ];
  if (auth.hasRole('ADMIN')) {
    items.push({ path: '/rules', label: '规则库' });
    items.push({ path: '/kb/retrieval-test', label: '检索测试' });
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
  if (path.startsWith('/kb/retrieval-test')) {
    return '/kb/retrieval-test';
  }
  if (path.startsWith('/kb')) {
    return '/kb';
  }
  if (path.startsWith('/rules')) {
    return '/rules';
  }
  if (path.startsWith('/match')) {
    return '/match';
  }
  if (path.startsWith('/interpret')) {
    return '/interpret';
  }
  // 问题单详情/整改方案均归入「问题单」高亮（批量整改页有自己的菜单项，优先匹配）
  if (path.startsWith('/remediations/batch')) {
    return '/remediations/batch';
  }
  if (path.startsWith('/issues') || path.startsWith('/remediations')) {
    return '/issues';
  }
  if (path.startsWith('/ledger')) {
    return '/ledger';
  }
  return path;
});

const ROLE_LABELS: Record<string, string> = { ADMIN: '管理员', ASSESSOR: '评估员' };
const roleText = computed(() => {
  const roles = auth.user?.roles ?? [];
  const labels = roles.map((role) => ROLE_LABELS[role] ?? role);
  return labels.length > 0 ? labels.join(' / ') : '未分配角色';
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
    <div
      v-if="showStubBanner"
      class="stub-banner"
      role="status"
    >
      AI 运行模式：STUB（仅流程验证，不调用真实模型）
    </div>

    <header class="app-header">
      <div class="app-header__brand">
        安全评估助手
      </div>
      <nav class="app-nav">
        <router-link
          v-for="item in navItems"
          :key="item.path"
          :to="item.path"
          class="app-nav__item"
          :class="{ 'is-active': activeNav === item.path }"
        >
          {{ item.label }}
        </router-link>
      </nav>
      <div class="app-header__user">
        <el-dropdown
          trigger="click"
          @command="handleCommand"
        >
          <span class="app-user">
            <span class="app-user__name">{{ auth.displayName || '未登录' }}</span>
            <el-tag
              size="small"
              effect="plain"
            >{{ roleText }}</el-tag>
          </span>
          <template #dropdown>
            <el-dropdown-menu>
              <el-dropdown-item command="change-password">
                修改密码
              </el-dropdown-item>
              <el-dropdown-item
                command="logout"
                divided
              >
                退出登录
              </el-dropdown-item>
            </el-dropdown-menu>
          </template>
        </el-dropdown>
      </div>
    </header>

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

.stub-banner {
  padding: 6px 24px;
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-ai-text);
  background: var(--sa-ai-bg);
  border-bottom: 1px solid var(--sa-ai-border);
}

.app-header {
  display: flex;
  align-items: center;
  gap: 24px;
  height: 56px;
  padding: 0 24px;
  background: var(--sa-bg-header);
  border-bottom: 1px solid var(--sa-border);
}

.app-header__brand {
  font-size: 16px;
  font-weight: 600;
  color: var(--sa-text-primary);
  white-space: nowrap;
}

.app-nav {
  display: flex;
  align-items: center;
  gap: 4px;
  flex: 1;
  min-width: 0;
}

.app-nav__item {
  padding: 6px 12px;
  border-radius: 4px;
  font-size: 14px;
  color: var(--sa-text-secondary);
  text-decoration: none;
}

.app-nav__item:hover {
  color: var(--sa-color-primary);
  background: var(--sa-bg-hover);
}

.app-nav__item.is-active {
  color: var(--sa-color-primary);
  background: var(--sa-bg-hover);
  font-weight: 600;
}

.app-header__user {
  flex-shrink: 0;
}

.app-user {
  display: inline-flex;
  align-items: center;
  gap: 8px;
  cursor: pointer;
  outline: none;
}

.app-user__name {
  font-size: 14px;
  color: var(--sa-text-primary);
}

.app-main {
  flex: 1;
  width: 100%;
  max-width: 1440px;
  margin: 0 auto;
  padding: 24px;
  box-sizing: border-box;
}
</style>
