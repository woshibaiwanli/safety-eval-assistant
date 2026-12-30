<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import type { FormInstance, FormRules } from 'element-plus';
import { toApiError } from '@/api/http';
import { createClause, updateClause } from '@/api/kb';
import type { KbClause, Mandatory } from '@/types/kb';
import { cleanTags, formatAnchorDetail, MANDATORY_OPTIONS } from '@/utils/kb';

const props = withDefaults(
  defineProps<{
    modelValue: boolean;
    /** create=新增；edit=编辑草稿条款；view=只读查看 */
    mode: 'create' | 'edit' | 'view';
    clause?: KbClause | null;
    versionId: string;
    defaultIndustryCode?: string;
    tagOptions?: string[];
  }>(),
  { clause: null, defaultIndustryCode: '', tagOptions: () => [] },
);

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void;
  (e: 'saved', clause: KbClause): void;
  /** 409 条款已被他人修改（父组件负责刷新） */
  (e: 'conflict'): void;
  /** 版本已非草稿或已不可编辑（父组件负责刷新） */
  (e: 'stale'): void;
}>();

const readonly = computed(() => props.mode === 'view');
const dialogTitle = computed(() => {
  if (props.mode === 'create') {
    return '新增条款';
  }
  return props.mode === 'edit' ? '编辑条款' : '条款详情';
});

const formRef = ref<FormInstance>();
const submitting = ref(false);
const formError = ref('');
const formTraceId = ref('');
const fieldErrors = ref<Record<string, string>>({});

const form = reactive({
  clauseNo: '',
  title: '',
  textContent: '',
  mandatory: 'UNSPECIFIED' as Mandatory,
  domainTags: [] as string[],
  industryCode: '',
});

const rules: FormRules = {
  clauseNo: [
    { required: true, message: '请输入条款号', trigger: 'blur' },
    { max: 64, message: '条款号不超过 64 个字符', trigger: 'blur' },
  ],
  textContent: [
    {
      validator: (_rule, value, callback) => {
        if (String(value ?? '').trim().length === 0) {
          callback(new Error('请输入条款正文'));
        } else {
          callback();
        }
      },
      trigger: 'blur',
    },
    { max: 20000, message: '条款正文不超过 20000 个字符', trigger: 'blur' },
  ],
  title: [{ max: 200, message: '标题不超过 200 个字符', trigger: 'blur' }],
  industryCode: [{ max: 64, message: '行业代码不超过 64 个字符', trigger: 'blur' }],
};

const anchorList = computed(() => props.clause?.anchors ?? []);

function resetForm(): void {
  const clause = props.clause;
  form.clauseNo = clause?.clauseNo ?? '';
  form.title = clause?.title ?? '';
  form.textContent = clause?.textContent ?? '';
  form.mandatory = clause?.mandatory ?? 'UNSPECIFIED';
  form.domainTags = [...(clause?.domainTags ?? [])];
  form.industryCode = clause?.industryCode ?? props.defaultIndustryCode ?? '';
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

function validateTags(tags: string[]): string | null {
  if (tags.length > 20) {
    return '领域标签最多 20 个';
  }
  const tooLong = tags.find((tag) => tag.length > 32);
  if (tooLong) {
    return `领域标签「${tooLong.slice(0, 12)}…」超过 32 个字符`;
  }
  return null;
}

async function submit(): Promise<void> {
  if (readonly.value) {
    return;
  }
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
  const tags = cleanTags(form.domainTags);
  const tagError = validateTags(tags);
  if (tagError) {
    fieldErrors.value = { domainTags: tagError };
    return;
  }
  const payload = {
    clauseNo: form.clauseNo.trim(),
    title: form.title.trim(),
    textContent: form.textContent,
    mandatory: form.mandatory,
    domainTags: tags,
    industryCode: form.industryCode.trim(),
  };
  submitting.value = true;
  try {
    let saved: KbClause;
    if (props.mode === 'create') {
      saved = await createClause(props.versionId, payload);
      ElMessage.success('条款已新增');
    } else if (props.mode === 'edit' && props.clause) {
      saved = await updateClause(props.clause.clauseId, payload, props.clause.version);
      ElMessage.success('条款已保存');
    } else {
      return;
    }
    emit('saved', saved);
    close();
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.code === 'SAE-KB-2005') {
      close();
      emit('conflict');
      return;
    }
    if (apiError.code === 'SAE-KB-2003') {
      formError.value = apiError.detail || '版本已发布或不可编辑，无法修改条款';
      emit('stale');
      return;
    }
    if (apiError.code === 'SAE-KB-1004' && apiError.fieldErrors && apiError.fieldErrors.length > 0) {
      const mapped: Record<string, string> = {};
      const unknown: string[] = [];
      for (const item of apiError.fieldErrors) {
        const reason = item.reason || '输入不合法';
        if (['clauseNo', 'title', 'textContent', 'mandatory', 'domainTags', 'industryCode'].includes(item.field)) {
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
    :title="dialogTitle"
    width="760px"
    :close-on-click-modal="false"
    @update:model-value="emit('update:modelValue', $event)"
  >
    <el-alert
      v-if="formError"
      class="clause-edit__alert"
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
      :disabled="readonly"
      label-width="96px"
      @submit.prevent="submit"
    >
      <div class="clause-edit__row">
        <el-form-item
          label="条款号"
          prop="clauseNo"
          :error="fieldErrors.clauseNo"
          class="clause-edit__col-no"
        >
          <el-input
            v-model="form.clauseNo"
            maxlength="64"
            placeholder="例如：第 12 条 / 5.2.1 / SYN-LXFD-04-001"
          />
        </el-form-item>
        <el-form-item
          label="强制属性"
          prop="mandatory"
          :error="fieldErrors.mandatory"
          class="clause-edit__col-mandatory"
        >
          <el-select
            v-model="form.mandatory"
            class="full-width"
          >
            <el-option
              v-for="item in MANDATORY_OPTIONS"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
        </el-form-item>
      </div>

      <el-form-item
        label="标题"
        prop="title"
        :error="fieldErrors.title"
      >
        <el-input
          v-model="form.title"
          maxlength="200"
          placeholder="可选，条款标题"
        />
      </el-form-item>

      <el-form-item
        label="条款正文"
        prop="textContent"
        :error="fieldErrors.textContent"
      >
        <el-input
          v-model="form.textContent"
          type="textarea"
          :rows="10"
          maxlength="20000"
          placeholder="条款原文逐字录入，不改字"
        />
      </el-form-item>

      <el-form-item
        label="领域标签"
        prop="domainTags"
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
          最多 20 个，每个不超过 32 个字符；用于检索与引用定位。
        </div>
      </el-form-item>

      <el-form-item
        label="行业代码"
        prop="industryCode"
        :error="fieldErrors.industryCode"
      >
        <el-input
          v-model="form.industryCode"
          maxlength="64"
          placeholder="默认取标准题录的行业代码"
        />
      </el-form-item>

      <el-form-item
        v-if="mode !== 'create'"
        label="原文锚点"
      >
        <div
          v-if="anchorList.length === 0"
          class="anchor-empty"
        >
          暂无原文锚点（不影响保存，发布校验会给出提示）
        </div>
        <ul
          v-else
          class="anchor-list"
        >
          <li
            v-for="(anchor, index) in anchorList"
            :key="index"
          >
            {{ formatAnchorDetail(anchor) }}
          </li>
        </ul>
      </el-form-item>
    </el-form>

    <template #footer>
      <template v-if="readonly">
        <el-button @click="close">
          关闭
        </el-button>
      </template>
      <template v-else>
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
          保存
        </el-button>
      </template>
    </template>
  </el-dialog>
</template>

<style scoped>
.clause-edit__alert {
  margin-bottom: 12px;
}

.clause-edit__row {
  display: flex;
  gap: 16px;
}

.clause-edit__col-no {
  flex: 1;
  min-width: 0;
}

.clause-edit__col-mandatory {
  width: 190px;
  flex-shrink: 0;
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

.anchor-list {
  margin: 0;
  padding-left: 18px;
  font-size: 13px;
  line-height: 22px;
  color: var(--sa-text-secondary);
}

.anchor-empty {
  font-size: 13px;
  color: var(--sa-text-secondary);
}
</style>
