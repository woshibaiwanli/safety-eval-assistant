<script setup lang="ts">
import { computed } from 'vue';
import { ElMessage } from 'element-plus';
import { toApiError } from '@/api/http';

const props = withDefaults(defineProps<{ error: unknown; retryable?: boolean; retryText?: string }>(), {
  retryable: true,
  retryText: '重试',
});

const emit = defineEmits<{ (e: 'retry'): void }>();

const apiError = computed(() => toApiError(props.error));
const message = computed(() => apiError.value.detail || apiError.value.title || '加载失败');
const traceId = computed(() => apiError.value.traceId ?? '');

async function copyTraceId(): Promise<void> {
  if (!traceId.value) {
    return;
  }
  try {
    await navigator.clipboard.writeText(traceId.value);
    ElMessage.success('已复制 traceId');
  } catch {
    ElMessage.warning('复制失败，请手动选中复制');
  }
}
</script>

<template>
  <div
    class="error-panel"
    role="alert"
  >
    <div class="error-panel__title">
      {{ message }}
    </div>
    <div class="error-panel__meta">
      <span>错误码：{{ apiError.code }}</span>
      <span v-if="traceId">
        traceId：{{ traceId }}
        <el-button
          link
          type="primary"
          @click="copyTraceId"
        >复制</el-button>
      </span>
    </div>
    <div
      v-if="apiError.fieldErrors && apiError.fieldErrors.length > 0"
      class="error-panel__fields"
    >
      <div
        v-for="item in apiError.fieldErrors"
        :key="`${item.field}-${item.reason}`"
      >
        {{ item.field }}：{{ item.reason }}
      </div>
    </div>
    <div
      v-if="retryable"
      class="error-panel__actions"
    >
      <el-button
        type="primary"
        plain
        @click="emit('retry')"
      >
        {{ retryText }}
      </el-button>
    </div>
  </div>
</template>

<style scoped>
.error-panel {
  padding: 16px;
  border: 1px solid var(--sa-danger-border);
  border-radius: 8px;
  background: var(--sa-danger-bg);
  color: var(--sa-text-primary);
}

.error-panel__title {
  font-size: 14px;
  font-weight: 600;
  color: var(--sa-danger);
}

.error-panel__meta {
  display: flex;
  flex-wrap: wrap;
  gap: 16px;
  margin-top: 8px;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.error-panel__fields {
  margin-top: 8px;
  font-size: 13px;
  color: var(--sa-text-secondary);
}

.error-panel__actions {
  margin-top: 12px;
}
</style>
