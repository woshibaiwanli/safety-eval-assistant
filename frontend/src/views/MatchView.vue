<script setup lang="ts">
import { computed, nextTick, onBeforeUnmount, onMounted, ref } from 'vue';
import { useRouter } from 'vue-router';
import { ElMessage } from 'element-plus';
import type { InputInstance } from 'element-plus';
import EmptyState from '@/components/EmptyState.vue';
import ErrorPanel from '@/components/ErrorPanel.vue';
import PageHeader from '@/components/PageHeader.vue';
import CandidateCard from '@/components/match/CandidateCard.vue';
import FeedbackDialog from '@/components/match/FeedbackDialog.vue';
import InsufficientPanel from '@/components/match/InsufficientPanel.vue';
import ResultBanners from '@/components/match/ResultBanners.vue';
import SearchFilterPanel from '@/components/match/SearchFilterPanel.vue';
import { toApiError } from '@/api/http';
import { listProjects } from '@/api/projects';
import { searchClauses } from '@/api/retrieval';
import { useMetaStore } from '@/stores/meta';
import type { Project } from '@/types';
import type { SearchFilters, SearchItem, SearchResponse } from '@/types/retrieval';
import { isStubMode } from '@/utils/aiMode';
import { formatDateTime } from '@/utils/format';
import {
  DEFAULT_TOP_K,
  TOP_K_OPTIONS,
  aiStatusTagType,
  buildSearchPayload,
  clearRecentSearches,
  confidenceTagType,
  createDefaultSearchFilters,
  formatAiStatus,
  formatConfidence,
  formatFieldErrorText,
  formatRetrievalFieldName,
  formatScore,
  groupFieldErrors,
  isInsufficient,
  loadRecentSearches,
  saveRecentSearch,
  stageLoadingText,
  truncateText,
  type RecentSearch,
} from '@/utils/retrieval';

const router = useRouter();
const meta = useMetaStore();
const isStub = computed(() => isStubMode(meta.aiMode));

// ---------- 查询表单 ----------
const query = ref('');
const queryInputRef = ref<InputInstance | null>(null);
const queryHighlight = ref(false);
const projectId = ref('');
const projects = ref<Project[]>([]);
const projectsLoading = ref(false);
const projectsFailed = ref(false);
const topK = ref<number>(DEFAULT_TOP_K);
const filters = ref<SearchFilters>(createDefaultSearchFilters());

const filterSummary = computed(() => {
  const parts: string[] = [];
  const f = filters.value;
  if (f.industry) {
    parts.push(`行业 ${f.industry}`);
  }
  if (f.domain) {
    parts.push(`领域 ${f.domain}`);
  }
  if (f.mandatoryOnly) {
    parts.push('仅强制条款');
  }
  if (f.includeHistory) {
    parts.push('含历史版本');
  }
  parts.push(f.includeCustomUnverified !== false ? '含未核验自定义标准' : '仅官方核验标准');
  parts.push(`Top ${topK.value}`);
  return parts.join(' · ');
});

// ---------- 检索状态 ----------
const searching = ref(false);
const elapsedMs = ref(0);
const response = ref<SearchResponse | null>(null);
const searchError = ref<unknown>(null);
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
    void runSearch();
  }
}

function validateBeforeSubmit(trimmedQuery: string): boolean {
  if (trimmedQuery.length < 2) {
    fieldErrors.value = { query: '请输入至少 2 个字的问题描述，例如现场发现的问题' };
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

async function runSearch(): Promise<void> {
  if (searching.value) {
    return;
  }
  fieldErrors.value = {};
  formError.value = '';
  searchError.value = null;
  const payload = buildSearchPayload({
    query: query.value,
    filters: filters.value,
    topK: topK.value,
    projectId: projectId.value || null,
  });
  if (!validateBeforeSubmit(payload.query)) {
    return;
  }
  searching.value = true;
  startElapsedTimer();
  const startedAt = Date.now();
  try {
    const result = await searchClauses(payload);
    response.value = result;
    recentSearches.value = saveRecentSearch(
      {
        query: payload.query,
        at: new Date().toISOString(),
        projectId: projectId.value || null,
        topK: topK.value,
      },
      recentSearches.value,
    );
  } catch (err) {
    response.value = null;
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
    if (apiError.code === 'SAE-RET-2001') {
      ElMessage.error(apiError.detail || '项目不存在或已被删除，请重新选择项目');
      return;
    }
    searchError.value = err;
  } finally {
    searching.value = false;
    stopElapsedTimer();
    elapsedMs.value = Date.now() - startedAt;
  }
}

// ---------- 建议动作（无依据空态） ----------
function handleSuggestedAction(code: string): void {
  switch (code) {
    case 'ADD_KEYWORDS':
      focusQuery();
      highlightQuery();
      ElMessage.info('请补充更具体的关键词（如设备名称、场景、现象或条款号）后重新检索');
      break;
    case 'MANUAL_PICK_CLAUSE':
      ElMessage.info('可缩小筛选范围，或直接前往知识库查看已发布条款');
      break;
    case 'UPLOAD_STANDARD':
      void router.push('/kb');
      break;
    case 'ENABLE_HISTORY':
      filters.value = { ...filters.value, includeHistory: true };
      ElMessage.info('已勾选“包含已废止 / 被替代的历史版本”，正在重新检索…');
      void runSearch();
      break;
    case 'RETRY':
      void runSearch();
      break;
    default:
      ElMessage.info(`暂不支持该建议动作：${code}`);
      break;
  }
}

// ---------- 反馈 ----------
const feedbackDone = ref<Record<string, boolean>>({});
const feedbackVisible = ref(false);
const feedbackTarget = ref<SearchItem | null>(null);

function openFeedback(item: SearchItem): void {
  feedbackTarget.value = item;
  feedbackVisible.value = true;
}

function handleFeedbackSubmitted(payload: { clauseId: string }): void {
  feedbackDone.value = { ...feedbackDone.value, [payload.clauseId]: true };
}

// ---------- 解读入口（M4）：带 clauseId 跳转条款解读页 ----------
function goInterpret(item: SearchItem): void {
  void router.push({ path: '/interpret', query: { clauseId: item.clauseId } });
}

// ---------- 带入问题单（F3，M5）：携带条款与项目跳转问题单工作台 ----------
function bringToIssue(item: SearchItem): void {
  void router.push({
    path: '/issues',
    query: {
      clauseId: item.clauseId,
      ...(projectId.value ? { projectId: projectId.value } : {}),
    },
  });
}

// ---------- 项目下拉与最近检索 ----------
const recentSearches = ref<RecentSearch[]>([]);

async function loadProjects(): Promise<void> {
  projectsLoading.value = true;
  projectsFailed.value = false;
  try {
    const page = await listProjects({ page: 1, pageSize: 50 });
    projects.value = page.items ?? [];
  } catch (err) {
    projects.value = [];
    projectsFailed.value = true;
    console.warn('[match] 项目列表加载失败', err);
  } finally {
    projectsLoading.value = false;
  }
}

function applyRecentSearch(entry: RecentSearch): void {
  if (searching.value) {
    return;
  }
  query.value = entry.query;
  if (typeof entry.topK === 'number' && TOP_K_OPTIONS.includes(entry.topK)) {
    topK.value = entry.topK;
  }
  projectId.value = entry.projectId ?? '';
  void runSearch();
}

function handleClearRecent(): void {
  clearRecentSearches();
  recentSearches.value = [];
}

onMounted(() => {
  recentSearches.value = loadRecentSearches();
  void loadProjects();
});

onBeforeUnmount(() => {
  stopElapsedTimer();
  if (highlightTimer !== null) {
    clearTimeout(highlightTimer);
    highlightTimer = null;
  }
});
</script>

<template>
  <div class="match-page">
    <PageHeader
      title="标准匹配（F1）"
      subtitle="输入一句现场问题，从已发布且现行的标准里找最相关的条款；没有可靠依据时会明确拒答"
    >
      <template #extra>
        <div class="match-page__mode">
          <el-tag
            v-if="isStub"
            size="small"
            type="warning"
            effect="plain"
          >
            STUB 模式 · 仅流程验证
          </el-tag>
          <span class="match-page__mode-hint">AI 说明仅供参考，请以原文为准；无依据时不返回“最像的一条”。</span>
        </div>
      </template>
    </PageHeader>

    <el-card
      shadow="never"
      class="query-card"
    >
      <div class="query-card__label">
        现场问题
      </div>
      <el-input
        ref="queryInputRef"
        v-model="query"
        class="query-card__input"
        :class="{ 'is-highlight': queryHighlight }"
        type="textarea"
        :rows="4"
        maxlength="500"
        show-word-limit
        resize="none"
        placeholder="例如：风机机舱里有两具灭火器好久没检查了，压力表超压了"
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
        按 Ctrl + Enter 快速提交；问题越具体（设备、场景、现象或条款号）越容易命中。
      </div>

      <div class="query-card__project-row">
        <span class="query-card__project-label">项目（可选）</span>
        <el-select
          v-model="projectId"
          class="query-card__project"
          placeholder="不选项目（仅按问题描述检索）"
          filterable
          clearable
          :loading="projectsLoading"
        >
          <el-option
            v-for="project in projects"
            :key="project.id"
            :label="`${project.name}（${project.code}）`"
            :value="project.id"
          />
        </el-select>
        <span class="query-card__hint">
          <template v-if="projectsFailed">项目列表加载失败，可不选项目直接检索。</template>
          <template v-else>仅用于带入企业档案上下文与行业推断，不做硬过滤。</template>
        </span>
      </div>

      <el-divider class="query-card__divider" />

      <SearchFilterPanel
        v-model:filters="filters"
        v-model:top-k="topK"
        collapsible
        :default-expanded="false"
      />

      <div class="query-card__summary">
        当前条件：{{ filterSummary }}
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
          size="large"
          :loading="searching"
          :disabled="searching"
          @click="runSearch"
        >
          {{ searching ? loadingText : '开始匹配' }}
        </el-button>
        <span
          v-if="searching"
          class="query-card__elapsed"
        >已等待 {{ elapsedSecondsText }}</span>
      </div>

      <div
        v-if="recentSearches.length > 0"
        class="recent-row"
      >
        <span class="recent-row__label">最近检索：</span>
        <el-button
          v-for="(entry, index) in recentSearches"
          :key="`${entry.query}-${index}`"
          link
          type="primary"
          size="small"
          :disabled="searching"
          :title="entry.query"
          @click="applyRecentSearch(entry)"
        >
          {{ truncateText(entry.query, 26) }}
          <span class="recent-row__time">{{ entry.at ? formatDateTime(entry.at) : '' }}</span>
        </el-button>
        <el-button
          link
          size="small"
          :disabled="searching"
          @click="handleClearRecent"
        >
          清空
        </el-button>
      </div>
    </el-card>

    <div
      v-if="searching"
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
      v-else-if="searchError"
      :error="searchError"
      retry-text="重新检索"
      @retry="runSearch"
    />

    <template v-else-if="response">
      <el-card
        shadow="never"
        class="result-card"
      >
        <div class="result-head">
          <div class="result-head__main">
            <span class="result-head__count">共 {{ response.items.length }} 条候选</span>
            <span>证据分 {{ formatScore(response.topScore) }}（阈值 {{ formatScore(response.threshold) }}）</span>
            <span>耗时 {{ response.tookMs }} ms</span>
            <span>检索日志 #{{ response.retrievalLogId || '—' }}</span>
          </div>
          <div class="result-head__tags">
            <el-tag
              size="small"
              :type="aiStatusTagType(response.ai.aiStatus)"
            >
              {{ formatAiStatus(response.ai.aiStatus) }}
            </el-tag>
            <el-tag
              v-if="response.ai.confidence"
              size="small"
              :type="confidenceTagType(response.ai.confidence)"
              effect="plain"
            >
              整体置信度：{{ formatConfidence(response.ai.confidence) }}
            </el-tag>
          </div>
        </div>

        <div
          v-if="response.expandedTerms && response.expandedTerms.length > 0"
          class="result-head__terms"
        >
          已扩展检索词：{{ response.expandedTerms.join('、') }}
        </div>

        <ResultBanners
          :response="response"
          class="result-banners"
        />

        <InsufficientPanel
          v-if="isInsufficient(response)"
          :response="response"
          @action="handleSuggestedAction"
        />

        <template v-else-if="response.items.length > 0">
          <CandidateCard
            v-for="(item, index) in response.items"
            :key="`${item.clauseId}-${index}`"
            :item="item"
            :feedback-done="feedbackDone[item.clauseId] === true"
            @feedback="openFeedback"
            @interpret="goInterpret"
            @bring-to-issue="bringToIssue"
          />
        </template>

        <EmptyState
          v-else
          title="本次检索没有返回候选条款"
          description="可以调整筛选条件或补充更具体的关键词后重新检索。"
        >
          <template #actions>
            <el-button
              type="primary"
              @click="runSearch"
            >
              重新检索
            </el-button>
          </template>
        </EmptyState>
      </el-card>
    </template>

    <FeedbackDialog
      v-model="feedbackVisible"
      :item="feedbackTarget"
      :retrieval-log-id="response ? response.retrievalLogId : null"
      @submitted="handleFeedbackSubmitted"
    />
  </div>
</template>

<style scoped>
.match-page__mode {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 6px;
}

.match-page__mode-hint {
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-secondary);
}

.query-card {
  margin-bottom: 16px;
}

.query-card__label {
  margin-bottom: 6px;
  font-size: 13px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.query-card__input :deep(.el-textarea__inner) {
  font-size: 14px;
  line-height: 22px;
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

.query-card__project-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 12px;
}

.query-card__project-label {
  font-size: 13px;
  color: var(--sa-text-primary);
}

.query-card__project {
  width: 320px;
}

.query-card__divider {
  margin: 14px 0;
}

.query-card__summary {
  margin-top: 10px;
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-secondary);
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

.recent-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 4px 10px;
  margin-top: 12px;
  padding-top: 10px;
  border-top: 1px dashed var(--sa-border);
}

.recent-row__label {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.recent-row__time {
  margin-left: 4px;
  font-size: 12px;
  color: var(--sa-text-secondary);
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
  animation: match-spin 0.9s linear infinite;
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

@keyframes match-spin {
  to {
    transform: rotate(360deg);
  }
}

.result-card {
  margin-bottom: 16px;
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

.result-banners {
  margin-top: 12px;
}
</style>
