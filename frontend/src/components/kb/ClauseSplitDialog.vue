<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import { toApiError } from '@/api/http';
import { splitClause } from '@/api/kb';
import type { ClauseSplitResult, KbClause } from '@/types/kb';

const props = withDefaults(defineProps<{ modelValue: boolean; clause?: KbClause | null }>(), { clause: null });

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void;
  (e: 'saved', result: ClauseSplitResult): void;
  (e: 'conflict'): void;
  (e: 'stale'): void;
}>();

const submitting = ref(false);
const formError = ref('');
const formTraceId = ref('');
const fieldErrors = ref<Record<string, string>>({});
const splitAt = ref<number | null>(null);
const newClauseNo = ref('');
const newTitle = ref('');

const originalText = computed(() => props.clause?.textContent ?? '');
const textLength = computed(() => originalText.value.length);
const maxSplit = computed(() => Math.max(1, textLength.value - 1));
const tooShort = computed(() => textLength.value < 2);

const frontText = computed(() => (splitAt.value === null ? '' : originalText.value.slice(0, splitAt.value)));
const backText = computed(() => (splitAt.value === null ? '' : originalText.value.slice(splitAt.value)));
const frontTrimmed = computed(() => frontText.value.trim());
const backTrimmed = computed(() => backText.value.trim());
const edgeWarning = computed(() => {
  if (splitAt.value === null) {
    return '';
  }
  if (!frontTrimmed.value) {
    return '拆分点过于靠边：前半部分为空，请增大拆分点';
  }
  if (!backTrimmed.value) {
    return '拆分点过于靠边：后半部分为空，请减小拆分点';
  }
  return '';
});

/** 推荐拆分点：优先在中间的句号/分号/换行处断开，找不到就取中点 */
function suggestSplitPoint(text: string): number | null {
  const len = text.length;
  if (len < 2) {
    return null;
  }
  const mid = Math.floor(len / 2);
  const low = Math.max(1, Math.floor(len * 0.25));
  const high = Math.min(len - 1, Math.ceil(len * 0.75));
  let best: number | null = null;
  let bestDistance = Number.MAX_SAFE_INTEGER;
  for (let i = low; i <= high; i += 1) {
    const ch = text[i - 1];
    if (ch === '\n' || ch === '。' || ch === '；' || ch === ';') {
      const distance = Math.abs(i - mid);
      if (distance < bestDistance) {
        best = i;
        bestDistance = distance;
      }
    }
  }
  return best ?? mid;
}

function resetForm(): void {
  const clause = props.clause;
  splitAt.value = clause ? suggestSplitPoint(clause.textContent ?? '') : null;
  const baseNo = clause?.clauseNo ?? '';
  newClauseNo.value = baseNo ? `${baseNo}-1`.slice(0, 64) : '';
  newTitle.value = '';
  formError.value = '';
  formTraceId.value = '';
  fieldErrors.value = {};
}

watch(
  () => props.modelValue,
  (visible) => {
    if (visible) {
      resetForm();
    }
  },
);

function handleSplitAtChange(value: number | undefined | null): void {
  splitAt.value = typeof value === 'number' && Number.isFinite(value) ? Math.round(value) : null;
  if (fieldErrors.value.splitAt) {
    fieldErrors.value = { ...fieldErrors.value, splitAt: '' };
  }
}

function close(): void {
  emit('update:modelValue', false);
}

async function submit(): Promise<void> {
  const clause = props.clause;
  if (!clause) {
    return;
  }
  formError.value = '';
  formTraceId.value = '';
  const errors: Record<string, string> = {};
  if (tooShort.value) {
    errors.splitAt = '原文过短（不足 2 个字符），无法拆分';
  } else if (splitAt.value === null || !Number.isInteger(splitAt.value) || splitAt.value < 1 || splitAt.value > maxSplit.value) {
    errors.splitAt = `拆分点必须是 1 到 ${maxSplit.value} 之间的整数`;
  } else if (!frontTrimmed.value || !backTrimmed.value) {
    errors.splitAt = '拆分点过于靠边：前半或后半为空';
  }
  const clauseNo = newClauseNo.value.trim();
  if (!clauseNo) {
    errors.newClauseNo = '请输入新条款号';
  } else if (clauseNo.length > 64) {
    errors.newClauseNo = '新条款号不超过 64 个字符';
  } else if (clauseNo === clause.clauseNo.trim()) {
    errors.newClauseNo = '新条款号不能与原条款号相同';
  }
  if (newTitle.value.trim().length > 200) {
    errors.newTitle = '新标题不超过 200 个字符';
  }
  fieldErrors.value = errors;
  if (Object.keys(errors).length > 0 || splitAt.value === null) {
    return;
  }
  submitting.value = true;
  try {
    const result = await splitClause(
      clause.clauseId,
      { splitAt: splitAt.value, newClauseNo: clauseNo, newTitle: newTitle.value.trim() },
      clause.version,
    );
    ElMessage.success(`已拆分为「${result.clause.clauseNo}」与「${result.newClause.clauseNo}」`);
    emit('saved', result);
    close();
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.code === 'SAE-KB-2005') {
      close();
      emit('conflict');
      return;
    }
    if (apiError.code === 'SAE-KB-2003') {
      formError.value = apiError.detail || '版本已发布或不可编辑，无法拆分条款';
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
    formError.value = apiError.detail || apiError.title || '拆分失败，请稍后重试';
    formTraceId.value = apiError.traceId ?? '';
  } finally {
    submitting.value = false;
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="拆分条款"
    width="860px"
    :close-on-click-modal="false"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <el-alert
      v-if="formError"
      class="split__alert"
      type="error"
      :closable="false"
      show-icon
      :title="formError"
      :description="formTraceId ? `traceId：${formTraceId}` : undefined"
    />

    <template v-if="clause">
      <div class="split__meta">
        <el-tag
          size="small"
          effect="plain"
        >
          {{ clause.clauseNo }}
        </el-tag>
        <span class="split__title">{{ clause.title || '（无标题）' }}</span>
        <span class="split__length">原文共 {{ textLength }} 字</span>
      </div>

      <div class="split__field">
        <div class="split__label">
          条款原文
        </div>
        <pre class="split__origin">{{ originalText }}</pre>
      </div>

      <div class="split__controls">
        <div class="split__control">
          <div class="split__label">
            拆分点（第 N 个字符之后断开）
          </div>
          <el-input-number
            :model-value="splitAt ?? undefined"
            :min="1"
            :max="maxSplit"
            :step="1"
            step-strictly
            :disabled="tooShort"
            @update:model-value="handleSplitAtChange"
          />
          <span class="split__hint">范围 1 ~ {{ maxSplit }}</span>
        </div>
        <div class="split__control split__control--grow">
          <div class="split__label">
            新条款号（必填）
          </div>
          <el-input
            v-model="newClauseNo"
            maxlength="64"
            placeholder="例如：原条款号 + -1"
            :class="{ 'is-error': fieldErrors.newClauseNo }"
          />
        </div>
        <div class="split__control split__control--grow">
          <div class="split__label">
            新条款标题（可选）
          </div>
          <el-input
            v-model="newTitle"
            maxlength="200"
            placeholder="默认留空"
            :class="{ 'is-error': fieldErrors.newTitle }"
          />
        </div>
      </div>

      <div
        v-if="fieldErrors.splitAt || fieldErrors.newClauseNo || fieldErrors.newTitle"
        class="split__errors"
      >
        <div v-if="fieldErrors.splitAt">
          拆分点：{{ fieldErrors.splitAt }}
        </div>
        <div v-if="fieldErrors.newClauseNo">
          新条款号：{{ fieldErrors.newClauseNo }}
        </div>
        <div v-if="fieldErrors.newTitle">
          新标题：{{ fieldErrors.newTitle }}
        </div>
      </div>

      <el-alert
        v-if="tooShort"
        class="split__alert"
        type="warning"
        :closable="false"
        show-icon
        title="原文过短，无法拆分"
      />
      <el-alert
        v-else-if="edgeWarning"
        class="split__alert"
        type="warning"
        :closable="false"
        show-icon
        :title="edgeWarning"
      />

      <div class="split__preview">
        <div class="split__preview-col">
          <div class="split__preview-head">
            前半部分（保留原条款号 <strong>{{ clause.clauseNo }}</strong>，{{ frontTrimmed.length }} 字）
          </div>
          <pre class="split__preview-text split__preview-text--front">{{ frontTrimmed || '（空）' }}</pre>
        </div>
        <div class="split__preview-col">
          <div class="split__preview-head">
            后半部分（新条款号 <strong>{{ newClauseNo.trim() || '未填写' }}</strong>，{{ backTrimmed.length }} 字）
          </div>
          <pre class="split__preview-text split__preview-text--back">{{ backTrimmed || '（空）' }}</pre>
        </div>
      </div>
      <p class="split__note">
        拆分后前后两段都会去掉首尾空白；原条款保留原文锚点，新条款不继承锚点，标签复制自原条款。
      </p>
    </template>

    <template #footer>
      <el-button
        :disabled="submitting"
        @click="close"
      >
        取消
      </el-button>
      <el-button
        type="primary"
        :loading="submitting"
        :disabled="tooShort"
        @click="submit"
      >
        确认拆分
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.split__alert {
  margin-bottom: 12px;
}

.split__meta {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-bottom: 12px;
}

.split__title {
  font-weight: 500;
  color: var(--sa-text-primary);
}

.split__length {
  margin-left: auto;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.split__field {
  margin-bottom: 12px;
}

.split__label {
  margin-bottom: 4px;
  font-size: 13px;
  color: var(--sa-text-secondary);
}

.split__origin {
  margin: 0;
  padding: 10px 12px;
  max-height: 150px;
  overflow: auto;
  font-family: inherit;
  font-size: 13px;
  line-height: 21px;
  white-space: pre-wrap;
  word-break: break-word;
  background: var(--sa-bg-page);
  border: 1px solid var(--sa-border);
  border-radius: 6px;
}

.split__controls {
  display: flex;
  align-items: flex-start;
  gap: 12px;
  margin-bottom: 8px;
}

.split__control {
  display: flex;
  flex-direction: column;
}

.split__control--grow {
  flex: 1;
  min-width: 0;
}

.split__hint {
  margin-top: 2px;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.split__errors {
  margin-bottom: 8px;
  font-size: 12px;
  line-height: 20px;
  color: var(--sa-danger);
}

.split__preview {
  display: flex;
  gap: 12px;
  margin-top: 12px;
}

.split__preview-col {
  flex: 1;
  min-width: 0;
}

.split__preview-head {
  margin-bottom: 4px;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.split__preview-text {
  margin: 0;
  padding: 10px 12px;
  height: 150px;
  overflow: auto;
  font-family: inherit;
  font-size: 13px;
  line-height: 21px;
  white-space: pre-wrap;
  word-break: break-word;
  border-radius: 6px;
  border: 1px solid var(--sa-border);
}

.split__preview-text--front {
  background: var(--sa-original-bg);
  border-color: var(--sa-original-border);
}

.split__preview-text--back {
  background: var(--sa-rule-bg);
  border-color: var(--sa-rule-border);
}

.split__note {
  margin: 12px 0 0;
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-secondary);
}
</style>
