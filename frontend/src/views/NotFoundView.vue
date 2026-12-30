<script setup lang="ts">
import { useRouter } from 'vue-router';

const router = useRouter();

function goWorkbench(): void {
  void router.push({ name: 'workbench' });
}

function goProjects(): void {
  void router.push({ name: 'projects' });
}
</script>

<template>
  <div class="error-page">
    <div class="error-page__code">
      404
    </div>
    <h1 class="error-page__title">
      页面不存在
    </h1>
    <p class="error-page__desc">
      该地址可能已变更或输入有误，请检查链接后重试，或返回工作台继续操作。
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
