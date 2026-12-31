<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ElMessage, ElMessageBox } from 'element-plus';
import EmptyState from '@/components/EmptyState.vue';
import ErrorPanel from '@/components/ErrorPanel.vue';
import PageHeader from '@/components/PageHeader.vue';
import { listRules } from '@/api/rules';
import {
  addIssueEvidence,
  confirmIssue,
  copyIssue,
  extractIssue,
  getIssue,
  getIssueTimeline,
  newIdempotencyKey,
  patchIssue,
  rejectIssue,
  scoreManualIssue,
  submitReviewIssue,
  supplementIssue,
  voidIssue,
} from '@/api/issues';
import { toApiError } from '@/api/http';
import { createRemediation, listRemediations } from '@/api/remediations';
import type { IssueDto, IssueFollowup, IssueTimelineItem } from '@/types/issue';
import { formatDateTime } from '@/utils/format';
import {
  buildEvidenceItems,
  buildSupplementAnswers,
  canConfirmOrReject,
  canCopy,
  canGenerateRemediation,
  canSubmitReview,
  canVoid,
  formatEvidenceStatus,
  formatIssueState,
  formatPointsDisplay,
  formatPointsState,
  formatSeverity,
  formatSlotSource,
  isEditableState,
  issueStateTagType,
  evidenceStatusTagType,
  pointsStateTagType,
  slotSourceTagType,
  splitNormalizedSegments,
  type FollowupFormValue,
} from '@/utils/issue';
import { formatEffectStatus, effectStatusTagType } from '@/utils/retrieval';

const route = useRoute();
const router = useRouter();

const issueId = computed(() => String(route.params.id ?? ''));

const issue = ref<IssueDto | null>(null);
const loading = ref(false);
const loadError = ref<unknown>(null);
const timeline = ref<IssueTimelineItem[]>([]);
const timelineLoading = ref(false);

/** 409 冲突时的后端提示与当前版本（提供「按当前版本刷新」按钮） */
const conflictDetail = ref('');
const conflictCurrentVersion = ref<number | null>(null);

async function loadIssue(): Promise<void> {
  if (!issueId.value) {
    return;
  }
  loading.value = true;
  loadError.value = null;
  try {
    issue.value = await getIssue(issueId.value);
    conflictDetail.value = '';
    conflictCurrentVersion.value = null;
  } catch (err) {
    loadError.value = err;
  } finally {
    loading.value = false;
  }
}

async function loadTimeline(): Promise<void> {
  if (!issueId.value) {
    return;
  }
  timelineLoading.value = true;
  try {
    timeline.value = (await getIssueTimeline(issueId.value)).slice(0, 50);
  } catch {
    timeline.value = [];
  } finally {
    timelineLoading.value = false;
  }
}

/** 统一 409 处理：展示后端 detail + 记录 currentVersion 供刷新 */
function handleConflict(err: unknown, fallback: string): void {
  const apiError = toApiError(err);
  if (apiError.status === 409) {
    conflictDetail.value = apiError.detail || fallback;
    conflictCurrentVersion.value = apiError.currentVersion ?? null;
    ElMessage.error(conflictDetail.value);
    return;
  }
  ElMessage.error(apiError.detail || fallback);
}

function refreshToCurrentVersion(): void {
  void loadIssue();
  void loadTimeline();
}

// ---------- AI 抽取 ----------
const extracting = ref(false);

async function runExtract(): Promise<void> {
  if (!issue.value || extracting.value) {
    return;
  }
  extracting.value = true;
  try {
    issue.value = await extractIssue(issue.value.issueId);
    ElMessage.success('抽取完成，缺失项已生成追问');
  } catch (err) {
    handleConflict(err, '抽取失败，请稍后重试');
  } finally {
    extracting.value = false;
  }
}

// ---------- 追问表单 ----------
const followupForm = reactive<Record<string, FollowupFormValue>>({});
const supplementing = ref(false);

function resetFollowupForm(): void {
  for (const key of Object.keys(followupForm)) {
    delete followupForm[key];
  }
  for (const item of issue.value?.followups ?? []) {
    followupForm[item.field] = { value: '', unit: '' };
  }
}

const followupAnsweredCount = computed(
  () => Object.values(followupForm).filter((item) => item.value.trim().length > 0).length,
);

function selectOptions(item: IssueFollowup): string[] {
  return (item.options ?? '')
    .split(',')
    .map((option) => option.trim())
    .filter((option) => option.length > 0);
}

async function submitFollowups(saveAsDraft: boolean): Promise<void> {
  const target = issue.value;
  if (!target || supplementing.value) {
    return;
  }
  const answers = buildSupplementAnswers(followupForm);
  if (answers.length === 0) {
    ElMessage.warning('请至少填写一项追问');
    return;
  }
  supplementing.value = true;
  try {
    issue.value = await supplementIssue(target.issueId, { answers, saveAsDraft });
    resetFollowupForm();
    ElMessage.success(saveAsDraft ? '已存为待补充草稿，可在工作台找回' : '追问已提交，扣分已重算');
    void loadTimeline();
  } catch (err) {
    handleConflict(err, saveAsDraft ? '保存失败，请稍后重试' : '提交失败，请稍后重试');
  } finally {
    supplementing.value = false;
  }
}

// ---------- 规范文本 ----------
const normalizedEditing = ref(false);
const normalizedDraft = ref('');
const savingNormalized = ref(false);

function startNormalizedEdit(): void {
  normalizedDraft.value = issue.value?.normalizedText ?? '';
  normalizedEditing.value = true;
}

async function saveNormalized(): Promise<void> {
  const target = issue.value;
  if (!target || savingNormalized.value) {
    return;
  }
  savingNormalized.value = true;
  try {
    issue.value = await patchIssue(target.issueId, { normalizedText: normalizedDraft.value }, target.version);
    normalizedEditing.value = false;
    ElMessage.success('规范文本已保存');
    void loadTimeline();
  } catch (err) {
    handleConflict(err, '保存失败，请稍后重试');
  } finally {
    savingNormalized.value = false;
  }
}

// ---------- 人工修正要素（slots 内任一字段值，source=USER_INPUT） ----------
const slotsEditing = ref(false);
const slotDraft = reactive<Record<string, string>>({});
const savingSlots = ref(false);

function startSlotsEdit(): void {
  for (const key of Object.keys(slotDraft)) {
    delete slotDraft[key];
  }
  for (const slot of issue.value?.slots ?? []) {
    slotDraft[slot.key] = slot.value ?? '';
  }
  slotsEditing.value = true;
}

async function saveSlots(): Promise<void> {
  const target = issue.value;
  if (!target || savingSlots.value) {
    return;
  }
  const slots: Record<string, { value: string | null }> = {};
  for (const [key, value] of Object.entries(slotDraft)) {
    const trimmed = value.trim();
    slots[key] = { value: trimmed.length > 0 ? trimmed : null };
  }
  savingSlots.value = true;
  try {
    issue.value = await patchIssue(target.issueId, { slots }, target.version);
    slotsEditing.value = false;
    ElMessage.success('要素已人工修正（来源标记为「用户填写」）');
    void loadTimeline();
  } catch (err) {
    handleConflict(err, '保存失败，请稍后重试');
  } finally {
    savingSlots.value = false;
  }
}

// ---------- 依据与扣分区 ----------
const clauseIdInput = ref('');
const attachingClause = ref(false);
const ruleOptions = ref<{ ruleId: string; ruleCode: string; title: string; level: string }[]>([]);
const ruleOptionsLoading = ref(false);
const selectedRuleId = ref('');
const quantityDraft = ref<number | null>(null);
const unitDraft = ref('');
const savingBasis = ref(false);
const manualSelectedPoints = ref<number | null>(null);
const manualReason = ref('');
const scoring = ref(false);
const manualPoints = ref<number | null>(null);
const manualPointsReason = ref('');

const ruleRange = computed(() => {
  const rule = issue.value?.rule;
  if (!rule || rule.scoreMode !== 'RANGE' || rule.lower === null || rule.upper === null) {
    return null;
  }
  return { min: rule.lower, max: rule.upper };
});

async function loadRuleOptions(clauseId: string): Promise<void> {
  ruleOptions.value = [];
  selectedRuleId.value = '';
  if (!clauseId) {
    return;
  }
  ruleOptionsLoading.value = true;
  try {
    const page = await listRules({ page: 1, pageSize: 50, clauseId });
    ruleOptions.value = (page.items ?? []).map((rule) => ({
      ruleId: rule.ruleId,
      ruleCode: rule.ruleCode,
      title: rule.title,
      level: rule.level,
    }));
  } catch {
    ruleOptions.value = [];
  } finally {
    ruleOptionsLoading.value = false;
  }
}

async function attachClause(): Promise<void> {
  const target = issue.value;
  const clauseId = clauseIdInput.value.trim();
  if (!target || attachingClause.value) {
    return;
  }
  if (!/^\d+$/.test(clauseId)) {
    ElMessage.warning('请输入数字形式的条款 ID（clauseId）');
    return;
  }
  attachingClause.value = true;
  savingBasis.value = true;
  try {
    issue.value = await patchIssue(target.issueId, { clauseId }, target.version);
    clauseIdInput.value = '';
    ElMessage.success('条款已挂用');
    await loadRuleOptions(issue.value.clause?.clauseId ?? '');
    void loadTimeline();
  } catch (err) {
    handleConflict(err, '条款挂用失败（需为库内已发布现行条款）');
  } finally {
    attachingClause.value = false;
    savingBasis.value = false;
  }
}

async function attachRule(): Promise<void> {
  const target = issue.value;
  if (!target || savingBasis.value) {
    return;
  }
  savingBasis.value = true;
  try {
    issue.value = await patchIssue(
      target.issueId,
      {
        ruleId: selectedRuleId.value || null,
        quantity: quantityDraft.value,
        unit: unitDraft.value.trim() || null,
      },
      target.version,
    );
    ElMessage.success('规则与数量已更新，扣分已重算');
    void loadTimeline();
  } catch (err) {
    handleConflict(err, '规则挂用失败，请稍后重试');
  } finally {
    savingBasis.value = false;
  }
}

async function submitManualRange(): Promise<void> {
  const target = issue.value;
  const range = ruleRange.value;
  if (!target || scoring.value || !range) {
    return;
  }
  const selected = manualSelectedPoints.value;
  if (selected === null || selected < range.min || selected > range.max) {
    ElMessage.warning(`请在 ${range.min}–${range.max} 分区间内选择`);
    return;
  }
  if (!manualReason.value.trim()) {
    ElMessage.warning('人工核定必须填写理由');
    return;
  }
  scoring.value = true;
  try {
    issue.value = await scoreManualIssue(target.issueId, {
      selectedPoints: selected,
      reason: manualReason.value.trim(),
    });
    manualReason.value = '';
    manualSelectedPoints.value = null;
    ElMessage.success('已在区间内人工核定扣分');
    void loadTimeline();
  } catch (err) {
    handleConflict(err, '人工核定失败，请稍后重试');
  } finally {
    scoring.value = false;
  }
}

async function submitManualOverride(): Promise<void> {
  const target = issue.value;
  if (!target || scoring.value) {
    return;
  }
  const points = manualPoints.value;
  if (points === null || !Number.isFinite(points) || points < 0) {
    ElMessage.warning('请输入不小于 0 的分值');
    return;
  }
  if (!manualPointsReason.value.trim()) {
    ElMessage.warning('人工调分必须填写理由');
    return;
  }
  scoring.value = true;
  try {
    issue.value = await scoreManualIssue(target.issueId, {
      points,
      reason: manualPointsReason.value.trim(),
    });
    manualPoints.value = null;
    manualPointsReason.value = '';
    ElMessage.success('人工调分已生效');
    void loadTimeline();
  } catch (err) {
    handleConflict(err, '人工调分失败，请稍后重试');
  } finally {
    scoring.value = false;
  }
}

// ---------- 复核操作 ----------
const submittingReview = ref(false);
const confirming = ref(false);
const copying = ref(false);
const evidenceVisible = ref(false);
const evidenceDraft = ref('');
const addingEvidence = ref(false);

async function submitReview(): Promise<void> {
  const target = issue.value;
  if (!target || submittingReview.value) {
    return;
  }
  submittingReview.value = true;
  try {
    issue.value = await submitReviewIssue(target.issueId);
    ElMessage.success('已提交复核');
    void loadTimeline();
  } catch (err) {
    handleConflict(err, '提交复核失败');
  } finally {
    submittingReview.value = false;
  }
}

async function confirm(): Promise<void> {
  const target = issue.value;
  if (!target || confirming.value) {
    return;
  }
  confirming.value = true;
  try {
    // 确认为幂等操作：前端生成 UUID 作为 Idempotency-Key
    const result = await confirmIssue(target.issueId, newIdempotencyKey());
    issue.value = result;
    if (result.replayed) {
      ElMessage.info('该问题已确认过（幂等重放），未重复入台账');
    } else {
      ElMessage.success('已确认入台账');
    }
    void loadTimeline();
  } catch (err) {
    handleConflict(err, '确认失败');
  } finally {
    confirming.value = false;
  }
}

async function reject(): Promise<void> {
  const target = issue.value;
  if (!target) {
    return;
  }
  let reason: string;
  try {
    const result = await ElMessageBox.prompt('驳回后该问题单不进台账，需说明理由', '驳回', {
      confirmButtonText: '确认驳回',
      cancelButtonText: '取消',
      inputPlaceholder: '驳回理由（必填，≤500 字）',
      inputValidator: (value: string) => {
        if (!value || !value.trim()) {
          return '驳回理由必填';
        }
        if (value.trim().length > 500) {
          return '理由不超过 500 字';
        }
        return true;
      },
    });
    reason = (result.value ?? '').trim();
  } catch {
    return;
  }
  try {
    issue.value = await rejectIssue(target.issueId, reason);
    ElMessage.success('已驳回');
    void loadTimeline();
  } catch (err) {
    handleConflict(err, '驳回失败');
  }
}

async function void_(): Promise<void> {
  const target = issue.value;
  if (!target) {
    return;
  }
  let reason: string;
  try {
    const result = await ElMessageBox.prompt('作废为终态且同步更新台账行（不计分），需说明理由', '作废', {
      confirmButtonText: '确认作废',
      cancelButtonText: '取消',
      type: 'warning',
      inputPlaceholder: '作废理由（必填，≤500 字）',
      inputValidator: (value: string) => {
        if (!value || !value.trim()) {
          return '作废理由必填';
        }
        if (value.trim().length > 500) {
          return '理由不超过 500 字';
        }
        return true;
      },
    });
    reason = (result.value ?? '').trim();
  } catch {
    return;
  }
  try {
    issue.value = await voidIssue(target.issueId, reason, newIdempotencyKey());
    ElMessage.success('已作废（台账行已同步标记不计分）');
    void loadTimeline();
  } catch (err) {
    handleConflict(err, '作废失败');
  }
}

async function copyAsDraft(): Promise<void> {
  const target = issue.value;
  if (!target || copying.value) {
    return;
  }
  copying.value = true;
  try {
    const created = await copyIssue(target.issueId, newIdempotencyKey());
    ElMessage.success('已复制为新草稿（变化字段已清空，扣分待重算）');
    await router.push(`/issues/${encodeURIComponent(created.issueId)}`);
  } catch (err) {
    handleConflict(err, '复制失败');
  } finally {
    copying.value = false;
  }
}

async function openEvidenceDialog(): Promise<void> {
  evidenceDraft.value = '';
  evidenceVisible.value = true;
}

async function submitEvidence(): Promise<void> {
  const target = issue.value;
  if (!target || addingEvidence.value) {
    return;
  }
  const items = buildEvidenceItems(evidenceDraft.value);
  if (items.length === 0) {
    ElMessage.warning('请至少填写一条证据（每行一条）');
    return;
  }
  if (items.length > 10) {
    ElMessage.warning('一次最多补 10 条证据');
    return;
  }
  addingEvidence.value = true;
  try {
    issue.value = await addIssueEvidence(target.issueId, items);
    evidenceVisible.value = false;
    ElMessage.success('证据已补充');
    void loadTimeline();
  } catch (err) {
    handleConflict(err, '证据补充失败');
  } finally {
    addingEvidence.value = false;
  }
}

// ---------- 生成整改方案（F4-1） ----------
const generatingRemediation = ref(false);

async function generateRemediation(): Promise<void> {
  const target = issue.value;
  if (!target || generatingRemediation.value) {
    return;
  }
  generatingRemediation.value = true;
  try {
    const created = await createRemediation({ issueId: target.issueId });
    ElMessage.success('整改方案已生成');
    await router.push(`/remediations/${encodeURIComponent(created.remediationId)}`);
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.status === 409) {
      // 已存在方案（SAE-REM-2002）：提示后直接定位并打开已有方案
      ElMessage.info(apiError.detail || '该问题已存在整改方案');
      try {
        const page = await listRemediations({ mine: true, page: 1, pageSize: 50 });
        const existing = (page.items ?? []).find((item) => item.issueId === target.issueId);
        if (existing) {
          await router.push(`/remediations/${encodeURIComponent(existing.remediationId)}`);
        }
      } catch {
        // 定位失败则停留在详情页
      }
      return;
    }
    handleConflict(err, '生成失败，请稍后重试');
  } finally {
    generatingRemediation.value = false;
  }
}

// ---------- 初始化 ----------
onMounted(async () => {
  await loadIssue();
  resetFollowupForm();
  if (issue.value?.clause?.clauseId) {
    await loadRuleOptions(issue.value.clause.clauseId);
    selectedRuleId.value = issue.value.rule?.ruleId ?? '';
  }
  quantityDraft.value = issue.value?.quantity ?? null;
  unitDraft.value = issue.value?.unit ?? '';
  void loadTimeline();
});
</script>

<template>
  <div class="issue-detail">
    <div class="detail-topbar">
      <el-button
        link
        @click="router.back()"
      >
        ← 返回
      </el-button>
      <span class="detail-topbar__id">#{{ issueId }}</span>
    </div>

    <ErrorPanel
      v-if="loadError && !loading"
      :error="loadError"
      retry-text="重新加载"
      @retry="loadIssue"
    />

    <template v-else-if="issue">
      <PageHeader :title="`问题单 #${issue.issueId}`">
        <template #extra>
          <div class="state-row">
            <el-tag :type="issueStateTagType(issue.state)">
              {{ formatIssueState(issue.state) }}
            </el-tag>
            <el-tag
              size="small"
              :type="evidenceStatusTagType(issue.evidenceStatus)"
              effect="plain"
            >
              {{ formatEvidenceStatus(issue.evidenceStatus) }}
            </el-tag>
            <el-tag
              size="small"
              effect="plain"
            >
              v{{ issue.version }}
            </el-tag>
            <span class="state-row__time">更新于 {{ formatDateTime(issue.updatedAt) }}</span>
          </div>
        </template>
        <template #actions>
          <el-button
            v-if="canGenerateRemediation(issue.state)"
            type="primary"
            plain
            :loading="generatingRemediation"
            @click="generateRemediation"
          >
            生成整改方案
          </el-button>
        </template>
      </PageHeader>

      <el-alert
        v-if="conflictDetail"
        class="conflict-alert"
        type="error"
        :closable="false"
      >
        <template #title>
          {{ conflictDetail }}
        </template>
        <div class="conflict-alert__actions">
          <span v-if="conflictCurrentVersion !== null">当前版本：v{{ conflictCurrentVersion }}</span>
          <el-button
            size="small"
            type="primary"
            plain
            @click="refreshToCurrentVersion"
          >
            按当前版本刷新
          </el-button>
        </div>
      </el-alert>

      <!-- 原始输入 -->
      <el-card
        shadow="never"
        class="section-card"
      >
        <template #header>
          <span class="section-card__title">原始输入</span>
        </template>
        <p class="input-text">
          {{ issue.inputText }}
        </p>
        <div class="input-actions">
          <el-button
            v-if="isEditableState(issue.state)"
            size="small"
            type="primary"
            plain
            :loading="extracting"
            @click="runExtract"
          >
            {{ extracting ? '抽取中…' : 'AI 抽取要素' }}
          </el-button>
        </div>
      </el-card>

      <!-- 要素卡 -->
      <el-card
        shadow="never"
        class="section-card"
      >
        <template #header>
          <div class="section-card__head">
            <span class="section-card__title">六要素</span>
            <el-button
              v-if="isEditableState(issue.state)"
              size="small"
              link
              type="primary"
              @click="startSlotsEdit"
            >
              人工修正
            </el-button>
          </div>
        </template>
        <div class="slot-grid">
          <div
            v-for="slot in issue.slots"
            :key="slot.key"
            class="slot-card"
            :class="{ 'slot-card--missing': !slot.value }"
          >
            <div class="slot-card__label">
              {{ slot.label }}
            </div>
            <div class="slot-card__value">
              <template v-if="slot.value">
                {{ slot.value }}
                <span
                  v-if="slot.unit"
                  class="slot-card__unit"
                >（{{ slot.unit }}）</span>
              </template>
              <span
                v-else
                class="slot-card__placeholder"
              >【待补充】</span>
            </div>
            <div class="slot-card__source">
              <el-tag
                size="small"
                effect="plain"
                :type="slotSourceTagType(slot.source)"
              >
                {{ formatSlotSource(slot.source) }}
              </el-tag>
            </div>
          </div>
        </div>

        <el-dialog
          v-model="slotsEditing"
          title="人工修正要素（留空即清空该槽）"
          width="560px"
        >
          <el-form label-width="110px">
            <el-form-item
              v-for="slot in issue.slots"
              :key="slot.key"
              :label="slot.label"
            >
              <el-input
                v-model="slotDraft[slot.key]"
                :placeholder="`填写${slot.label}`"
              />
            </el-form-item>
          </el-form>
          <template #footer>
            <el-button @click="slotsEditing = false">
              取消
            </el-button>
            <el-button
              type="primary"
              :loading="savingSlots"
              @click="saveSlots"
            >
              保存
            </el-button>
          </template>
        </el-dialog>
      </el-card>

      <!-- 追问表单 -->
      <el-card
        v-if="issue.followups.length > 0"
        shadow="never"
        class="section-card"
      >
        <template #header>
          <span class="section-card__title">追问（可只填部分提交）</span>
        </template>
        <el-form label-width="140px">
          <el-form-item
            v-for="item in issue.followups"
            :key="item.field"
            :label="item.label"
          >
            <div class="followup-field">
              <el-date-picker
                v-if="item.inputType === 'DATE'"
                v-model="followupForm[item.field].value"
                type="date"
                value-format="YYYY-MM-DD"
                :placeholder="`选择${item.label}`"
              />
              <div
                v-else-if="item.inputType === 'NUMBER'"
                class="followup-field__number"
              >
                <el-input
                  v-model="followupForm[item.field].value"
                  class="followup-field__number-input"
                  type="number"
                  :min="0"
                  placeholder="填写数量"
                />
                <el-input
                  v-model="followupForm[item.field].unit"
                  class="followup-field__unit"
                  placeholder="单位（如 具）"
                />
              </div>
              <el-select
                v-else-if="item.inputType === 'SELECT'"
                v-model="followupForm[item.field].value"
                clearable
                :placeholder="`选择${item.label}`"
              >
                <el-option
                  v-for="option in selectOptions(item)"
                  :key="option"
                  :label="option"
                  :value="option"
                />
              </el-select>
              <el-input
                v-else
                v-model="followupForm[item.field].value"
                :placeholder="`填写${item.label}`"
              />
              <div class="followup-field__why">
                <el-tag
                  v-if="item.required"
                  size="small"
                  type="danger"
                  effect="plain"
                >
                  必填
                </el-tag>
                {{ item.why }}
              </div>
            </div>
          </el-form-item>
        </el-form>
        <div class="followup-actions">
          <span class="followup-actions__count">已填 {{ followupAnsweredCount }}/{{ issue.followups.length }} 项</span>
          <el-button
            :loading="supplementing"
            type="primary"
            @click="submitFollowups(false)"
          >
            提交追问（自动重算）
          </el-button>
          <el-button
            :loading="supplementing"
            @click="submitFollowups(true)"
          >
            存为待补充草稿
          </el-button>
        </div>
      </el-card>

      <!-- 规范文本 -->
      <el-card
        shadow="never"
        class="section-card"
      >
        <template #header>
          <div class="section-card__head">
            <span class="section-card__title">规范文本</span>
            <el-button
              v-if="isEditableState(issue.state) && !normalizedEditing"
              size="small"
              link
              type="primary"
              @click="startNormalizedEdit"
            >
              编辑
            </el-button>
          </div>
        </template>
        <template v-if="!normalizedEditing">
          <p class="normalized-text">
            <template
              v-for="(segment, index) in splitNormalizedSegments(issue.normalizedText)"
              :key="index"
            >
              <mark
                v-if="segment.placeholder"
                class="normalized-text__placeholder"
              >{{ segment.text }}</mark>
              <template v-else>
                {{ segment.text }}
              </template>
            </template>
            <span
              v-if="!issue.normalizedText"
              class="slot-card__placeholder"
            >尚未生成</span>
          </p>
        </template>
        <template v-else>
          <el-input
            v-model="normalizedDraft"
            type="textarea"
            :rows="4"
          />
          <div class="normalized-actions">
            <el-button
              :loading="savingNormalized"
              type="primary"
              @click="saveNormalized"
            >
              保存
            </el-button>
            <el-button @click="normalizedEditing = false">
              取消
            </el-button>
          </div>
        </template>
      </el-card>

      <!-- 依据与扣分 -->
      <el-card
        shadow="never"
        class="section-card"
      >
        <template #header>
          <span class="section-card__title">依据与扣分</span>
        </template>

        <div class="basis-grid">
          <div class="basis-block">
            <div class="basis-block__title">
              依据条款
            </div>
            <template v-if="issue.clause">
              <div class="basis-block__main">
                <span class="basis-block__clause-no">{{ issue.clause.clauseNo }}</span>
                <span>{{ issue.clause.title }}</span>
              </div>
              <div class="basis-block__meta">
                {{ issue.clause.standardNo }} {{ issue.clause.versionLabel }}
                <el-tag
                  size="small"
                  :type="effectStatusTagType(issue.clause.effectStatus)"
                >
                  {{ formatEffectStatus(issue.clause.effectStatus) }}
                </el-tag>
              </div>
            </template>
            <p
              v-else
              class="basis-block__empty"
            >
              未挂用条款
            </p>
            <div
              v-if="isEditableState(issue.state)"
              class="basis-block__actions"
            >
              <el-input
                v-model="clauseIdInput"
                placeholder="粘贴 clauseId（或从标准匹配带入）"
                style="width: 260px"
              />
              <el-button
                :loading="attachingClause"
                size="default"
                @click="attachClause"
              >
                挂用条款
              </el-button>
            </div>
          </div>

          <div class="basis-block">
            <div class="basis-block__title">
              评分规则
            </div>
            <template v-if="issue.rule">
              <div class="basis-block__main">
                <span class="basis-block__clause-no">{{ issue.rule.ruleCode }}</span>
                <span>{{ issue.rule.title }}</span>
              </div>
              <div class="basis-block__meta">
                v{{ issue.rule.ruleVersion }} · {{ formatSeverity(issue.rule.severity) }}
              </div>
            </template>
            <p
              v-else
              class="basis-block__empty"
            >
              未挂用规则，扣分待人工核定；如需自动计分，请
              <el-link
                type="primary"
                :underline="false"
                href="/rules"
              >
                申请新增规则
              </el-link>
            </p>
            <div
              v-if="isEditableState(issue.state)"
              class="basis-block__actions"
            >
              <el-select
                v-model="selectedRuleId"
                clearable
                filterable
                :loading="ruleOptionsLoading"
                placeholder="选择已发布规则"
                style="width: 240px"
              >
                <el-option
                  v-for="option in ruleOptions"
                  :key="option.ruleId"
                  :label="`${option.ruleCode}（${option.title}）`"
                  :value="option.ruleId"
                />
              </el-select>
              <el-input-number
                v-model="quantityDraft"
                :min="0"
                placeholder="数量"
              />
              <el-input
                v-model="unitDraft"
                placeholder="计分单位"
                style="width: 120px"
              />
              <el-button
                :loading="savingBasis"
                @click="attachRule"
              >
                更新并重算
              </el-button>
            </div>
          </div>

          <div class="basis-block">
            <div class="basis-block__title">
              扣分结果
            </div>
            <div class="points-row">
              <span class="points-row__value">{{ formatPointsDisplay(issue.points, issue.rule) }}</span>
              <el-tag
                size="small"
                :type="pointsStateTagType(issue.pointsState)"
              >
                {{ formatPointsState(issue.pointsState) }}
              </el-tag>
            </div>
            <p
              v-if="issue.calculation"
              class="points-row__calc"
            >
              计算式：{{ issue.calculation }}
            </p>
            <ul
              v-if="issue.missing.length > 0"
              class="points-row__missing"
            >
              <li
                v-for="item in issue.missing"
                :key="item"
              >
                {{ item }}
              </li>
            </ul>
            <div
              v-if="ruleRange"
              class="manual-range"
            >
              <div class="manual-range__hint">
                区间规则：必须在 {{ ruleRange.min }}–{{ ruleRange.max }} 分内人工选择，系统不出具体分值
              </div>
              <el-select
                v-model="manualSelectedPoints"
                placeholder="选择分值"
                style="width: 160px"
              >
                <el-option
                  v-for="value in ruleRange.max - ruleRange.min + 1"
                  :key="value"
                  :label="`${ruleRange.min + value - 1} 分`"
                  :value="ruleRange.min + value - 1"
                />
              </el-select>
              <el-input
                v-model="manualReason"
                placeholder="核定理由（必填）"
                style="width: 220px"
              />
              <el-button
                type="primary"
                plain
                :loading="scoring"
                @click="submitManualRange"
              >
                区间核定
              </el-button>
            </div>
            <div
              v-else-if="isEditableState(issue.state)"
              class="manual-range"
            >
              <el-input-number
                v-model="manualPoints"
                :min="0"
                placeholder="人工分值"
              />
              <el-input
                v-model="manualPointsReason"
                placeholder="调分理由（必填）"
                style="width: 220px"
              />
              <el-button
                plain
                :loading="scoring"
                @click="submitManualOverride"
              >
                人工调分
              </el-button>
            </div>
          </div>
        </div>
      </el-card>

      <!-- 复核操作区 -->
      <el-card
        shadow="never"
        class="section-card"
      >
        <template #header>
          <span class="section-card__title">复核操作</span>
        </template>
        <div class="review-actions">
          <el-button
            v-if="canSubmitReview(issue.state)"
            type="primary"
            :loading="submittingReview"
            @click="submitReview"
          >
            提交复核
          </el-button>
          <template v-if="canConfirmOrReject(issue.state)">
            <el-button
              type="success"
              :loading="confirming"
              @click="confirm"
            >
              确认入台账
            </el-button>
            <el-button
              type="danger"
              plain
              @click="reject"
            >
              驳回
            </el-button>
          </template>
          <el-button
            v-if="canVoid(issue.state)"
            type="danger"
            plain
            @click="void_"
          >
            作废
          </el-button>
          <el-button
            v-if="canCopy(issue.state)"
            :loading="copying"
            @click="copyAsDraft"
          >
            复制为新草稿
          </el-button>
          <el-button
            v-if="issue.state === 'CONFIRMED'"
            @click="openEvidenceDialog"
          >
            后补证据
          </el-button>
        </div>
        <div
          v-if="issue.rejectReason"
          class="reason-line"
        >
          驳回理由：{{ issue.rejectReason }}
        </div>
        <div
          v-if="issue.voidReason"
          class="reason-line"
        >
          作废理由：{{ issue.voidReason }}
        </div>
      </el-card>

      <!-- 证据状态与待补清单 -->
      <el-card
        shadow="never"
        class="section-card"
      >
        <template #header>
          <span class="section-card__title">证据与待补清单</span>
        </template>
        <div class="evidence-row">
          <el-tag
            size="small"
            :type="evidenceStatusTagType(issue.evidenceStatus)"
          >
            {{ formatEvidenceStatus(issue.evidenceStatus) }}
          </el-tag>
          <span
            v-if="issue.confirmedAt"
            class="evidence-row__time"
          >确认时间：{{ formatDateTime(issue.confirmedAt) }}</span>
        </div>
        <el-empty
          v-if="issue.evidence.length === 0"
          description="暂无证据"
          :image-size="60"
        />
        <ul
          v-else
          class="evidence-list"
        >
          <li
            v-for="item in issue.evidence"
            :key="item.no"
          >
            <span class="evidence-list__no">证据{{ item.no }}</span>
            {{ item.description }}
            <span class="evidence-list__time">{{ formatDateTime(item.addedAt) }}</span>
          </li>
        </ul>
        <div
          v-if="issue.pendingEvidence.length > 0"
          class="pending-evidence"
        >
          <div class="pending-evidence__title">
            待补清单
          </div>
          <el-tag
            v-for="item in issue.pendingEvidence"
            :key="item"
            size="small"
            type="warning"
            effect="plain"
            class="pending-evidence__item"
          >
            {{ item }}
          </el-tag>
        </div>
      </el-card>

      <!-- 时间轴 -->
      <el-card
        shadow="never"
        class="section-card"
      >
        <template #header>
          <span class="section-card__title">时间轴（最近 50 条）</span>
        </template>
        <el-skeleton
          v-if="timelineLoading"
          :rows="3"
          animated
        />
        <EmptyState
          v-else-if="timeline.length === 0"
          title="暂无操作记录"
          description="创建、抽取、补齐、复核等操作都会留痕在这里。"
        />
        <el-timeline v-else>
          <el-timeline-item
            v-for="(item, index) in timeline"
            :key="`${item.at}-${index}`"
            :timestamp="formatDateTime(item.at)"
            placement="top"
          >
            <div class="timeline-item">
              <span class="timeline-item__type">{{ item.type }}</span>
              <span class="timeline-item__actor">{{ item.actor }}</span>
              <div class="timeline-item__summary">
                {{ item.summary }}
              </div>
              <div
                v-if="item.before || item.after"
                class="timeline-item__diff"
              >
                <span>前：{{ item.before || '—' }}</span>
                <span>后：{{ item.after || '—' }}</span>
              </div>
            </div>
          </el-timeline-item>
        </el-timeline>
      </el-card>
    </template>

    <el-skeleton
      v-else-if="loading"
      :rows="6"
      animated
    />

    <el-dialog
      v-model="evidenceVisible"
      title="后补证据（每行一条，最多 10 条）"
      width="520px"
    >
      <el-input
        v-model="evidenceDraft"
        type="textarea"
        :rows="6"
        placeholder="例如：&#10;现场照片 2 张&#10;灭火器检查记录编号 XH-2026-088"
      />
      <template #footer>
        <el-button @click="evidenceVisible = false">
          取消
        </el-button>
        <el-button
          type="primary"
          :loading="addingEvidence"
          @click="submitEvidence"
        >
          提交
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.detail-topbar {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-bottom: 12px;
}

.detail-topbar__id {
  font-family: 'JetBrains Mono', 'Consolas', 'Courier New', monospace;
  font-size: 13px;
  color: var(--sa-text-secondary);
}

.state-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
}

.state-row__time {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.conflict-alert {
  margin-bottom: 16px;
}

.conflict-alert__actions {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 8px;
}

.section-card {
  margin-bottom: 16px;
}

.section-card__title {
  font-size: 14px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.section-card__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.input-text {
  margin: 0;
  font-size: 14px;
  line-height: 22px;
  color: var(--sa-text-primary);
  white-space: pre-wrap;
}

.input-actions {
  margin-top: 10px;
}

.slot-grid {
  display: grid;
  grid-template-columns: repeat(auto-fill, minmax(180px, 1fr));
  gap: 10px;
}

.slot-card {
  padding: 10px 12px;
  border: 1px solid var(--sa-border);
  border-radius: 6px;
}

.slot-card--missing {
  background: var(--sa-bg-page);
  border-style: dashed;
}

.slot-card__label {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.slot-card__value {
  margin-top: 4px;
  font-size: 14px;
  color: var(--sa-text-primary);
  word-break: break-word;
}

.slot-card__unit {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.slot-card__placeholder {
  color: var(--el-color-warning);
  font-size: 13px;
}

.slot-card__source {
  margin-top: 6px;
}

.followup-field {
  width: 100%;
}

.followup-field__number {
  display: flex;
  gap: 8px;
}

.followup-field__number-input {
  width: 180px;
}

.followup-field__unit {
  width: 140px;
}

.followup-field__why {
  margin-top: 4px;
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-secondary);
}

.followup-actions {
  display: flex;
  align-items: center;
  gap: 12px;
  margin-top: 8px;
}

.followup-actions__count {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.normalized-text {
  margin: 0;
  font-size: 14px;
  line-height: 24px;
  color: var(--sa-text-primary);
}

.normalized-text__placeholder {
  padding: 0 4px;
  color: var(--el-color-warning);
  background: var(--sa-ai-bg);
  border-bottom: 1px dashed var(--el-color-warning);
}

.normalized-actions {
  margin-top: 10px;
}

.basis-grid {
  display: grid;
  grid-template-columns: repeat(auto-fit, minmax(280px, 1fr));
  gap: 16px;
}

.basis-block {
  padding: 12px;
  border: 1px solid var(--sa-border);
  border-radius: 6px;
}

.basis-block__title {
  margin-bottom: 8px;
  font-size: 13px;
  font-weight: 600;
  color: var(--sa-text-secondary);
}

.basis-block__main {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 8px;
}

.basis-block__clause-no {
  font-family: 'JetBrains Mono', 'Consolas', 'Courier New', monospace;
  font-weight: 700;
}

.basis-block__meta {
  margin-top: 4px;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.basis-block__empty {
  margin: 0;
  font-size: 13px;
  color: var(--sa-text-secondary);
}

.basis-block__actions {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 10px;
}

.points-row {
  display: flex;
  align-items: center;
  gap: 10px;
}

.points-row__value {
  font-size: 20px;
  font-weight: 700;
  color: var(--sa-text-primary);
}

.points-row__calc {
  margin: 6px 0 0;
  font-size: 13px;
  color: var(--sa-text-secondary);
}

.points-row__missing {
  margin: 8px 0 0;
  padding-left: 18px;
  font-size: 13px;
  color: var(--el-color-warning);
}

.manual-range {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 8px;
  margin-top: 10px;
}

.manual-range__hint {
  width: 100%;
  font-size: 12px;
  color: var(--el-color-warning);
}

.review-actions {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.reason-line {
  margin-top: 8px;
  font-size: 13px;
  color: var(--sa-text-secondary);
}

.evidence-row {
  display: flex;
  align-items: center;
  gap: 12px;
}

.evidence-row__time {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.evidence-list {
  margin: 10px 0 0;
  padding-left: 0;
  list-style: none;
}

.evidence-list li {
  padding: 6px 0;
  font-size: 13px;
  border-bottom: 1px dashed var(--sa-border);
}

.evidence-list__no {
  margin-right: 8px;
  color: var(--sa-text-secondary);
}

.evidence-list__time {
  margin-left: 8px;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.pending-evidence {
  margin-top: 12px;
}

.pending-evidence__title {
  margin-bottom: 6px;
  font-size: 13px;
  font-weight: 600;
  color: var(--sa-text-secondary);
}

.pending-evidence__item {
  margin-right: 6px;
  margin-bottom: 4px;
}

.timeline-item__type {
  font-weight: 600;
}

.timeline-item__actor {
  margin-left: 8px;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.timeline-item__summary {
  margin-top: 2px;
  font-size: 13px;
  color: var(--sa-text-primary);
}

.timeline-item__diff {
  display: flex;
  flex-direction: column;
  gap: 2px;
  margin-top: 4px;
  font-size: 12px;
  color: var(--sa-text-secondary);
}
</style>
