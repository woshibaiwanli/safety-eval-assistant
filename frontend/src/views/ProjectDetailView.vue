<script setup lang="ts">
import { computed, onBeforeUnmount, onMounted, reactive, ref, watch } from 'vue';
import { onBeforeRouteLeave, useRoute, useRouter } from 'vue-router';
import { ElMessage, ElMessageBox } from 'element-plus';
import type { FormInstance, FormRules } from 'element-plus';
import EmptyState from '@/components/EmptyState.vue';
import ErrorPanel from '@/components/ErrorPanel.vue';
import PageHeader from '@/components/PageHeader.vue';
import StringListEditor from '@/components/StringListEditor.vue';
import { toApiError } from '@/api/http';
import {
  getEnterpriseProfile,
  getProject,
  saveEnterpriseProfile,
  updateProject,
  type EnterpriseProfilePayload,
} from '@/api/projects';
import type { EnterpriseProfile, Project } from '@/types';
import { formatDateRange, formatDateTime } from '@/utils/format';

const route = useRoute();
const router = useRouter();

const projectId = computed(() => String(route.params.id ?? ''));

const project = ref<Project | null>(null);
const profile = ref<EnterpriseProfile | null>(null);
const loading = ref(false);
const loadError = ref<unknown>(null);
const notFound = ref(false);
const activeTab = ref<'basic' | 'profile'>('basic');

// ---------- 加载 ----------
async function reloadProject(): Promise<void> {
  try {
    project.value = await getProject(projectId.value);
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.status === 404 || apiError.code === 'SAE-PROJ-2001') {
      notFound.value = true;
      project.value = null;
    } else {
      loadError.value = err;
    }
  }
}

async function reloadProfile(): Promise<void> {
  try {
    const loaded = await getEnterpriseProfile(projectId.value);
    applyProfile(loaded);
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.status === 404 || apiError.code === 'SAE-PROJ-2001') {
      notFound.value = true;
    } else {
      loadError.value = err;
    }
  }
}

async function load(): Promise<void> {
  loading.value = true;
  loadError.value = null;
  notFound.value = false;
  try {
    await reloadProject();
    if (!notFound.value && project.value) {
      await reloadProfile();
    }
  } finally {
    loading.value = false;
  }
}

// ---------- 企业档案表单 ----------
const profileForm = reactive<EnterpriseProfilePayload>({
  companyName: '',
  industry: '',
  businessTypes: [],
  scaleNote: '',
  posts: [],
  equipments: [],
  systemElements: [],
  remark: '',
});
const profileSnapshot = ref('');
const savingProfile = ref(false);
const profileError = ref('');
const profileTraceId = ref('');
const profileFieldErrors = ref<Record<string, string>>({});

function cleanList(list: string[]): string[] {
  return (list ?? []).map((item) => item.trim()).filter((item) => item.length > 0);
}

function buildProfilePayload(): EnterpriseProfilePayload {
  return {
    companyName: profileForm.companyName.trim(),
    industry: profileForm.industry.trim(),
    businessTypes: cleanList(profileForm.businessTypes),
    scaleNote: profileForm.scaleNote.trim(),
    posts: cleanList(profileForm.posts),
    equipments: cleanList(profileForm.equipments),
    systemElements: cleanList(profileForm.systemElements),
    remark: profileForm.remark.trim(),
  };
}

function applyProfile(loaded: EnterpriseProfile): void {
  profile.value = loaded;
  profileForm.companyName = loaded.companyName ?? '';
  profileForm.industry = loaded.industry ?? '';
  profileForm.businessTypes = [...(loaded.businessTypes ?? [])];
  profileForm.scaleNote = loaded.scaleNote ?? '';
  profileForm.posts = [...(loaded.posts ?? [])];
  profileForm.equipments = [...(loaded.equipments ?? [])];
  profileForm.systemElements = [...(loaded.systemElements ?? [])];
  profileForm.remark = loaded.remark ?? '';
  profileSnapshot.value = JSON.stringify(buildProfilePayload());
  profileFieldErrors.value = {};
  profileError.value = '';
  profileTraceId.value = '';
}

const dirty = computed(() => profile.value !== null && JSON.stringify(buildProfilePayload()) !== profileSnapshot.value);

function handleProfileFieldErrors(fieldErrors: { field: string; reason: string }[]): void {
  const mapped: Record<string, string> = {};
  for (const item of fieldErrors) {
    mapped[item.field] = item.reason || '输入不合法';
  }
  profileFieldErrors.value = mapped;
}

async function saveProfile(): Promise<void> {
  if (!profile.value) {
    return;
  }
  profileError.value = '';
  profileTraceId.value = '';
  profileFieldErrors.value = {};
  const payload = buildProfilePayload();
  if (!payload.companyName) {
    profileFieldErrors.value = { companyName: '请输入企业/场站名称' };
    return;
  }
  if (!payload.industry) {
    profileFieldErrors.value = { industry: '请输入行业' };
    return;
  }
  savingProfile.value = true;
  try {
    // 统一规则：带 version 的资源更新必须带 If-Match
    const saved = await saveEnterpriseProfile(projectId.value, payload, profile.value.version);
    applyProfile(saved);
    ElMessage.success('企业档案已保存');
    void reloadProject();
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.code === 'SAE-PROJ-2002') {
      ElMessage.warning('企业档案已被他人修改，已重新加载最新数据，请确认后再编辑');
      await reloadProfile();
      return;
    }
    if (apiError.code === 'SAE-PROJ-1001' && apiError.fieldErrors && apiError.fieldErrors.length > 0) {
      handleProfileFieldErrors(apiError.fieldErrors);
      return;
    }
    if (apiError.status === 404 || apiError.code === 'SAE-PROJ-2001') {
      notFound.value = true;
      return;
    }
    profileError.value = apiError.detail || apiError.title || '保存失败，请稍后重试';
    profileTraceId.value = apiError.traceId ?? '';
  } finally {
    savingProfile.value = false;
  }
}

// ---------- 编辑项目 ----------
const editVisible = ref(false);
const editing = ref(false);
const editError = ref('');
const editTraceId = ref('');
const editFieldErrors = ref<Record<string, string>>({});
const editFormRef = ref<FormInstance>();
const editForm = reactive({
  name: '',
  industry: '',
  scopeNote: '',
  dateRange: null as [string, string] | null,
});

const editRules: FormRules = {
  name: [
    { required: true, message: '请输入项目名称', trigger: 'blur' },
    { max: 128, message: '名称不超过 128 个字符', trigger: 'blur' },
  ],
  industry: [{ required: true, message: '请输入行业', trigger: 'blur' }],
  scopeNote: [{ max: 500, message: '评估范围不超过 500 个字符', trigger: 'blur' }],
};

function openEdit(): void {
  if (!project.value) {
    return;
  }
  editForm.name = project.value.name;
  editForm.industry = project.value.industry;
  editForm.scopeNote = project.value.scopeNote ?? '';
  editForm.dateRange =
    project.value.startDate || project.value.endDate
      ? [project.value.startDate ?? '', project.value.endDate ?? '']
      : null;
  editError.value = '';
  editTraceId.value = '';
  editFieldErrors.value = {};
  editVisible.value = true;
  editFormRef.value?.clearValidate();
}

function handleEditRangeChange(value: unknown): void {
  if (Array.isArray(value) && value.length === 2) {
    editForm.dateRange = [String(value[0]), String(value[1])];
  } else {
    editForm.dateRange = null;
  }
}

async function submitEdit(): Promise<void> {
  if (!project.value) {
    return;
  }
  editError.value = '';
  editTraceId.value = '';
  editFieldErrors.value = {};
  const formEl = editFormRef.value;
  if (formEl) {
    const valid = await formEl.validate().catch(() => false);
    if (!valid) {
      return;
    }
  }
  editing.value = true;
  try {
    const startDate = editForm.dateRange?.[0] ?? null;
    const endDate = editForm.dateRange?.[1] ?? null;
    const updated = await updateProject(
      projectId.value,
      {
        name: editForm.name.trim(),
        industry: editForm.industry.trim(),
        scopeNote: editForm.scopeNote.trim(),
        startDate: startDate || null,
        endDate: endDate || null,
      },
      project.value.version,
    );
    project.value = updated;
    editVisible.value = false;
    ElMessage.success('项目已更新');
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.code === 'SAE-PROJ-2002') {
      editVisible.value = false;
      ElMessage.warning('项目已被他人修改，已重新加载最新数据');
      await reloadProject();
      return;
    }
    if (apiError.code === 'SAE-PROJ-1001' && apiError.fieldErrors && apiError.fieldErrors.length > 0) {
      const mapped: Record<string, string> = {};
      for (const item of apiError.fieldErrors) {
        mapped[item.field] = item.reason || '输入不合法';
      }
      editFieldErrors.value = mapped;
      return;
    }
    if (apiError.status === 404 || apiError.code === 'SAE-PROJ-2001') {
      editVisible.value = false;
      notFound.value = true;
      project.value = null;
      return;
    }
    editError.value = apiError.detail || apiError.title || '更新失败，请稍后重试';
    editTraceId.value = apiError.traceId ?? '';
  } finally {
    editing.value = false;
  }
}

// ---------- 离开与切换保护 ----------
async function handleTabBeforeLeave(): Promise<boolean> {
  if (!dirty.value) {
    return true;
  }
  try {
    await ElMessageBox.confirm('企业档案有未保存的修改，切换页签后可回来继续编辑；但离开本页会丢失修改。是否继续切换？', '未保存的修改', {
      confirmButtonText: '继续切换',
      cancelButtonText: '留在当前页签',
      type: 'warning',
    });
    return true;
  } catch {
    return false;
  }
}

onBeforeRouteLeave(async () => {
  if (!dirty.value) {
    return true;
  }
  try {
    await ElMessageBox.confirm('企业档案有未保存的修改，离开后修改会丢失。是否放弃修改并离开？', '未保存的修改', {
      confirmButtonText: '放弃修改并离开',
      cancelButtonText: '留在此页',
      type: 'warning',
    });
    return true;
  } catch {
    return false;
  }
});

function handleBeforeUnload(event: BeforeUnloadEvent): void {
  if (dirty.value) {
    event.preventDefault();
    event.returnValue = '';
  }
}

function goBack(): void {
  void router.push({ name: 'projects' });
}

watch(projectId, (next, prev) => {
  if (next && next !== prev) {
    void load();
  }
});

onMounted(() => {
  window.addEventListener('beforeunload', handleBeforeUnload);
  void load();
});

onBeforeUnmount(() => {
  window.removeEventListener('beforeunload', handleBeforeUnload);
});
</script>

<template>
  <div class="project-detail">
    <div class="project-detail__back">
      <el-button
        text
        @click="goBack"
      >
        ← 返回项目列表
      </el-button>
    </div>

    <ErrorPanel
      v-if="loadError"
      :error="loadError"
      @retry="load"
    />

    <EmptyState
      v-else-if="notFound"
      title="项目不存在或无权访问"
      description="该项目可能已被删除，或你的账号没有访问权限。可以返回项目列表选择其他项目。"
    >
      <template #actions>
        <el-button
          type="primary"
          @click="goBack"
        >
          返回项目列表
        </el-button>
      </template>
    </EmptyState>

    <el-skeleton
      v-else-if="loading && !project"
      :rows="8"
      animated
    />

    <template v-else-if="project">
      <PageHeader
        :title="project.name"
        :subtitle="`项目编号：${project.code}`"
      >
        <template #extra>
          <div class="project-detail__tags">
            <el-tag
              size="small"
              effect="plain"
            >
              {{ project.industry }}
            </el-tag>
            <el-tag
              size="small"
              type="info"
              effect="plain"
            >
              项目版本 v{{ project.version }}
            </el-tag>
          </div>
        </template>
        <template #actions>
          <el-button @click="openEdit">
            编辑项目
          </el-button>
        </template>
      </PageHeader>

      <el-card shadow="never">
        <el-tabs
          v-model="activeTab"
          :before-leave="handleTabBeforeLeave"
        >
          <el-tab-pane
            label="基本信息"
            name="basic"
          >
            <el-descriptions
              :column="2"
              border
            >
              <el-descriptions-item label="项目名称">
                {{ project.name }}
              </el-descriptions-item>
              <el-descriptions-item label="项目编号">
                {{ project.code }}
              </el-descriptions-item>
              <el-descriptions-item label="行业">
                {{ project.industry }}
              </el-descriptions-item>
              <el-descriptions-item label="时间范围">
                {{ formatDateRange(project.startDate, project.endDate) }}
              </el-descriptions-item>
              <el-descriptions-item
                label="评估范围"
                :span="2"
              >
                {{ project.scopeNote || '未填写' }}
              </el-descriptions-item>
              <el-descriptions-item label="档案版本">
                v{{ project.enterpriseProfileVersion }}
              </el-descriptions-item>
              <el-descriptions-item label="项目版本">
                v{{ project.version }}
              </el-descriptions-item>
              <el-descriptions-item label="创建时间">
                {{ formatDateTime(project.createdAt) }}
              </el-descriptions-item>
              <el-descriptions-item label="更新时间">
                {{ formatDateTime(project.updatedAt) }}
              </el-descriptions-item>
            </el-descriptions>
            <p class="project-detail__hint">
              企业档案中的业态、设备与岗位信息会用于后续条款解读与整改建议的责任部门推导，请尽量填写完整。
            </p>
          </el-tab-pane>

          <el-tab-pane
            label="企业档案"
            name="profile"
          >
            <div
              v-if="profile"
              class="profile"
            >
              <el-alert
                v-if="profile.missingFields.length > 0"
                class="profile__alert"
                type="warning"
                :closable="false"
                show-icon
                :title="`档案不完整：还缺 ${profile.missingFields.join('、')}`"
              />
              <el-alert
                v-else
                class="profile__alert"
                type="success"
                :closable="false"
                show-icon
                title="档案要素齐全"
              />

              <el-alert
                v-if="profileError"
                class="profile__alert"
                type="error"
                :closable="false"
                show-icon
                :title="profileError"
                :description="profileTraceId ? `traceId：${profileTraceId}` : undefined"
              />

              <el-form
                label-width="140px"
                @submit.prevent="saveProfile"
              >
                <el-form-item
                  label="企业/场站名称"
                  required
                  :error="profileFieldErrors.companyName"
                >
                  <el-input
                    v-model="profileForm.companyName"
                    maxlength="128"
                    show-word-limit
                    placeholder="演示可使用虚构名称"
                  />
                </el-form-item>
                <el-form-item
                  label="行业"
                  required
                  :error="profileFieldErrors.industry"
                >
                  <el-input
                    v-model="profileForm.industry"
                    maxlength="64"
                    placeholder="例如：陆上风电"
                  />
                </el-form-item>
                <el-form-item
                  label="业态"
                  :error="profileFieldErrors.businessTypes"
                >
                  <StringListEditor
                    v-model="profileForm.businessTypes"
                    placeholder="例如：风电运营"
                    add-text="添加业态"
                  />
                </el-form-item>
                <el-form-item
                  label="规模/设备概况"
                  :error="profileFieldErrors.scaleNote"
                >
                  <el-input
                    v-model="profileForm.scaleNote"
                    type="textarea"
                    :rows="3"
                    placeholder="例如：装机 50MW，风机 20 台"
                  />
                </el-form-item>
                <el-form-item
                  label="部门与岗位"
                  :error="profileFieldErrors.posts"
                >
                  <StringListEditor
                    v-model="profileForm.posts"
                    placeholder="例如：安环部 / 安全员"
                    add-text="添加部门或岗位"
                  />
                </el-form-item>
                <el-form-item
                  label="场站/设备特征"
                  :error="profileFieldErrors.equipments"
                >
                  <StringListEditor
                    v-model="profileForm.equipments"
                    placeholder="例如：2.5MW 风机 20 台，含升压站 1 座"
                    add-text="添加设备特征"
                  />
                </el-form-item>
                <el-form-item
                  label="现有制度/预案"
                  :error="profileFieldErrors.systemElements"
                >
                  <StringListEditor
                    v-model="profileForm.systemElements"
                    placeholder="例如：《高处作业安全管理制度》"
                    add-text="添加制度或预案"
                  />
                </el-form-item>
                <el-form-item
                  label="备注"
                  :error="profileFieldErrors.remark"
                >
                  <el-input
                    v-model="profileForm.remark"
                    type="textarea"
                    :rows="2"
                    maxlength="500"
                    show-word-limit
                  />
                </el-form-item>
                <el-form-item>
                  <el-button
                    type="primary"
                    :loading="savingProfile"
                    :disabled="!dirty"
                    @click="saveProfile"
                  >
                    保存企业档案
                  </el-button>
                  <span
                    v-if="dirty"
                    class="profile__dirty"
                  >有未保存的修改</span>
                  <span
                    v-else
                    class="profile__meta"
                  >
                    档案版本 v{{ profile.version }} · 更新于 {{ formatDateTime(profile.updatedAt) }}
                  </span>
                </el-form-item>
              </el-form>
            </div>
            <EmptyState
              v-else
              title="企业档案暂未加载"
              description="请检查网络后重试，或返回项目列表重新进入。"
            >
              <template #actions>
                <el-button
                  type="primary"
                  @click="load"
                >
                  重新加载
                </el-button>
              </template>
            </EmptyState>
          </el-tab-pane>
        </el-tabs>
      </el-card>

      <el-dialog
        v-model="editVisible"
        title="编辑项目"
        width="640px"
        :close-on-click-modal="false"
      >
        <el-alert
          v-if="editError"
          class="dialog-alert"
          type="error"
          :closable="false"
          show-icon
          :title="editError"
          :description="editTraceId ? `traceId：${editTraceId}` : undefined"
        />

        <el-form
          ref="editFormRef"
          :model="editForm"
          :rules="editRules"
          label-width="96px"
          @submit.prevent="submitEdit"
        >
          <el-form-item
            label="项目名称"
            prop="name"
            :error="editFieldErrors.name"
          >
            <el-input
              v-model="editForm.name"
              maxlength="128"
              show-word-limit
            />
          </el-form-item>
          <el-form-item
            label="行业"
            prop="industry"
            :error="editFieldErrors.industry"
          >
            <el-input
              v-model="editForm.industry"
              maxlength="64"
            />
          </el-form-item>
          <el-form-item
            label="时间范围"
            prop="dateRange"
          >
            <el-date-picker
              :model-value="editForm.dateRange ?? undefined"
              type="daterange"
              value-format="YYYY-MM-DD"
              start-placeholder="开始日期"
              end-placeholder="结束日期"
              @update:model-value="handleEditRangeChange"
            />
          </el-form-item>
          <el-form-item
            label="评估范围"
            prop="scopeNote"
            :error="editFieldErrors.scopeNote"
          >
            <el-input
              v-model="editForm.scopeNote"
              type="textarea"
              :rows="3"
              maxlength="500"
              show-word-limit
            />
          </el-form-item>
        </el-form>

        <template #footer>
          <el-button
            :disabled="editing"
            @click="editVisible = false"
          >
            取消
          </el-button>
          <el-button
            type="primary"
            :loading="editing"
            @click="submitEdit"
          >
            保存
          </el-button>
        </template>
      </el-dialog>
    </template>
  </div>
</template>

<style scoped>
.project-detail__back {
  margin-bottom: 8px;
}

.project-detail__tags {
  display: flex;
  align-items: center;
  gap: 8px;
  margin-top: 8px;
}

.project-detail__hint {
  margin: 16px 0 0;
  font-size: 12px;
  line-height: 20px;
  color: var(--sa-text-secondary);
}

.profile {
  max-width: 880px;
}

.profile__alert {
  margin-bottom: 16px;
}

.profile__dirty {
  margin-left: 12px;
  font-size: 12px;
  color: var(--sa-ai-text);
}

.profile__meta {
  margin-left: 12px;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.dialog-alert {
  margin-bottom: 16px;
}
</style>
