<script setup lang="ts">
import { ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import { toApiError } from '@/api/http';
import { deactivatePreview, deactivateVersion, listDocuments } from '@/api/kb';
import type {
  DeactivateAction,
  DeactivatePreview,
  DeactivateResult,
  StandardVersion,
} from '@/types/kb';
import { formatDeactivateAction, formatVersionStatus } from '@/utils/kb';

const props = withDefaults(
  defineProps<{ modelValue: boolean; version?: StandardVersion | null; documentName?: string }>(),
  { version: null, documentName: '' },
);

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void;
  (e: 'done', result: DeactivateResult): void;
  /** 版本状态已变化（例如已不是生效中的当前版本），父组件负责刷新 */
  (e: 'stale'): void;
}>();

interface Candidate {
  versionId: string;
  label: string;
}

const action = ref<DeactivateAction>('DEPRECATE');
const supersededByVersionId = ref('');
const reason = ref('');

const candidates = ref<Candidate[]>([]);
const candidatesLoading = ref(false);
const candidatesError = ref('');

const preview = ref<DeactivatePreview | null>(null);
const previewing = ref(false);
const deactivating = ref(false);
const formError = ref('');
const formTraceId = ref('');
const fieldErrors = ref<Record<string, string>>({});


function resetForm(): void {
  action.value = 'DEPRECATE';
  supersededByVersionId.value = '';
  reason.value = '';
  preview.value = null;
  previewing.value = false;
  deactivating.value = false;
  formError.value = '';
  formTraceId.value = '';
  fieldErrors.value = {};
  candidates.value = [];
  candidatesError.value = '';
}

/** 候选替代版本：其他仍处于生效中的当前版本（逐个标准取 currentVersion，标准数量少，可接受） */
async function loadCandidates(): Promise<void> {
  const currentVersionId = props.version?.versionId ?? '';
  candidatesLoading.value = true;
  candidatesError.value = '';
  try {
    const list: Candidate[] = [];
    let page = 1;
    let totalPages = 1;
    do {
      const result = await listDocuments({ page, pageSize: 50 });
      totalPages = result.totalPages ?? 1;
      for (const doc of result.items ?? []) {
        const current = doc.currentVersion;
        if (
          current &&
          current.effectStatus === 'EFFECTIVE' &&
          current.isCurrent &&
          current.versionId !== currentVersionId
        ) {
          list.push({
            versionId: current.versionId,
            label: `${doc.name}（${doc.standardNo}） · ${current.versionLabel}`,
          });
        }
      }
      page += 1;
    } while (page <= totalPages && page <= 20);
    candidates.value = list;
    if (action.value === 'SUPERSEDE' && list.length === 0) {
      candidatesError.value = '没有其他处于生效中的已发布版本可作为替代版本';
    }
  } catch (err) {
    candidatesError.value = toApiError(err).detail || '加载可替代版本失败';
  } finally {
    candidatesLoading.value = false;
  }
}

watch(
  () => props.modelValue,
  (visible) => {
    if (visible) {
      resetForm();
      void loadCandidates();
    }
  },
);

// 切换操作或替代版本后，旧预览令牌不再匹配，回到第一步重新预览
watch([action, supersededByVersionId], () => {
  if (preview.value) {
    preview.value = null;
    reason.value = '';
  }
  fieldErrors.value = {};
});

function close(): void {
  emit('update:modelValue', false);
}

async function requestPreview(): Promise<void> {
  const version = props.version;
  if (!version) {
    return;
  }
  formError.value = '';
  formTraceId.value = '';
  fieldErrors.value = {};
  if (action.value === 'SUPERSEDE' && !supersededByVersionId.value) {
    fieldErrors.value = { supersededByVersionId: '请选择替代版本' };
    return;
  }
  previewing.value = true;
  try {
    preview.value = await deactivatePreview(version.versionId, {
      action: action.value,
      supersededByVersionId: action.value === 'SUPERSEDE' ? supersededByVersionId.value : undefined,
    });
    reason.value = '';
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.code === 'SAE-KB-1004' && apiError.fieldErrors && apiError.fieldErrors.length > 0) {
      const mapped: Record<string, string> = {};
      for (const item of apiError.fieldErrors) {
        mapped[item.field] = item.reason || '输入不合法';
      }
      fieldErrors.value = mapped;
      return;
    }
    if (apiError.code === 'SAE-KB-2003') {
      formError.value = apiError.detail || '当前版本不是生效中的版本，无法停用';
      emit('stale');
      return;
    }
    formError.value = apiError.detail || apiError.title || '预览失败，请稍后重试';
    formTraceId.value = apiError.traceId ?? '';
  } finally {
    previewing.value = false;
  }
}

async function confirmDeactivate(): Promise<void> {
  const version = props.version;
  const currentPreview = preview.value;
  if (!version || !currentPreview) {
    return;
  }
  formError.value = '';
  formTraceId.value = '';
  const trimmedReason = reason.value.trim();
  if (!trimmedReason) {
    fieldErrors.value = { reason: '请填写停用原因' };
    return;
  }
  if (trimmedReason.length > 500) {
    fieldErrors.value = { reason: '停用原因不超过 500 个字符' };
    return;
  }
  fieldErrors.value = {};
  deactivating.value = true;
  try {
    const result = await deactivateVersion(version.versionId, {
      confirmToken: currentPreview.confirmToken,
      reason: trimmedReason,
      action: action.value,
      supersededByVersionId: action.value === 'SUPERSEDE' ? supersededByVersionId.value : undefined,
    });
    ElMessage.success(action.value === 'SUPERSEDE' ? '版本已标记为已被替代' : '版本已废止');
    emit('done', result);
    close();
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.code === 'SAE-KB-2007') {
      preview.value = null;
      formError.value = '确认令牌已失效或与预览不一致，请重新预览受影响范围后再确认';
      return;
    }
    if (apiError.code === 'SAE-KB-2003') {
      preview.value = null;
      formError.value = apiError.detail || '当前版本不是生效中的版本，无法停用';
      emit('stale');
      return;
    }
    if (apiError.code === 'SAE-KB-1004' && apiError.fieldErrors && apiError.fieldErrors.length > 0) {
      const mapped: Record<string, string> = {};
      for (const item of apiError.fieldErrors) {
        mapped[item.field] = item.reason || '输入不合法';
      }
      fieldErrors.value = mapped;
      return;
    }
    formError.value = apiError.detail || apiError.title || '停用失败，请稍后重试';
    formTraceId.value = apiError.traceId ?? '';
  } finally {
    deactivating.value = false;
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="停用 / 替代版本"
    width="720px"
    :close-on-click-modal="false"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <el-alert
      v-if="formError"
      class="deactivate__alert"
      type="error"
      :closable="false"
      show-icon
      :title="formError"
      :description="formTraceId ? `traceId：${formTraceId}` : undefined"
    />

    <div
      v-if="version"
      class="deactivate__meta"
    >
      <el-tag
        v-if="version.isCustomUnverified"
        size="small"
        type="warning"
      >
        未官方核验
      </el-tag>
      <span class="deactivate__doc">{{ documentName || `标准 #${version.documentId}` }}</span>
      <span class="deactivate__version">{{ version.versionLabel }}（v{{ version.versionNo }}）</span>
    </div>

    <el-alert
      class="deactivate__alert"
      type="warning"
      :closable="false"
      show-icon
      title="停用后该版本条款与切片默认不再返回给评估员，但历史引用仍可追溯；已生效的发布不可撤销，如确需恢复请新建版本重新发布。"
    />

    <template v-if="!preview">
      <el-form
        label-width="110px"
        @submit.prevent="requestPreview"
      >
        <el-form-item
          label="处理方式"
          required
        >
          <el-radio-group v-model="action">
            <el-radio value="DEPRECATE">
              废止（不再有替代版本）
            </el-radio>
            <el-radio value="SUPERSEDE">
              被替代（由另一生效版本接替）
            </el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item
          v-if="action === 'SUPERSEDE'"
          label="替代版本"
          required
          :error="fieldErrors.supersededByVersionId || candidatesError"
        >
          <el-select
            v-model="supersededByVersionId"
            class="full-width"
            :loading="candidatesLoading"
            clearable
            placeholder="选择替代该版本的生效版本"
            no-data-text="没有其他生效中的已发布版本"
          >
            <el-option
              v-for="item in candidates"
              :key="item.versionId"
              :label="item.label"
              :value="item.versionId"
            />
          </el-select>
          <div class="form-hint">
            仅列出其他标准当前生效（EFFECTIVE 且为当前版本）的版本。
          </div>
        </el-form-item>
      </el-form>
    </template>

    <template v-else>
      <el-descriptions
        :column="2"
        border
        class="deactivate__preview"
      >
        <el-descriptions-item label="处理方式">
          {{ formatDeactivateAction(preview.action) }}
        </el-descriptions-item>
        <el-descriptions-item label="停用后版本状态">
          {{ formatVersionStatus(preview.effectStatusAfter) }}
        </el-descriptions-item>
        <el-descriptions-item label="受影响问题单">
          {{ preview.affectedIssues }} 条
        </el-descriptions-item>
        <el-descriptions-item label="受影响台账">
          {{ preview.affectedInLedger }} 条
        </el-descriptions-item>
        <el-descriptions-item
          v-if="preview.sample.length > 0"
          label="示例"
          :span="2"
        >
          {{ preview.sample.map((item) => String(item)).join('、') }}
        </el-descriptions-item>
      </el-descriptions>

      <p class="deactivate__note">
        当前版本尚未接入问题单与整改台账，受影响数量在 M2 恒为 0；停用后该版本条款与切片默认不再返回，但历史引用仍可追溯。
      </p>

      <div
        v-if="preview.warnings.length > 0"
        class="deactivate__warnings"
      >
        <el-alert
          v-for="(warning, index) in preview.warnings"
          :key="index"
          type="warning"
          :closable="false"
          show-icon
          :title="warning"
        />
      </div>

      <el-form
        label-width="110px"
        @submit.prevent="confirmDeactivate"
      >
        <el-form-item
          label="停用原因"
          required
          :error="fieldErrors.reason"
        >
          <el-input
            v-model="reason"
            type="textarea"
            :rows="3"
            maxlength="500"
            show-word-limit
            placeholder="请填写停用原因（必填），例如：已被 2026 版替代"
          />
        </el-form-item>
      </el-form>
    </template>

    <template #footer>
      <template v-if="!preview">
        <el-button
          :disabled="previewing"
          @click="close"
        >
          取消
        </el-button>
        <el-button
          type="primary"
          :loading="previewing"
          @click="requestPreview"
        >
          预览受影响范围
        </el-button>
      </template>
      <template v-else>
        <el-button
          :disabled="deactivating"
          @click="preview = null"
        >
          返回修改
        </el-button>
        <el-button
          type="danger"
          :loading="deactivating"
          @click="confirmDeactivate"
        >
          {{ action === 'SUPERSEDE' ? '确认替代' : '确认废止' }}
        </el-button>
      </template>
    </template>
  </el-dialog>
</template>

<style scoped>
.deactivate__alert {
  margin-bottom: 12px;
}

.deactivate__meta {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
}

.deactivate__doc {
  font-weight: 600;
  color: var(--sa-text-primary);
}

.deactivate__version {
  color: var(--sa-text-secondary);
}

.deactivate__preview {
  margin-bottom: 8px;
}

.deactivate__note {
  margin: 0 0 12px;
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-secondary);
}

.deactivate__warnings {
  display: flex;
  flex-direction: column;
  gap: 8px;
  margin-bottom: 12px;
}

.full-width {
  width: 100%;
}

.form-hint {
  margin-top: 4px;
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-secondary);
}
</style>
