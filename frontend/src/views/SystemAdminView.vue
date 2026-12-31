<script setup lang="ts">
/**
 * M9 系统管理（仅 ADMIN）：用户管理 / AI 调用记录 / 审计日志。
 * 三个页签各自独立维护筛选、分页、loading、空态与错误重试；写操作仅限用户管理（新建 / 编辑 / 重置密码 / 启用停用）。
 */
import { computed, onMounted, reactive, ref, watch } from 'vue';
import { ElMessage, ElMessageBox } from 'element-plus';
import EmptyState from '@/components/EmptyState.vue';
import ErrorPanel from '@/components/ErrorPanel.vue';
import PageHeader from '@/components/PageHeader.vue';
import { toApiError, type ApiError } from '@/api/http';
import {
  createUser,
  getAiCall,
  listAiCalls,
  listAuditEvents,
  listUsers,
  resetUserPassword,
  updateUser,
} from '@/api/system';
import { useAuthStore } from '@/stores/auth';
import type {
  AiCallDetail,
  AiCallItem,
  AiCallStatus,
  AiPurpose,
  AuditCategory,
  AuditEventItem,
  CreateUserPayload,
  UpdateUserPayload,
  UserItem,
  UserRole,
  UserStatus,
} from '@/types/system';
import { formatDateTime } from '@/utils/format';
import { evaluatePasswordRules, validatePassword } from '@/utils/passwordPolicy';
import {
  AI_CALL_STATUSES,
  AI_PURPOSES,
  AUDIT_CATEGORIES,
  USER_ROLES,
  USER_STATUSES,
  aiCallStatusTagType,
  auditCategoryTagType,
  formatAiCallStatus,
  formatAiPurpose,
  formatAuditActor,
  formatAuditCategory,
  formatDurationMs,
  formatTokens,
  formatUserRole,
  formatUserStatus,
  prettyJson,
  userRoleTagType,
  userStatusTagType,
} from '@/utils/system';

type AdminTab = 'users' | 'ai-calls' | 'audit';

const auth = useAuthStore();
/** 当前登录用户 ID：用于「我」标记与禁止停用/降权自己 */
const currentUserId = computed(() => auth.user?.userId ?? '');

const activeTab = ref<AdminTab>('users');

// ============================================================
// 页签一：用户管理
// ============================================================
const USERNAME_PATTERN = /^[A-Za-z0-9_.-]{3,32}$/;

const userQuery = reactive({
  page: 1,
  pageSize: 10,
  keyword: '',
  role: '' as UserRole | '',
  status: '' as UserStatus | '',
});
const users = ref<UserItem[]>([]);
const userTotal = ref(0);
const userLoading = ref(false);
const userLoaded = ref(false);
const userError = ref<unknown>(null);
let userSeq = 0;

const hasUserFilter = computed(
  () => userQuery.keyword.trim() !== '' || Boolean(userQuery.role) || Boolean(userQuery.status),
);

async function loadUsers(): Promise<void> {
  const seq = ++userSeq;
  userLoading.value = true;
  userError.value = null;
  try {
    const result = await listUsers({
      page: userQuery.page,
      pageSize: userQuery.pageSize,
      keyword: userQuery.keyword.trim() || undefined,
      role: userQuery.role || undefined,
      status: userQuery.status || undefined,
    });
    if (seq !== userSeq) {
      return;
    }
    users.value = result.items ?? [];
    userTotal.value = result.total ?? 0;
    userLoaded.value = true;
  } catch (err) {
    if (seq !== userSeq) {
      return;
    }
    users.value = [];
    userTotal.value = 0;
    userError.value = err;
    userLoaded.value = true;
  } finally {
    if (seq === userSeq) {
      userLoading.value = false;
    }
  }
}

function handleUserSearch(): void {
  userQuery.page = 1;
  void loadUsers();
}

function handleUserReset(): void {
  userQuery.keyword = '';
  userQuery.role = '';
  userQuery.status = '';
  userQuery.page = 1;
  void loadUsers();
}

function handleUserPageChange(page: number): void {
  userQuery.page = page;
  void loadUsers();
}

function handleUserPageSizeChange(pageSize: number): void {
  userQuery.pageSize = pageSize;
  userQuery.page = 1;
  void loadUsers();
}

/** 后端 roles 为单元素数组；表单只取第一个且只认 ADMIN / ASSESSOR */
function roleOf(user: UserItem): UserRole {
  return user.roles?.[0] === 'ADMIN' ? 'ADMIN' : 'ASSESSOR';
}

function statusOf(user: UserItem): UserStatus {
  return user.status === 'DISABLED' ? 'DISABLED' : 'ACTIVE';
}

// ---------- 新建用户 ----------
const createVisible = ref(false);
const createSubmitting = ref(false);
const createForm = reactive({
  username: '',
  displayName: '',
  role: 'ASSESSOR' as UserRole,
  initialPassword: '',
});
const createFieldError = reactive({ username: '', displayName: '', initialPassword: '' });

/** 初始密码实时规则提示（不含“不能与旧密码相同”这条，新建场景不适用） */
const createPasswordRules = computed(() =>
  evaluatePasswordRules({
    newPassword: createForm.initialPassword,
    username: createForm.username.trim(),
  }).filter((rule) => rule.key !== 'notOld' && rule.key !== 'confirm'),
);

function clearCreateErrors(): void {
  createFieldError.username = '';
  createFieldError.displayName = '';
  createFieldError.initialPassword = '';
}

function openCreate(): void {
  createForm.username = '';
  createForm.displayName = '';
  createForm.role = 'ASSESSOR';
  createForm.initialPassword = '';
  clearCreateErrors();
  createVisible.value = true;
}

function handleCreateClosed(): void {
  // 关闭后不保留明文密码
  createForm.initialPassword = '';
  clearCreateErrors();
}

function validateCreateForm(): boolean {
  clearCreateErrors();
  const username = createForm.username.trim();
  const displayName = createForm.displayName.trim();
  if (!username) {
    createFieldError.username = '请输入用户名';
  } else if (!USERNAME_PATTERN.test(username)) {
    createFieldError.username = '用户名需为 3–32 位字母、数字、下划线、点或短横线';
  }
  if (!displayName) {
    createFieldError.displayName = '请输入显示名';
  } else if (displayName.length > 64) {
    createFieldError.displayName = '显示名不能超过 64 字';
  }
  if (!createForm.initialPassword) {
    createFieldError.initialPassword = '请输入初始密码';
  } else {
    const check = validatePassword({ newPassword: createForm.initialPassword, username });
    if (!check.valid) {
      createFieldError.initialPassword = check.errors.join('；');
    }
  }
  return !createFieldError.username && !createFieldError.displayName && !createFieldError.initialPassword;
}

/** 新建用户的字段级错误映射到表单项（后端字段名：username / displayName / initialPassword / roles） */
function applyCreateFieldErrors(apiError: ApiError): boolean {
  let matched = false;
  for (const item of apiError.fieldErrors ?? []) {
    if (item.field === 'username') {
      createFieldError.username = item.reason === 'DUPLICATE' ? '用户名已存在，请更换' : item.reason || '用户名不合法';
      matched = true;
    } else if (item.field === 'displayName') {
      createFieldError.displayName = item.reason || '显示名不合法';
      matched = true;
    } else if (item.field === 'initialPassword') {
      createFieldError.initialPassword = item.reason || '初始密码不合法';
      matched = true;
    } else if (item.field === 'roles') {
      matched = true;
    }
  }
  return matched;
}

async function submitCreate(): Promise<void> {
  if (createSubmitting.value) {
    return;
  }
  if (!validateCreateForm()) {
    return;
  }
  createSubmitting.value = true;
  try {
    const payload: CreateUserPayload = {
      username: createForm.username.trim(),
      displayName: createForm.displayName.trim(),
      roles: [createForm.role],
      initialPassword: createForm.initialPassword,
    };
    const created = await createUser(payload);
    ElMessage.success(`用户 ${created.username} 创建成功，首次登录须修改密码`);
    createForm.initialPassword = '';
    createVisible.value = false;
    // 新建后回到第一页，便于直接看到新账号
    userQuery.page = 1;
    await loadUsers();
  } catch (err) {
    const apiError = toApiError(err);
    applyCreateFieldErrors(apiError);
    ElMessage.error(apiError.detail || '操作失败');
  } finally {
    createSubmitting.value = false;
  }
}

// ---------- 编辑用户 ----------
const editVisible = ref(false);
const editSubmitting = ref(false);
const editTarget = ref<UserItem | null>(null);
const editForm = reactive({
  displayName: '',
  role: 'ASSESSOR' as UserRole,
  status: 'ACTIVE' as UserStatus,
});
const editFieldError = reactive({ displayName: '' });
const editGeneralError = ref('');
const editIsSelf = computed(() => editTarget.value !== null && editTarget.value.id === currentUserId.value);

function openEdit(user: UserItem): void {
  editTarget.value = user;
  editForm.displayName = user.displayName;
  editForm.role = roleOf(user);
  editForm.status = statusOf(user);
  editFieldError.displayName = '';
  editGeneralError.value = '';
  editVisible.value = true;
}

async function submitEdit(): Promise<void> {
  if (editSubmitting.value) {
    return;
  }
  const target = editTarget.value;
  if (!target) {
    return;
  }
  editFieldError.displayName = '';
  editGeneralError.value = '';
  const displayName = editForm.displayName.trim();
  if (!displayName) {
    editFieldError.displayName = '请输入显示名';
    return;
  }
  if (displayName.length > 64) {
    editFieldError.displayName = '显示名不能超过 64 字';
    return;
  }
  const originalRole = roleOf(target);
  const originalStatus = statusOf(target);
  const roleChanged = editForm.role !== originalRole;
  const statusChanged = editForm.status !== originalStatus;
  if (editIsSelf.value && (roleChanged || statusChanged)) {
    editGeneralError.value = '不能停用或变更当前登录管理员自己的账号状态/角色';
    return;
  }
  const payload: UpdateUserPayload = {};
  if (displayName !== target.displayName) {
    payload.displayName = displayName;
  }
  if (roleChanged) {
    payload.roles = [editForm.role];
  }
  if (statusChanged) {
    payload.status = editForm.status;
  }
  if (Object.keys(payload).length === 0) {
    ElMessage.info('未做任何修改');
    return;
  }
  const selfDisplayChanged = editIsSelf.value && payload.displayName !== undefined;
  editSubmitting.value = true;
  try {
    await updateUser(target.id, payload);
    ElMessage.success(`用户 ${target.username} 已更新`);
    editVisible.value = false;
    await loadUsers();
    // 改的是自己的显示名：刷新当前用户信息，保持顶栏姓名一致
    if (selfDisplayChanged) {
      await auth.fetchMe();
    }
  } catch (err) {
    const apiError = toApiError(err);
    const displayNameError = apiError.fieldErrors?.find((item) => item.field === 'displayName');
    if (displayNameError) {
      editFieldError.displayName = displayNameError.reason || '显示名不合法';
    }
    if (apiError.fieldErrors?.some((item) => item.field === 'status' || item.field === 'roles')) {
      editGeneralError.value = apiError.detail || '修改未生效，请刷新后重试';
    }
    ElMessage.error(apiError.detail || '操作失败');
  } finally {
    editSubmitting.value = false;
  }
}

// ---------- 启用 / 停用 ----------
const userActionKey = ref('');

async function handleToggleStatus(user: UserItem): Promise<void> {
  if (userActionKey.value) {
    return;
  }
  if (user.id === currentUserId.value) {
    ElMessage.warning('不能停用当前登录账号');
    return;
  }
  const disabling = user.status === 'ACTIVE';
  try {
    await ElMessageBox.confirm(
      disabling
        ? `确认停用用户「${user.displayName}（${user.username}）」？停用后该用户将无法登录，已登录会话立即失效。`
        : `确认启用用户「${user.displayName}（${user.username}）」？启用后该用户可重新登录。`,
      disabling ? '停用用户' : '启用用户',
      {
        type: 'warning',
        confirmButtonText: disabling ? '确认停用' : '确认启用',
        cancelButtonText: '取消',
      },
    );
  } catch {
    return;
  }
  userActionKey.value = `${user.id}:toggle`;
  try {
    await updateUser(user.id, { status: disabling ? 'DISABLED' : 'ACTIVE' });
    ElMessage.success(disabling ? `用户 ${user.username} 已停用` : `用户 ${user.username} 已启用`);
    await loadUsers();
  } catch (err) {
    ElMessage.error(toApiError(err).detail || '操作失败');
  } finally {
    userActionKey.value = '';
  }
}

// ---------- 重置密码 ----------
const resetVisible = ref(false);
const resetSubmitting = ref(false);
const resetTarget = ref<UserItem | null>(null);
const resetForm = reactive({ newPassword: '', confirmPassword: '' });
const resetFieldError = reactive({ newPassword: '', confirmPassword: '' });

/** 重置密码实时规则提示（含两次一致；不含“不能与旧密码相同”，管理员重置无旧密码） */
const resetPasswordRules = computed(() =>
  evaluatePasswordRules({
    newPassword: resetForm.newPassword,
    username: resetTarget.value?.username,
    confirmPassword: resetForm.confirmPassword,
  }).filter((rule) => rule.key !== 'notOld'),
);

function clearResetForm(): void {
  resetForm.newPassword = '';
  resetForm.confirmPassword = '';
  resetFieldError.newPassword = '';
  resetFieldError.confirmPassword = '';
}

function openReset(user: UserItem): void {
  resetTarget.value = user;
  clearResetForm();
  resetVisible.value = true;
}

function handleResetClosed(): void {
  clearResetForm();
}

async function submitReset(): Promise<void> {
  if (resetSubmitting.value) {
    return;
  }
  const target = resetTarget.value;
  if (!target) {
    return;
  }
  resetFieldError.newPassword = '';
  resetFieldError.confirmPassword = '';
  if (!resetForm.newPassword) {
    resetFieldError.newPassword = '请输入新密码';
    return;
  }
  const policy = validatePassword({ newPassword: resetForm.newPassword, username: target.username });
  if (!policy.valid) {
    resetFieldError.newPassword = policy.errors.join('；');
    return;
  }
  if (!resetForm.confirmPassword) {
    resetFieldError.confirmPassword = '请再次输入新密码';
    return;
  }
  if (resetForm.confirmPassword !== resetForm.newPassword) {
    resetFieldError.confirmPassword = '两次输入的新密码不一致';
    return;
  }
  resetSubmitting.value = true;
  try {
    await resetUserPassword(target.id, resetForm.newPassword);
    ElMessage.success('已重置，该用户下次登录须改密，旧会话已失效');
    clearResetForm();
    resetVisible.value = false;
    await loadUsers();
  } catch (err) {
    const apiError = toApiError(err);
    const passwordError = apiError.fieldErrors?.find((item) => item.field === 'newPassword');
    if (passwordError) {
      resetFieldError.newPassword = passwordError.reason || '新密码不符合安全策略';
    }
    ElMessage.error(apiError.detail || '操作失败');
  } finally {
    resetSubmitting.value = false;
  }
}

// ============================================================
// 页签二：AI 调用记录
// ============================================================
const aiQuery = reactive({
  page: 1,
  pageSize: 20,
  purpose: '' as AiPurpose | '',
  status: '' as AiCallStatus | '',
});
const aiCalls = ref<AiCallItem[]>([]);
const aiTotal = ref(0);
const aiLoading = ref(false);
const aiLoaded = ref(false);
const aiError = ref<unknown>(null);
let aiSeq = 0;

const hasAiFilter = computed(() => Boolean(aiQuery.purpose) || Boolean(aiQuery.status));

async function loadAiCalls(): Promise<void> {
  const seq = ++aiSeq;
  aiLoading.value = true;
  aiError.value = null;
  try {
    const result = await listAiCalls({
      page: aiQuery.page,
      pageSize: aiQuery.pageSize,
      purpose: aiQuery.purpose || undefined,
      status: aiQuery.status || undefined,
    });
    if (seq !== aiSeq) {
      return;
    }
    aiCalls.value = result.items ?? [];
    aiTotal.value = result.total ?? 0;
    aiLoaded.value = true;
  } catch (err) {
    if (seq !== aiSeq) {
      return;
    }
    aiCalls.value = [];
    aiTotal.value = 0;
    aiError.value = err;
    aiLoaded.value = true;
  } finally {
    if (seq === aiSeq) {
      aiLoading.value = false;
    }
  }
}

function handleAiSearch(): void {
  aiQuery.page = 1;
  void loadAiCalls();
}

function handleAiReset(): void {
  aiQuery.purpose = '';
  aiQuery.status = '';
  aiQuery.page = 1;
  void loadAiCalls();
}

function handleAiPageChange(page: number): void {
  aiQuery.page = page;
  void loadAiCalls();
}

function handleAiPageSizeChange(pageSize: number): void {
  aiQuery.pageSize = pageSize;
  aiQuery.page = 1;
  void loadAiCalls();
}

// ---------- AI 调用详情（列表项不含摘录，点击详情时按 ID 实时查询） ----------
const aiDetailVisible = ref(false);
const aiDetailTargetId = ref('');
const aiDetail = ref<AiCallDetail | null>(null);
const aiDetailLoading = ref(false);
const aiDetailError = ref<unknown>(null);
let aiDetailSeq = 0;

async function loadAiDetail(aiCallId: string): Promise<void> {
  const seq = ++aiDetailSeq;
  aiDetailLoading.value = true;
  aiDetailError.value = null;
  try {
    const detail = await getAiCall(aiCallId);
    if (seq !== aiDetailSeq) {
      return;
    }
    aiDetail.value = detail;
  } catch (err) {
    if (seq !== aiDetailSeq) {
      return;
    }
    aiDetail.value = null;
    aiDetailError.value = err;
  } finally {
    if (seq === aiDetailSeq) {
      aiDetailLoading.value = false;
    }
  }
}

function openAiDetail(row: AiCallItem): void {
  aiDetailTargetId.value = row.aiCallId;
  aiDetail.value = null;
  aiDetailError.value = null;
  aiDetailVisible.value = true;
  void loadAiDetail(row.aiCallId);
}

function retryAiDetail(): void {
  if (aiDetailTargetId.value) {
    void loadAiDetail(aiDetailTargetId.value);
  }
}

function actorText(actorId: string | number | null | undefined): string {
  if (actorId === null || actorId === undefined || actorId === '') {
    return '—';
  }
  return String(actorId);
}

function promptText(detail: AiCallDetail): string {
  const key = detail.promptKey || '';
  const version = detail.promptVersion || '';
  if (!key && !version) {
    return '—';
  }
  return [key, version].filter((item) => item.length > 0).join(' / ');
}

function referenceText(detail: AiCallItem): string {
  if (!detail.refType && !detail.refId) {
    return '—';
  }
  return `${detail.refType || '—'} / ${detail.refId || '—'}`;
}

// ============================================================
// 页签三：审计日志
// ============================================================
const auditQuery = reactive({
  page: 1,
  pageSize: 20,
  category: '' as AuditCategory | '',
  eventType: '',
  targetType: '',
});
const auditDateRange = ref<[string, string] | null>(null);
const auditEvents = ref<AuditEventItem[]>([]);
const auditTotal = ref(0);
const auditLoading = ref(false);
const auditLoaded = ref(false);
const auditError = ref<unknown>(null);
let auditSeq = 0;

const hasAuditFilter = computed(
  () =>
    Boolean(auditQuery.category) ||
    auditQuery.eventType.trim() !== '' ||
    auditQuery.targetType.trim() !== '' ||
    (auditDateRange.value !== null && (auditDateRange.value[0] !== '' || auditDateRange.value[1] !== '')),
);

async function loadAuditEvents(): Promise<void> {
  const seq = ++auditSeq;
  auditLoading.value = true;
  auditError.value = null;
  try {
    const range = auditDateRange.value;
    const result = await listAuditEvents({
      page: auditQuery.page,
      pageSize: auditQuery.pageSize,
      category: auditQuery.category || undefined,
      eventType: auditQuery.eventType.trim() || undefined,
      targetType: auditQuery.targetType.trim() || undefined,
      from: range?.[0] || undefined,
      to: range?.[1] || undefined,
    });
    if (seq !== auditSeq) {
      return;
    }
    auditEvents.value = result.items ?? [];
    auditTotal.value = result.total ?? 0;
    auditLoaded.value = true;
  } catch (err) {
    if (seq !== auditSeq) {
      return;
    }
    auditEvents.value = [];
    auditTotal.value = 0;
    auditError.value = err;
    auditLoaded.value = true;
  } finally {
    if (seq === auditSeq) {
      auditLoading.value = false;
    }
  }
}

function handleAuditSearch(): void {
  auditQuery.page = 1;
  void loadAuditEvents();
}

function handleAuditReset(): void {
  auditQuery.category = '';
  auditQuery.eventType = '';
  auditQuery.targetType = '';
  auditDateRange.value = null;
  auditQuery.page = 1;
  void loadAuditEvents();
}

function handleAuditPageChange(page: number): void {
  auditQuery.page = page;
  void loadAuditEvents();
}

function handleAuditPageSizeChange(pageSize: number): void {
  auditQuery.pageSize = pageSize;
  auditQuery.page = 1;
  void loadAuditEvents();
}

// ---------- 审计详情 ----------
const auditDetailVisible = ref(false);
const auditDetail = ref<AuditEventItem | null>(null);
const auditDetailJson = computed(() => (auditDetail.value ? prettyJson(auditDetail.value.detail) : '—'));

function openAuditDetail(row: AuditEventItem): void {
  auditDetail.value = row;
  auditDetailVisible.value = true;
}

// ============================================================
// 页签懒加载：AI 调用记录 / 审计日志首次切入时加载
// ============================================================
watch(activeTab, (tab) => {
  if (tab === 'ai-calls' && !aiLoaded.value && !aiLoading.value) {
    void loadAiCalls();
  }
  if (tab === 'audit' && !auditLoaded.value && !auditLoading.value) {
    void loadAuditEvents();
  }
});

onMounted(() => {
  void loadUsers();
});
</script>

<template>
  <div class="system-admin-page">
    <PageHeader
      title="系统管理"
      subtitle="用户与权限、AI 调用留痕与审计日志（仅管理员）"
    />

    <el-card
      shadow="never"
      class="admin-card"
    >
      <el-tabs
        v-model="activeTab"
        class="admin-tabs"
      >
        <!-- ==================== 用户管理 ==================== -->
        <el-tab-pane
          label="用户管理"
          name="users"
        >
          <div class="toolbar">
            <div class="toolbar__filters">
              <el-input
                v-model="userQuery.keyword"
                class="filter-input filter-input--keyword"
                placeholder="搜索用户名或显示名"
                clearable
                @keyup.enter="handleUserSearch"
              />
              <el-select
                v-model="userQuery.role"
                class="filter-select"
                placeholder="全部角色"
                clearable
              >
                <el-option
                  v-for="item in USER_ROLES"
                  :key="item.value"
                  :label="item.label"
                  :value="item.value"
                />
              </el-select>
              <el-select
                v-model="userQuery.status"
                class="filter-select"
                placeholder="全部状态"
                clearable
              >
                <el-option
                  v-for="item in USER_STATUSES"
                  :key="item.value"
                  :label="item.label"
                  :value="item.value"
                />
              </el-select>
              <el-button
                type="primary"
                @click="handleUserSearch"
              >
                查询
              </el-button>
              <el-button @click="handleUserReset">
                重置
              </el-button>
            </div>
            <div class="toolbar__actions">
              <el-button
                type="primary"
                @click="openCreate"
              >
                新建用户
              </el-button>
            </div>
          </div>

          <ErrorPanel
            v-if="userError"
            :error="userError"
            @retry="loadUsers"
          />

          <template v-else>
            <el-skeleton
              v-if="userLoading && users.length === 0"
              :rows="6"
              animated
            />

            <EmptyState
              v-else-if="users.length === 0"
              :title="hasUserFilter ? '没有符合条件的用户' : '还没有用户'"
              :description="
                hasUserFilter
                  ? '可以调整关键词或筛选条件后再查询。'
                  : '点击右上角“新建用户”创建账号，并为新用户设置初始临时密码。'
              "
            >
              <template #actions>
                <el-button
                  v-if="hasUserFilter"
                  @click="handleUserReset"
                >
                  清空筛选
                </el-button>
                <el-button
                  v-else
                  type="primary"
                  @click="openCreate"
                >
                  新建用户
                </el-button>
              </template>
            </EmptyState>

            <template v-else>
              <div
                v-if="userLoading"
                class="list-loading"
              >
                正在刷新列表…
              </div>
              <el-table
                :data="users"
                row-key="id"
                stripe
              >
                <el-table-column
                  label="用户名"
                  min-width="160"
                >
                  <template #default="{ row }">
                    <div class="cell-primary">
                      <span class="mono">{{ row.username }}</span>
                      <el-tag
                        v-if="row.id === currentUserId"
                        size="small"
                        type="primary"
                        effect="plain"
                        round
                      >
                        我
                      </el-tag>
                    </div>
                  </template>
                </el-table-column>
                <el-table-column
                  prop="displayName"
                  label="显示名"
                  min-width="140"
                  show-overflow-tooltip
                />
                <el-table-column
                  label="角色"
                  width="100"
                >
                  <template #default="{ row }">
                    <el-tag
                      size="small"
                      :type="userRoleTagType(row.roles?.[0])"
                    >
                      {{ formatUserRole(row.roles?.[0]) }}
                    </el-tag>
                  </template>
                </el-table-column>
                <el-table-column
                  label="状态"
                  width="90"
                >
                  <template #default="{ row }">
                    <el-tag
                      size="small"
                      :type="userStatusTagType(row.status)"
                    >
                      {{ formatUserStatus(row.status) }}
                    </el-tag>
                  </template>
                </el-table-column>
                <el-table-column
                  label="密码"
                  width="96"
                >
                  <template #default="{ row }">
                    <el-tag
                      v-if="row.mustChangePassword"
                      size="small"
                      type="warning"
                      effect="plain"
                    >
                      须改密
                    </el-tag>
                    <span
                      v-else
                      class="cell-muted"
                    >正常</span>
                  </template>
                </el-table-column>
                <el-table-column
                  label="创建时间"
                  width="150"
                >
                  <template #default="{ row }">
                    {{ formatDateTime(row.createdAt) }}
                  </template>
                </el-table-column>
                <el-table-column
                  label="操作"
                  width="210"
                  fixed="right"
                >
                  <template #default="{ row }">
                    <el-button
                      link
                      type="primary"
                      size="small"
                      @click="openEdit(row as UserItem)"
                    >
                      编辑
                    </el-button>
                    <el-button
                      link
                      type="primary"
                      size="small"
                      @click="openReset(row as UserItem)"
                    >
                      重置密码
                    </el-button>
                    <el-button
                      v-if="row.status === 'ACTIVE'"
                      link
                      type="danger"
                      size="small"
                      :title="row.id === currentUserId ? '不能停用当前登录账号' : undefined"
                      :disabled="row.id === currentUserId || userActionKey !== ''"
                      :loading="userActionKey === `${row.id}:toggle`"
                      @click="handleToggleStatus(row as UserItem)"
                    >
                      停用
                    </el-button>
                    <el-button
                      v-else
                      link
                      type="success"
                      size="small"
                      :disabled="userActionKey !== ''"
                      :loading="userActionKey === `${row.id}:toggle`"
                      @click="handleToggleStatus(row as UserItem)"
                    >
                      启用
                    </el-button>
                  </template>
                </el-table-column>
              </el-table>

              <div class="pagination-row">
                <el-pagination
                  :current-page="userQuery.page"
                  :page-size="userQuery.pageSize"
                  :page-sizes="[10, 20, 50]"
                  :total="userTotal"
                  background
                  layout="total, sizes, prev, pager, next, jumper"
                  @current-change="handleUserPageChange"
                  @size-change="handleUserPageSizeChange"
                />
              </div>
            </template>
          </template>
        </el-tab-pane>

        <!-- ==================== AI 调用记录 ==================== -->
        <el-tab-pane
          label="AI 调用记录"
          name="ai-calls"
        >
          <div class="toolbar">
            <div class="toolbar__filters">
              <el-select
                v-model="aiQuery.purpose"
                class="filter-select filter-select--wide"
                placeholder="全部用途"
                clearable
              >
                <el-option
                  v-for="item in AI_PURPOSES"
                  :key="item.value"
                  :label="item.label"
                  :value="item.value"
                />
              </el-select>
              <el-select
                v-model="aiQuery.status"
                class="filter-select filter-select--wide"
                placeholder="全部状态"
                clearable
              >
                <el-option
                  v-for="item in AI_CALL_STATUSES"
                  :key="item.value"
                  :label="item.label"
                  :value="item.value"
                />
              </el-select>
              <el-button
                type="primary"
                @click="handleAiSearch"
              >
                查询
              </el-button>
              <el-button @click="handleAiReset">
                重置
              </el-button>
            </div>
            <div class="toolbar__hint">
              列表不含请求与响应摘录，点击“详情”按调用 ID 实时查询
            </div>
          </div>

          <ErrorPanel
            v-if="aiError"
            :error="aiError"
            @retry="loadAiCalls"
          />

          <template v-else>
            <el-skeleton
              v-if="aiLoading && aiCalls.length === 0"
              :rows="6"
              animated
            />

            <EmptyState
              v-else-if="aiCalls.length === 0"
              :title="hasAiFilter ? '没有符合条件的 AI 调用记录' : '还没有 AI 调用记录'"
              :description="
                hasAiFilter
                  ? '可以调整用途或状态筛选后再查询。'
                  : '智能助手对话、条款匹配、条款解读等 AI 调用都会在此留痕。'
              "
            >
              <template #actions>
                <el-button
                  v-if="hasAiFilter"
                  @click="handleAiReset"
                >
                  清空筛选
                </el-button>
              </template>
            </EmptyState>

            <template v-else>
              <div
                v-if="aiLoading"
                class="list-loading"
              >
                正在刷新列表…
              </div>
              <el-table
                :data="aiCalls"
                row-key="aiCallId"
                stripe
              >
                <el-table-column
                  label="时间"
                  width="140"
                >
                  <template #default="{ row }">
                    {{ formatDateTime(row.createdAt) }}
                  </template>
                </el-table-column>
                <el-table-column
                  label="用途"
                  width="130"
                >
                  <template #default="{ row }">
                    {{ formatAiPurpose(row.purpose) }}
                  </template>
                </el-table-column>
                <el-table-column
                  label="模型"
                  min-width="150"
                  show-overflow-tooltip
                >
                  <template #default="{ row }">
                    <span :class="{ 'cell-muted': !row.modelName }">{{ row.modelName || '—' }}</span>
                  </template>
                </el-table-column>
                <el-table-column
                  label="状态"
                  width="156"
                >
                  <template #default="{ row }">
                    <el-tag
                      size="small"
                      :type="aiCallStatusTagType(row.status)"
                    >
                      {{ formatAiCallStatus(row.status) }}
                    </el-tag>
                  </template>
                </el-table-column>
                <el-table-column
                  label="Tokens（总 / 提示 / 补全）"
                  width="196"
                >
                  <template #default="{ row }">
                    <div class="token-total">
                      {{ formatTokens(row.totalTokens) }}
                    </div>
                    <div class="token-sub">
                      提示 {{ formatTokens(row.promptTokens) }} · 补全 {{ formatTokens(row.completionTokens) }}
                    </div>
                  </template>
                </el-table-column>
                <el-table-column
                  label="耗时"
                  width="90"
                >
                  <template #default="{ row }">
                    {{ formatDurationMs(row.durationMs) }}
                  </template>
                </el-table-column>
                <el-table-column
                  label="缓存"
                  width="84"
                >
                  <template #default="{ row }">
                    <el-tag
                      size="small"
                      :type="row.cacheHit ? 'success' : 'info'"
                      effect="plain"
                    >
                      {{ row.cacheHit ? '命中' : '未命中' }}
                    </el-tag>
                  </template>
                </el-table-column>
                <el-table-column
                  label="错误码"
                  width="124"
                >
                  <template #default="{ row }">
                    <span
                      v-if="row.errorCode"
                      class="cell-danger mono"
                    >{{ row.errorCode }}</span>
                    <span
                      v-else
                      class="cell-muted"
                    >—</span>
                  </template>
                </el-table-column>
                <el-table-column
                  label="引用"
                  min-width="130"
                  show-overflow-tooltip
                >
                  <template #default="{ row }">
                    <span v-if="row.refType || row.refId">{{ row.refType || '—' }} / {{ row.refId || '—' }}</span>
                    <span
                      v-else
                      class="cell-muted"
                    >—</span>
                  </template>
                </el-table-column>
                <el-table-column
                  label="操作"
                  width="76"
                  fixed="right"
                >
                  <template #default="{ row }">
                    <el-button
                      link
                      type="primary"
                      size="small"
                      @click="openAiDetail(row as AiCallItem)"
                    >
                      详情
                    </el-button>
                  </template>
                </el-table-column>
              </el-table>

              <div class="pagination-row">
                <el-pagination
                  :current-page="aiQuery.page"
                  :page-size="aiQuery.pageSize"
                  :page-sizes="[10, 20, 50]"
                  :total="aiTotal"
                  background
                  layout="total, sizes, prev, pager, next, jumper"
                  @current-change="handleAiPageChange"
                  @size-change="handleAiPageSizeChange"
                />
              </div>
            </template>
          </template>
        </el-tab-pane>

        <!-- ==================== 审计日志 ==================== -->
        <el-tab-pane
          label="审计日志"
          name="audit"
        >
          <div class="toolbar">
            <div class="toolbar__filters">
              <el-select
                v-model="auditQuery.category"
                class="filter-select"
                placeholder="全部类别"
                clearable
              >
                <el-option
                  v-for="item in AUDIT_CATEGORIES"
                  :key="item.value"
                  :label="item.label"
                  :value="item.value"
                />
              </el-select>
              <el-input
                v-model="auditQuery.eventType"
                class="filter-input"
                placeholder="事件类型，如 USER_CREATED"
                clearable
                @keyup.enter="handleAuditSearch"
              />
              <el-input
                v-model="auditQuery.targetType"
                class="filter-input filter-input--short"
                placeholder="对象类型，如 USER"
                clearable
                @keyup.enter="handleAuditSearch"
              />
              <el-date-picker
                v-model="auditDateRange"
                class="filter-date"
                type="daterange"
                value-format="YYYY-MM-DD"
                range-separator="至"
                start-placeholder="开始日期"
                end-placeholder="结束日期"
                unlink-panels
              />
              <el-button
                type="primary"
                @click="handleAuditSearch"
              >
                查询
              </el-button>
              <el-button @click="handleAuditReset">
                重置
              </el-button>
            </div>
          </div>

          <ErrorPanel
            v-if="auditError"
            :error="auditError"
            @retry="loadAuditEvents"
          />

          <template v-else>
            <el-skeleton
              v-if="auditLoading && auditEvents.length === 0"
              :rows="6"
              animated
            />

            <EmptyState
              v-else-if="auditEvents.length === 0"
              :title="hasAuditFilter ? '没有符合条件的审计日志' : '暂无审计日志'"
              :description="
                hasAuditFilter
                  ? '可以调整类别、事件类型、对象类型或日期范围后再查询。'
                  : '登录、改密、用户与业务数据变更等操作都会在此留痕（只读，不提供修改与删除）。'
              "
            >
              <template #actions>
                <el-button
                  v-if="hasAuditFilter"
                  @click="handleAuditReset"
                >
                  清空筛选
                </el-button>
              </template>
            </EmptyState>

            <template v-else>
              <div
                v-if="auditLoading"
                class="list-loading"
              >
                正在刷新列表…
              </div>
              <el-table
                :data="auditEvents"
                row-key="id"
                stripe
              >
                <el-table-column
                  label="时间"
                  width="140"
                >
                  <template #default="{ row }">
                    {{ formatDateTime(row.createdAt) }}
                  </template>
                </el-table-column>
                <el-table-column
                  label="类别"
                  width="84"
                >
                  <template #default="{ row }">
                    <el-tag
                      size="small"
                      :type="auditCategoryTagType(row.eventCategory)"
                    >
                      {{ formatAuditCategory(row.eventCategory) }}
                    </el-tag>
                  </template>
                </el-table-column>
                <el-table-column
                  label="事件类型"
                  width="200"
                  show-overflow-tooltip
                >
                  <template #default="{ row }">
                    <span class="mono">{{ row.eventType }}</span>
                  </template>
                </el-table-column>
                <el-table-column
                  label="操作人"
                  width="120"
                  show-overflow-tooltip
                >
                  <template #default="{ row }">
                    {{ formatAuditActor(row) }}
                  </template>
                </el-table-column>
                <el-table-column
                  label="对象"
                  min-width="150"
                  show-overflow-tooltip
                >
                  <template #default="{ row }">
                    <template v-if="row.targetType || row.targetId">
                      <span class="mono">{{ row.targetType || '—' }}</span>
                      <span class="cell-muted"> / {{ row.targetId || '—' }}</span>
                    </template>
                    <span
                      v-else
                      class="cell-muted"
                    >—</span>
                  </template>
                </el-table-column>
                <el-table-column
                  prop="summary"
                  label="摘要"
                  min-width="260"
                  show-overflow-tooltip
                />
                <el-table-column
                  label="操作"
                  width="76"
                  fixed="right"
                >
                  <template #default="{ row }">
                    <el-button
                      link
                      type="primary"
                      size="small"
                      @click="openAuditDetail(row as AuditEventItem)"
                    >
                      详情
                    </el-button>
                  </template>
                </el-table-column>
              </el-table>

              <div class="pagination-row">
                <el-pagination
                  :current-page="auditQuery.page"
                  :page-size="auditQuery.pageSize"
                  :page-sizes="[10, 20, 50]"
                  :total="auditTotal"
                  background
                  layout="total, sizes, prev, pager, next, jumper"
                  @current-change="handleAuditPageChange"
                  @size-change="handleAuditPageSizeChange"
                />
              </div>
            </template>
          </template>
        </el-tab-pane>
      </el-tabs>
    </el-card>

    <!-- ==================== 新建用户 ==================== -->
    <el-dialog
      v-model="createVisible"
      title="新建用户"
      width="540px"
      :close-on-click-modal="false"
      :close-on-press-escape="!createSubmitting"
      :show-close="!createSubmitting"
      @closed="handleCreateClosed"
    >
      <el-alert
        class="dialog-notice"
        type="info"
        :closable="false"
        show-icon
        title="新用户首次登录必须改密；请通过安全渠道将初始密码告知本人。"
      />
      <el-form
        label-width="96px"
        @submit.prevent="submitCreate"
      >
        <el-form-item
          label="用户名"
          required
          :error="createFieldError.username"
        >
          <el-input
            v-model="createForm.username"
            maxlength="32"
            placeholder="3–32 位字母、数字、下划线、点或短横线"
            autocomplete="off"
          />
        </el-form-item>
        <el-form-item
          label="显示名"
          required
          :error="createFieldError.displayName"
        >
          <el-input
            v-model="createForm.displayName"
            maxlength="64"
            placeholder="用于页面展示，如：张三"
            autocomplete="off"
          />
        </el-form-item>
        <el-form-item
          label="角色"
          required
        >
          <el-radio-group v-model="createForm.role">
            <el-radio
              v-for="item in USER_ROLES"
              :key="item.value"
              :value="item.value"
            >
              {{ item.label }}
            </el-radio>
          </el-radio-group>
        </el-form-item>
        <el-form-item
          label="初始密码"
          required
          :error="createFieldError.initialPassword"
        >
          <el-input
            v-model="createForm.initialPassword"
            type="password"
            show-password
            autocomplete="new-password"
            placeholder="至少 12 位，且包含 3 类字符"
          />
        </el-form-item>
      </el-form>
      <ul class="password-rules">
        <li
          v-for="rule in createPasswordRules"
          :key="rule.key"
          :class="{ 'is-passed': rule.passed }"
        >
          <span class="password-rules__mark">{{ rule.passed ? '✓' : '·' }}</span>
          {{ rule.label }}
        </li>
        <li class="password-rules__note">
          <span class="password-rules__mark">·</span>
          提交后新用户首次登录须改密，初始密码仅本次设置时可见
        </li>
      </ul>
      <template #footer>
        <el-button
          :disabled="createSubmitting"
          @click="createVisible = false"
        >
          取消
        </el-button>
        <el-button
          type="primary"
          :loading="createSubmitting"
          @click="submitCreate"
        >
          创建用户
        </el-button>
      </template>
    </el-dialog>

    <!-- ==================== 编辑用户 ==================== -->
    <el-dialog
      v-model="editVisible"
      title="编辑用户"
      width="540px"
      :close-on-click-modal="false"
      :close-on-press-escape="!editSubmitting"
      :show-close="!editSubmitting"
    >
      <el-alert
        v-if="editIsSelf"
        class="dialog-notice"
        type="warning"
        :closable="false"
        show-icon
        title="当前登录的是你自己的账号：不能停用自己，也不能变更自己的角色。"
      />
      <el-form
        label-width="96px"
        @submit.prevent="submitEdit"
      >
        <el-form-item label="用户名">
          <el-input
            :model-value="editTarget?.username ?? ''"
            disabled
          />
        </el-form-item>
        <el-form-item
          label="显示名"
          required
          :error="editFieldError.displayName"
        >
          <el-input
            v-model="editForm.displayName"
            maxlength="64"
            autocomplete="off"
          />
        </el-form-item>
        <el-form-item
          label="角色"
          required
        >
          <el-select
            v-model="editForm.role"
            class="dialog-select"
            :disabled="editIsSelf"
          >
            <el-option
              v-for="item in USER_ROLES"
              :key="item.value"
              :label="item.label"
              :value="item.value"
            />
          </el-select>
          <div
            v-if="editIsSelf"
            class="form-hint"
          >
            不能变更当前登录管理员自己的角色。
          </div>
        </el-form-item>
        <el-form-item
          label="状态"
          required
        >
          <el-select
            v-model="editForm.status"
            class="dialog-select"
          >
            <el-option
              v-for="item in USER_STATUSES"
              :key="item.value"
              :label="item.label"
              :value="item.value"
              :disabled="editIsSelf && item.value === 'DISABLED'"
            />
          </el-select>
          <div class="form-hint">
            {{ editIsSelf ? '不能停用当前登录账号；' : '' }}停用后该用户无法登录，已登录会话立即失效。
          </div>
        </el-form-item>
      </el-form>
      <el-alert
        v-if="editGeneralError"
        class="dialog-notice dialog-notice--bottom"
        type="error"
        :closable="false"
        show-icon
        :title="editGeneralError"
      />
      <template #footer>
        <el-button
          :disabled="editSubmitting"
          @click="editVisible = false"
        >
          取消
        </el-button>
        <el-button
          type="primary"
          :loading="editSubmitting"
          @click="submitEdit"
        >
          保存修改
        </el-button>
      </template>
    </el-dialog>

    <!-- ==================== 重置密码 ==================== -->
    <el-dialog
      v-model="resetVisible"
      title="重置密码"
      width="540px"
      :close-on-click-modal="false"
      :close-on-press-escape="!resetSubmitting"
      :show-close="!resetSubmitting"
      @closed="handleResetClosed"
    >
      <el-alert
        class="dialog-notice"
        type="warning"
        :closable="false"
        show-icon
        :title="`将重置用户「${resetTarget?.displayName ?? ''}（${resetTarget?.username ?? ''}）」的密码`"
        description="提交后该用户下次登录必须改密，旧会话立即失效；请通过安全渠道将新密码告知本人。"
      />
      <el-form
        label-width="96px"
        @submit.prevent="submitReset"
      >
        <el-form-item
          label="新密码"
          required
          :error="resetFieldError.newPassword"
        >
          <el-input
            v-model="resetForm.newPassword"
            type="password"
            show-password
            autocomplete="new-password"
            placeholder="至少 12 位，且包含 3 类字符"
          />
        </el-form-item>
        <el-form-item
          label="确认新密码"
          required
          :error="resetFieldError.confirmPassword"
        >
          <el-input
            v-model="resetForm.confirmPassword"
            type="password"
            show-password
            autocomplete="new-password"
            placeholder="请再次输入新密码"
          />
        </el-form-item>
      </el-form>
      <ul class="password-rules">
        <li
          v-for="rule in resetPasswordRules"
          :key="rule.key"
          :class="{ 'is-passed': rule.passed }"
        >
          <span class="password-rules__mark">{{ rule.passed ? '✓' : '·' }}</span>
          {{ rule.label }}
        </li>
        <li class="password-rules__note">
          <span class="password-rules__mark">·</span>
          不能与用户名相同，且不能是常见弱口令
        </li>
      </ul>
      <template #footer>
        <el-button
          :disabled="resetSubmitting"
          @click="resetVisible = false"
        >
          取消
        </el-button>
        <el-button
          type="primary"
          :loading="resetSubmitting"
          @click="submitReset"
        >
          确认重置
        </el-button>
      </template>
    </el-dialog>

    <!-- ==================== AI 调用详情 ==================== -->
    <el-dialog
      v-model="aiDetailVisible"
      title="AI 调用详情"
      width="840px"
    >
      <el-skeleton
        v-if="aiDetailLoading && !aiDetail"
        :rows="8"
        animated
      />
      <ErrorPanel
        v-else-if="aiDetailError"
        :error="aiDetailError"
        @retry="retryAiDetail"
      />
      <el-descriptions
        v-else-if="aiDetail"
        :column="2"
        border
      >
        <el-descriptions-item
          label="调用 ID"
          :span="2"
        >
          <span class="mono">{{ aiDetail.aiCallId }}</span>
        </el-descriptions-item>
        <el-descriptions-item label="用途">
          {{ formatAiPurpose(aiDetail.purpose) }}
        </el-descriptions-item>
        <el-descriptions-item label="状态">
          <el-tag
            size="small"
            :type="aiCallStatusTagType(aiDetail.status)"
          >
            {{ formatAiCallStatus(aiDetail.status) }}
          </el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="调用人 ID">
          {{ actorText(aiDetail.actorId) }}
        </el-descriptions-item>
        <el-descriptions-item label="时间">
          {{ formatDateTime(aiDetail.createdAt) }}
        </el-descriptions-item>
        <el-descriptions-item label="模型">
          {{ aiDetail.modelName || '—' }}
        </el-descriptions-item>
        <el-descriptions-item label="提示词">
          <span class="mono">{{ promptText(aiDetail) }}</span>
        </el-descriptions-item>
        <el-descriptions-item label="缓存 / 重试">
          {{ aiDetail.cacheHit ? '命中' : '未命中' }} / {{ aiDetail.retryCount }} 次
        </el-descriptions-item>
        <el-descriptions-item label="耗时">
          {{ formatDurationMs(aiDetail.durationMs) }}
        </el-descriptions-item>
        <el-descriptions-item label="Tokens（总 / 提示 / 补全）">
          {{ formatTokens(aiDetail.totalTokens) }} / {{ formatTokens(aiDetail.promptTokens) }} /
          {{ formatTokens(aiDetail.completionTokens) }}
        </el-descriptions-item>
        <el-descriptions-item label="引用">
          {{ referenceText(aiDetail) }}
        </el-descriptions-item>
        <el-descriptions-item label="错误码">
          <span
            v-if="aiDetail.errorCode"
            class="cell-danger mono"
          >{{ aiDetail.errorCode }}</span>
          <span v-else>—</span>
        </el-descriptions-item>
        <el-descriptions-item label="traceId">
          <span class="mono">{{ aiDetail.traceId || '—' }}</span>
        </el-descriptions-item>
        <el-descriptions-item
          label="错误信息"
          :span="2"
        >
          <span class="pre-wrap">{{ aiDetail.errorMessage || '—' }}</span>
        </el-descriptions-item>
        <el-descriptions-item
          label="请求摘录"
          :span="2"
        >
          <pre class="json-block">{{ aiDetail.requestExcerpt || '—' }}</pre>
        </el-descriptions-item>
        <el-descriptions-item
          label="响应摘录"
          :span="2"
        >
          <pre class="json-block">{{ aiDetail.responseExcerpt || '—' }}</pre>
        </el-descriptions-item>
      </el-descriptions>
      <template #footer>
        <el-button @click="aiDetailVisible = false">
          关闭
        </el-button>
      </template>
    </el-dialog>

    <!-- ==================== 审计日志详情 ==================== -->
    <el-dialog
      v-model="auditDetailVisible"
      title="审计日志详情"
      width="780px"
    >
      <el-descriptions
        v-if="auditDetail"
        :column="2"
        border
      >
        <el-descriptions-item label="事件 ID">
          {{ auditDetail.id }}
        </el-descriptions-item>
        <el-descriptions-item label="类别">
          <el-tag
            size="small"
            :type="auditCategoryTagType(auditDetail.eventCategory)"
          >
            {{ formatAuditCategory(auditDetail.eventCategory) }}
          </el-tag>
        </el-descriptions-item>
        <el-descriptions-item label="事件类型">
          <span class="mono">{{ auditDetail.eventType }}</span>
        </el-descriptions-item>
        <el-descriptions-item label="时间">
          {{ formatDateTime(auditDetail.createdAt) }}
        </el-descriptions-item>
        <el-descriptions-item label="操作人">
          {{ formatAuditActor(auditDetail) }}
          <span
            v-if="auditDetail.actorId !== null && auditDetail.actorId !== ''"
            class="cell-muted"
          >
            （ID：{{ auditDetail.actorId }}）
          </span>
        </el-descriptions-item>
        <el-descriptions-item label="traceId">
          <span class="mono">{{ auditDetail.traceId || '—' }}</span>
        </el-descriptions-item>
        <el-descriptions-item label="对象类型">
          <span class="mono">{{ auditDetail.targetType || '—' }}</span>
        </el-descriptions-item>
        <el-descriptions-item label="对象 ID">
          <span class="mono">{{ auditDetail.targetId || '—' }}</span>
        </el-descriptions-item>
        <el-descriptions-item
          label="摘要"
          :span="2"
        >
          <span class="pre-wrap">{{ auditDetail.summary || '—' }}</span>
        </el-descriptions-item>
        <el-descriptions-item
          label="detail（JSON）"
          :span="2"
        >
          <pre class="json-block">{{ auditDetailJson }}</pre>
        </el-descriptions-item>
      </el-descriptions>
      <template #footer>
        <el-button @click="auditDetailVisible = false">
          关闭
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.system-admin-page {
  padding-bottom: 16px;
}

.admin-card {
  border-radius: 10px;
}

.admin-card :deep(.el-card__body) {
  padding: 8px 20px 20px;
}

.admin-tabs :deep(.el-tabs__header) {
  margin-bottom: 16px;
}

.admin-tabs :deep(.el-tabs__item) {
  font-size: 14px;
  font-weight: 500;
}

.admin-tabs :deep(.el-tabs__nav-wrap::after) {
  height: 1px;
  background-color: var(--sa-border);
}

/* ---------- 工具条 ---------- */
.toolbar {
  display: flex;
  align-items: center;
  justify-content: space-between;
  flex-wrap: wrap;
  gap: 12px;
  margin-bottom: 16px;
}

.toolbar__filters {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.toolbar__filters .el-button + .el-button {
  margin-left: 0;
}

.toolbar__actions {
  display: flex;
  align-items: center;
  gap: 8px;
}

.toolbar__hint {
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-secondary);
}

.filter-input {
  width: 216px;
}

.filter-input--keyword {
  width: 240px;
}

.filter-input--short {
  width: 168px;
}

.filter-select {
  width: 126px;
}

.filter-select--wide {
  width: 190px;
}

.filter-date {
  width: 260px;
}

/* ---------- 表格 ---------- */
.list-loading {
  margin-bottom: 8px;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.pagination-row {
  display: flex;
  justify-content: flex-end;
  margin-top: 16px;
}

.cell-primary {
  display: flex;
  align-items: center;
  gap: 6px;
  font-weight: 500;
  color: var(--sa-text-primary);
}

.cell-muted {
  color: var(--sa-text-secondary);
}

.cell-danger {
  color: var(--sa-danger);
  font-weight: 500;
}

.mono {
  font-family: 'SFMono-Regular', Consolas, 'Liberation Mono', Menlo, monospace;
  font-size: 12px;
}

.token-total {
  font-weight: 600;
  color: var(--sa-text-primary);
  font-variant-numeric: tabular-nums;
}

.token-sub {
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-secondary);
  font-variant-numeric: tabular-nums;
}

/* ---------- 弹窗 ---------- */
.dialog-notice {
  margin-bottom: 16px;
}

.dialog-notice--bottom {
  margin: 4px 0 0;
}

.dialog-select {
  width: 100%;
}

.form-hint {
  width: 100%;
  margin-top: 4px;
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-secondary);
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
  width: 14px;
}

.password-rules__note {
  color: var(--sa-text-secondary);
}

.pre-wrap {
  white-space: pre-wrap;
  word-break: break-word;
}

.json-block {
  margin: 0;
  padding: 12px;
  max-height: 240px;
  overflow: auto;
  border: 1px solid var(--sa-border);
  border-radius: 8px;
  background: var(--sa-bg-page);
  color: var(--sa-text-primary);
  font-family: 'SFMono-Regular', Consolas, 'Liberation Mono', Menlo, monospace;
  font-size: 12px;
  line-height: 18px;
  white-space: pre-wrap;
  word-break: break-word;
}
</style>
