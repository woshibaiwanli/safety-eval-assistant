<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import type { UploadFile, UploadInstance } from 'element-plus';
import { getErrorMessage, toApiError } from '@/api/http';
import { uploadFile } from '@/api/files';
import { downloadRuleTemplate, importRules } from '@/api/rules';
import type { RuleImportResult } from '@/types/rule';
import {
  formatImportValue,
  formatRuleFieldName,
  formatRuleImportAction,
  ruleImportActionTagType,
} from '@/utils/rule';

const props = defineProps<{ modelValue: boolean }>();

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void;
  (e: 'imported'): void;
}>();

const uploadRef = ref<UploadInstance>();
const selectedFile = ref<File | null>(null);
const fileId = ref('');
const preview = ref<RuleImportResult | null>(null);
const downloading = ref(false);
const previewing = ref(false);
const committing = ref(false);
const errorMessage = ref('');
const errorTraceId = ref('');
const errorFieldErrors = ref<{ field: string; reason: string }[]>([]);

const canCommit = computed(
  () =>
    preview.value !== null &&
    preview.value.canCommit &&
    preview.value.summary.errors === 0 &&
    !preview.value.commit &&
    fileId.value !== '',
);

const summary = computed(() => preview.value?.summary ?? null);
const hasChanges = computed(() => {
  const value = summary.value;
  if (!value) {
    return false;
  }
  return value.create + value.updateDraft + value.newVersion > 0;
});

function clearError(): void {
  errorMessage.value = '';
  errorTraceId.value = '';
  errorFieldErrors.value = [];
}

function mapError(err: unknown): void {
  const apiError = toApiError(err);
  errorMessage.value = apiError.detail || apiError.title || '操作失败，请稍后重试';
  errorTraceId.value = apiError.traceId ?? '';
  errorFieldErrors.value = (apiError.fieldErrors ?? []).map((item) => ({
    field: item.field,
    reason: item.reason || '输入不合法',
  }));
}

function resetAll(): void {
  selectedFile.value = null;
  fileId.value = '';
  preview.value = null;
  clearError();
  uploadRef.value?.clearFiles();
}

watch(
  () => props.modelValue,
  (visible) => {
    if (visible) {
      resetAll();
    }
  },
);

function close(): void {
  emit('update:modelValue', false);
}

async function handleDownloadTemplate(): Promise<void> {
  clearError();
  downloading.value = true;
  try {
    await downloadRuleTemplate();
  } catch (err) {
    errorMessage.value = `模板下载失败：${getErrorMessage(err)}`;
  } finally {
    downloading.value = false;
  }
}

function handleFileChange(uploadFileItem: UploadFile): void {
  const raw = uploadFileItem.raw;
  uploadRef.value?.clearFiles();
  if (!raw) {
    return;
  }
  if (!raw.name.toLowerCase().endsWith('.xlsx')) {
    ElMessage.error('仅支持 .xlsx 文件');
    selectedFile.value = null;
    fileId.value = '';
    preview.value = null;
    return;
  }
  selectedFile.value = raw;
  fileId.value = '';
  preview.value = null;
  clearError();
}

async function handlePreview(): Promise<void> {
  const file = selectedFile.value;
  if (!file || previewing.value || committing.value) {
    return;
  }
  clearError();
  preview.value = null;
  previewing.value = true;
  try {
    const meta = await uploadFile(file, 'RULE_IMPORT');
    fileId.value = meta.fileId;
    const result = await importRules({ fileId: meta.fileId, commit: false });
    preview.value = result;
    if (result.summary.errors > 0) {
      ElMessage.warning(`预览发现 ${result.summary.errors} 处错误，未写入任何数据`);
    }
  } catch (err) {
    mapError(err);
  } finally {
    previewing.value = false;
  }
}

async function handleCommit(): Promise<void> {
  const current = preview.value;
  if (!current || !canCommit.value || committing.value) {
    return;
  }
  const s = current.summary;
  try {
    await ElMessageBox.confirm(
      `确认后将写入：新建 ${s.create} 条、更新草稿 ${s.updateDraft} 条、新建版本 ${s.newVersion} 条（无变化 ${s.unchanged} 条跳过）。是否继续？`,
      '确认导入',
      { type: 'warning', confirmButtonText: '确认导入', cancelButtonText: '取消' },
    );
  } catch {
    return;
  }
  clearError();
  committing.value = true;
  try {
    const result = await importRules({ fileId: fileId.value, commit: true });
    preview.value = result;
    const applied = result.rules?.length ?? 0;
    if (applied > 0) {
      const rs = result.summary;
      ElMessage.success(
        `导入完成：新建 ${rs.create} 条、更新草稿 ${rs.updateDraft} 条、新建版本 ${rs.newVersion} 条，无变化 ${rs.unchanged} 条`,
      );
      emit('imported');
      close();
    } else {
      ElMessage.info('文件内容与现有规则一致，没有需要导入的变更');
    }
  } catch (err) {
    mapError(err);
  } finally {
    committing.value = false;
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="Excel 导入评分规则"
    width="940px"
    :close-on-click-modal="false"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <el-alert
      class="import__block"
      type="info"
      :closable="false"
      show-icon
      title="流程：下载模板 → 填写规则 → 上传并预览（不写库）→ 确认导入（写库）"
      description="模板包含必需列：规则编码、规则名称、等级、计分单位、计算方式；可选列：规则原文、问题类型、单位分值、区间下限、区间上限、阶梯分档、单条上限、可叠加、生效起始、生效截止、来源说明。"
    />

    <el-alert
      v-if="errorMessage"
      class="import__block"
      type="error"
      :closable="false"
      show-icon
      :title="errorMessage"
    >
      <div v-if="errorTraceId">
        traceId：{{ errorTraceId }}
      </div>
      <ul
        v-if="errorFieldErrors.length > 0"
        class="import__field-errors"
      >
        <li
          v-for="(item, index) in errorFieldErrors"
          :key="index"
        >
          <strong>{{ item.field }}</strong>：{{ item.reason }}
        </li>
      </ul>
    </el-alert>

    <div class="import__step">
      <div class="import__step-title">
        1. 下载模板并选择文件
      </div>
      <div class="import__step-row">
        <el-button
          :loading="downloading"
          @click="handleDownloadTemplate"
        >
          下载模板（.xlsx）
        </el-button>
        <el-upload
          ref="uploadRef"
          :auto-upload="false"
          :show-file-list="false"
          :limit="1"
          accept=".xlsx"
          :on-change="handleFileChange"
        >
          <el-button>选择 .xlsx 文件</el-button>
        </el-upload>
        <span
          v-if="selectedFile"
          class="import__file"
        >已选择：{{ selectedFile.name }}</span>
        <span
          v-else
          class="form-hint"
        >尚未选择文件</span>
        <el-button
          type="primary"
          :loading="previewing"
          :disabled="!selectedFile || previewing || committing"
          @click="handlePreview"
        >
          上传并预览
        </el-button>
      </div>
    </div>

    <template v-if="preview && summary">
      <div class="import__step">
        <div class="import__step-title">
          2. 预览结果{{ preview.commit ? '（已导入）' : '' }}
        </div>
        <div class="import__summary">
          <div class="import__stat">
            <span class="import__stat-label">数据行</span>
            <span class="import__stat-value">{{ summary.totalRows }}</span>
          </div>
          <div class="import__stat">
            <span class="import__stat-label">新建</span>
            <span class="import__stat-value">{{ summary.create }}</span>
          </div>
          <div class="import__stat">
            <span class="import__stat-label">更新草稿</span>
            <span class="import__stat-value">{{ summary.updateDraft }}</span>
          </div>
          <div class="import__stat">
            <span class="import__stat-label">新建版本</span>
            <span class="import__stat-value">{{ summary.newVersion }}</span>
          </div>
          <div class="import__stat">
            <span class="import__stat-label">无变化</span>
            <span class="import__stat-value">{{ summary.unchanged }}</span>
          </div>
          <div
            class="import__stat"
            :class="{ 'import__stat--danger': summary.errors > 0 }"
          >
            <span class="import__stat-label">错误</span>
            <span class="import__stat-value">{{ summary.errors }}</span>
          </div>
        </div>
      </div>

      <div
        v-if="preview.errors.length > 0"
        class="import__section"
      >
        <div class="import__section-title import__section-title--danger">
          错误明细（共 {{ preview.errors.length }} 处，需修正文件后重新上传）
        </div>
        <el-table
          :data="preview.errors"
          size="small"
          border
          max-height="220"
        >
          <el-table-column
            prop="rowNo"
            label="Excel 行号"
            width="100"
          />
          <el-table-column
            prop="column"
            label="列"
            width="130"
          />
          <el-table-column
            prop="field"
            label="字段"
            width="140"
          />
          <el-table-column
            prop="message"
            label="错误说明"
            min-width="260"
          />
        </el-table>
      </div>

      <div
        v-if="preview.rows.length > 0"
        class="import__section"
      >
        <div class="import__section-title">
          逐行解析结果（共 {{ preview.rows.length }} 行）
        </div>
        <el-table
          :data="preview.rows"
          size="small"
          border
          max-height="260"
        >
          <el-table-column
            prop="rowNo"
            label="行号"
            width="66"
          />
          <el-table-column
            prop="ruleCode"
            label="规则编码"
            width="130"
          />
          <el-table-column
            label="动作"
            width="100"
          >
            <template #default="{ row }">
              <el-tag
                size="small"
                :type="ruleImportActionTagType(row.action)"
              >
                {{ formatRuleImportAction(row.action) }}
              </el-tag>
            </template>
          </el-table-column>
          <el-table-column
            label="版本"
            width="70"
          >
            <template #default="{ row }">
              {{ row.ruleVersion !== null && row.ruleVersion !== undefined ? `v${row.ruleVersion}` : '—' }}
            </template>
          </el-table-column>
          <el-table-column
            label="变更内容（before → after）"
            min-width="320"
          >
            <template #default="{ row }">
              <template v-if="row.changes && row.changes.length > 0">
                <div
                  v-for="(change, index) in row.changes"
                  :key="index"
                  class="import__change"
                >
                  <span class="import__change-field">{{ formatRuleFieldName(change.field) }}</span>
                  <span class="import__change-before">{{ formatImportValue(change.field, change.before) }}</span>
                  <span class="import__change-arrow">→</span>
                  <span class="import__change-after">{{ formatImportValue(change.field, change.after) }}</span>
                </div>
              </template>
              <span
                v-else
                class="form-hint"
              >—</span>
              <div
                v-for="(message, index) in row.messages"
                :key="`msg-${index}`"
                class="import__row-message"
              >
                {{ message }}
              </div>
            </template>
          </el-table-column>
        </el-table>
      </div>

      <div
        v-if="!hasChanges && summary.errors === 0"
        class="import__section import__section--muted"
      >
        文件内容与现有规则一致，没有需要导入的变更。
      </div>
    </template>

    <template #footer>
      <el-button
        :disabled="committing"
        @click="close"
      >
        关闭
      </el-button>
      <el-button
        type="primary"
        :loading="committing"
        :disabled="!canCommit || committing"
        @click="handleCommit"
      >
        确认导入
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.import__block {
  margin-bottom: 12px;
}

.import__field-errors {
  margin: 6px 0 0;
  padding-left: 18px;
  font-size: 12px;
  line-height: 20px;
}

.import__step {
  margin-bottom: 12px;
}

.import__step-title {
  margin-bottom: 8px;
  font-size: 14px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.import__step-row {
  display: flex;
  flex-wrap: wrap;
  align-items: center;
  gap: 10px;
}

.import__file {
  font-size: 13px;
  color: var(--sa-text-primary);
}

.form-hint {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.import__summary {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.import__stat {
  display: flex;
  flex-direction: column;
  min-width: 92px;
  padding: 8px 12px;
  border: 1px solid var(--sa-border);
  border-radius: 6px;
  background: var(--sa-bg-page);
}

.import__stat--danger {
  border-color: var(--sa-danger-border);
  background: var(--sa-danger-bg);
}

.import__stat-label {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.import__stat-value {
  font-size: 18px;
  font-weight: 600;
  line-height: 26px;
  color: var(--sa-text-primary);
}

.import__stat--danger .import__stat-value {
  color: var(--sa-danger);
}

.import__section {
  margin-bottom: 12px;
}

.import__section--muted {
  font-size: 13px;
  color: var(--sa-text-secondary);
}

.import__section-title {
  margin-bottom: 6px;
  font-size: 13px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.import__section-title--danger {
  color: var(--sa-danger);
}

.import__change {
  font-size: 12px;
  line-height: 20px;
}

.import__change-field {
  display: inline-block;
  min-width: 64px;
  color: var(--sa-text-secondary);
}

.import__change-before {
  color: var(--sa-text-secondary);
  text-decoration: line-through;
}

.import__change-arrow {
  margin: 0 4px;
  color: var(--sa-text-secondary);
}

.import__change-after {
  color: var(--sa-success);
  font-weight: 500;
}

.import__row-message {
  font-size: 12px;
  color: var(--sa-danger);
}
</style>
