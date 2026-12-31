<script setup lang="ts">
import { computed, onMounted, reactive, ref } from 'vue';
import { useRoute } from 'vue-router';
import { ElMessage } from 'element-plus';
import ErrorPanel from '@/components/ErrorPanel.vue';
import PageHeader from '@/components/PageHeader.vue';
import { fetchRemediationExportBlob, getRemediation, patchRemediation } from '@/api/remediations';
import { saveBlob } from '@/api/files';
import { toApiError } from '@/api/http';
import type { RemediationDto, RemediationMeasure } from '@/types/remediation';
import { formatDateTime } from '@/utils/format';
import {
  MEASURE_BLOCK_TITLES,
  defaultRemediationExportFileName,
  formatMeasureSource,
  formatRemediationMode,
  isDraftReference,
  measureSourceTagType,
  remediationModeTagType,
  type MeasureBlockKey,
} from '@/utils/remediation';
import { formatSeverity } from '@/utils/issue';
import { parseExportFileName } from '@/utils/ledger';

const route = useRoute();
const remediationId = computed(() => String(route.params.id ?? ''));

const remediation = ref<RemediationDto | null>(null);
const loading = ref(false);
const loadError = ref<unknown>(null);

/** 409 冲突提示与当前版本 */
const conflictDetail = ref('');
const conflictCurrentVersion = ref<number | null>(null);

const draftRef = computed(() =>
  remediation.value ? isDraftReference(remediation.value.draftReference, remediation.value.mode) : false,
);

async function loadDetail(): Promise<void> {
  if (!remediationId.value) {
    return;
  }
  loading.value = true;
  loadError.value = null;
  try {
    remediation.value = await getRemediation(remediationId.value);
    conflictDetail.value = '';
    conflictCurrentVersion.value = null;
  } catch (err) {
    loadError.value = err;
  } finally {
    loading.value = false;
  }
}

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

// ---------- 措施编辑（三个块共用一套逻辑） ----------
const blocks = reactive<Record<MeasureBlockKey, RemediationMeasure[]>>({
  corrective: [],
  preventive: [],
  extraMeasures: [],
});
const editing = ref(false);
const saving = ref(false);
const changeNote = ref('');

function syncBlocksFromDetail(): void {
  if (!remediation.value) {
    return;
  }
  blocks.corrective = cloneMeasures(remediation.value.corrective);
  blocks.preventive = cloneMeasures(remediation.value.preventive);
  blocks.extraMeasures = cloneMeasures(remediation.value.extraMeasures);
}

function cloneMeasures(list: RemediationMeasure[]): RemediationMeasure[] {
  return (list ?? []).map((item) => ({ ...item }));
}

function startEdit(): void {
  syncBlocksFromDetail();
  changeNote.value = '';
  editing.value = true;
}

function addMeasure(block: MeasureBlockKey): void {
  blocks[block].push({
    action: '',
    object: '',
    degree: '',
    owner: '',
    deadline: '',
    verification: '',
    sourceLabel: 'AI_SUGGESTION',
  });
}

function removeMeasure(block: MeasureBlockKey, index: number): void {
  blocks[block].splice(index, 1);
}

function validateMeasures(): string | null {
  for (const key of Object.keys(MEASURE_BLOCK_TITLES) as MeasureBlockKey[]) {
    for (let i = 0; i < blocks[key].length; i++) {
      const item = blocks[key][i];
      if (!item.action.trim() || !item.owner.trim()) {
        return `${MEASURE_BLOCK_TITLES[key]} 第 ${i + 1} 条：动作与责任人为必填`;
      }
    }
  }
  return null;
}

async function saveChanges(): Promise<void> {
  const target = remediation.value;
  if (!target || saving.value) {
    return;
  }
  const invalid = validateMeasures();
  if (invalid) {
    ElMessage.warning(invalid);
    return;
  }
  saving.value = true;
  try {
    const updated = await patchRemediation(
      target.remediationId,
      {
        corrective: blocks.corrective,
        preventive: blocks.preventive,
        extraMeasures: blocks.extraMeasures,
        changeNote: changeNote.value.trim() || undefined,
      },
      target.version,
    );
    remediation.value = updated;
    editing.value = false;
    conflictDetail.value = '';
    ElMessage.success(`已保存为新版本 v${updated.currentVersion}`);
  } catch (err) {
    handleConflict(err, '保存失败，请稍后重试');
  } finally {
    saving.value = false;
  }
}

// ---------- 导出 docx ----------
const exporting = ref(false);

async function exportDocx(): Promise<void> {
  const target = remediation.value;
  if (!target || exporting.value) {
    return;
  }
  exporting.value = true;
  try {
    const response = await fetchRemediationExportBlob(target.remediationId);
    const disposition = String(response.headers?.['content-disposition'] ?? '');
    const fallback = defaultRemediationExportFileName(target.issueId, target.currentVersion);
    saveBlob(response.data, parseExportFileName(disposition, fallback));
    ElMessage.success('整改方案已导出');
    // 导出会记录 exported_at/exported_version，静默刷新
    void loadDetail();
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.status === 409) {
      ElMessage.warning(apiError.detail || '该问题单已作废，不参与导出');
      return;
    }
    ElMessage.error(apiError.detail || '导出失败，请稍后重试');
  } finally {
    exporting.value = false;
  }
}

onMounted(() => {
  void loadDetail();
});
</script>

<template>
  <div class="remediation-detail">
    <div class="detail-topbar">
      <span class="detail-topbar__id">整改方案 #{{ remediationId }}</span>
    </div>

    <ErrorPanel
      v-if="loadError && !loading"
      :error="loadError"
      retry-text="重新加载"
      @retry="loadDetail"
    />

    <template v-else-if="remediation">
      <PageHeader :title="`整改方案（问题单 #${remediation.issueId}）`">
        <template #extra>
          <div class="state-row">
            <el-tag :type="remediationModeTagType(remediation.mode)">
              {{ formatRemediationMode(remediation.mode) }}
            </el-tag>
            <el-tag
              size="small"
              effect="plain"
            >
              当前版本 v{{ remediation.currentVersion }}
            </el-tag>
            <span
              v-if="remediation.exportedAt"
              class="state-row__meta"
            >已导出：{{ formatDateTime(remediation.exportedAt) }}（v{{ remediation.exportedVersion }}）</span>
          </div>
        </template>
        <template #actions>
          <el-button
            type="primary"
            plain
            :loading="exporting"
            @click="exportDocx"
          >
            导出 docx
          </el-button>
          <el-button
            v-if="!editing"
            @click="startEdit"
          >
            编辑措施
          </el-button>
        </template>
      </PageHeader>

      <!-- 模式横幅 -->
      <el-alert
        v-if="draftRef"
        class="mode-banner"
        type="warning"
        :closable="false"
        title="草稿参考，未入台账"
        description="该问题单尚未确认，此方案仅作参考，不回写台账。"
      />
      <el-alert
        v-else
        class="mode-banner"
        type="success"
        :closable="false"
        title="正式方案"
        description="基于已确认入台账的问题单生成。"
      />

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
            @click="loadDetail"
          >
            按当前版本刷新
          </el-button>
        </div>
      </el-alert>

      <!-- 问题摘要 -->
      <el-card
        shadow="never"
        class="section-card"
      >
        <template #header>
          <span class="section-card__title">问题摘要</span>
        </template>
        <div class="summary-grid">
          <div>
            <span class="summary-grid__label">规范描述：</span>{{ remediation.issue.normalizedText || '—' }}
          </div>
          <div>
            <span class="summary-grid__label">条款：</span>{{ remediation.issue.clauseNo || '—' }}
            <span class="summary-grid__label summary-grid__label--gap">规则：</span>{{ remediation.issue.ruleCode || '—' }}
            <span class="summary-grid__label summary-grid__label--gap">扣分：</span>
            {{ remediation.issue.points !== null ? `${remediation.issue.points} 分` : '—' }}
            <span class="summary-grid__label summary-grid__label--gap">严重等级：</span>{{ formatSeverity(remediation.issue.severity) }}
          </div>
        </div>
      </el-card>

      <!-- 措施三块 -->
      <el-card
        v-for="(block, blockIndex) in (['corrective', 'preventive', 'extraMeasures'] as MeasureBlockKey[])"
        :key="block"
        shadow="never"
        class="section-card"
      >
        <template #header>
          <div class="section-card__head">
            <span class="section-card__title">{{ MEASURE_BLOCK_TITLES[block] }}</span>
            <el-button
              v-if="editing"
              size="small"
              type="primary"
              plain
              @click="addMeasure(block)"
            >
              加一条
            </el-button>
          </div>
        </template>
        <el-table
          :data="editing ? blocks[block] : remediation[block]"
          empty-text="暂无措施"
        >
          <el-table-column
            label="#"
            type="index"
            width="46"
          />
          <el-table-column
            label="措施动作"
            min-width="180"
          >
            <template #default="{ row, $index }">
              <el-input
                v-if="editing"
                v-model="blocks[block][$index].action"
              />
              <span v-else>{{ row.action }}</span>
            </template>
          </el-table-column>
          <el-table-column
            label="对象"
            min-width="110"
          >
            <template #default="{ row, $index }">
              <el-input
                v-if="editing"
                v-model="blocks[block][$index].object"
              />
              <span v-else>{{ row.object || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column
            label="责任人"
            min-width="120"
          >
            <template #default="{ row, $index }">
              <el-input
                v-if="editing"
                v-model="blocks[block][$index].owner"
              />
              <span v-else>{{ row.owner || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column
            label="时限"
            width="130"
          >
            <template #default="{ row, $index }">
              <el-input
                v-if="editing"
                v-model="blocks[block][$index].deadline"
              />
              <span v-else>{{ row.deadline || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column
            label="验证方式"
            min-width="150"
          >
            <template #default="{ row, $index }">
              <el-input
                v-if="editing"
                v-model="blocks[block][$index].verification"
              />
              <span v-else>{{ row.verification || '—' }}</span>
            </template>
          </el-table-column>
          <el-table-column
            label="来源"
            width="110"
          >
            <template #default="{ row }">
              <el-tag
                size="small"
                effect="plain"
                :type="measureSourceTagType(row.sourceLabel)"
              >
                {{ formatMeasureSource(row.sourceLabel) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column
            v-if="editing"
            label="操作"
            width="70"
            fixed="right"
          >
            <template #default="{ $index }">
              <el-button
                link
                type="danger"
                size="small"
                @click="removeMeasure(block, $index)"
              >
                删除
              </el-button>
            </template>
          </el-table-column>
        </el-table>
        <div
          v-if="editing && blockIndex === 2"
          class="save-row"
        >
          <el-input
            v-model="changeNote"
            placeholder="变更说明（可选，写入版本历史）"
            style="width: 320px"
          />
          <el-button
            type="primary"
            :loading="saving"
            @click="saveChanges"
          >
            保存（生成新版本）
          </el-button>
          <el-button @click="editing = false">
            取消
          </el-button>
        </div>
      </el-card>

      <!-- 版本历史 -->
      <el-card
        shadow="never"
        class="section-card"
      >
        <template #header>
          <span class="section-card__title">版本历史</span>
        </template>
        <el-table
          :data="remediation.versions"
          empty-text="暂无版本记录"
        >
          <el-table-column
            label="版本"
            width="80"
          >
            <template #default="{ row }">
              v{{ row.version }}
            </template>
          </el-table-column>
          <el-table-column
            label="变更说明"
            min-width="220"
          >
            <template #default="{ row }">
              {{ row.changeNote || '—' }}
            </template>
          </el-table-column>
          <el-table-column
            label="操作人"
            width="120"
          >
            <template #default="{ row }">
              {{ row.createdBy }}
            </template>
          </el-table-column>
          <el-table-column
            label="时间"
            width="160"
          >
            <template #default="{ row }">
              {{ formatDateTime(row.createdAt) }}
            </template>
          </el-table-column>
        </el-table>
      </el-card>
    </template>

    <el-skeleton
      v-else-if="loading"
      :rows="6"
      animated
    />
  </div>
</template>

<style scoped>
.detail-topbar {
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

.state-row__meta {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.mode-banner {
  margin-bottom: 16px;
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

.summary-grid {
  display: flex;
  flex-direction: column;
  gap: 6px;
  font-size: 14px;
  line-height: 22px;
  color: var(--sa-text-primary);
}

.summary-grid__label {
  color: var(--sa-text-secondary);
}

.summary-grid__label--gap {
  margin-left: 14px;
}

.save-row {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-top: 12px;
}
</style>
