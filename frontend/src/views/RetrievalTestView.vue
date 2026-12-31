<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessage, ElMessageBox } from 'element-plus';
import type { InputInstance } from 'element-plus';
import ErrorPanel from '@/components/ErrorPanel.vue';
import PageHeader from '@/components/PageHeader.vue';
import InsufficientPanel from '@/components/match/InsufficientPanel.vue';
import ResultBanners from '@/components/match/ResultBanners.vue';
import SearchFilterPanel from '@/components/match/SearchFilterPanel.vue';
import { toApiError } from '@/api/http';
import { getRetrievalStatus, requestIndex, testSearch } from '@/api/retrieval';
import { useJobPolling } from '@/composables/useJobPolling';
import type { Job } from '@/types/job';
import type { IndexStatus, RawScore, SearchFilters, SearchResponse } from '@/types/retrieval';
import { formatDateTime } from '@/utils/format';
import { summarizeClauseText } from '@/utils/kb';
import { formatJobState, jobProgressPercent, jobStateTagType } from '@/utils/job';
import {
  DEFAULT_TOP_K,
  aiStatusTagType,
  buildSearchPayload,
  buildTimingSegments,
  confidenceTagType,
  createDefaultSearchFilters,
  effectStatusTagType,
  formatAiStatus,
  formatConfidence,
  formatDegradeReason,
  formatEffectStatus,
  formatFieldErrorText,
  formatMs,
  formatRank,
  formatRelevance,
  formatRetrievalFieldName,
  formatScore,
  formatSource,
  groupFieldErrors,
  isInsufficient,
  severityTagType,
  sourceTagType,
  stageLoadingText,
  warningAlertType,
  warningTagType,
} from '@/utils/retrieval';

const router = useRouter();

// ---------- 索引状态 ----------
const status = ref<IndexStatus | null>(null);
const statusLoading = ref(false);
const statusError = ref<unknown>(null);

const statusForbidden = computed(() => {
  const err = statusError.value;
  return err !== null && toApiError(err).status === 403;
});

const unindexedChunks = computed(() => {
  const current = status.value;
  if (!current) {
    return 0;
  }
  return Math.max(0, (current.chunks ?? 0) - (current.indexedChunks ?? 0));
});

const statusModeTagType = computed<'success' | 'info'>(() =>
  (status.value?.aiMode ?? '').toUpperCase() === 'REAL' ? 'success' : 'info',
);

async function loadStatus(options: { silent?: boolean } = {}): Promise<void> {
  if (!options.silent) {
    statusLoading.value = true;
  }
  try {
    status.value = await getRetrievalStatus();
    statusError.value = null;
  } catch (err) {
    if (options.silent && status.value) {
      ElMessage.warning(`刷新索引状态失败：${toApiError(err).detail || '请稍后重试'}`);
    } else {
      status.value = null;
      statusError.value = err;
    }
  } finally {
    statusLoading.value = false;
  }
}

// ---------- 索引重建任务 ----------
const indexSubmitting = ref(false);
const indexError = ref('');

const {
  job: indexJob,
  polling: indexPolling,
  pollError: indexPollError,
  start: startIndexPolling,
  stop: stopIndexPolling,
} = useJobPolling({
  onFinished: (job) => {
    void handleIndexFinished(job);
  },
  onError: (err) => {
    const apiError = toApiError(err);
    if (apiError.status === 403 || apiError.status === 404 || apiError.status === 401) {
      indexError.value = `查询索引任务失败：${apiError.detail || apiError.title || '任务不存在或无权访问'}`;
    }
  },
});

const indexPercent = computed(() => {
  const job = indexJob.value;
  if (!job) {
    return 0;
  }
  return job.state === 'SUCCEEDED' ? 100 : jobProgressPercent(job);
});

const indexProgressStatus = computed<'success' | 'exception' | 'warning' | ''>(() => {
  const state = indexJob.value?.state;
  if (state === 'SUCCEEDED' || state === 'PARTIAL') {
    return 'success';
  }
  if (state === 'FAILED') {
    return 'exception';
  }
  if (state === 'CANCELLED') {
    return 'warning';
  }
  return '';
});

function resultNumber(result: Record<string, unknown> | null, key: string): number | null {
  if (!result) {
    return null;
  }
  const value = result[key];
  return typeof value === 'number' && Number.isFinite(value) ? value : null;
}

/** 索引任务结果里的模型名（stub-embed-v1 等），仅用于展示 */
const indexResultModel = computed(() => {
  const value = indexJob.value?.result?.['modelId'];
  return typeof value === 'string' ? value : '';
});

async function handleRebuildIndex(): Promise<void> {
  if (indexSubmitting.value || indexPolling.value) {
    return;
  }
  try {
    await ElMessageBox.confirm(
      '将按当前“已发布且现行”的标准版本重建全部检索向量索引（幂等，可重复执行；未发布/草稿内容不会进入检索）。是否继续？',
      '重建全部索引',
      { type: 'warning', confirmButtonText: '开始重建', cancelButtonText: '取消' },
    );
  } catch {
    return;
  }
  indexSubmitting.value = true;
  indexError.value = '';
  try {
    const job = await requestIndex({ all: true }, `ui-${Date.now()}`);
    startIndexPolling(job);
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.status === 403) {
      statusError.value = err;
      indexError.value = '';
    } else {
      indexError.value = `提交索引重建任务失败：${apiError.detail || apiError.title || '请稍后重试'}`;
    }
  } finally {
    indexSubmitting.value = false;
  }
}

async function handleIndexFinished(job: Job): Promise<void> {
  if (job.state === 'SUCCEEDED' || job.state === 'PARTIAL') {
    const versions = resultNumber(job.result, 'versions');
    const chunks = resultNumber(job.result, 'chunks');
    const parts: string[] = [];
    if (versions !== null) {
      parts.push(`${versions} 个版本`);
    }
    if (chunks !== null) {
      parts.push(`${chunks} 个片段`);
    }
    ElMessage.success(parts.length > 0 ? `索引重建完成：${parts.join('、')}` : '索引重建完成');
    indexError.value = '';
    await loadStatus({ silent: true });
    return;
  }
  if (job.state === 'FAILED') {
    const detail = job.errorMessage || '未返回失败原因';
    indexError.value = job.errorCode ? `索引任务失败（${job.errorCode}）：${detail}` : `索引任务失败：${detail}`;
    ElMessage.error('索引重建任务失败，请查看失败原因');
    return;
  }
  if (job.state === 'CANCELLED') {
    ElMessage.warning('索引重建任务已取消');
  }
}

// ---------- 测试查询 ----------
const query = ref('');
const queryInputRef = ref<InputInstance | null>(null);
const queryHighlight = ref(false);
const topK = ref<number>(DEFAULT_TOP_K);
const filters = ref<SearchFilters>(createDefaultSearchFilters());

const testing = ref(false);
const elapsedMs = ref(0);
const testResult = ref<SearchResponse | null>(null);
const testError = ref<unknown>(null);
const fieldErrors = ref<Record<string, string>>({});
const formError = ref('');

const loadingText = computed(() => stageLoadingText(elapsedMs.value));
const elapsedSecondsText = computed(() => `${(elapsedMs.value / 1000).toFixed(1)} s`);
const queryFieldError = computed(() => fieldErrors.value.query ?? '');
const otherFieldErrors = computed(() =>
  Object.entries(fieldErrors.value)
    .filter(([field]) => field !== 'query')
    .map(([field, reason]) => `${formatRetrievalFieldName(field)}：${reason}`),
);

const rawScores = computed<RawScore[]>(() => testResult.value?.rawScores ?? []);
const timingSegments = computed(() => buildTimingSegments(testResult.value?.timing ?? null));
const scope = computed(
  () =>
    testResult.value?.searchScope ?? {
      documents: 0,
      versions: 0,
      clauses: 0,
      chunks: 0,
      indexedChunks: 0,
    },
);

let elapsedTimer: ReturnType<typeof setInterval> | null = null;
let highlightTimer: ReturnType<typeof setTimeout> | null = null;

function startElapsedTimer(): void {
  stopElapsedTimer();
  const startedAt = Date.now();
  elapsedMs.value = 0;
  elapsedTimer = setInterval(() => {
    elapsedMs.value = Date.now() - startedAt;
  }, 250);
}

function stopElapsedTimer(): void {
  if (elapsedTimer !== null) {
    clearInterval(elapsedTimer);
    elapsedTimer = null;
  }
}

function focusQuery(): void {
  void nextTick(() => {
    queryInputRef.value?.focus();
  });
}

function highlightQuery(): void {
  queryHighlight.value = true;
  if (highlightTimer !== null) {
    clearTimeout(highlightTimer);
  }
  highlightTimer = setTimeout(() => {
    queryHighlight.value = false;
    highlightTimer = null;
  }, 1600);
}

function handleQueryKeydown(event: Event | KeyboardEvent): void {
  const keyEvent = event as KeyboardEvent;
  if ((keyEvent.ctrlKey || keyEvent.metaKey) && keyEvent.key === 'Enter') {
    keyEvent.preventDefault();
    void runTest();
  }
}

function validateBeforeSubmit(trimmedQuery: string): boolean {
  if (trimmedQuery.length < 2) {
    fieldErrors.value = { query: '请输入至少 2 个字的问题描述' };
    focusQuery();
    return false;
  }
  if (trimmedQuery.length > 500) {
    fieldErrors.value = { query: '问题描述不超过 500 个字' };
    focusQuery();
    return false;
  }
  return true;
}

async function runTest(): Promise<void> {
  if (testing.value) {
    return;
  }
  fieldErrors.value = {};
  formError.value = '';
  testError.value = null;
  const payload = buildSearchPayload({
    query: query.value,
    filters: filters.value,
    topK: topK.value,
  });
  if (!validateBeforeSubmit(payload.query)) {
    return;
  }
  testing.value = true;
  startElapsedTimer();
  const startedAt = Date.now();
  try {
    testResult.value = await testSearch(payload);
  } catch (err) {
    testResult.value = null;
    const apiError = toApiError(err);
    if (apiError.code === 'SAE-RET-1001') {
      const mapped = groupFieldErrors(apiError.fieldErrors);
      if (Object.keys(mapped).length > 0) {
        fieldErrors.value = mapped;
      } else if (apiError.fieldErrors && apiError.fieldErrors.length > 0) {
        formError.value = formatFieldErrorText(apiError.fieldErrors);
      } else {
        formError.value = apiError.detail || '检索入参不合法，请检查输入后重试';
      }
      focusQuery();
      return;
    }
    testError.value = err;
  } finally {
    testing.value = false;
    stopElapsedTimer();
    elapsedMs.value = Date.now() - startedAt;
  }
}

function handleSuggestedAction(code: string): void {
  switch (code) {
    case 'ADD_KEYWORDS':
      focusQuery();
      highlightQuery();
      ElMessage.info('请补充更具体的关键词（如设备名称、场景、现象或条款号）后重新测试');
      break;
    case 'MANUAL_PICK_CLAUSE':
      ElMessage.info('可缩小筛选范围，或前往知识库查看已发布条款');
      break;
    case 'UPLOAD_STANDARD':
      void router.push('/kb');
      break;
    case 'ENABLE_HISTORY':
      filters.value = { ...filters.value, includeHistory: true };
      ElMessage.info('已勾选“包含已废止 / 被替代的历史版本”，正在重新测试…');
      void runTest();
      break;
    case 'RETRY':
      void runTest();
      break;
    default:
      ElMessage.info(`暂不支持该建议动作：${code}`);
      break;
  }
}

onMounted(() => {
  void loadStatus();
});

onBeforeUnmount(() => {
  stopElapsedTimer();
  stopIndexPolling();
  if (highlightTimer !== null) {
    clearTimeout(highlightTimer);
    highlightTimer = null;
  }
});
</script>

<template>
  <div class="retrieval-test-page">
    <PageHeader
      title="检索测试台（ADMIN）"
      subtitle="查看两通道原始分、耗时分解与索引状态；不替代离线黄金集评测"
    >
      <template #extra>
        <span class="retrieval-test-page__note">
          评测工具：合成演示库，结果不代表真实标准库表现；仅 ADMIN 可访问。
        </span>
      </template>
    </PageHeader>

    <el-card
      shadow="never"
      class="status-card"
    >
      <template #header>
        <div class="card-header">
          <span class="card-header__title">索引状态</span>
          <div class="card-header__actions">
            <el-button
              :loading="statusLoading"
              @click="loadStatus()"
            >
              刷新状态
            </el-button>
            <el-button
              type="primary"
              :loading="indexSubmitting"
              :disabled="indexPolling || indexSubmitting"
              @click="handleRebuildIndex"
            >
              重建全部索引
            </el-button>
          </div>
        </div>
      </template>

      <ErrorPanel
        v-if="statusError"
        :error="statusError"
        :retryable="!statusForbidden"
        retry-text="重新加载状态"
        @retry="loadStatus()"
      />

      <el-skeleton
        v-else-if="statusLoading && !status"
        :rows="3"
        animated
      />

      <template v-else-if="status">
        <div class="status-grid">
          <div class="status-item">
            <span class="status-item__label">AI 运行模式</span>
            <span class="status-item__value">
              <el-tag
                size="small"
                :type="statusModeTagType"
              >
                {{ status.aiMode || '—' }}
              </el-tag>
            </span>
          </div>
          <div class="status-item">
            <span class="status-item__label">向量模型</span>
            <span class="status-item__value mono">{{ status.embeddingModelId || '—' }}</span>
          </div>
          <div class="status-item">
            <span class="status-item__label">对话模型</span>
            <span class="status-item__value mono">{{ status.chatModelId || '—' }}</span>
          </div>
          <div class="status-item">
            <span class="status-item__label">术语表词条</span>
            <span class="status-item__value">{{ status.glossaryTerms }}</span>
          </div>
          <div class="status-item">
            <span class="status-item__label">已发布标准</span>
            <span class="status-item__value">{{ status.documents }} 部</span>
          </div>
          <div class="status-item">
            <span class="status-item__label">现行版本</span>
            <span class="status-item__value">{{ status.versions }} 个</span>
          </div>
          <div class="status-item">
            <span class="status-item__label">条款</span>
            <span class="status-item__value">{{ status.clauses }} 条</span>
          </div>
          <div class="status-item">
            <span class="status-item__label">切片</span>
            <span class="status-item__value">{{ status.chunks }} 个</span>
          </div>
          <div class="status-item">
            <span class="status-item__label">已向量化</span>
            <span class="status-item__value">{{ status.indexedChunks }} / {{ status.chunks }}</span>
          </div>
        </div>

        <el-alert
          v-if="unindexedChunks > 0"
          class="status-card__alert"
          type="warning"
          :closable="false"
          show-icon
          :title="`仍有 ${unindexedChunks} 个片段未向量化，向量通道可能漏检；可点击“重建全部索引”`"
        />
        <el-alert
          v-else-if="status.chunks === 0"
          class="status-card__alert"
          type="info"
          :closable="false"
          show-icon
          title="当前没有已发布且现行的标准切片；请先在知识库发布标准，或由管理员导入演示数据"
        />
      </template>

      <div
        v-if="indexJob"
        class="index-job"
      >
        <div class="index-job__row">
          <span class="index-job__label">索引任务 #{{ indexJob.jobId }}</span>
          <el-tag
            size="small"
            :type="jobStateTagType(indexJob.state)"
          >
            {{ formatJobState(indexJob.state) }}
          </el-tag>
          <span
            v-if="indexJob.progressTotal > 0"
            class="index-job__progress-text"
          >{{ indexJob.progressDone }} / {{ indexJob.progressTotal }} 片段</span>
        </div>
        <el-progress
          :percentage="indexPercent"
          :status="indexProgressStatus"
          :stroke-width="10"
        />
        <div
          v-if="indexJob.state === 'FAILED'"
          class="index-job__error"
        >
          <template v-if="indexJob.errorCode">
            错误码：{{ indexJob.errorCode }} ·
          </template>{{ indexJob.errorMessage || '未返回失败原因' }}
        </div>
        <div
          v-else-if="indexJob.state === 'SUCCEEDED' || indexJob.state === 'PARTIAL'"
          class="index-job__result"
        >
          已生成向量：{{ resultNumber(indexJob.result, 'chunks') ?? '—' }} 个片段 / {{ resultNumber(indexJob.result, 'versions') ?? '—' }} 个版本
          <template v-if="indexResultModel">
            · 模型 {{ indexResultModel }}
          </template>
        </div>
      </div>

      <div
        v-if="indexPollError && !indexError"
        class="index-job__poll-note"
      >
        轮询任务状态暂时失败，正在自动重试…
      </div>

      <div
        v-if="indexError"
        class="index-error"
        role="alert"
      >
        {{ indexError }}
      </div>
    </el-card>

    <el-card
      shadow="never"
      class="query-card"
    >
      <div class="query-card__label">
        测试查询
      </div>
      <el-input
        ref="queryInputRef"
        v-model="query"
        class="query-card__input"
        :class="{ 'is-highlight': queryHighlight }"
        type="textarea"
        :rows="3"
        maxlength="500"
        show-word-limit
        resize="none"
        placeholder="输入测试问句，例如：风机机舱里的灭火器压力表看着不正常，平时也没人检查"
        @keydown="handleQueryKeydown"
      />
      <div
        v-if="queryFieldError"
        class="field-error"
        role="alert"
      >
        {{ queryFieldError }}
      </div>
      <div
        v-else
        class="query-card__hint"
      >
        按 Ctrl + Enter 快速运行；走 POST /api/retrieval/test，不写业务数据，返回原始分与耗时分解。
      </div>

      <div class="query-card__filters">
        <SearchFilterPanel
          v-model:filters="filters"
          v-model:top-k="topK"
          :collapsible="false"
        />
      </div>

      <div
        v-if="otherFieldErrors.length > 0"
        class="field-error"
        role="alert"
      >
        {{ otherFieldErrors.join('；') }}
      </div>
      <div
        v-if="formError"
        class="field-error"
        role="alert"
      >
        {{ formError }}
      </div>

      <div class="query-card__actions">
        <el-button
          type="primary"
          :loading="testing"
          :disabled="testing"
          @click="runTest"
        >
          {{ testing ? loadingText : '运行测试' }}
        </el-button>
        <span
          v-if="testing"
          class="query-card__elapsed"
        >已等待 {{ elapsedSecondsText }}</span>
      </div>
    </el-card>

    <div
      v-if="testing"
      class="result-loading"
      role="status"
      aria-live="polite"
    >
      <el-card shadow="never">
        <div class="result-loading__head">
          <span
            class="result-loading__spinner"
            aria-hidden="true"
          />
          <span class="result-loading__text">{{ loadingText }}</span>
          <span class="result-loading__elapsed">已等待 {{ elapsedSecondsText }}</span>
        </div>
        <el-skeleton
          :rows="4"
          animated
        />
      </el-card>
    </div>

    <ErrorPanel
      v-else-if="testError"
      :error="testError"
      retry-text="重新测试"
      @retry="runTest"
    />

    <template v-else-if="testResult">
      <el-card
        shadow="never"
        class="result-card"
      >
        <div class="result-head">
          <div class="result-head__main">
            <span class="result-head__count">共 {{ testResult.items.length }} 条候选</span>
            <span>证据分 {{ formatScore(testResult.evidenceScore) }}（阈值 {{ formatScore(testResult.threshold) }}）</span>
            <span>top1Cosine {{ formatScore(testResult.top1Cosine) }}</span>
            <span>关键词命中数 {{ testResult.keywordHitCount }}</span>
            <span>耗时 {{ testResult.tookMs }} ms</span>
            <span>检索日志 #{{ testResult.retrievalLogId || '—' }}</span>
          </div>
          <div class="result-head__tags">
            <el-tag
              size="small"
              :type="aiStatusTagType(testResult.ai.aiStatus)"
            >
              {{ formatAiStatus(testResult.ai.aiStatus) }}
            </el-tag>
            <el-tag
              v-if="testResult.insufficientEvidence"
              size="small"
              type="info"
              effect="plain"
            >
              已拒答
            </el-tag>
            <el-tag
              v-if="testResult.degraded"
              size="small"
              type="warning"
              effect="plain"
            >
              已降级
            </el-tag>
          </div>
        </div>

        <div
          v-if="testResult.expandedTerms && testResult.expandedTerms.length > 0"
          class="result-head__terms"
        >
          已扩展检索词：{{ testResult.expandedTerms.join('、') }}
        </div>

        <div class="scope-line">
          检索范围：{{ scope.documents }} 部标准 / {{ scope.versions }} 个版本 / {{ scope.clauses }} 条条款 / {{ scope.chunks }} 个片段（其中 {{ scope.indexedChunks }} 个已向量化）
        </div>

        <ResultBanners
          :response="testResult"
          class="result-block"
        />

        <InsufficientPanel
          v-if="isInsufficient(testResult)"
          :response="testResult"
          class="result-block"
          @action="handleSuggestedAction"
        />
      </el-card>

      <el-card
        shadow="never"
        class="result-card"
      >
        <template #header>
          <span class="card-header__title">候选摘要（{{ testResult.items.length }} 条）</span>
        </template>
        <el-table
          :data="testResult.items"
          row-key="clauseId"
          size="small"
          border
          stripe
          empty-text="无候选条款（无依据或未命中）"
        >
          <el-table-column
            label="条款号"
            min-width="130"
          >
            <template #default="{ row }">
              <span class="mono">{{ row.clauseNo }}</span>
            </template>
          </el-table-column>
          <el-table-column
            label="标题"
            min-width="150"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              {{ row.title || '—' }}
            </template>
          </el-table-column>
          <el-table-column
            label="标准 / 版本"
            min-width="170"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              {{ row.standardNo }} · {{ row.versionLabel }}
            </template>
          </el-table-column>
          <el-table-column
            label="状态"
            width="90"
          >
            <template #default="{ row }">
              <el-tag
                size="small"
                :type="effectStatusTagType(row.effectStatus)"
              >
                {{ formatEffectStatus(row.effectStatus) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column
            label="来源"
            width="104"
          >
            <template #default="{ row }">
              <el-tag
                size="small"
                :type="sourceTagType(row.source)"
                effect="plain"
              >
                {{ formatSource(row.source) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column
            label="相关度"
            width="88"
          >
            <template #default="{ row }">
              <el-tag
                v-if="row.relevance"
                size="small"
                :type="severityTagType(row.relevance)"
              >
                {{ formatRelevance(row.relevance) }}
              </el-tag>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <el-table-column
            label="置信度"
            width="80"
          >
            <template #default="{ row }">
              <el-tag
                v-if="row.confidence"
                size="small"
                :type="confidenceTagType(row.confidence)"
                effect="plain"
              >
                {{ formatConfidence(row.confidence) }}
              </el-tag>
              <span v-else>—</span>
            </template>
          </el-table-column>
          <el-table-column
            label="AI 说明"
            min-width="200"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              {{ row.matchReason || '—' }}
            </template>
          </el-table-column>
          <el-table-column
            label="原文摘要"
            min-width="200"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              {{ summarizeClauseText(row.quote, 60) }}
            </template>
          </el-table-column>
          <el-table-column
            label="融合分"
            width="92"
          >
            <template #default="{ row }">
              <span class="mono">{{ formatScore(row.score) }}</span>
            </template>
          </el-table-column>
        </el-table>
      </el-card>

      <el-card
        shadow="never"
        class="result-card"
      >
        <template #header>
          <span class="card-header__title">rawScores 原始分（前 candidateLimit 条候选，按候选顺序）</span>
        </template>
        <el-table
          :data="rawScores"
          size="small"
          border
          stripe
          empty-text="无原始分数据（/test 未返回 rawScores）"
        >
          <el-table-column
            label="条款号"
            min-width="130"
          >
            <template #default="{ row }">
              <span class="mono">{{ row.clauseNo }}</span>
            </template>
          </el-table-column>
          <el-table-column
            prop="chunkId"
            label="chunkId"
            width="88"
          />
          <el-table-column
            label="RRF"
            width="92"
          >
            <template #default="{ row }">
              <span class="mono">{{ formatScore(row.rrf) }}</span>
            </template>
          </el-table-column>
          <el-table-column
            label="关键词排名"
            width="96"
          >
            <template #default="{ row }">
              {{ formatRank(row.keywordRank) }}
            </template>
          </el-table-column>
          <el-table-column
            label="向量排名"
            width="86"
          >
            <template #default="{ row }">
              {{ formatRank(row.vectorRank) }}
            </template>
          </el-table-column>
          <el-table-column
            label="cosine"
            width="90"
          >
            <template #default="{ row }">
              <span class="mono">{{ formatScore(row.cosine) }}</span>
            </template>
          </el-table-column>
          <el-table-column
            label="关键词命中数"
            width="104"
          >
            <template #default="{ row }">
              {{ row.keywordHits }}
            </template>
          </el-table-column>
          <el-table-column
            label="命中词"
            min-width="180"
            show-overflow-tooltip
          >
            <template #default="{ row }">
              {{ (row.matchedTerms ?? []).join('、') || '—' }}
            </template>
          </el-table-column>
          <el-table-column
            label="条款证据分"
            width="110"
          >
            <template #default="{ row }">
              <span class="mono">{{ formatScore(row.clauseEvidence) }}</span>
            </template>
          </el-table-column>
        </el-table>
      </el-card>

      <el-card
        shadow="never"
        class="result-card"
      >
        <template #header>
          <span class="card-header__title">耗时分解（timing）</span>
        </template>
        <div class="timing-bar">
          <div
            v-for="segment in timingSegments"
            :key="segment.key"
            class="timing-bar__seg"
            :class="[`timing-bar__seg--${segment.key}`, { 'is-zero': segment.percent <= 0 }]"
            :style="{ width: `${segment.percent}%` }"
            :title="`${segment.label} ${segment.ms} ms`"
          />
        </div>
        <div class="timing-legend">
          <span
            v-for="segment in timingSegments"
            :key="segment.key"
            class="timing-legend__item"
          >
            <span
              class="timing-legend__dot"
              :class="`timing-bar__seg--${segment.key}`"
            />
            {{ segment.label }} {{ formatMs(segment.ms) }}（{{ segment.percent }}%）
          </span>
          <span class="timing-legend__total">合计 {{ formatMs(testResult.timing.totalMs) }}</span>
        </div>
      </el-card>

      <el-card
        shadow="never"
        class="result-card"
      >
        <template #header>
          <span class="card-header__title">AI 信封摘要</span>
        </template>
        <el-descriptions
          :column="3"
          border
          size="small"
        >
          <el-descriptions-item label="aiStatus">
            <el-tag
              size="small"
              :type="aiStatusTagType(testResult.ai.aiStatus)"
            >
              {{ testResult.ai.aiStatus }}
            </el-tag>
            <span class="desc-text">{{ formatAiStatus(testResult.ai.aiStatus) }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="confidence">
            {{ formatConfidence(testResult.ai.confidence) }}
            <span
              v-if="testResult.ai.confidence"
              class="desc-code"
            >（{{ testResult.ai.confidence }}）</span>
          </el-descriptions-item>
          <el-descriptions-item label="degradeReason">
            <template v-if="testResult.ai.degradeReason">
              {{ formatDegradeReason(testResult.ai.degradeReason) }}
              <span class="desc-code">（{{ testResult.ai.degradeReason }}）</span>
            </template>
            <template v-else>
              —
            </template>
          </el-descriptions-item>
          <el-descriptions-item label="aiCallId">
            <span class="mono">{{ testResult.ai.aiCallId || '—' }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="modelId">
            <span class="mono">{{ testResult.ai.modelId || '—' }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="promptVersion">
            <span class="mono">{{ testResult.ai.promptVersion || '—' }}</span>
          </el-descriptions-item>
          <el-descriptions-item label="purpose">
            {{ testResult.ai.purpose || '—' }}
          </el-descriptions-item>
          <el-descriptions-item label="generatedAt">
            {{ formatDateTime(testResult.ai.generatedAt) }}
          </el-descriptions-item>
          <el-descriptions-item label="degraded">
            <el-tag
              size="small"
              :type="testResult.ai.degraded ? 'warning' : 'success'"
            >
              {{ testResult.ai.degraded ? '是' : '否' }}
            </el-tag>
          </el-descriptions-item>
          <el-descriptions-item
            label="warnings"
            :span="3"
          >
            <template v-if="testResult.ai.warnings.length > 0">
              <el-tag
                v-for="(warning, index) in testResult.ai.warnings"
                :key="`${warning.code}-${index}`"
                size="small"
                :type="warningTagType(warning.code)"
                class="desc-tag"
              >
                {{ warning.code }}：{{ warning.message }}
              </el-tag>
              <div class="desc-hint">
                告警颜色：{{ testResult.ai.warnings.map((warning) => `${warning.code}→${warningAlertType(warning.code)}`).join('；') }}
              </div>
            </template>
            <template v-else>
              无
            </template>
          </el-descriptions-item>
          <el-descriptions-item
            label="suggestedActions"
            :span="3"
          >
            <template v-if="testResult.ai.suggestedActions.length > 0">
              <el-tag
                v-for="(action, index) in testResult.ai.suggestedActions"
                :key="`${action.code}-${index}`"
                size="small"
                type="info"
                effect="plain"
                class="desc-tag"
              >
                {{ action.label }}（{{ action.code }}）
              </el-tag>
            </template>
            <template v-else>
              无
            </template>
          </el-descriptions-item>
          <el-descriptions-item
            v-if="testResult.insufficientEvidence"
            label="insufficientReason"
            :span="3"
          >
            {{ testResult.insufficientReason || '—' }}
          </el-descriptions-item>
        </el-descriptions>
      </el-card>
    </template>
  </div>
</template>

<style scoped>
.retrieval-test-page__note {
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-secondary);
}

.status-card,
.query-card,
.result-card {
  margin-bottom: 16px;
}

.card-header {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.card-header__title {
  font-size: 14px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.card-header__actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.status-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(200px, 1fr));
  gap: 10px 20px;
}

.status-item {
  display: flex;
  align-items: center;
  gap: 8px;
  min-width: 0;
  font-size: 13px;
  line-height: 22px;
}

.status-item__label {
  flex-shrink: 0;
  color: var(--sa-text-secondary);
}

.status-item__value {
  min-width: 0;
  color: var(--sa-text-primary);
  word-break: break-all;
}

.status-card__alert {
  margin-top: 12px;
}

.index-job {
  margin-top: 14px;
  padding: 10px 12px;
  border: 1px solid var(--sa-border);
  border-radius: 6px;
  background: var(--sa-bg-page);
}

.index-job__row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-bottom: 8px;
  font-size: 13px;
}

.index-job__label {
  font-weight: 600;
  color: var(--sa-text-primary);
}

.index-job__progress-text {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.index-job__error {
  margin-top: 8px;
  font-size: 13px;
  line-height: 20px;
  color: var(--sa-danger);
}

.index-job__result {
  margin-top: 8px;
  font-size: 12px;
  line-height: 20px;
  color: var(--sa-text-secondary);
}

.index-job__poll-note {
  margin-top: 8px;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.index-error {
  margin-top: 12px;
  font-size: 13px;
  line-height: 20px;
  color: var(--sa-danger);
}

.query-card__label {
  margin-bottom: 6px;
  font-size: 13px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.query-card__input.is-highlight :deep(.el-textarea__inner) {
  box-shadow: 0 0 0 2px var(--el-color-primary);
  border-radius: 4px;
}

.query-card__hint {
  margin-top: 4px;
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-secondary);
}

.field-error {
  margin-top: 6px;
  font-size: 13px;
  line-height: 20px;
  color: var(--sa-danger);
}

.query-card__filters {
  margin-top: 12px;
}

.query-card__actions {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 14px;
}

.query-card__elapsed {
  font-size: 12px;
  color: var(--sa-text-secondary);
  font-variant-numeric: tabular-nums;
}

.result-loading {
  margin-bottom: 16px;
}

.result-loading__head {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
}

.result-loading__spinner {
  display: inline-block;
  width: 16px;
  height: 16px;
  border: 2px solid var(--el-color-primary-light-7);
  border-top-color: var(--sa-color-primary);
  border-radius: 50%;
  animation: retrieval-spin 0.9s linear infinite;
}

.result-loading__text {
  font-size: 14px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.result-loading__elapsed {
  margin-left: auto;
  font-size: 12px;
  color: var(--sa-text-secondary);
  font-variant-numeric: tabular-nums;
}

@keyframes retrieval-spin {
  to {
    transform: rotate(360deg);
  }
}

.result-head {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  justify-content: space-between;
  gap: 8px;
}

.result-head__main {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 14px;
  font-size: 13px;
  color: var(--sa-text-secondary);
}

.result-head__count {
  font-weight: 600;
  color: var(--sa-text-primary);
}

.result-head__tags {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.result-head__terms {
  margin-top: 6px;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.scope-line {
  margin-top: 6px;
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-secondary);
}

.result-block {
  margin-top: 12px;
}

.timing-bar {
  display: flex;
  width: 100%;
  height: 14px;
  overflow: hidden;
  border-radius: 4px;
  background: var(--sa-bg-page);
}

.timing-bar__seg {
  height: 100%;
  min-width: 2px;
  transition: width 0.2s ease;
}

.timing-bar__seg.is-zero {
  min-width: 0;
}

.timing-bar__seg--normalizeMs,
.timing-legend__dot.timing-bar__seg--normalizeMs {
  background: #94a3b8;
}

.timing-bar__seg--keywordMs,
.timing-legend__dot.timing-bar__seg--keywordMs {
  background: #2563eb;
}

.timing-bar__seg--vectorMs,
.timing-legend__dot.timing-bar__seg--vectorMs {
  background: #16a34a;
}

.timing-bar__seg--rerankMs,
.timing-legend__dot.timing-bar__seg--rerankMs {
  background: #d97706;
}

.timing-legend {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px 16px;
  margin-top: 10px;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.timing-legend__item {
  display: inline-flex;
  align-items: center;
  gap: 6px;
}

.timing-legend__dot {
  display: inline-block;
  width: 10px;
  height: 10px;
  border-radius: 2px;
}

.timing-legend__total {
  margin-left: auto;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.mono {
  font-family: 'JetBrains Mono', 'Consolas', 'Courier New', monospace;
  font-size: 12px;
}

.desc-text {
  margin-left: 6px;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.desc-code {
  font-family: 'JetBrains Mono', 'Consolas', 'Courier New', monospace;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.desc-tag {
  margin: 0 6px 4px 0;
  white-space: normal;
  height: auto;
  max-width: 100%;
}

.desc-hint {
  margin-top: 2px;
  font-size: 12px;
  color: var(--sa-text-secondary);
}
</style>
