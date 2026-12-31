<script setup lang="ts">
import { computed, onMounted, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import { ElMessage } from 'element-plus';
import EmptyState from '@/components/EmptyState.vue';
import ErrorPanel from '@/components/ErrorPanel.vue';
import PageHeader from '@/components/PageHeader.vue';
import { listProjects } from '@/api/projects';
import { searchClauses } from '@/api/retrieval';
import { createNote, interpretClause, listNotes } from '@/api/interpret';
import { toApiError } from '@/api/http';
import { useMetaStore } from '@/stores/meta';
import type { Project } from '@/types';
import type { SearchItem } from '@/types/retrieval';
import type { InterpretNote, InterpretResponse } from '@/types/interpret';
import { isStubMode } from '@/utils/aiMode';
import { formatDateTime } from '@/utils/format';
import {
  GENERIC_VERSION_BANNER,
  buildInterpretPayload,
  canRetry,
  formatIssueSource,
  formatSourceLabel,
  groupChecklist,
  hasQuote,
  isCustomUnverified,
  isDeprecated,
  isGenericVersion,
  isNotGenerated,
  issueSourceTagType,
  sourceLabelTagType,
  validateClauseId,
  validateNoteContent,
  validateSupplement,
} from '@/utils/interpret';
import { formatDegradeReason, formatWarningCode, warningAlertType } from '@/utils/retrieval';
import { formatRuleLevel, ruleLevelTagType } from '@/utils/rule';

const route = useRoute();
const meta = useMetaStore();
const isStub = computed(() => isStubMode(meta.aiMode));

// ---------- 左栏：条款选择与入参 ----------
const clauseId = ref('');
const searchKeyword = ref('');
const searching = ref(false);
const candidates = ref<SearchItem[]>([]);
const searchError = ref('');

const projectId = ref('');
const projects = ref<Project[]>([]);
const projectsLoading = ref(false);
const projectsFailed = ref(false);

const supplement = ref('');
const supplementFieldError = ref('');
const clauseFieldError = ref('');

// ---------- 解读状态 ----------
const loading = ref(false);
const response = ref<InterpretResponse | null>(null);
/** 保存原始错误对象，交给 ErrorPanel 展示（含错误码与 traceId） */
const interpretError = ref<unknown>(null);
const interpretFailed = ref(false);

// ---------- 笔记 ----------
const notes = ref<InterpretNote[]>([]);
const notesLoading = ref(false);
const notesTotal = ref(0);
const notesPage = ref(1);
const NOTES_PAGE_SIZE = 5;

// ---------- 保存为笔记对话框 ----------
const noteDialogVisible = ref(false);
const noteContent = ref('');
const noteSaving = ref(false);
const noteFieldError = ref('');

const selectedCandidate = computed(() =>
  candidates.value.find((item) => item.clauseId === clauseId.value) ?? null,
);

const checklistGroups = computed(() => groupChecklist(response.value?.interpretation?.checklist ?? []));
const showGeneric = computed(() => isGenericVersion(response.value));
const showCustomUnverified = computed(() => isCustomUnverified(response.value));
const showDeprecated = computed(() => isDeprecated(response.value));
const notGenerated = computed(() => isNotGenerated(response.value));
const supportRetry = computed(() => canRetry(response.value));
const linkedRules = computed(() => response.value?.linkedRules ?? []);
const warnings = computed(() => response.value?.ai?.warnings ?? []);

const notesQueryEmpty = computed(() => !clauseId.value);
const notesQuery = computed(() => {
  const query: { clauseId?: string; projectId?: string } = {};
  if (clauseId.value.trim()) {
    query.clauseId = clauseId.value.trim();
  }
  if (projectId.value) {
    query.projectId = projectId.value;
  }
  return query;
});

// ---------- 条款候选搜索（复用检索接口） ----------
async function runClauseSearch(): Promise<void> {
  const keyword = searchKeyword.value.trim();
  if (keyword.length < 2) {
    searchError.value = '请输入至少 2 个字的关键词搜索条款';
    return;
  }
  searching.value = true;
  searchError.value = '';
  try {
    const result = await searchClauses({
      query: keyword,
      filters: { mandatoryOnly: false, includeHistory: false, includeCustomUnverified: true },
    });
    candidates.value = result.items ?? [];
    if (candidates.value.length === 0) {
      searchError.value = '未检索到候选条款，可换个关键词或直接粘贴条款 ID';
    }
  } catch (err) {
    candidates.value = [];
    searchError.value = '条款搜索失败，请稍后重试或直接粘贴条款 ID';
    console.warn('[interpret] 条款搜索失败', err);
  } finally {
    searching.value = false;
  }
}

function pickCandidate(item: SearchItem): void {
  clauseId.value = item.clauseId;
  clauseFieldError.value = '';
}

// ---------- 生成解读 ----------
function validateBeforeInterpret(): boolean {
  clauseFieldError.value = validateClauseId(clauseId.value);
  supplementFieldError.value = validateSupplement(supplement.value);
  return !clauseFieldError.value && !supplementFieldError.value;
}

async function runInterpret(): Promise<void> {
  if (loading.value) {
    return;
  }
  interpretError.value = null;
  interpretFailed.value = false;
  if (!validateBeforeInterpret()) {
    return;
  }
  loading.value = true;
  try {
    const result = await interpretClause(
      buildInterpretPayload({
        clauseId: clauseId.value,
        projectId: projectId.value || null,
        supplement: supplement.value || null,
      }),
    );
    response.value = result;
    void loadNotes();
  } catch (err) {
    response.value = null;
    interpretError.value = err;
    interpretFailed.value = true;
    const apiError = toApiError(err);
    if (apiError.status === 404) {
      // 后端 SAE-INT-2001：条款不存在或不可解读 / 项目不存在
      ElMessage.error(apiError.detail || '条款不存在或不可解读');
    }
  } finally {
    loading.value = false;
  }
}

function handleRetry(): void {
  void runInterpret();
}

// ---------- 笔记列表 ----------
async function loadNotes(): Promise<void> {
  notesLoading.value = true;
  try {
    const page = await listNotes({
      ...notesQuery.value,
      page: notesPage.value,
      pageSize: NOTES_PAGE_SIZE,
    });
    notes.value = page.items ?? [];
    notesTotal.value = page.total ?? 0;
  } catch (err) {
    notes.value = [];
    notesTotal.value = 0;
    console.warn('[interpret] 笔记列表加载失败', err);
  } finally {
    notesLoading.value = false;
  }
}

watch(notesPage, () => {
  void loadNotes();
});

// 条款 / 项目变化时重置到第一页并刷新笔记
watch([clauseId, projectId], () => {
  notesPage.value = 1;
  void loadNotes();
});

// ---------- 保存为笔记 ----------
function openNoteDialog(): void {
  noteContent.value = '';
  noteFieldError.value = '';
  noteDialogVisible.value = true;
}

async function saveNote(): Promise<void> {
  noteFieldError.value = validateNoteContent(noteContent.value);
  if (noteFieldError.value) {
    return;
  }
  noteSaving.value = true;
  try {
    await createNote({
      clauseId: clauseId.value.trim(),
      projectId: projectId.value || undefined,
      content: noteContent.value,
      aiCallId: response.value?.ai?.aiCallId ?? undefined,
      generic: response.value?.genericVersion === true,
    });
    noteDialogVisible.value = false;
    ElMessage.success('笔记已保存');
    void loadNotes();
  } catch (err) {
    const apiError = toApiError(err);
    ElMessage.error(apiError.detail || '笔记保存失败，请稍后重试');
  } finally {
    noteSaving.value = false;
  }
}

// ---------- 项目下拉 ----------
async function loadProjects(): Promise<void> {
  projectsLoading.value = true;
  projectsFailed.value = false;
  try {
    const page = await listProjects({ page: 1, pageSize: 50 });
    projects.value = page.items ?? [];
  } catch (err) {
    projects.value = [];
    projectsFailed.value = true;
    console.warn('[interpret] 项目列表加载失败', err);
  } finally {
    projectsLoading.value = false;
  }
}

// ---------- URL query 预填（?clauseId=） ----------
function applyRouteQuery(): void {
  const queryClauseId = typeof route.query.clauseId === 'string' ? route.query.clauseId.trim() : '';
  if (queryClauseId && /^\d+$/.test(queryClauseId)) {
    clauseId.value = queryClauseId;
    clauseFieldError.value = '';
  }
}

watch(
  () => route.query.clauseId,
  () => {
    applyRouteQuery();
  },
);

onMounted(() => {
  applyRouteQuery();
  void loadProjects();
  void loadNotes();
});
</script>

<template>
  <div class="interpret-page">
    <PageHeader
      title="条款解读（F2）"
      subtitle="选择一条已发布现行条款，生成要求点、核查清单与高频问题的结构化解读；解读不生成任何分值"
    >
      <template #extra>
        <div class="interpret-page__mode">
          <el-tag
            v-if="isStub"
            size="small"
            type="warning"
            effect="plain"
          >
            STUB 模式 · 仅流程验证
          </el-tag>
          <span class="interpret-page__mode-hint">解读为 AI 生成草稿，引用均为条款原文子串，请以原文为准。</span>
        </div>
      </template>
    </PageHeader>

    <div class="interpret-page__body">
      <!-- 左栏：条款选择与入参 -->
      <el-card
        shadow="never"
        class="left-panel"
      >
        <div class="panel-label">
          条款选择
        </div>
        <div class="clause-id-row">
          <el-input
            v-model="clauseId"
            class="clause-id-input"
            placeholder="粘贴数字条款 ID，如 5"
            clearable
          />
        </div>
        <div
          v-if="clauseFieldError"
          class="field-error"
          role="alert"
        >
          {{ clauseFieldError }}
        </div>
        <div class="clause-search-row">
          <el-input
            v-model="searchKeyword"
            placeholder="输入关键词搜候选条款，如 灭火器"
            clearable
            @keyup.enter="runClauseSearch"
          />
          <el-button
            :loading="searching"
            :disabled="searching"
            @click="runClauseSearch"
          >
            搜索
          </el-button>
        </div>
        <div
          v-if="searchError"
          class="search-error"
          role="alert"
        >
          {{ searchError }}
        </div>
        <div
          v-else-if="candidates.length > 0"
          class="candidate-list"
        >
          <button
            v-for="item in candidates"
            :key="item.clauseId"
            type="button"
            class="candidate-item"
            :class="{ 'is-active': item.clauseId === clauseId }"
            @click="pickCandidate(item)"
          >
            <span class="candidate-item__clause-no">{{ item.clauseNo }}</span>
            <span class="candidate-item__title">{{ item.title || '（无标题）' }}</span>
            <span class="candidate-item__standard">{{ item.standardNo }} · {{ item.versionLabel }}</span>
          </button>
        </div>
        <div
          v-if="selectedCandidate"
          class="selected-hint"
        >
          已选条款：{{ selectedCandidate.clauseNo }}（ID {{ selectedCandidate.clauseId }}）
        </div>

        <el-divider class="left-panel__divider" />

        <div class="panel-label">
          项目（可选）
        </div>
        <el-select
          v-model="projectId"
          class="project-select"
          placeholder="不选项目（生成通用版解读）"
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
        <div class="panel-hint">
          <template v-if="projectsFailed">
            项目列表加载失败，可不选项目直接解读。
          </template>
          <template v-else>
            选择项目后结合企业档案生成定向解读；留空则为通用版。
          </template>
        </div>

        <el-divider class="left-panel__divider" />

        <div class="panel-label">
          补充说明（可选，≤500 字）
        </div>
        <el-input
          v-model="supplement"
          type="textarea"
          :rows="4"
          maxlength="500"
          show-word-limit
          resize="none"
          placeholder="例如：重点想确认机舱灭火器的检查周期与台账要求"
        />
        <div
          v-if="supplementFieldError"
          class="field-error"
          role="alert"
        >
          {{ supplementFieldError }}
        </div>

        <div class="interpret-actions">
          <el-button
            type="primary"
            size="large"
            :loading="loading"
            :disabled="loading"
            @click="runInterpret"
          >
            {{ loading ? '解读生成中…' : '生成解读' }}
          </el-button>
        </div>
      </el-card>

      <!-- 右栏：解读结果 -->
      <div class="right-panel">
        <div
          v-if="loading"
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
              <span class="result-loading__text">解读生成中…</span>
            </div>
            <el-skeleton
              :rows="6"
              animated
            />
          </el-card>
        </div>

        <ErrorPanel
          v-else-if="interpretFailed"
          :error="interpretError"
          retry-text="重新解读"
          @retry="handleRetry"
        />

        <template v-else-if="response">
          <el-card
            shadow="never"
            class="result-card"
          >
            <div class="result-head">
              <span class="result-head__clause-no">{{ response.clause.clauseNo }}</span>
              <span class="result-head__title">{{ response.clause.title || '（无标题）' }}</span>
              <div class="result-head__tags">
                <el-tag
                  size="small"
                  effect="plain"
                >
                  {{ response.clause.standardNo }}
                </el-tag>
                <el-tag
                  size="small"
                  effect="plain"
                >
                  {{ response.clause.versionLabel }}
                </el-tag>
                <el-tag
                  size="small"
                  :type="response.clause.effectStatus === 'EFFECTIVE' ? 'success' : 'warning'"
                >
                  {{ response.clause.effectStatus === 'EFFECTIVE' ? '现行' : response.clause.effectStatus }}
                </el-tag>
                <el-tag
                  v-if="showCustomUnverified"
                  size="small"
                  type="warning"
                >
                  未官方核验
                </el-tag>
                <span class="result-head__took">耗时 {{ response.tookMs }} ms</span>
              </div>
            </div>

            <!-- 告警横幅：通用版 / 未核验 / 已废止 / 降级 -->
            <div
              v-if="showGeneric || showDeprecated || warnings.length > 0"
              class="result-banners"
            >
              <el-alert
                v-if="showGeneric"
                class="result-banners__item"
                type="warning"
                :closable="false"
                show-icon
                :title="GENERIC_VERSION_BANNER"
              />
              <el-alert
                v-if="showDeprecated"
                class="result-banners__item"
                type="warning"
                :closable="false"
                show-icon
                title="该标准版本已非现行有效，解读仅供参考"
              />
              <el-alert
                v-for="(warning, index) in warnings"
                :key="`${warning.code}-${index}`"
                class="result-banners__item"
                :type="warningAlertType(warning.code)"
                :closable="false"
                show-icon
                :title="formatWarningCode(warning.code)"
                :description="warning.message"
              />
            </div>

            <!-- 未生成：降级原因 + 重试 -->
            <div
              v-if="notGenerated"
              class="not-generated"
            >
              <el-alert
                type="warning"
                :closable="false"
                show-icon
                title="解读未生成"
                :description="formatDegradeReason(response.ai.degradeReason)"
              />
              <el-button
                v-if="supportRetry"
                class="not-generated__retry"
                type="primary"
                plain
                @click="handleRetry"
              >
                重试
              </el-button>
            </div>

            <template v-else-if="response.interpretation">
              <!-- ① 条款原文与适用范围 -->
              <section class="result-section">
                <div class="result-section__title">
                  条款原文与适用范围
                </div>
                <div class="result-section__meta">
                  <span>版本：{{ response.clause.versionLabel }}</span>
                  <span>状态：{{ response.clause.effectStatus === 'EFFECTIVE' ? '现行' : response.clause.effectStatus }}</span>
                  <span v-if="response.clause.effectiveDate">生效日期：{{ response.clause.effectiveDate }}</span>
                  <span v-if="response.clause.publishedAt">发布：{{ formatDateTime(response.clause.publishedAt) }}</span>
                  <span>强制属性：{{ response.clause.mandatory === 'MANDATORY' ? '强制' : '未标注' }}</span>
                </div>
                <blockquote class="clause-quote">
                  {{ response.clause.quote }}
                </blockquote>
                <div class="scope-row">
                  <span class="scope-row__label">适用范围</span>
                  <span>{{ response.interpretation.applicableScope || '—' }}</span>
                </div>
              </section>

              <!-- ② 要求点 -->
              <section class="result-section">
                <div class="result-section__title">
                  要求点
                </div>
                <div
                  v-for="(point, index) in response.interpretation.requirementPoints"
                  :key="`${point.text}-${index}`"
                  class="requirement-point"
                >
                  <div class="requirement-point__head">
                    <el-tag
                      size="small"
                      :type="sourceLabelTagType(point.sourceLabel)"
                    >
                      {{ formatSourceLabel(point.sourceLabel) }}
                    </el-tag>
                    <span class="requirement-point__text">{{ point.text }}</span>
                  </div>
                  <blockquote
                    v-if="hasQuote(point)"
                    class="requirement-point__quote"
                  >
                    {{ point.quote }}
                  </blockquote>
                </div>
              </section>

              <!-- ③ 核查清单 -->
              <section class="result-section">
                <div class="result-section__title">
                  核查清单
                </div>
                <div
                  v-for="group in checklistGroups"
                  :key="group.type"
                  class="checklist-group"
                >
                  <el-tag
                    size="small"
                    effect="plain"
                  >
                    {{ group.label }}
                  </el-tag>
                  <div
                    v-for="(item, index) in group.items"
                    :key="`${group.type}-${index}`"
                    class="checklist-item"
                  >
                    <span class="checklist-item__field"><b>对象</b>{{ item.object || '—' }}</span>
                    <span class="checklist-item__field"><b>动作</b>{{ item.action || '—' }}</span>
                    <span class="checklist-item__field"><b>证据</b>{{ item.evidence || '—' }}</span>
                    <span class="checklist-item__field"><b>判定</b>{{ item.judgment || '—' }}</span>
                    <span class="checklist-item__field"><b>抽样</b>{{ item.sampling || '—' }}</span>
                  </div>
                </div>
                <div
                  v-if="checklistGroups.length === 0"
                  class="section-empty"
                >
                  本次解读未返回核查清单
                </div>
              </section>

              <!-- ④ 高频问题与误区 -->
              <section class="result-section">
                <div class="result-section__title">
                  高频问题与误区
                </div>
                <div
                  v-for="(issue, index) in response.interpretation.commonIssues"
                  :key="`${issue.text}-${index}`"
                  class="common-issue"
                >
                  <el-tag
                    size="small"
                    :type="issueSourceTagType(issue.source)"
                  >
                    {{ formatIssueSource(issue.source) }}
                  </el-tag>
                  <span class="common-issue__text">{{ issue.text }}</span>
                  <el-tag
                    v-if="issue.ruleCode"
                    size="small"
                    type="info"
                    effect="plain"
                  >
                    规则 {{ issue.ruleCode }}
                  </el-tag>
                </div>
                <div
                  v-if="response.interpretation.commonIssues.length === 0"
                  class="section-empty"
                >
                  本次解读未返回高频问题
                </div>
              </section>

              <!-- ⑤ 责任角色建议 -->
              <section class="result-section">
                <div class="result-section__title">
                  责任角色建议
                </div>
                <div
                  v-for="(item, index) in response.interpretation.responsibilities"
                  :key="`${item.role}-${index}`"
                  class="responsibility"
                >
                  <span class="responsibility__role">{{ item.role }}</span>
                  <span class="responsibility__reason">{{ item.reason }}</span>
                </div>
                <div
                  v-if="response.interpretation.responsibilities.length === 0"
                  class="section-empty"
                >
                  本次解读未返回责任角色建议
                </div>
              </section>

              <!-- ⑥ 关联评分规则 -->
              <section class="result-section">
                <div class="result-section__title">
                  关联评分规则
                </div>
                <template v-if="linkedRules.length > 0">
                  <div
                    v-for="rule in linkedRules"
                    :key="rule.ruleId || rule.ruleCode"
                    class="linked-rule"
                  >
                    <span class="linked-rule__code">{{ rule.ruleCode }}</span>
                    <span class="linked-rule__title">{{ rule.title }}</span>
                    <el-tag
                      size="small"
                      :type="ruleLevelTagType(rule.level)"
                      effect="plain"
                    >
                      {{ formatRuleLevel(rule.level) }}
                    </el-tag>
                    <span class="linked-rule__summary">— {{ rule.summary }}</span>
                  </div>
                </template>
                <div
                  v-else
                  class="section-empty"
                >
                  暂无关联评分规则，不自动给分
                </div>
              </section>

              <!-- ⑦ 不确定与待补充信息 -->
              <section class="result-section">
                <div class="result-section__title">
                  不确定与待补充信息
                </div>
                <ul class="uncertainty-list">
                  <li
                    v-for="(text, index) in response.interpretation.uncertainties"
                    :key="`${text}-${index}`"
                  >
                    {{ text }}
                  </li>
                </ul>
                <div
                  v-if="response.interpretation.uncertainties.length === 0"
                  class="section-empty"
                >
                  无
                </div>
              </section>
            </template>

            <div class="result-actions">
              <el-button
                type="primary"
                plain
                :disabled="!response.interpretation"
                @click="openNoteDialog"
              >
                保存为笔记
              </el-button>
              <el-button
                :disabled="loading"
                @click="handleRetry"
              >
                重新解读
              </el-button>
            </div>
          </el-card>
        </template>

        <EmptyState
          v-else
          class="result-empty"
          title="还没有解读结果"
          description="在左侧选择或粘贴条款 ID 后点击「生成解读」。"
        />

        <!-- 笔记列表 -->
        <el-card
          shadow="never"
          class="notes-card"
        >
          <div class="notes-card__head">
            <span class="notes-card__title">解读笔记</span>
            <span class="notes-card__hint">
              <template v-if="notesQueryEmpty">未选择条款时展示全部笔记（按当前项目过滤）。</template>
              <template v-else>按当前条款{{ projectId ? '与项目' : '' }}过滤。</template>
            </span>
          </div>
          <div
            v-if="notesLoading"
            class="notes-loading"
          >
            加载中…
          </div>
          <template v-else-if="notes.length > 0">
            <div
              v-for="note in notes"
              :key="note.noteId"
              class="note-item"
            >
              <div class="note-item__head">
                <span class="note-item__meta">笔记 #{{ note.noteId }} · 条款 {{ note.clauseId }}</span>
                <span class="note-item__time">{{ formatDateTime(note.createdAt) }}</span>
              </div>
              <div class="note-item__content">
                {{ note.content }}
              </div>
            </div>
            <el-pagination
              v-model:current-page="notesPage"
              class="notes-card__pagination"
              layout="prev, pager, next"
              :total="notesTotal"
              :page-size="NOTES_PAGE_SIZE"
              :hide-on-single-page="notesTotal <= NOTES_PAGE_SIZE"
            />
          </template>
          <div
            v-else
            class="notes-empty"
          >
            暂无笔记
          </div>
        </el-card>
      </div>
    </div>

    <!-- 保存为笔记对话框 -->
    <el-dialog
      v-model="noteDialogVisible"
      title="保存为笔记"
      width="560px"
      :close-on-click-modal="false"
    >
      <div class="note-dialog__meta">
        条款 {{ response?.clause?.clauseNo || clauseId }}
        <template v-if="projectId">
          · 项目 {{ projects.find((p) => p.id === projectId)?.name || projectId }}
        </template>
        <template v-if="response?.genericVersion">
          · 通用版解读
        </template>
      </div>
      <el-input
        v-model="noteContent"
        type="textarea"
        :rows="8"
        maxlength="5000"
        show-word-limit
        resize="none"
        placeholder="记录本次解读的结论、判断依据或待补充信息（≤5000 字）"
      />
      <div
        v-if="noteFieldError"
        class="field-error"
        role="alert"
      >
        {{ noteFieldError }}
      </div>
      <template #footer>
        <el-button @click="noteDialogVisible = false">
          取消
        </el-button>
        <el-button
          type="primary"
          :loading="noteSaving"
          :disabled="noteSaving"
          @click="saveNote"
        >
          保存
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.interpret-page__mode {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 6px;
}

.interpret-page__mode-hint {
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-secondary);
}

.interpret-page__body {
  display: grid;
  grid-template-columns: 380px minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}

@media (max-width: 960px) {
  .interpret-page__body {
    grid-template-columns: 1fr;
  }
}

.left-panel {
  position: sticky;
  top: 16px;
}

.panel-label {
  margin-bottom: 6px;
  font-size: 13px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.clause-id-row {
  margin-bottom: 8px;
}

.clause-id-input :deep(input) {
  font-family: 'JetBrains Mono', 'Consolas', 'Courier New', monospace;
}

.clause-search-row {
  display: flex;
  gap: 8px;
}

.search-error {
  margin-top: 6px;
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-secondary);
}

.candidate-list {
  margin-top: 10px;
  display: flex;
  flex-direction: column;
  gap: 6px;
}

.candidate-item {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 2px;
  width: 100%;
  padding: 8px 10px;
  text-align: left;
  background: var(--sa-bg-page);
  border: 1px solid var(--sa-border);
  border-radius: 4px;
  cursor: pointer;
}

.candidate-item:hover {
  border-color: var(--sa-color-primary);
}

.candidate-item.is-active {
  border-color: var(--sa-color-primary);
  background: var(--sa-bg-hover);
}

.candidate-item__clause-no {
  font-family: 'JetBrains Mono', 'Consolas', 'Courier New', monospace;
  font-size: 13px;
  font-weight: 700;
  color: var(--sa-text-primary);
}

.candidate-item__title {
  font-size: 13px;
  color: var(--sa-text-primary);
}

.candidate-item__standard {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.selected-hint {
  margin-top: 8px;
  font-size: 12px;
  color: var(--sa-color-primary);
}

.left-panel__divider {
  margin: 14px 0;
}

.project-select {
  width: 100%;
}

.panel-hint {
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

.interpret-actions {
  margin-top: 14px;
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
  animation: interpret-spin 0.9s linear infinite;
}

.result-loading__text {
  font-size: 14px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

@keyframes interpret-spin {
  to {
    transform: rotate(360deg);
  }
}

.result-card {
  margin-bottom: 16px;
}

.result-head {
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.result-head__clause-no {
  font-family: 'JetBrains Mono', 'Consolas', 'Courier New', monospace;
  font-size: 15px;
  font-weight: 700;
  color: var(--sa-text-primary);
}

.result-head__title {
  font-size: 15px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.result-head__tags {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
}

.result-head__took {
  margin-left: auto;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.result-banners {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-top: 12px;
}

.result-banners__item {
  margin: 0;
}

.not-generated {
  margin-top: 12px;
}

.not-generated__retry {
  margin-top: 10px;
}

.result-section {
  margin-top: 18px;
  padding-top: 14px;
  border-top: 1px dashed var(--sa-border);
}

.result-section__title {
  margin-bottom: 8px;
  font-size: 14px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.result-section__meta {
  display: flex;
  flex-wrap: wrap;
  gap: 4px 16px;
  margin-bottom: 8px;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.clause-quote {
  margin: 0;
  padding: 10px 12px;
  font-size: 13px;
  line-height: 22px;
  color: var(--sa-text-primary);
  white-space: pre-wrap;
  word-break: break-word;
  background: var(--sa-original-bg);
  border-left: 3px solid var(--sa-original-border);
  border-radius: 4px;
}

.scope-row {
  margin-top: 8px;
  font-size: 13px;
  line-height: 20px;
  color: var(--sa-text-primary);
}

.scope-row__label {
  margin-right: 8px;
  font-weight: 600;
}

.requirement-point {
  margin-bottom: 10px;
}

.requirement-point__head {
  display: flex;
  align-items: baseline;
  gap: 8px;
}

.requirement-point__text {
  font-size: 13px;
  line-height: 20px;
  color: var(--sa-text-primary);
}

.requirement-point__quote {
  margin: 6px 0 0 0;
  padding: 6px 10px;
  font-size: 12px;
  line-height: 20px;
  color: var(--sa-original-text);
  white-space: pre-wrap;
  word-break: break-word;
  background: var(--sa-original-bg);
  border-left: 2px solid var(--sa-original-border);
  border-radius: 4px;
}

.checklist-group {
  margin-bottom: 12px;
}

.checklist-item {
  display: flex;
  flex-direction: column;
  gap: 2px;
  margin-top: 6px;
  padding: 8px 10px;
  background: var(--sa-bg-page);
  border: 1px solid var(--sa-border);
  border-radius: 4px;
}

.checklist-item__field {
  font-size: 13px;
  line-height: 20px;
  color: var(--sa-text-primary);
}

.checklist-item__field b {
  margin-right: 8px;
  font-weight: 600;
  color: var(--sa-text-secondary);
}

.common-issue {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 8px;
  margin-bottom: 8px;
}

.common-issue__text {
  font-size: 13px;
  line-height: 20px;
  color: var(--sa-text-primary);
}

.responsibility {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 8px;
  margin-bottom: 8px;
}

.responsibility__role {
  font-size: 13px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.responsibility__reason {
  font-size: 13px;
  color: var(--sa-text-secondary);
}

.linked-rule {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 6px;
  margin-bottom: 6px;
  font-size: 12px;
  line-height: 20px;
  color: var(--sa-text-primary);
}

.linked-rule__code {
  font-family: 'JetBrains Mono', 'Consolas', 'Courier New', monospace;
  font-weight: 600;
  color: var(--sa-rule-text);
}

.linked-rule__summary {
  color: var(--sa-text-secondary);
}

.uncertainty-list {
  margin: 0;
  padding-left: 20px;
  font-size: 13px;
  line-height: 22px;
  color: var(--sa-text-primary);
}

.section-empty {
  font-size: 13px;
  color: var(--sa-text-secondary);
}

.result-actions {
  display: flex;
  gap: 8px;
  margin-top: 16px;
  padding-top: 12px;
  border-top: 1px dashed var(--sa-border);
}

.result-empty {
  margin-bottom: 16px;
}

.notes-card__head {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 8px;
}

.notes-card__title {
  font-size: 14px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.notes-card__hint {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.notes-loading,
.notes-empty {
  margin-top: 8px;
  font-size: 13px;
  color: var(--sa-text-secondary);
}

.note-item {
  margin-top: 10px;
  padding: 8px 10px;
  background: var(--sa-bg-page);
  border: 1px solid var(--sa-border);
  border-radius: 4px;
}

.note-item__head {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  justify-content: space-between;
  gap: 6px;
  margin-bottom: 4px;
}

.note-item__meta {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.note-item__time {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.note-item__content {
  font-size: 13px;
  line-height: 20px;
  color: var(--sa-text-primary);
  white-space: pre-wrap;
  word-break: break-word;
}

.notes-card__pagination {
  margin-top: 10px;
  justify-content: flex-end;
}

.note-dialog__meta {
  margin-bottom: 10px;
  font-size: 13px;
  color: var(--sa-text-secondary);
}
</style>
