<script setup lang="ts">
import { onMounted } from 'vue';
import { RouterView } from 'vue-router';
import { useAuthStore } from '@/stores/auth';
import { useMetaStore } from '@/stores/meta';

const auth = useAuthStore();
const meta = useMetaStore();

onMounted(() => {
  // 启动即拉取字典与 AI 模式（STUB 横幅依赖它），并预取 CSRF token
  void meta.loadMeta();
  void auth.refreshCsrf();
});
</script>

<template>
  <RouterView />
</template>
