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

/** 登录成功后的默认落地页：智能助手（统一工作台入口） */
const DEFAULT_LANDING = { name: 'agent' } as const;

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
      await router.replace(DEFAULT_LANDING);
      return;
    }
    const redirect = safeRedirect(route.query.redirect);
    ElMessage.success(`欢迎，${user.displayName || user.username}`);
    await router.replace(redirect ?? DEFAULT_LANDING);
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
    <div class="login-shell">
      <div class="login-hero">
        <div class="login-hero__badge">
          <svg
            class="login-hero__logo"
            viewBox="0 0 48 48"
            fill="none"
            aria-hidden="true"
          >
            <path
              d="M24 4 7 10.5v12.2C7 33.6 14.2 42.4 24 45c9.8-2.6 17-11.4 17-22.3V10.5L24 4Z"
              fill="currentColor"
              fill-opacity="0.16"
              stroke="currentColor"
              stroke-width="2.4"
              stroke-linejoin="round"
            />
            <path
              d="m16.5 24.2 5.4 5.4 10-11"
              stroke="currentColor"
              stroke-width="2.8"
              stroke-linecap="round"
              stroke-linejoin="round"
            />
          </svg>
          <span class="login-hero__brand">安全评估助手</span>
        </div>
        <h1 class="login-hero__title">
          安全管理评估的<br>AI 辅助工作台
        </h1>
        <p class="login-hero__desc">
          标准检索、条款解读、规则查询与台账统计，交给智能助手一步完成；问题单、复核台账与整改办理在同一处闭环。
        </p>
        <ul class="login-hero__points">
          <li>已发布标准原文可追溯，结论附条款出处</li>
          <li>问题单到复核台账全流程留痕</li>
          <li>AI 结论仅为草稿，须评估员复核后采信</li>
        </ul>
      </div>

      <div class="login-card">
        <div class="login-card__brand">
          <h2 class="login-card__title">
            登录
          </h2>
          <p class="login-card__subtitle">
            面向安全管理评估的 AI 辅助工作台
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
          当前为离线演示模式（STUB）：AI 结果为规则模拟，不调用真实模型
        </p>
        <p class="login-card__footnote">
          演示环境使用合成数据，不代表真实标准库
        </p>
      </div>
    </div>
  </div>
</template>

<style scoped>
.login-page {
  display: flex;
  align-items: center;
  justify-content: center;
  min-height: 100vh;
  padding: 32px 24px;
  box-sizing: border-box;
  background:
    radial-gradient(1200px 520px at 12% -8%, rgba(37, 99, 235, 0.14), transparent 60%),
    radial-gradient(900px 480px at 102% 108%, rgba(14, 165, 233, 0.12), transparent 62%),
    var(--sa-bg-page);
}

.login-shell {
  display: grid;
  grid-template-columns: minmax(0, 1fr) 420px;
  align-items: center;
  gap: 56px;
  width: 100%;
  max-width: 1040px;
}

/* ---------- 左侧品牌区 ---------- */
.login-hero {
  padding: 8px 0;
}

.login-hero__badge {
  display: inline-flex;
  align-items: center;
  gap: 10px;
  color: var(--sa-color-primary);
}

.login-hero__logo {
  width: 36px;
  height: 36px;
}

.login-hero__brand {
  font-size: 18px;
  font-weight: 700;
  letter-spacing: 0.02em;
  color: var(--sa-text-primary);
}

.login-hero__title {
  margin: 24px 0 0;
  font-size: 34px;
  line-height: 1.28;
  font-weight: 700;
  letter-spacing: -0.01em;
  color: var(--sa-text-primary);
}

.login-hero__desc {
  margin: 16px 0 0;
  max-width: 460px;
  font-size: 15px;
  line-height: 1.75;
  color: var(--sa-text-secondary);
}

.login-hero__points {
  margin: 24px 0 0;
  padding: 0;
  list-style: none;
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.login-hero__points li {
  position: relative;
  padding-left: 26px;
  font-size: 14px;
  line-height: 22px;
  color: var(--sa-text-primary);
}

.login-hero__points li::before {
  content: '';
  position: absolute;
  left: 2px;
  top: 4px;
  width: 14px;
  height: 14px;
  border-radius: 50%;
  background: var(--sa-color-primary);
  opacity: 0.14;
}

.login-hero__points li::after {
  content: '';
  position: absolute;
  left: 6px;
  top: 9px;
  width: 6px;
  height: 3px;
  border-left: 2px solid var(--sa-color-primary);
  border-bottom: 2px solid var(--sa-color-primary);
  transform: rotate(-45deg);
}

/* ---------- 右侧登录卡片 ---------- */
.login-card {
  padding: 36px 34px 28px;
  border: 1px solid var(--sa-border);
  border-radius: 16px;
  background: var(--sa-bg-card);
  box-shadow: 0 24px 56px -24px rgba(15, 23, 42, 0.22), 0 2px 6px rgba(15, 23, 42, 0.04);
}

.login-card__brand {
  margin-bottom: 24px;
}

.login-card__title {
  margin: 0;
  font-size: 22px;
  line-height: 30px;
  font-weight: 700;
  color: var(--sa-text-primary);
}

.login-card__subtitle {
  margin: 6px 0 0;
  font-size: 13px;
  color: var(--sa-text-secondary);
}

.login-card__alert {
  margin-bottom: 16px;
}

.login-card__submit {
  width: 100%;
  margin-top: 4px;
  height: 42px;
  font-weight: 600;
}

.login-card__hint {
  margin: 16px 0 0;
  font-size: 12px;
  line-height: 20px;
  color: var(--sa-text-secondary);
}

.login-card__stub {
  margin: 10px 0 0;
  padding: 8px 10px;
  border-radius: 8px;
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-ai-text);
  background: var(--sa-ai-bg);
  border: 1px solid var(--sa-ai-border);
}

.login-card__footnote {
  margin: 14px 0 0;
  padding-top: 12px;
  border-top: 1px dashed var(--sa-border);
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-secondary);
}

/* 1280 以下收窄品牌区，避免挤压登录卡片 */
@media (max-width: 1100px) {
  .login-shell {
    grid-template-columns: minmax(0, 1fr) 400px;
    gap: 32px;
  }

  .login-hero__title {
    font-size: 28px;
  }
}
</style>
