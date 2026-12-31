<script setup lang="ts">
import { computed, onScopeDispose, ref } from 'vue';
import type { UploadRequestOptions } from 'element-plus';
import { ElMessage } from 'element-plus';
import PageHeader from '@/components/PageHeader.vue';
import { useJobPolling } from '@/composables/useJobPolling';
import {
  batchPreview,
  batchSubmit,
  fetchBatchErrorReportBlob,
  fetchBatchResultExportBlob,
  fetchBatchTemplateBlob,
  newIdempotencyKey,
  retryFailedItems,
} from '@/api/remediations';
import { cancelJob } from '@/api/jobs';
import { saveBlob, uploadFile } from '@/api/files';
import { toApiError } from '@/api/http';
import type { BatchJobResult, BatchPreviewResponse } from '@/types/remediation';
import type { Job } from '@/types/job';
import { formatJobState, jobProgressPercent, jobStateTagType } from '@/utils/job';
import { parseExportFileName } from '@/utils/ledger';
import {
  BATCH_TEMPLATE_FILE_NAME,
  batchRowStatusTagType,
  defaultBatchErrorReportFileName,
  defaultBatchResultExportFileName,
  formatBatchRowErrors,
  formatBatchRowStatus,
} from '@/utils/remediation';

// ---------- 上传与预览 ----------

const ACCEPT = '.xlsx,.docx';
const MAX_SIZE = 20 * 1024 * 1024;

const uploading = ref(false);
const previewing = ref(false);
const preview = ref<BatchPreviewResponse | null>(null);
const previewError = ref('');

/** 批量相关错误的兜底文案（正常情况下直接用后端 Problem detail） */
const BATCH_ERROR_FALLBACKS: Record<string, string> = {
  'SAE-REM-1001': '文件无法解析，请检查是否为标准 Excel 模板或 Word 段落格式',
  'SAE-REM-1002': '超过 200 行上限，请拆分文件后重新上传',
  'SAE-REM-1003': '存在无法处理的行，请先修正或改用 Excel 重新上传',
  'SAE-REM-1004': '已有 2 个批量任务在处理，请稍后再试',
  'SAE-AI-4004': '预计 AI 调用次数超过当日预算，请明日再试或减少行数',
};

function batchErrorText(err: unknown, fallback: string): string {
  const apiError = toApiError(err);
  return apiError.detail || BATCH_ERROR_FALLBACKS[apiError.code] || fallback;
}

function beforeUpload(file: File): boolean {
  const ok = /\.(xlsx|docx)$/i.test(file.name);
  if (!ok) {
    ElMessage.warning('仅支持 .xlsx 或 .docx 文件');
    return false;
  }
  if (file.size > MAX_SIZE) {
    ElMessage.warning('文件大小不能超过 20MB');
    return false;
  }
  return true;
}

async function customUpload(options: UploadRequestOptions): Promise<void> {
  uploading.value = true;
  previewError.value = '';
  preview.value = null;
  try {
    const meta = await uploadFile(options.file as File, 'REMEDIATION_BATCH');
    await doPreview(meta.fileId);
  } catch (err) {
    previewError.value = batchErrorText(err, '上传失败，请稍后重试');
  } finally {
    uploading.value = false;
  }
}

async function doPreview(fileId: string): Promise<void> {
  previewing.value = true;
  previewError.value = '';
  preview.value = null;
  try {
    preview.value = await batchPreview(fileId);
  } catch (err) {
    previewError.value = batchErrorText(err, '预览失败，请稍后重试');
  } finally {
    previewing.value = false;
  }
}

const uploadedFileLabel = computed(() =>
  preview.value ? `文件 #${preview.value.fileId}（${preview.value.format === 'DOCX' ? 'Word 文档' : 'Excel 表格'}）` : '',
);

const hasErrorRows = computed(() => (preview.value?.invalidRows ?? 0) > 0);
const canSubmit = computed(() => !!preview.value && !previewing.value && !hasErrorRows.value);

// ---------- 模板下载 ----------

const downloadingTemplate = ref(false);

async function downloadTemplate(): Promise<void> {
  downloadingTemplate.value = true;
  try {
    const response = await fetchBatchTemplateBlob();
    const disposition = String(response.headers?.['content-disposition'] ?? '');
    saveBlob(response.data, parseExportFileName(disposition, BATCH_TEMPLATE_FILE_NAME));
  } catch (err) {
    ElMessage.error(batchErrorText(err, '模板下载失败，请稍后重试'));
  } finally {
    downloadingTemplate.value = false;
  }
}

// ---------- 提交与任务轮询（复用 useJobPolling） ----------

const job = ref<Job | null>(null);
const submitting = ref(false);
const cancelling = ref(false);
const retrying = ref(false);
const submitError = ref('');

const {
  job: polledJob,
  polling,
  start: startPolling,
  stop: stopPolling,
} = useJobPolling({
  onFinished: (latest) => {
    job.value = latest;
  },
});

const currentJob = computed<Job | null>(() => polledJob.value ?? job.value);

const jobRunning = computed(() => currentJob.value?.state === 'PENDING' || currentJob.value?.state === 'RUNNING');
const jobFinished = computed(
  () =>
    !!currentJob.value &&
    ['SUCCEEDED', 'PARTIAL', 'FAILED', 'CANCELLED'].includes(currentJob.value.state),
);

/** 解析 job.result 为批量统计（后端字段：succeeded/failed/skipped/total） */
function parseResult(raw: Record<string, unknown> | null): BatchJobResult | null {
  if (!raw) {
    return null;
  }
  const num = (key: string): number => (typeof raw[key] === 'number' ? (raw[key] as number) : 0);
  return { succeeded: num('succeeded'), failed: num('failed'), skipped: num('skipped'), total: num('total') };
}

const jobResult = computed(() => parseResult(currentJob.value?.result ?? null));
const hasFailedRows = computed(() => (jobResult.value?.failed ?? 0) > 0);

async function submitBatch(): Promise<void> {
  if (!preview.value || submitting.value) {
    return;
  }
  submitting.value = true;
  submitError.value = '';
  try {
    const created = await batchSubmit(preview.value.fileId, newIdempotencyKey());
    job.value = created;
    startPolling(created);
    ElMessage.success('批量任务已提交，正在处理');
  } catch (err) {
    submitError.value = batchErrorText(err, '提交失败，请稍后重试');
  } finally {
    submitting.value = false;
  }
}

async function cancelCurrentJob(): Promise<void> {
  const target = currentJob.value;
  if (!target || cancelling.value) {
    return;
  }
  cancelling.value = true;
  try {
    const updated = await cancelJob(target.jobId);
    job.value = updated;
    ElMessage.success('已请求取消，任务将尽快收敛');
  } catch (err) {
    ElMessage.error(batchErrorText(err, '取消失败，请稍后重试'));
  } finally {
    cancelling.value = false;
  }
}

async function retryAllFailed(): Promise<void> {
  const target = currentJob.value;
  if (!target || retrying.value) {
    return;
  }
  retrying.value = true;
  try {
    await retryFailedItems(target.jobId);
    ElMessage.success('失败行已重新排队，继续处理');
    // 重试后 job 状态回到 RUNNING，从头开始轮询
    job.value = null;
    startPolling(target.jobId);
  } catch (err) {
    ElMessage.error(batchErrorText(err, '重试失败，请稍后重试'));
  } finally {
    retrying.value = false;
  }
}

// ---------- 报告下载 ----------

const downloadingErrorReport = ref(false);
const downloadingResultExport = ref(false);

async function downloadErrorReport(): Promise<void> {
  const target = currentJob.value;
  if (!target || downloadingErrorReport.value) {
    return;
  }
  downloadingErrorReport.value = true;
  try {
    const response = await fetchBatchErrorReportBlob(target.jobId);
    const disposition = String(response.headers?.['content-disposition'] ?? '');
    saveBlob(response.data, parseExportFileName(disposition, defaultBatchErrorReportFileName(target.jobId)));
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.status === 404) {
      ElMessage.warning(apiError.detail || '没有失败行，无需下载错误报告');
      return;
    }
    ElMessage.error(batchErrorText(err, '错误报告下载失败，请稍后重试'));
  } finally {
    downloadingErrorReport.value = false;
  }
}

async function downloadResultExport(): Promise<void> {
  const target = currentJob.value;
  if (!target || downloadingResultExport.value) {
    return;
  }
  downloadingResultExport.value = true;
  try {
    const response = await fetchBatchResultExportBlob(target.jobId);
    const disposition = String(response.headers?.['content-disposition'] ?? '');
    saveBlob(response.data, parseExportFileName(disposition, defaultBatchResultExportFileName(target.jobId)));
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.status === 409) {
      ElMessage.warning(apiError.detail || '任务尚未结束，结束后才能导出结果');
      return;
    }
    ElMessage.error(batchErrorText(err, '结果导出失败，请稍后重试'));
  } finally {
    downloadingResultExport.value = false;
  }
}

/** 重新开始：清空预览与任务面板 */
function resetAll(): void {
  preview.value = null;
  previewError.value = '';
  job.value = null;
  stopPolling();
  submitError.value = '';
}

onScopeDispose(() => {
  stopPolling();
});
</script>

<template>
  <div class="batch-page">
    <PageHeader title="批量整改">
      <template #extra>
        <span class="batch-page__hint">上传 Excel 模板（≤200 行）或 Word 段落文档，批量生成整改方案</span>
      </template>
      <template #actions>
        <el-button
          :loading="downloadingTemplate"
          @click="downloadTemplate"
        >
          下载模板
        </el-button>
        <el-button
          v-if="preview || job"
          @click="resetAll"
        >
          重新开始
        </el-button>
      </template>
    </PageHeader>

    <!-- 上传区 -->
    <el-card
      v-if="!preview"
      shadow="never"
      class="section-card"
    >
      <el-upload
        drag
        :accept="ACCEPT"
        :show-file-list="false"
        :before-upload="beforeUpload"
        :http-request="customUpload"
        :disabled="uploading || previewing"
      >
        <div class="upload-body">
          <div class="upload-body__text">
            将 .xlsx / .docx 文件拖到此处，或<em>点击选择</em>
          </div>
          <div class="upload-body__sub">
            不超过 20MB；Excel 请使用「下载模板」提供的固定模板，≤200 行
          </div>
        </div>
      </el-upload>
      <div
        v-if="uploading || previewing"
        class="upload-loading"
      >
        {{ uploading ? '正在上传…' : '正在解析与校验…' }}
      </div>
      <el-alert
        v-if="previewError"
        class="section-card__alert"
        type="error"
        :closable="false"
        :title="previewError"
      />
    </el-card>

    <!-- 预览区 -->
    <el-card
      v-if="preview"
      shadow="never"
      class="section-card"
    >
      <template #header>
        <div class="section-card__head">
          <span class="section-card__title">预览与校验（{{ uploadedFileLabel }}）</span>
          <el-button
            type="primary"
            :disabled="!canSubmit"
            :loading="submitting"
            @click="submitBatch"
          >
            提交批量任务
          </el-button>
        </div>
      </template>

      <div class="stats-bar">
        <span>共 {{ preview.totalRows }} 行</span>
        <el-tag
          size="small"
          type="success"
          effect="plain"
        >
          有效 {{ preview.validRows }}
        </el-tag>
        <el-tag
          size="small"
          type="danger"
          effect="plain"
        >
          错误 {{ preview.invalidRows }}
        </el-tag>
        <span>预计 AI 调用 {{ preview.estimatedCalls }} 次</span>
        <span :class="preview.budget.enough ? 'stats-bar__ok' : 'stats-bar__bad'">
          今日额度：{{ preview.budget.usedToday }}/{{ preview.budget.dailyCallLimit }}
          {{ preview.budget.enough ? '（足够）' : '（不足）' }}
        </span>
      </div>

      <el-alert
        v-if="hasErrorRows"
        class="section-card__alert"
        type="warning"
        :closable="false"
        title="存在无法处理的行，提交已禁用"
        description="请先修正错误行后重新上传，或改用 Excel 模板"
      />
      <el-alert
        v-if="submitError"
        class="section-card__alert"
        type="error"
        :closable="false"
        :title="submitError"
      />
      <el-alert
        v-for="(warning, index) in preview.warnings"
        :key="index"
        class="section-card__alert"
        type="warning"
        :closable="false"
        :title="warning"
      />

      <el-table
        :data="preview.rows"
        empty-text="未解析到数据行"
        max-height="480"
      >
        <el-table-column
          label="行号"
          prop="rowNo"
          width="70"
        />
        <el-table-column
          label="问题单 ID"
          width="110"
        >
          <template #default="{ row }">
            {{ row.issueId || '—' }}
          </template>
        </el-table-column>
        <el-table-column
          label="补充说明"
          min-width="160"
        >
          <template #default="{ row }">
            {{ row.supplement || '—' }}
          </template>
        </el-table-column>
        <el-table-column
          label="覆盖责任部门"
          min-width="130"
        >
          <template #default="{ row }">
            {{ row.ownerOverride || '—' }}
          </template>
        </el-table-column>
        <el-table-column
          label="覆盖时限"
          width="130"
        >
          <template #default="{ row }">
            {{ row.deadlineOverride || '—' }}
          </template>
        </el-table-column>
        <el-table-column
          label="状态"
          width="90"
        >
          <template #default="{ row }">
            <el-tag
              size="small"
              :type="batchRowStatusTagType(row.status)"
            >
              {{ formatBatchRowStatus(row.status) }}
            </el-tag>
          </template>
        </el-table-column>
        <el-table-column
          label="错误原因"
          min-width="220"
        >
          <template #default="{ row }">
            <span :class="{ 'cell-error': row.status === 'ERROR' }">
              {{ formatBatchRowErrors(row.errors) }}
            </span>
          </template>
        </el-table-column>
      </el-table>
    </el-card>

    <!-- 任务面板 -->
    <el-card
      v-if="currentJob"
      shadow="never"
      class="section-card"
    >
      <template #header>
        <div class="section-card__head">
          <span class="section-card__title">批量任务</span>
          <div class="task-head__meta">
            <el-tag
              size="small"
              :type="jobStateTagType(currentJob.state)"
            >
              {{ formatJobState(currentJob.state) }}
            </el-tag>
            <span class="task-head__id">任务 #{{ currentJob.jobId }}</span>
          </div>
        </div>
      </template>

      <el-progress
        :percentage="jobProgressPercent(currentJob)"
        :stroke-width="14"
      />
      <div class="task-progress__text">
        已处理 {{ currentJob.progressDone }} / {{ currentJob.progressTotal }} 行
        <span
          v-if="polling"
          class="task-progress__polling"
        >（正在轮询进度…）</span>
      </div>

      <!-- 完成后的结果统计与下载 -->
      <template v-if="jobFinished && jobResult">
        <el-descriptions
          class="task-result"
          :column="4"
          border
          size="small"
        >
          <el-descriptions-item label="成功">
            {{ jobResult.succeeded }}
          </el-descriptions-item>
          <el-descriptions-item label="失败">
            {{ jobResult.failed }}
          </el-descriptions-item>
          <el-descriptions-item label="跳过">
            {{ jobResult.skipped }}
          </el-descriptions-item>
          <el-descriptions-item label="合计">
            {{ jobResult.total }}
          </el-descriptions-item>
        </el-descriptions>
        <div class="task-actions">
          <el-button
            :loading="downloadingErrorReport"
            :disabled="!hasFailedRows"
            @click="downloadErrorReport"
          >
            下载错误报告
          </el-button>
          <el-button
            :loading="downloadingResultExport"
            @click="downloadResultExport"
          >
            下载结果导出
          </el-button>
          <el-button
            v-if="hasFailedRows"
            type="primary"
            plain
            :loading="retrying"
            @click="retryAllFailed"
          >
            仅重传错误行
          </el-button>
        </div>
      </template>

      <!-- 运行中操作 -->
      <div
        v-if="jobRunning"
        class="task-actions"
      >
        <el-button
          type="danger"
          plain
          :loading="cancelling"
          @click="cancelCurrentJob"
        >
          取消任务
        </el-button>
      </div>
    </el-card>
  </div>
</template>

<style scoped>
.batch-page__hint {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.section-card {
  margin-bottom: 16px;
}

.section-card__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.section-card__title {
  font-size: 14px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.section-card__alert {
  margin-bottom: 12px;
}

.upload-body {
  padding: 24px 0;
  display: flex;
  flex-direction: column;
  align-items: center;
  gap: 8px;
}

.upload-body__text {
  font-size: 14px;
  color: var(--sa-text-primary);
}

.upload-body__text em {
  color: var(--sa-color-primary);
  font-style: normal;
}

.upload-body__sub {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.upload-loading {
  margin-top: 12px;
  font-size: 13px;
  color: var(--sa-text-secondary);
}

.stats-bar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: 14px;
  font-size: 13px;
  color: var(--sa-text-primary);
}

.stats-bar__ok {
  color: var(--sa-color-primary, #409eff);
}

.stats-bar__bad {
  color: var(--el-color-danger, #f56c6c);
}

.cell-error {
  color: var(--el-color-danger, #f56c6c);
}

.task-head__meta {
  display: flex;
  align-items: center;
  gap: 10px;
}

.task-head__id {
  font-family: 'JetBrains Mono', 'Consolas', 'Courier New', monospace;
  font-size: 13px;
  color: var(--sa-text-secondary);
}

.task-progress__text {
  margin-top: 8px;
  font-size: 13px;
  color: var(--sa-text-secondary);
}

.task-progress__polling {
  color: var(--sa-color-primary);
}

.task-result {
  margin-top: 16px;
}

.task-actions {
  display: flex;
  align-items: center;
  gap: 10px;
  margin-top: 14px;
}
</style>
