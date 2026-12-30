<script setup lang="ts">
import { reactive, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import { toApiError } from '@/api/http';
import { applyTags } from '@/api/kb';
import type { ApplyTagsResult } from '@/types/kb';
import { cleanTags } from '@/utils/kb';

const props = withDefaults(
  defineProps<{
    modelValue: boolean;
    versionId: string;
    defaultIndustryCode?: string;
    tagOptions?: string[];
  }>(),
  { defaultIndustryCode: '', tagOptions: () => [] },
);

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void;
  (e: 'saved', result: ApplyTagsResult): void;
  (e: 'stale'): void;
}>();

const submitting = ref(false);
const formError = ref('');
const formTraceId = ref('');
const fieldErrors = ref<Record<string, string>>({});

const form = reactive({
  domainTags: [] as string[],
  industryCode: '',
  overwrite: false,
});

function resetForm(): void {
  form.domainTags = [];
  form.industryCode = props.defaultIndustryCode ?? '';
  form.overwrite = false;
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

function close(): void {
  emit('update:modelValue', false);
}

async function submit(): Promise<void> {
  formError.value = '';
  formTraceId.value = '';
  const errors: Record<string, string> = {};
  const tags = cleanTags(form.domainTags);
  if (tags.length === 0) {
    errors.domainTags = '请至少选择一个领域标签';
  } else if (tags.length > 20) {
    errors.domainTags = '领域标签最多 20 个';
  } else {
    const tooLong = tags.find((tag) => tag.length > 32);
    if (tooLong) {
      errors.domainTags = `领域标签「${tooLong.slice(0, 12)}…」超过 32 个字符`;
    }
  }
  const industryCode = form.industryCode.trim();
  if (industryCode.length > 64) {
    errors.industryCode = '行业代码不超过 64 个字符';
  }
  fieldErrors.value = errors;
  if (Object.keys(errors).length > 0) {
    return;
  }
  submitting.value = true;
  try {
    const result = await applyTags(props.versionId, {
      domainTags: tags,
      industryCode: industryCode || undefined,
      overwrite: form.overwrite,
    });
    ElMessage.success(`已更新 ${result.updated} 条条款的标签`);
    emit('saved', result);
    close();
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.code === 'SAE-KB-2003') {
      formError.value = apiError.detail || '版本已发布或不可编辑，无法批量设置标签';
      emit('stale');
      return;
    }
    if (apiError.code === 'SAE-KB-1004' && apiError.fieldErrors && apiError.fieldErrors.length > 0) {
      const mapped: Record<string, string> = {};
      const unknown: string[] = [];
      for (const item of apiError.fieldErrors) {
        const reason = item.reason || '输入不合法';
        if (item.field === 'domainTags' || item.field === 'industryCode') {
          mapped[item.field] = reason;
        } else {
          unknown.push(`${item.field}：${reason}`);
        }
      }
      fieldErrors.value = mapped;
      if (unknown.length > 0) {
        formError.value = unknown.join('；');
      }
      return;
    }
    formError.value = apiError.detail || apiError.title || '批量设置标签失败，请稍后重试';
    formTraceId.value = apiError.traceId ?? '';
  } finally {
    submitting.value = false;
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="批量设置标签"
    width="600px"
    :close-on-click-modal="false"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <el-alert
      v-if="formError"
      class="tags__alert"
      type="error"
      :closable="false"
      show-icon
      :title="formError"
      :description="formTraceId ? `traceId：${formTraceId}` : undefined"
    />

    <el-alert
      class="tags__alert"
      type="info"
      :closable="false"
      show-icon
      title="批量设置标签用于快速补齐草稿条款的领域标签；发布校验要求每条条款至少有一个领域标签。"
    />

    <el-form
      label-width="110px"
      @submit.prevent="submit"
    >
      <el-form-item
        label="领域标签"
        required
        :error="fieldErrors.domainTags"
      >
        <el-select
          v-model="form.domainTags"
          class="full-width"
          multiple
          filterable
          allow-create
          default-first-option
          :reserve-keyword="false"
          placeholder="选择或输入后回车创建，例如：消防与应急"
        >
          <el-option
            v-for="tag in tagOptions"
            :key="tag"
            :label="tag"
            :value="tag"
          />
        </el-select>
        <div class="form-hint">
          最多 20 个，每个不超过 32 个字符。
        </div>
      </el-form-item>
      <el-form-item
        label="行业代码"
        :error="fieldErrors.industryCode"
      >
        <el-input
          v-model="form.industryCode"
          maxlength="64"
          placeholder="留空表示不修改；填写后将同时更新命中条款的行业代码"
        />
      </el-form-item>
      <el-form-item label="覆盖策略">
        <el-checkbox v-model="form.overwrite">
          覆盖已有标签
        </el-checkbox>
        <div class="form-hint form-hint--block">
          {{ form.overwrite ? '覆盖：所有条款的领域标签都会替换为上面的标签。' : '不覆盖：仅补充当前没有领域标签的条款，已有标签的条款保持不变。' }}
        </div>
      </el-form-item>
    </el-form>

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
        确认应用
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.tags__alert {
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

.form-hint--block {
  width: 100%;
}
</style>
