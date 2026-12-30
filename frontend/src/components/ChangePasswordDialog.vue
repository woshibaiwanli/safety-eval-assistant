<script setup lang="ts">
import { computed, reactive, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
import type { FormInstance, FormRules } from 'element-plus';
import { useAuthStore } from '@/stores/auth';
import { mapChangePasswordError } from '@/utils/authErrors';
import { evaluatePasswordRules, validatePassword } from '@/utils/passwordPolicy';

const props = withDefaults(defineProps<{ modelValue: boolean; forced?: boolean }>(), { forced: false });

const emit = defineEmits<{
  (e: 'update:modelValue', value: boolean): void;
  (e: 'changed'): void;
  (e: 'logout'): void;
}>();

const auth = useAuthStore();
const formRef = ref<FormInstance>();
const form = reactive({ oldPassword: '', newPassword: '', confirmPassword: '' });
const submitting = ref(false);
const errorMessage = ref('');
const traceId = ref('');
const fieldErrors = ref<Record<string, string>>({});

const rules: FormRules = {
  oldPassword: [{ required: true, message: '请输入旧密码', trigger: 'blur' }],
  newPassword: [
    { required: true, message: '请输入新密码', trigger: 'blur' },
    {
      validator: (_rule, value, callback) => {
        const result = validatePassword({
          newPassword: String(value ?? ''),
          oldPassword: form.oldPassword,
          username: auth.user?.username,
        });
        if (result.valid) {
          callback();
        } else {
          callback(new Error(result.errors[0]));
        }
      },
      trigger: 'blur',
    },
  ],
  confirmPassword: [
    { required: true, message: '请再次输入新密码', trigger: 'blur' },
    {
      validator: (_rule, value, callback) => {
        if (value === form.newPassword) {
          callback();
        } else {
          callback(new Error('两次输入的新密码不一致'));
        }
      },
      trigger: 'blur',
    },
  ],
};

const ruleStates = computed(() =>
  evaluatePasswordRules({
    newPassword: form.newPassword,
    oldPassword: form.oldPassword,
    username: auth.user?.username,
    confirmPassword: form.confirmPassword,
  }),
);

function resetForm(): void {
  form.oldPassword = '';
  form.newPassword = '';
  form.confirmPassword = '';
  errorMessage.value = '';
  traceId.value = '';
  fieldErrors.value = {};
}

// 关闭时清空输入，避免下次打开残留上一次的密码
watch(
  () => props.modelValue,
  (visible) => {
    if (!visible) {
      resetForm();
    }
  },
);

function handleVisibleChange(visible: boolean): void {
  if (!visible && props.forced) {
    return;
  }
  emit('update:modelValue', visible);
}

async function submit(): Promise<void> {
  errorMessage.value = '';
  traceId.value = '';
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
    await auth.changePassword({ oldPassword: form.oldPassword, newPassword: form.newPassword });
    ElMessage.success('密码已修改');
    emit('update:modelValue', false);
    emit('changed');
  } catch (err) {
    const mapped = mapChangePasswordError(err);
    errorMessage.value = mapped.message;
    traceId.value = mapped.traceId ?? '';
    fieldErrors.value = mapped.fieldErrors;
  } finally {
    submitting.value = false;
  }
}
</script>

<template>
  <el-dialog
    :model-value="modelValue"
    title="修改密码"
    width="520px"
    :close-on-click-modal="false"
    :close-on-press-escape="false"
    :show-close="!forced"
    @update:model-value="handleVisibleChange"
  >
    <el-alert
      v-if="forced"
      class="change-password__notice"
      type="warning"
      :closable="false"
      show-icon
      title="首次登录或密码已被重置，请先修改密码后再使用系统"
    />

    <el-alert
      v-if="errorMessage"
      class="change-password__notice"
      type="error"
      :closable="false"
      show-icon
      :title="errorMessage"
      :description="traceId ? `traceId：${traceId}` : undefined"
    />

    <el-form
      ref="formRef"
      :model="form"
      :rules="rules"
      label-width="96px"
      @submit.prevent
    >
      <el-form-item
        label="旧密码"
        prop="oldPassword"
        :error="fieldErrors.oldPassword"
      >
        <el-input
          v-model="form.oldPassword"
          type="password"
          show-password
          autocomplete="current-password"
        />
      </el-form-item>
      <el-form-item
        label="新密码"
        prop="newPassword"
        :error="fieldErrors.newPassword"
      >
        <el-input
          v-model="form.newPassword"
          type="password"
          show-password
          autocomplete="new-password"
        />
      </el-form-item>
      <el-form-item
        label="确认新密码"
        prop="confirmPassword"
        :error="fieldErrors.confirmPassword"
      >
        <el-input
          v-model="form.confirmPassword"
          type="password"
          show-password
          autocomplete="new-password"
        />
      </el-form-item>
    </el-form>

    <ul class="password-rules">
      <li
        v-for="rule in ruleStates"
        :key="rule.key"
        :class="{ 'is-passed': rule.passed }"
      >
        <span class="password-rules__mark">{{ rule.passed ? '✓' : '·' }}</span>
        {{ rule.label }}
      </li>
    </ul>

    <template #footer>
      <div class="change-password__footer">
        <el-button
          v-if="forced"
          text
          @click="emit('logout')"
        >
          退出登录
        </el-button>
        <div class="change-password__buttons">
          <el-button
            v-if="!forced"
            :disabled="submitting"
            @click="handleVisibleChange(false)"
          >
            取消
          </el-button>
          <el-button
            type="primary"
            :loading="submitting"
            @click="submit"
          >
            确认修改
          </el-button>
        </div>
      </div>
    </template>
  </el-dialog>
</template>

<style scoped>
.change-password__notice {
  margin-bottom: 12px;
}

.password-rules {
  margin: 0 0 4px;
  padding-left: 96px;
  list-style: none;
  font-size: 12px;
  line-height: 20px;
  color: var(--sa-text-secondary);
}

.password-rules li.is-passed {
  color: var(--sa-success);
}

.password-rules__mark {
  display: inline-block;
  width: 12px;
}

.change-password__footer {
  display: flex;
  align-items: center;
  justify-content: space-between;
}

.change-password__buttons {
  display: flex;
  gap: 8px;
  margin-left: auto;
}
</style>
