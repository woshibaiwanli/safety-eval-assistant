<script setup lang="ts">
import { useRouter } from 'vue-router';
import { useAuthStore } from '@/stores/auth';

const router = useRouter();
const auth = useAuthStore();

function goWorkbench(): void {
  void router.push({ name: 'workbench' });
}

function goProjects(): void {
  void router.push({ name: 'projects' });
}

async function switchAccount(): Promise<void> {
  await auth.logout();
  await router.replace({ name: 'login' });
}
</script>

<template>
  <div class="error-page">
    <div class="error-page__code">
      403
    </div>
    <h1 class="error-page__title">
      没有权限访问该页面
    </h1>
    <p class="error-page__desc">
      当前账号的角色不具备该页面的访问权限。可以返回工作台，或切换到具备权限的账号。
    </p>
    <div class="error-page__actions">
      <el-button
        type="primary"
        @click="goWorkbench"
      >
        返回工作台
      </el-button>
      <el-button @click="goProjects">
        返回项目列表
      </el-button>
      <el-button
        text
        @click="switchAccount"
      >
        切换账号
      </el-button>
    </div>
  </div>
</template>

<style scoped>
.error-page {
  display: flex;
  flex-direction: column;
  align-items: center;
  justify-content: center;
  min-height: 100vh;
  padding: 24px;
  box-sizing: border-box;
  text-align: center;
  background: var(--sa-bg-page);
}

.error-page__code {
  font-size: 48px;
  line-height: 56px;
  font-weight: 700;
  color: var(--sa-color-primary);
}

.error-page__title {
  margin: 8px 0 0;
  font-size: 18px;
  line-height: 26px;
  color: var(--sa-text-primary);
}

.error-page__desc {
  margin: 8px 0 0;
  max-width: 480px;
  font-size: 13px;
  line-height: 22px;
  color: var(--sa-text-secondary);
}

.error-page__actions {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 24px;
}
</style>
