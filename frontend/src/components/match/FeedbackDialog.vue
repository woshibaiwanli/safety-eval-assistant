<script setup lang="ts">
import { computed, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import { getErrorMessage, toApiError } from '@/api/http';
import { submitFeedback } from '@/api/retrieval';
import type { FeedbackReason, FeedbackRequest, SearchItem } from '@/types/retrieval';
import { FEEDBACK_REASON_OPTIONS } from '@/utils/retrieval';

const props = withDefaults(
  defineProps<{
    modelValue: boolean;
    item: SearchItem | null;
    retrievalLogId?: string | null;
  }>(),
  { retrievalLogId: null },
);

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void;
  (e: 'submitted', payload: { clauseId: string; reason: FeedbackReason; feedbackId: string }): void;
}>();

const reason = ref<FeedbackReason | ''>('');
const note = ref('');
const reasonError = ref('');
const noteError = ref('');
const formError = ref('');
const submitting = ref(false);

const selectedHint = computed(() => {
  if (!reason.value) {
    return '';
  }
  return FEEDBACK_REASON_OPTIONS.find((option) => option.value === reason.value)?.hint ?? '';
});

watch(
  () => props.modelValue,
  (visible) => {
    if (!visible) {
      return;
    }
    reason.value = '';
    note.value = '';
    reasonError.value = '';
    noteError.value = '';
    formError.value = '';
  },
);

function close(): void {
  if (submitting.value) {
    return;
  }
  emit('update:modelValue', false);
}

async function submit(): Promise<void> {
  if (submitting.value) {
    return;
  }
  reasonError.value = '';
  noteError.value = '';
  formError.value = '';
  const item = props.item;
  if (!item) {
    formError.value = '未选择候选条款，请关闭后重试';
    return;
  }
  if (!reason.value) {
    reasonError.value = '请选择反馈原因';
    return;
  }
  const trimmedNote = note.value.trim();
  if (trimmedNote.length > 500) {
    noteError.value = '备注不超过 500 个字符';
    return;
  }
  const payload: FeedbackRequest = {
    clauseId: item.clauseId,
    reason: reason.value,
  };
  if (trimmedNote) {
    payload.note = trimmedNote;
  }
  if (props.retrievalLogId) {
    payload.retrievalLogId = props.retrievalLogId;
  }
  submitting.value = true;
  try {
    const created = await submitFeedback(payload);
    ElMessage.success('感谢反馈，已进入候选池');
    emit('submitted', { clauseId: item.clauseId, reason: reason.value, feedbackId: created.feedbackId });
    emit('update:modelValue', false);
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.code === 'SAE-RET-1001' && apiError.fieldErrors && apiError.fieldErrors.length > 0) {
      for (const fieldError of apiError.fieldErrors) {
        const text = fieldError.reason || '输入不合法';
        if (fieldError.field === 'reason') {
          reasonError.value = text;
        } else if (fieldError.field === 'note') {
          noteError.value = text;
        } else {
          formError.value = `${fieldError.field}：${text}`;
        }
      }
      return;
    }
    if (apiError.code === 'SAE-RET-2001') {
      formError.value = apiError.detail || '条款或检索记录不存在，可能已被删除，请刷新后重试';
      return;
    }
    formError.value = getErrorMessage(err);
  } finally {
    submitting.value = false;
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="反馈候选条款"
    width="540px"
    :close-on-click-modal="false"
    :close-on-press-escape="!submitting"
    :show-close="!submitting"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <div
      v-if="item"
      class="feedback-dialog__target"
    >
      <span class="feedback-dialog__clause-no">{{ item.clauseNo }}</span>
      <span class="feedback-dialog__title">{{ item.title || '（无标题）' }}</span>
      <span class="feedback-dialog__standard">{{ item.standardNo }} · {{ item.versionLabel }}</span>
    </div>

    <div class="feedback-dialog__label">
      反馈原因 <span class="feedback-dialog__required">*</span>
    </div>
    <el-radio-group
      v-model="reason"
      class="feedback-dialog__reasons"
    >
      <el-radio
        v-for="option in FEEDBACK_REASON_OPTIONS"
        :key="option.value"
        :value="option.value"
        class="feedback-dialog__reason"
      >
        <span class="feedback-dialog__reason-label">{{ option.label }}</span>
        <span class="feedback-dialog__reason-hint">{{ option.hint }}</span>
      </el-radio>
    </el-radio-group>
    <div
      v-if="selectedHint"
      class="feedback-dialog__selected-hint"
    >
      已选原因：{{ selectedHint }}
    </div>
    <div
      v-if="reasonError"
      class="feedback-dialog__error"
    >
      {{ reasonError }}
    </div>

    <div class="feedback-dialog__label feedback-dialog__label--note">
      备注（选填）
    </div>
    <el-input
      v-model="note"
      type="textarea"
      :rows="3"
      maxlength="500"
      show-word-limit
      resize="none"
      placeholder="可补充说明，例如：条款号与 PDF 原文不一致、行业不适用等（不超过 500 字）"
    />
    <div
      v-if="noteError"
      class="feedback-dialog__error"
    >
      {{ noteError }}
    </div>
    <el-alert
      v-if="formError"
      class="feedback-dialog__alert"
      type="error"
      :closable="false"
      show-icon
      :title="formError"
    />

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
        @click="submit"
      >
        提交反馈
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.feedback-dialog__target {
  display: flex;
  flex-wrap: wrap;
  align-items: baseline;
  gap: 8px;
  padding: 8px 10px;
  margin-bottom: 14px;
  background: var(--sa-bg-page);
  border: 1px solid var(--sa-border);
  border-radius: 4px;
}

.feedback-dialog__clause-no {
  font-family: 'JetBrains Mono', 'Consolas', 'Courier New', monospace;
  font-weight: 700;
  color: var(--sa-text-primary);
}

.feedback-dialog__title {
  font-weight: 600;
  color: var(--sa-text-primary);
}

.feedback-dialog__standard {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.feedback-dialog__label {
  margin-bottom: 6px;
  font-size: 13px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.feedback-dialog__label--note {
  margin-top: 14px;
}

.feedback-dialog__required {
  color: var(--sa-danger);
}

.feedback-dialog__reasons {
  display: flex;
  flex-direction: column;
  align-items: flex-start;
  gap: 6px;
}

.feedback-dialog__reason {
  height: auto;
  margin-right: 0;
  align-items: flex-start;
}

.feedback-dialog__reason-label {
  font-weight: 600;
  color: var(--sa-text-primary);
}

.feedback-dialog__reason-hint {
  margin-left: 8px;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.feedback-dialog__selected-hint {
  margin-top: 6px;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.feedback-dialog__error {
  margin-top: 4px;
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-danger);
}

.feedback-dialog__alert {
  margin-top: 12px;
}
</style>
