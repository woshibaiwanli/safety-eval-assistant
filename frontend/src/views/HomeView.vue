<script setup lang="ts">
import { onMounted, ref } from 'vue';
import { normalizeAiMode, type AiMode } from '@/utils/aiMode';

const aiMode = ref<AiMode>('STUB');

onMounted(async () => {
  try {
    const res = await fetch('/api/system/ai-config');
    if (res.ok) {
      const body: unknown = await res.json();
      const mode = (body as { aiMode?: unknown }).aiMode;
      aiMode.value = normalizeAiMode(mode);
    }
  } catch {
    // 后端未启动时保持 STUB 提示，不阻塞页面渲染（M1 起补统一错误处理）
  }
});
</script>

<template>
  <main class="page">
    <h1>安全评估助手</h1>
    <p>M0 骨架：工程可构建、可测试；M1 起按规划逐步落地登录、项目与档案、知识库等页面。</p>
    <p class="hint">
      AI 模式：{{ aiMode }}
    </p>
  </main>
</template>

<style scoped>
.page {
  max-width: 720px;
  margin: 64px auto;
  padding: 0 24px;
  text-align: center;
}
.hint {
  color: var(--el-color-info);
}
</style>
