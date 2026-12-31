<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { toApiError } from '@/api/http';
import { newIdempotencyKey } from '@/api/issues';
import { getRetrievalStatus, requestIndex } from '@/api/retrieval';
import { useJobPolling } from '@/composables/useJobPolling';
import type { IndexStatus } from '@/types/kb';
import type { Job } from '@/types/job';
import { formatDateTime } from '@/utils/format';
import { formatJobState, isJobSucceeded, jobProgressPercent, jobStateTagType } from '@/utils/job';

const props = defineProps<{ modelValue: boolean }>();
const emit = defineEmits<{ (e: 'update:modelValue', value: boolean): void }>();

// ---------- 索引状态 ----------
const status = ref<IndexStatus | null>(null);
const statusLoading = ref(false);
const statusError = ref('');

function errorText(err: unknown, fallback: string): string {
  const apiError = toApiError(err);
  return apiError.detail || fallback;
}

async function loadStatus(): Promise<void> {
  statusLoading.value = true;
  statusError.value = '';
  try {
    status.value = await getRetrievalStatus();
  } catch (err) {
    statusError.value = errorText(err, '索引状态加载失败，请稍后重试');
  } finally {
    statusLoading.value = false;
  }
}

// ---------- 重建任务与轮询 ----------
const rebuilding = ref(false);
const submitError = ref('');
const jobError = ref('');

const {
  job: polledJob,
  polling,
  start: startPolling,
} = useJobPolling({
  onFinished: (latest) => {
    // 终态后重新拉取索引状态，展示最新向量化进度
    void loadStatus();
    if (isJobSucceeded(latest.state)) {
      jobError.value = '';
    }
  },
  onError: (err) => {
    jobError.value = errorText(err, '查询任务状态失败，正在重试…');
  },
});

const currentJob = computed<Job | null>(() => polledJob.value);
const jobActive = computed(() => currentJob.value?.state === 'PENDING' || currentJob.value?.state === 'RUNNING');
const canRebuild = computed(() => !rebuilding.value && !polling.value && !jobActive.value);
const jobPercent = computed(() => jobProgressPercent(currentJob.value));

/** 把任务 result 拍平成「字段：值」列表用于摘要展示 */
const jobResultEntries = computed<{ key: string; value: string }[]>(() => {
  const result = currentJob.value?.result;
  if (!result || typeof result !== 'object') {
    return [];
  }
  return Object.entries(result).map(([key, value]) => {
    let text: string;
    if (value === null || value === undefined) {
      text = '—';
    } else if (typeof value === 'object') {
      text = JSON.stringify(value);
    } else {
      text = String(value);
    }
    return { key, value: text };
  });
});

const indexPercent = computed(() => {
  const s = status.value;
  if (!s) {
    return 0;
  }
  if (!s.chunks || s.chunks <= 0) {
    return s.indexedChunks > 0 ? 100 : 0;
  }
  return Math.max(0, Math.min(100, Math.round((s.indexedChunks / s.chunks) * 100)));
});

const aiModeText = computed(() => {
  const mode = status.value?.aiMode;
  if (!mode) {
    return '—';
  }
  return mode === 'REAL' ? '真实模型（REAL）' : mode === 'STUB' ? '离线演示模式（STUB）' : mode;
});

async function handleRebuild(): Promise<void> {
  if (!canRebuild.value) {
    return;
  }
  rebuilding.value = true;
  submitError.value = '';
  jobError.value = '';
  try {
    const accepted = await requestIndex({ all: true }, newIdempotencyKey());
    startPolling(accepted);
  } catch (err) {
    submitError.value = errorText(err, '提交索引重建任务失败，请稍后重试');
  } finally {
    rebuilding.value = false;
  }
}

function close(): void {
  emit('update:modelValue', false);
}

watch(
  () => props.modelValue,
  (visible) => {
    if (!visible) {
      return;
    }
    submitError.value = '';
    if (!polling.value) {
      // 非轮询状态下重新打开：清空上一次任务展示并拉取最新状态
      polledJob.value = null;
      jobError.value = '';
    }
    void loadStatus();
  },
);

// 说明：轮询由 useJobPolling 在组件卸载时自动停止；关闭弹窗不打断重建任务，
// 再次打开时仍可看到任务进度，终态后自动刷新索引状态。
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="索引管理"
    width="680px"
    :close-on-click-modal="false"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <!-- 索引状态 -->
    <div class="index-dialog__section">
      <div class="index-dialog__section-head">
        <h3 class="index-dialog__section-title">
          索引状态
        </h3>
        <el-button
          size="small"
          text
          type="primary"
          :loading="statusLoading"
          @click="loadStatus"
        >
          刷新
        </el-button>
      </div>

      <el-skeleton
        v-if="statusLoading && !status"
        :rows="5"
        animated
      />

      <div
        v-else-if="statusError"
        class="index-dialog__error"
        role="alert"
      >
        <span>{{ statusError }}</span>
        <el-button
          size="small"
          type="primary"
          plain
          @click="loadStatus"
        >
          重试
        </el-button>
      </div>

      <template v-else-if="status">
        <div class="stat-grid">
          <div class="stat-tile">
            <div class="stat-tile__value">
              {{ status.documents }}
            </div>
            <div class="stat-tile__label">
              标准文档
            </div>
          </div>
          <div class="stat-tile">
            <div class="stat-tile__value">
              {{ status.versions }}
            </div>
            <div class="stat-tile__label">
              版本
            </div>
          </div>
          <div class="stat-tile">
            <div class="stat-tile__value">
              {{ status.clauses }}
            </div>
            <div class="stat-tile__label">
              条款
            </div>
          </div>
          <div class="stat-tile">
            <div class="stat-tile__value">
              {{ status.chunks }}
            </div>
            <div class="stat-tile__label">
              切片
            </div>
          </div>
          <div class="stat-tile">
            <div class="stat-tile__value">
              {{ status.glossaryTerms }}
            </div>
            <div class="stat-tile__label">
              术语词条
            </div>
          </div>
        </div>

        <div class="index-progress">
          <div class="index-progress__head">
            <span class="index-progress__label">已索引切片</span>
            <span class="index-progress__count">
              {{ status.indexedChunks }} / {{ status.chunks }}
            </span>
          </div>
          <el-progress
            :percentage="indexPercent"
            :stroke-width="10"
            :status="indexPercent >= 100 ? 'success' : undefined"
          />
        </div>

        <el-descriptions
          :column="1"
          border
          size="small"
          class="index-desc"
        >
          <el-descriptions-item label="AI 模式">
            <el-tag
              size="small"
              :type="status.aiMode === 'REAL' ? 'success' : 'warning'"
              effect="plain"
            >
              {{ aiModeText }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item label="嵌入模型">
            {{ status.embeddingModelId || '—' }}
          </el-descriptions-item>
          <el-descriptions-item label="对话模型">
            {{ status.chatModelId || '—' }}
          </el-descriptions-item>
        </el-descriptions>
      </template>
    </div>

    <!-- 重建全部索引 -->
    <div class="index-dialog__section">
      <div class="index-dialog__section-head">
        <h3 class="index-dialog__section-title">
          重建全部索引
        </h3>
      </div>
      <p class="index-dialog__hint">
        对全部已发布版本的条款重新切片并生成向量，耗时取决于标准数量；重建期间检索仍使用已有索引。
      </p>

      <div
        v-if="submitError"
        class="index-dialog__error"
        role="alert"
      >
        <span>{{ submitError }}</span>
      </div>

      <el-alert
        v-if="currentJob"
        class="job-card"
        :type="currentJob.state === 'FAILED' ? 'error' : isJobSucceeded(currentJob.state) ? 'success' : 'info'"
        :closable="false"
        show-icon
      >
        <template #title>
          <span class="job-card__title">
            <span>任务 #{{ currentJob.jobId }}</span>
            <el-tag
              size="small"
              :type="jobStateTagType(currentJob.state)"
              effect="plain"
            >
              {{ formatJobState(currentJob.state) }}
            </el-tag>
            <span
              v-if="polling"
              class="job-card__polling"
            >状态实时刷新中…</span>
          </span>
        </template>
        <div class="job-card__body">
          <el-progress
            v-if="currentJob.progressTotal > 0"
            :percentage="jobPercent"
            :stroke-width="8"
          />
          <div
            v-if="currentJob.progressTotal > 0"
            class="job-card__line"
          >
            已处理 {{ currentJob.progressDone }} / {{ currentJob.progressTotal }}
          </div>
          <div
            v-if="currentJob.errorCode || currentJob.errorMessage"
            class="job-card__line job-card__line--error"
          >
            {{ currentJob.errorMessage || currentJob.errorCode }}
            <template v-if="currentJob.errorMessage && currentJob.errorCode">
              （{{ currentJob.errorCode }}）
            </template>
          </div>
          <div
            v-if="jobError"
            class="job-card__line job-card__line--error"
          >
            {{ jobError }}
          </div>
          <div
            v-if="jobResultEntries.length > 0"
            class="job-card__result"
          >
            <span
              v-for="entry in jobResultEntries"
              :key="entry.key"
              class="job-card__result-item"
            >
              <span class="job-card__result-key">{{ entry.key }}</span>
              <span class="job-card__result-value">{{ entry.value }}</span>
            </span>
          </div>
          <div
            v-if="currentJob.finishedAt"
            class="job-card__line"
          >
            完成于 {{ formatDateTime(currentJob.finishedAt) }}
          </div>
        </div>
      </el-alert>
    </div>

    <template #footer>
      <el-button @click="close">
        关闭
      </el-button>
      <el-button
        type="primary"
        :loading="rebuilding || jobActive"
        :disabled="!canRebuild"
        @click="handleRebuild"
      >
        {{ jobActive ? '正在重建…' : '重建全部索引' }}
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.index-dialog__section + .index-dialog__section {
  margin-top: 20px;
  padding-top: 18px;
  border-top: 1px solid var(--sa-border);
}

.index-dialog__section-head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  margin-bottom: 12px;
}

.index-dialog__section-title {
  margin: 0;
  font-size: 14px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.index-dialog__hint {
  margin: 0 0 12px;
  font-size: 13px;
  line-height: 20px;
  color: var(--sa-text-secondary);
}

.index-dialog__error {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 10px 12px;
  font-size: 13px;
  color: var(--sa-danger);
  background: var(--sa-danger-bg);
  border: 1px solid var(--sa-danger-border);
  border-radius: 8px;
}

.stat-grid {
  display: grid;
  grid-template-columns: repeat(5, minmax(0, 1fr));
  gap: 10px;
}

.stat-tile {
  padding: 12px 10px;
  text-align: center;
  background: var(--sa-bg-subtle);
  border: 1px solid var(--sa-border);
  border-radius: var(--sa-radius);
}

.stat-tile__value {
  font-size: 22px;
  line-height: 28px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  color: var(--sa-text-primary);
}

.stat-tile__label {
  margin-top: 2px;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.index-progress {
  margin-top: 14px;
  padding: 12px 14px;
  background: var(--sa-bg-subtle);
  border: 1px solid var(--sa-border);
  border-radius: var(--sa-radius);
}

.index-progress__head {
  display: flex;
  align-items: baseline;
  justify-content: space-between;
  margin-bottom: 8px;
}

.index-progress__label {
  font-size: 13px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.index-progress__count {
  font-size: 13px;
  font-variant-numeric: tabular-nums;
  color: var(--sa-text-secondary);
}

.index-desc {
  margin-top: 14px;
}

.job-card {
  margin-top: 4px;
}

.job-card__title {
  display: inline-flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  font-weight: 600;
}

.job-card__polling {
  font-size: 12px;
  font-weight: 400;
  color: var(--sa-text-secondary);
}

.job-card__body {
  display: flex;
  flex-direction: column;
  gap: 6px;
  width: 100%;
}

.job-card__line {
  font-size: 12.5px;
  line-height: 19px;
  color: var(--sa-text-secondary);
}

.job-card__line--error {
  color: var(--sa-danger);
}

.job-card__result {
  display: flex;
  flex-wrap: wrap;
  gap: 6px 14px;
}

.job-card__result-item {
  display: inline-flex;
  align-items: baseline;
  gap: 4px;
  font-size: 12.5px;
}

.job-card__result-key {
  color: var(--sa-text-secondary);
}

.job-card__result-value {
  font-weight: 600;
  font-variant-numeric: tabular-nums;
  color: var(--sa-text-primary);
}
</style>
