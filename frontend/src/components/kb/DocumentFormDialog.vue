<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import type { FormInstance, FormRules } from 'element-plus';
import { toApiError } from '@/api/http';
import { createDocument, updateDocument, type UpdateDocumentPayload } from '@/api/kb';
import type { SourceType, StandardDocument } from '@/types/kb';

const props = withDefaults(defineProps<{ modelValue: boolean; document?: StandardDocument | null }>(), {
  document: null,
});

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void;
  (e: 'saved', document: StandardDocument): void;
  /** 409 题录已被他人修改（父组件负责刷新） */
  (e: 'conflict'): void;
}>();

const isEdit = computed(() => props.document !== null);
const title = computed(() => (isEdit.value ? '编辑标准题录' : '新建标准题录'));

const formRef = ref<FormInstance>();
const submitting = ref(false);
const formError = ref('');
const formTraceId = ref('');
const fieldErrors = ref<Record<string, string>>({});

const form = reactive({
  name: '',
  standardNo: '',
  sourceType: 'OFFICIAL' as SourceType,
  issuingBody: '',
  publishDate: null as string | null,
  effectiveDate: null as string | null,
  standardLevel: '',
  industryCode: '',
  scope: '',
  sourceUrl: '',
});

const rules: FormRules = {
  name: [
    { required: true, message: '请输入标准名称', trigger: 'blur' },
    { max: 255, message: '名称不超过 255 个字符', trigger: 'blur' },
  ],
  standardNo: [
    { required: true, message: '请输入标准编号', trigger: 'blur' },
    { max: 64, message: '标准编号不超过 64 个字符', trigger: 'blur' },
  ],
  sourceType: [{ required: true, message: '请选择来源类型', trigger: 'change' }],
  sourceUrl: [{ max: 500, message: '来源链接不超过 500 个字符', trigger: 'blur' }],
};

function resetForm(): void {
  const doc = props.document;
  form.name = doc?.name ?? '';
  form.standardNo = doc?.standardNo ?? '';
  form.sourceType = doc?.sourceType ?? 'OFFICIAL';
  form.issuingBody = doc?.issuingBody ?? '';
  form.publishDate = doc?.publishDate ?? null;
  form.effectiveDate = doc?.effectiveDate ?? null;
  form.standardLevel = doc?.standardLevel ?? '';
  form.industryCode = doc?.industryCode ?? '';
  form.scope = doc?.scope ?? '';
  form.sourceUrl = doc?.sourceUrl ?? '';
  formError.value = '';
  formTraceId.value = '';
  fieldErrors.value = {};
}

watch(
  () => props.modelValue,
  (visible) => {
    if (visible) {
      resetForm();
      formRef.value?.clearValidate();
    }
  },
);

function close(): void {
  emit('update:modelValue', false);
}

function setDate(field: 'publishDate' | 'effectiveDate', value: unknown): void {
  form[field] = typeof value === 'string' && value ? value : null;
}

function mapFieldErrors(errors: { field: string; reason: string }[] | undefined): Record<string, string> {
  const mapped: Record<string, string> = {};
  for (const item of errors ?? []) {
    mapped[item.field] = item.reason || '输入不合法';
  }
  return mapped;
}

async function submit(): Promise<void> {
  formError.value = '';
  formTraceId.value = '';
  fieldErrors.value = {};
  const formEl = formRef.value;
  if (formEl) {
    const valid = await formEl.validate().catch(() => false);
    if (!valid) {
      return;
    }
  }
  submitting.value = true;
  try {
    let saved: StandardDocument;
    if (isEdit.value && props.document) {
      // PATCH 语义：字段传值即改；日期字段不支持清空，空值不传
      const payload: UpdateDocumentPayload = {
        name: form.name.trim(),
        standardNo: form.standardNo.trim(),
        issuingBody: form.issuingBody.trim(),
        standardLevel: form.standardLevel.trim(),
        industryCode: form.industryCode.trim(),
        scope: form.scope.trim(),
        sourceUrl: form.sourceUrl.trim(),
      };
      if (form.publishDate) {
        payload.publishDate = form.publishDate;
      }
      if (form.effectiveDate) {
        payload.effectiveDate = form.effectiveDate;
      }
      saved = await updateDocument(props.document.documentId, payload, props.document.version);
      ElMessage.success('题录已保存');
    } else {
      saved = await createDocument({
        name: form.name.trim(),
        standardNo: form.standardNo.trim(),
        sourceType: form.sourceType,
        issuingBody: form.issuingBody.trim(),
        publishDate: form.publishDate || null,
        effectiveDate: form.effectiveDate || null,
        standardLevel: form.standardLevel.trim(),
        industryCode: form.industryCode.trim(),
        scope: form.scope.trim(),
        sourceUrl: form.sourceUrl.trim(),
      });
      ElMessage.success('标准题录已创建');
    }
    emit('saved', saved);
    close();
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.code === 'SAE-KB-2006') {
      close();
      emit('conflict');
      return;
    }
    if (apiError.code === 'SAE-KB-1002') {
      const mapped = mapFieldErrors(apiError.fieldErrors);
      fieldErrors.value = Object.keys(mapped).length > 0 ? mapped : { standardNo: apiError.detail || '标准编号已存在' };
      return;
    }
    if (apiError.code === 'SAE-KB-1004' && apiError.fieldErrors && apiError.fieldErrors.length > 0) {
      fieldErrors.value = mapFieldErrors(apiError.fieldErrors);
      return;
    }
    formError.value = apiError.detail || apiError.title || '保存失败，请稍后重试';
    formTraceId.value = apiError.traceId ?? '';
  } finally {
    submitting.value = false;
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    :title="title"
    width="680px"
    :close-on-click-modal="false"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <el-alert
      v-if="formError"
      class="doc-form__alert"
      type="error"
      :closable="false"
      show-icon
      :title="formError"
      :description="formTraceId ? `traceId：${formTraceId}` : undefined"
    />

    <el-form
      ref="formRef"
      :model="form"
      :rules="rules"
      label-width="100px"
      @submit.prevent="submit"
    >
      <el-form-item
        label="标准名称"
        prop="name"
        :error="fieldErrors.name"
      >
        <el-input
          v-model="form.name"
          maxlength="255"
          show-word-limit
          placeholder="例如：陆上风电评估演示标准（合成）"
        />
      </el-form-item>
      <el-form-item
        label="标准编号"
        prop="standardNo"
        :error="fieldErrors.standardNo"
      >
        <el-input
          v-model="form.standardNo"
          maxlength="64"
          placeholder="例如：SYN-LXFD-2026"
        />
      </el-form-item>
      <el-form-item
        label="来源类型"
        prop="sourceType"
        :error="fieldErrors.sourceType"
      >
        <template v-if="isEdit">
          <el-tag
            size="small"
            :type="form.sourceType === 'OFFICIAL' ? 'success' : 'warning'"
            effect="plain"
          >
            {{ form.sourceType === 'OFFICIAL' ? '官方标准' : '自定义标准' }}
          </el-tag>
          <span class="doc-form__hint">来源类型创建后不可修改</span>
        </template>
        <template v-else>
          <el-radio-group v-model="form.sourceType">
            <el-radio value="OFFICIAL">
              官方标准
            </el-radio>
            <el-radio value="CUSTOM">
              自定义标准
            </el-radio>
          </el-radio-group>
        </template>
      </el-form-item>
      <el-form-item
        v-if="form.sourceType === 'CUSTOM'"
        label=" "
      >
        <el-alert
          class="doc-form__alert doc-form__alert--inline"
          type="warning"
          :closable="false"
          show-icon
          title="自定义标准未经官方核验：发布后会带“未官方核验”标签，仅作演示/内部参考"
        />
      </el-form-item>
      <el-form-item
        label="发布机构"
        prop="issuingBody"
        :error="fieldErrors.issuingBody"
      >
        <el-input
          v-model="form.issuingBody"
          maxlength="128"
          placeholder="可选，例如：演示数据编制组（合成）"
        />
      </el-form-item>
      <el-form-item
        label="发布日期"
        prop="publishDate"
        :error="fieldErrors.publishDate"
      >
        <el-date-picker
          :model-value="form.publishDate ?? undefined"
          type="date"
          value-format="YYYY-MM-DD"
          placeholder="可选"
          @update:model-value="setDate('publishDate', $event)"
        />
      </el-form-item>
      <el-form-item
        label="实施日期"
        prop="effectiveDate"
        :error="fieldErrors.effectiveDate"
      >
        <el-date-picker
          :model-value="form.effectiveDate ?? undefined"
          type="date"
          value-format="YYYY-MM-DD"
          placeholder="可选"
          @update:model-value="setDate('effectiveDate', $event)"
        />
      </el-form-item>
      <el-form-item
        label="标准级别"
        prop="standardLevel"
        :error="fieldErrors.standardLevel"
      >
        <el-input
          v-model="form.standardLevel"
          maxlength="32"
          placeholder="可选，例如：国家标准 / 行业标准 / 企业标准 / DEMO"
        />
      </el-form-item>
      <el-form-item
        label="行业代码"
        prop="industryCode"
        :error="fieldErrors.industryCode"
      >
        <el-input
          v-model="form.industryCode"
          maxlength="64"
          placeholder="可选，例如：WIND_POWER"
        />
      </el-form-item>
      <el-form-item
        label="来源链接"
        prop="sourceUrl"
        :error="fieldErrors.sourceUrl"
      >
        <el-input
          v-model="form.sourceUrl"
          maxlength="500"
          placeholder="可选"
        />
      </el-form-item>
      <el-form-item
        label="适用范围"
        prop="scope"
        :error="fieldErrors.scope"
      >
        <el-input
          v-model="form.scope"
          type="textarea"
          :rows="2"
          maxlength="500"
          show-word-limit
          placeholder="可选，简述标准适用范围"
        />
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
        {{ isEdit ? '保存' : '创建' }}
      </el-button>
    </template>
  </el-dialog>
</template>

<style scoped>
.doc-form__alert {
  margin-bottom: 16px;
}

.doc-form__alert--inline {
  margin-bottom: 0;
}

.doc-form__hint {
  margin-left: 12px;
  font-size: 12px;
  color: var(--sa-text-secondary);
}
</style>
