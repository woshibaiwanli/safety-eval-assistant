<script setup lang="ts">
import { reactive, ref } from 'vue';
import { useRoute, useRouter } from 'vue-router';
import { ElMessage } from 'element-plus';
import type { FormInstance, FormRules } from 'element-plus';
import { useAuthStore } from '@/stores/auth';
import { useMetaStore } from '@/stores/meta';
import { mapLoginError } from '@/utils/authErrors';
import { safeRedirect } from '@/utils/redirect';

const route = useRoute();
const router = useRouter();
const auth = useAuthStore();
const meta = useMetaStore();

const formRef = ref<FormInstance>();
const form = reactive({ username: '', password: '' });
const submitting = ref(false);
const errorMessage = ref('');
const traceId = ref('');
const fieldErrors = ref<Record<string, string>>({});

const rules: FormRules = {
  username: [{ required: true, message: '请输入用户名', trigger: 'blur' }],
  password: [{ required: true, message: '请输入密码', trigger: 'blur' }],
};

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
    const user = await auth.login({ username: form.username.trim(), password: form.password });
    if (user.mustChangePassword) {
      // 进入布局后由不可关闭的改密对话框接管
      ElMessage.warning('首次登录或密码已被重置，请先修改密码');
      await router.replace({ name: 'projects' });
      return;
    }
    const redirect = safeRedirect(route.query.redirect);
    ElMessage.success(`欢迎，${user.displayName || user.username}`);
    await router.replace(redirect ?? { name: 'projects' });
  } catch (err) {
    const mapped = mapLoginError(err);
    errorMessage.value = mapped.message;
    traceId.value = mapped.traceId ?? '';
    fieldErrors.value = mapped.fieldErrors;
  } finally {
    submitting.value = false;
  }
}
</script>

<template>
  <div class="login-page">
    <div class="login-card">
      <div class="login-card__brand">
        <h1 class="login-card__title">
          安全评估助手
        </h1>
        <p class="login-card__subtitle">
          内部安全评估辅助工具 · 合成演示数据
        </p>
      </div>

      <el-alert
        v-if="errorMessage"
        class="login-card__alert"
        type="error"
        :closable="false"
        show-icon
        :title="errorMessage"
        :description="traceId ? `traceId：${traceId}（报障时请提供）` : undefined"
      />

      <el-form
        ref="formRef"
        :model="form"
        :rules="rules"
        label-position="top"
        @submit.prevent="submit"
      >
        <el-form-item
          label="用户名"
          prop="username"
          :error="fieldErrors.username"
        >
          <el-input
            v-model="form.username"
            placeholder="请输入用户名"
            autocomplete="username"
            size="large"
            @keyup.enter="submit"
          />
        </el-form-item>
        <el-form-item
          label="密码"
          prop="password"
          :error="fieldErrors.password"
        >
          <el-input
            v-model="form.password"
            type="password"
            show-password
            placeholder="请输入密码"
            autocomplete="current-password"
            size="large"
            @keyup.enter="submit"
          />
        </el-form-item>
        <el-button
          class="login-card__submit"
          type="primary"
          size="large"
          :loading="submitting"
          native-type="submit"
        >
          登录
        </el-button>
      </el-form>

      <p class="login-card__hint">
        忘记密码请联系管理员重置，不提供自助找回。
      </p>
      <p
        v-if="meta.aiMode === 'STUB'"
        class="login-card__stub"
      >
        当前 AI 运行模式：STUB（仅流程验证，不调用真实模型）
      </p>
    </div>
  </div>
</template>

<style scoped>
.login-page {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 100vh;
  padding: 24px;
  box-sizing: border-box;
  background: var(--sa-bg-page);
}

.login-card {
  width: 400px;
  padding: 32px;
  border: 1px solid var(--sa-border);
  border-radius: 12px;
  background: var(--sa-bg-card);
  box-shadow: 0 2px 8px rgba(15, 23, 42, 0.08);
}

.login-card__brand {
  margin-bottom: 24px;
}

.login-card__title {
  margin: 0;
  font-size: 20px;
  line-height: 28px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.login-card__subtitle {
  margin: 4px 0 0;
  font-size: 13px;
  color: var(--sa-text-secondary);
}

.login-card__alert {
  margin-bottom: 16px;
}

.login-card__submit {
  width: 100%;
  margin-top: 4px;
}

.login-card__hint {
  margin: 16px 0 0;
  font-size: 12px;
  line-height: 20px;
  color: var(--sa-text-secondary);
}

.login-card__stub {
  margin: 8px 0 0;
  padding: 6px 8px;
  border-radius: 4px;
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-ai-text);
  background: var(--sa-ai-bg);
  border: 1px solid var(--sa-ai-border);
}
</style>
