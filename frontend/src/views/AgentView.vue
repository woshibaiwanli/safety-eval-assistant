<script setup lang="ts">
import { computed, nextTick, onMounted, onScopeDispose, reactive, ref, watch } from 'vue';
import { useRoute } from 'vue-router';
import { ElMessage } from 'element-plus';
import type { InputInstance } from 'element-plus';
import PageHeader from '@/components/PageHeader.vue';
import AgentRunSteps from '@/components/agent/AgentRunSteps.vue';
import {
  agentChat,
  cancelAgentRun,
  getAgentRun,
  getAgentSession,
  listAgentSessions,
  listAgentTools,
} from '@/api/agent';
import { isApiError, toApiError } from '@/api/http';
import { listIssues } from '@/api/issues';
import { getLedgerStats } from '@/api/ledger';
import { listProjects } from '@/api/projects';
import { useAuthStore } from '@/stores/auth';
import type { Project } from '@/types';
import type {
  AgentSessionDetailResponse,
  ChatRequest,
  RunBriefDto,
  RunDetailDto,
  SessionDto,
  ToolDefinition,
} from '@/types/agent';
import {
  AGENT_EXAMPLE_QUESTIONS,
  MAX_AGENT_MESSAGE_LENGTH,
  agentErrorHint,
  formatCount,
  formatDateWithWeekday,
  formatParamType,
  formatPoints,
  formatRunState,
  formatToolDisplayName,
  greetingByHour,
  isActiveRunState,
  isFailedRunState,
  isTerminalState,
  runStateTagType,
  validateAgentMessage,
} from '@/utils/agent';
import { formatDateTime } from '@/utils/format';

const route = useRoute();
const auth = useAuthStore();

// ---------- 轮询参数（800ms 起、退避至 3s、最长 120s） ----------
const POLL_INITIAL_MS = 800;
const POLL_MAX_MS = 3000;
const POLL_FACTOR = 1.4;
const POLL_TIMEOUT_MS = 120_000;

// ---------- 左栏：会话列表 ----------
const sessions = ref<SessionDto[]>([]);
const sessionsLoading = ref(false);
const sessionsError = ref('');

// ---------- 右栏：当前会话 ----------
const activeSessionId = ref<string | null>(null);
const detail = ref<AgentSessionDetailResponse | null>(null);
const detailLoading = ref(false);
const detailError = ref('');

// ---------- 运行步骤缓存（按 runId） ----------
const runCache = reactive<Record<string, RunDetailDto>>({});
const runLoading = reactive<Record<string, boolean>>({});
const runErrors = reactive<Record<string, string>>({});
/** 折叠状态：默认展开，key 在集合中表示已收起 */
const collapsedRuns = reactive<Record<string, boolean>>({});

// ---------- 项目下拉 ----------
const projects = ref<Project[]>([]);
const projectsLoading = ref(false);
const projectsFailed = ref(false);
const projectId = ref('');

// ---------- 输入与发送 ----------
const input = ref('');
const sending = ref(false);
const sendError = ref('');
const cancelling = ref(false);
const composerRef = ref<InputInstance>();

// ---------- 当前运行状态条 ----------
/** 正在轮询的 runId；null 表示没有进行中的轮询 */
const activeRunId = ref<string | null>(null);
/** 状态条展示的运行：进行中实时刷新；失败/取消后保留提示（可关闭） */
const statusRun = ref<RunDetailDto | null>(null);
/** 轮询异常提示（404、超时等） */
const pollNotice = ref('');

const messages = computed(() => detail.value?.messages ?? []);
const activeSession = computed<SessionDto | null>(() => detail.value?.session ?? null);

/** 轮询进行中（禁止切换会话/重复发送，避免状态串台） */
const isPolling = computed(() => activeRunId.value !== null);
const canSwitchSession = computed(() => !isPolling.value && !sending.value);
const canSend = computed(() => input.value.trim().length > 0 && !sending.value && !isPolling.value);

/** 状态条上的运行是否仍在进行中（可取消） */
const statusActive = computed(() => {
  const run = statusRun.value;
  return run !== null && activeRunId.value === run.runId && isActiveRunState(run.state);
});
/** 状态条上的运行是否失败类终态（FAILED / MAX_STEPS，展示 errorCode 与 errorMessage） */
const statusFailed = computed(() => {
  const run = statusRun.value;
  return run !== null && !statusActive.value && isFailedRunState(run.state);
});

const sessionProjectLabel = computed(() => {
  const pid = activeSession.value?.projectId;
  if (!pid) {
    return '跨项目会话';
  }
  const project = projects.value.find((item) => item.id === pid);
  return project ? `项目：${project.name}` : `项目 #${pid}`;
});

function errorText(err: unknown, fallback: string): string {
  const apiError = toApiError(err);
  return apiError.detail || fallback;
}

// ---------- 工作台首页：问候头与业务概览 ----------

const mountedAt = new Date();
/** 问候语：按本地时段 + 当前用户显示名 */
const greeting = computed(() => `${greetingByHour(mountedAt.getHours())}，${auth.displayName || '评估员'}`);
const todayLabel = formatDateWithWeekday(mountedAt);

interface OverviewData {
  confirmedCount: number | null;
  totalDeduction: number | null;
  pendingManualCount: number | null;
  pendingEvidenceCount: number | null;
  /** 待补充/待生成（PENDING_FACTS + AI_GENERATED）问题单总数 */
  todoIssues: number | null;
  /** 待复核（PENDING_REVIEW）问题单总数 */
  reviewIssues: number | null;
}

const overview = ref<OverviewData | null>(null);
const overviewLoading = ref(false);
const overviewError = ref('');

/**
 * 业务概览：全部来自真实接口（台账统计 + 问题单列表 total），不放假数据。
 * 三类请求互不阻塞：任一失败对应卡片显示 —，并提供「重试」。
 */
async function loadOverview(): Promise<void> {
  if (overviewLoading.value) {
    return;
  }
  overviewLoading.value = true;
  overviewError.value = '';
  const [statsRes, todoRes, reviewRes] = await Promise.allSettled([
    getLedgerStats({}),
    listIssues({ state: 'PENDING_FACTS,AI_GENERATED', page: 1, pageSize: 1 }),
    listIssues({ state: 'PENDING_REVIEW', page: 1, pageSize: 1 }),
  ]);
  const next: OverviewData = {
    confirmedCount: null,
    totalDeduction: null,
    pendingManualCount: null,
    pendingEvidenceCount: null,
    todoIssues: null,
    reviewIssues: null,
  };
  let failed = false;
  if (statsRes.status === 'fulfilled') {
    const stats = statsRes.value;
    next.confirmedCount = stats.confirmedCount ?? 0;
    next.totalDeduction = stats.totalDeduction === null || stats.totalDeduction === undefined ? 0 : Number(stats.totalDeduction);
    next.pendingManualCount = stats.pendingManualCount ?? 0;
    next.pendingEvidenceCount = stats.pendingEvidenceCount ?? 0;
  } else {
    failed = true;
  }
  if (todoRes.status === 'fulfilled') {
    next.todoIssues = todoRes.value.total ?? 0;
  } else {
    failed = true;
  }
  if (reviewRes.status === 'fulfilled') {
    next.reviewIssues = reviewRes.value.total ?? 0;
  } else {
    failed = true;
  }
  overview.value = next;
  overviewError.value = failed ? '部分业务统计加载失败，请重试' : '';
  overviewLoading.value = false;
}

/** KPI 展示值（计算好格式化文案，模板只负责渲染） */
const kpi = computed(() => {
  const data = overview.value;
  const ready = data !== null;
  const todoTotal =
    ready && data.todoIssues !== null && data.reviewIssues !== null ? data.todoIssues + data.reviewIssues : null;
  const todoDetail =
    ready && data.todoIssues !== null && data.reviewIssues !== null
      ? `待补充 ${formatCount(data.todoIssues)} · 待复核 ${formatCount(data.reviewIssues)}`
      : '待补充 — · 待复核 —';
  return {
    /** 首次加载（尚无任何数据）时展示骨架动效 */
    pending: overviewLoading.value && !ready,
    confirmed: ready ? formatCount(data.confirmedCount) : '—',
    deduction: ready ? formatPoints(data.totalDeduction) : '—',
    pendingManual: ready ? formatCount(data.pendingManualCount) : '—',
    pendingEvidence: ready ? formatCount(data.pendingEvidenceCount) : '—',
    todoTotal: formatCount(todoTotal),
    todoDetail,
  };
});

// ---------- 工作台首页：快捷业务模块（Agent 做不了的业务办理入口） ----------

interface ModuleCard {
  to: string;
  title: string;
  desc: string;
  /** 内联 SVG 路径（24×24 视图，描边风格） */
  icon: string;
  tone: 'blue' | 'green' | 'amber' | 'cyan' | 'violet' | 'slate' | 'rose';
  adminOnly?: boolean;
}

const MODULE_CARDS: ModuleCard[] = [
  {
    to: '/issues',
    title: '问题单工作台',
    desc: '口语记录隐患 → 追问补齐 → 规则扣分 → 复核确认',
    icon: 'M6 3.5h9.5L19 7v13.5H6V3.5Zm3 6h7m-7 3.5h7m-7 3.5h4.5',
    tone: 'blue',
  },
  {
    to: '/ledger',
    title: '复核台账',
    desc: '已确认台账、统计与导出',
    icon: 'M5 4.5h14v15H5v-15Zm3.5 4.5h7m-7 3.5h7m-7 3.5h4',
    tone: 'green',
  },
  {
    to: '/remediations/batch',
    title: '批量整改',
    desc: 'Excel 批量生成整改方案',
    icon: 'M4 6.5h16M4 12h10M4 17.5h7m6-1.5 2 2 3.5-4',
    tone: 'amber',
  },
  {
    to: '/kb',
    title: '标准知识库',
    desc: '上传 / 解析 / 校对 / 发布标准',
    icon: 'M4.5 5.5A2 2 0 0 1 6.5 3.5H19v15H6.5a2 2 0 0 0-2 2v-15Zm0 13A2 2 0 0 1 6.5 16.5H19m-10.5-9h6m-6 3.5h6',
    tone: 'cyan',
  },
  {
    to: '/rules',
    title: '评分规则库',
    desc: '评分规则维护、发布与导入',
    icon: 'M5 4.5h14v15H5v-15Zm3.5 4.5h7m-7 3.5h7m-7 3.5h3',
    tone: 'violet',
    adminOnly: true,
  },
  {
    to: '/projects',
    title: '项目档案',
    desc: '项目与企业档案',
    icon: 'M3.5 7.5A1.5 1.5 0 0 1 5 6h4l1.8 2H19a1.5 1.5 0 0 1 1.5 1.5v7A1.5 1.5 0 0 1 19 18H5a1.5 1.5 0 0 1-1.5-1.5v-9Z',
    tone: 'slate',
  },
  {
    to: '/admin',
    title: '系统管理',
    desc: '用户与权限、AI 调用记录与审计日志',
    icon: 'M12 3.5 5 6v5.2c0 4.4 2.9 7.9 7 9.3 4.1-1.4 7-4.9 7-9.3V6l-7-2.5Zm-2.5 8.7 1.8 1.8 3.4-3.6',
    tone: 'rose',
    adminOnly: true,
  },
];

const visibleModules = computed(() => MODULE_CARDS.filter((card) => !card.adminOnly || auth.hasRole('ADMIN')));

// ---------- 会话列表 ----------

async function loadSessions(selectFirst: boolean): Promise<void> {
  sessionsLoading.value = true;
  sessionsError.value = '';
  try {
    const result = await listAgentSessions({ page: 1, pageSize: 50 });
    sessions.value = result.items ?? [];
    if (selectFirst && activeSessionId.value === null && sessions.value.length > 0) {
      await selectSession(sessions.value[0].sessionId);
    }
  } catch (err) {
    sessionsError.value = errorText(err, '会话列表加载失败，请稍后重试');
  } finally {
    sessionsLoading.value = false;
  }
}

/** 把会话详情里的运行摘要写入缓存（仅当摘要已内联 steps 且缓存缺失时） */
function cacheRunBriefs(runs: RunBriefDto[]): void {
  for (const brief of runs) {
    if (runCache[brief.runId] || !brief.steps) {
      continue;
    }
    runCache[brief.runId] = {
      runId: brief.runId,
      sessionId: brief.sessionId ?? activeSessionId.value ?? '',
      state: brief.state,
      input: brief.input ?? null,
      answer: brief.answer ?? null,
      errorCode: brief.errorCode ?? null,
      errorMessage: brief.errorMessage ?? null,
      modelId: brief.modelId ?? null,
      promptVersion: brief.promptVersion ?? null,
      stepCount: brief.stepCount ?? brief.steps.length,
      totalTokens: brief.totalTokens ?? 0,
      cancelRequested: brief.cancelRequested ?? false,
      steps: brief.steps,
      createdAt: brief.createdAt ?? null,
      startedAt: brief.startedAt ?? null,
      finishedAt: brief.finishedAt ?? null,
    };
  }
}

/** 为已展开且尚未缓存的步骤面板懒加载运行详情 */
function prefetchRunSteps(): void {
  for (const msg of messages.value) {
    if (msg.role !== 'ASSISTANT' || !msg.runId) {
      continue;
    }
    if (!runCache[msg.runId] && !collapsedRuns[msg.runId]) {
      void ensureRunLoaded(msg.runId);
    }
  }
}

/**
 * 加载当前会话详情（消息 + runs + 会话信息）。
 * 404（会话不存在/无权访问）→ 清空选中并提示；返回是否加载成功。
 */
async function loadActiveSession(): Promise<boolean> {
  const id = activeSessionId.value;
  if (!id) {
    return false;
  }
  detailLoading.value = true;
  detailError.value = '';
  try {
    const resp = await getAgentSession(id);
    if (activeSessionId.value !== id) {
      return false;
    }
    detail.value = resp;
    cacheRunBriefs(resp.runs ?? []);
    prefetchRunSteps();
    scrollToBottom();
    return true;
  } catch (err) {
    if (activeSessionId.value !== id) {
      return false;
    }
    if (isApiError(err) && err.status === 404) {
      // 会话不存在或无权访问：清空选中并提示（回到工作台首页）
      detail.value = null;
      activeSessionId.value = null;
      statusRun.value = null;
      ElMessage.warning('会话不存在或已被删除，请从左侧重新选择或开始新对话');
      await loadSessions(false);
      return false;
    }
    detailError.value = errorText(err, '会话详情加载失败，请稍后重试');
    return false;
  } finally {
    if (activeSessionId.value === id) {
      detailLoading.value = false;
    }
  }
}

async function selectSession(sessionId: string): Promise<void> {
  if (sessionId === activeSessionId.value && detail.value) {
    return;
  }
  if (!canSwitchSession.value) {
    ElMessage.info('当前会话有运行中的任务，请等待完成或取消后再切换会话');
    return;
  }
  activeSessionId.value = sessionId;
  detail.value = null;
  detailError.value = '';
  sendError.value = '';
  statusRun.value = null;
  pollNotice.value = '';
  await loadActiveSession();
}

function startNewConversation(): void {
  if (!canSwitchSession.value) {
    ElMessage.info('当前会话有运行中的任务，请等待完成或取消后再新建会话');
    return;
  }
  activeSessionId.value = null;
  detail.value = null;
  detailError.value = '';
  detailLoading.value = false;
  sendError.value = '';
  statusRun.value = null;
  pollNotice.value = '';
  input.value = '';
}

function useExample(question: string): void {
  input.value = question;
  sendError.value = '';
  // 点击示例后把焦点交给输入框，便于直接补充或发送
  void nextTick(() => {
    composerRef.value?.focus();
  });
}

/** 失败后重试：把失败的问题填回输入框，由人工确认后重新发送 */
function fillFailedQuestion(): void {
  const run = statusRun.value;
  if (!run) {
    return;
  }
  input.value = run.input ?? '';
  statusRun.value = null;
  pollNotice.value = '';
  sendError.value = '';
}

/** 消息角色 → 展示样式类名 */
function messageRoleClass(role: string): string {
  if (role === 'USER') {
    return 'msg--user';
  }
  if (role === 'ASSISTANT') {
    return 'msg--assistant';
  }
  return 'msg--system';
}

// ---------- 运行步骤面板（消息下方折叠区） ----------

function cachedRun(runId: string): RunDetailDto | null {
  return runCache[runId] ?? null;
}

function isRunExpanded(runId: string): boolean {
  return !collapsedRuns[runId];
}

function toggleRun(runId: string): void {
  if (collapsedRuns[runId]) {
    delete collapsedRuns[runId];
    void ensureRunLoaded(runId);
  } else {
    collapsedRuns[runId] = true;
  }
}

async function ensureRunLoaded(runId: string): Promise<void> {
  if (runCache[runId] || runLoading[runId]) {
    return;
  }
  runLoading[runId] = true;
  runErrors[runId] = '';
  try {
    const run = await getAgentRun(runId);
    runCache[runId] = run;
  } catch (err) {
    if (isApiError(err) && (err.status === 404 || err.status === 403)) {
      runErrors[runId] = '运行记录不存在或无权访问';
    } else {
      runErrors[runId] = errorText(err, '执行步骤加载失败，请稍后重试');
    }
  } finally {
    runLoading[runId] = false;
  }
}

// ---------- 发送与轮询 ----------

let pollToken = 0;
let disposed = false;

function sleep(ms: number): Promise<void> {
  return new Promise((resolve) => {
    setTimeout(resolve, ms);
  });
}

function stopPolling(): void {
  pollToken += 1;
  activeRunId.value = null;
}

async function handleSend(preset?: string): Promise<void> {
  if (isPolling.value) {
    ElMessage.info('当前会话有运行中的任务，请等待完成或取消后再提问');
    return;
  }
  if (sending.value) {
    return;
  }
  const text = (preset ?? input.value).trim();
  const invalid = validateAgentMessage(text);
  if (invalid) {
    if (text) {
      ElMessage.warning(invalid);
    }
    return;
  }
  sending.value = true;
  sendError.value = '';
  const targetSessionId = activeSessionId.value;
  try {
    const payload: ChatRequest = { message: text };
    if (targetSessionId) {
      payload.sessionId = targetSessionId;
    }
    if (projectId.value) {
      payload.projectId = projectId.value;
    }
    const accepted = await agentChat(payload);
    input.value = '';
    statusRun.value = null;
    pollNotice.value = '';
    activeSessionId.value = accepted.sessionId;
    // 立即刷新会话/消息（此时通常只有用户消息），随后显示执行中状态条并轮询
    await Promise.all([loadActiveSession(), loadSessions(false)]);
    void pollRun(accepted.runId);
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.code === 'SAE-AGENT-4001') {
      sendError.value = apiError.detail || '执行队列已满，请稍后重试';
    } else {
      sendError.value = apiError.detail || '发送失败，请稍后重试';
    }
  } finally {
    sending.value = false;
  }
}

/** 轮询运行状态直到终态（800ms 起 ×1.4 退避封顶 3s，最长 120s） */
async function pollRun(runId: string): Promise<void> {
  const myToken = ++pollToken;
  activeRunId.value = runId;
  pollNotice.value = '';
  let delay = POLL_INITIAL_MS;
  const startedAt = Date.now();
  while (!disposed && myToken === pollToken) {
    try {
      const run = await getAgentRun(runId);
      if (disposed || myToken !== pollToken) {
        return;
      }
      statusRun.value = run;
      runCache[runId] = run;
      pollNotice.value = '';
      if (isTerminalState(run.state)) {
        activeRunId.value = null;
        await handleRunFinished(run);
        return;
      }
    } catch (err) {
      if (disposed || myToken !== pollToken) {
        return;
      }
      const apiError = toApiError(err);
      if (apiError.status === 404 || apiError.status === 403 || apiError.status === 401) {
        activeRunId.value = null;
        pollNotice.value = apiError.detail || '运行记录不存在或无权访问';
        return;
      }
      // 网络抖动/5xx：保留提示并按退避继续轮询
      pollNotice.value = apiError.detail || '查询运行状态失败，正在重试…';
    }
    if (Date.now() - startedAt >= POLL_TIMEOUT_MS) {
      activeRunId.value = null;
      pollNotice.value = '查询运行状态超时（已等待 120 秒），请稍后刷新会话查看结果';
      return;
    }
    await sleep(delay);
    delay = Math.min(POLL_MAX_MS, Math.round(delay * POLL_FACTOR));
  }
}

/** 运行进入终态：刷新会话详情与消息；SUCCEEDED 收起状态条，失败/取消保留提示 */
async function handleRunFinished(run: RunDetailDto): Promise<void> {
  runCache[run.runId] = run;
  if (activeSessionId.value === null || activeSessionId.value === run.sessionId) {
    if (activeSessionId.value === null && run.sessionId) {
      activeSessionId.value = run.sessionId;
    }
    await Promise.all([loadActiveSession(), loadSessions(false)]);
    // loadActiveSession 可能以内联摘要覆盖，终态详情以 getAgentRun 为准
    runCache[run.runId] = run;
    delete collapsedRuns[run.runId];
  }
  if (run.state === 'SUCCEEDED') {
    statusRun.value = null;
    ElMessage.success('助手已完成答复');
    return;
  }
  statusRun.value = run;
}

async function handleCancel(): Promise<void> {
  const target = statusRun.value;
  if (!target || cancelling.value) {
    return;
  }
  cancelling.value = true;
  try {
    const resp = await cancelAgentRun(target.runId);
    const next: RunDetailDto = { ...target, state: resp.state, cancelRequested: true };
    statusRun.value = next;
    const cached = runCache[target.runId];
    if (cached) {
      runCache[target.runId] = { ...cached, state: resp.state, cancelRequested: true };
    }
    ElMessage.success('已请求取消，执行将在当前步骤后停止');
  } catch (err) {
    const apiError = toApiError(err);
    if (apiError.status === 409) {
      ElMessage.warning(apiError.detail || '运行已结束，无法取消');
      if (activeRunId.value === null) {
        await loadActiveSession();
      }
    } else {
      ElMessage.error(apiError.detail || '取消失败，请稍后重试');
    }
  } finally {
    cancelling.value = false;
  }
}

function handleComposerKeydown(event: Event | KeyboardEvent): void {
  const keyEvent = event as KeyboardEvent;
  if ((keyEvent.ctrlKey || keyEvent.metaKey) && keyEvent.key === 'Enter') {
    keyEvent.preventDefault();
    void handleSend();
  }
}

// ---------- 可用工具对话框 ----------

const toolsVisible = ref(false);
const tools = ref<ToolDefinition[]>([]);
const toolsLoading = ref(false);
const toolsError = ref('');

async function loadTools(): Promise<void> {
  toolsLoading.value = true;
  toolsError.value = '';
  try {
    const resp = await listAgentTools();
    tools.value = resp.items ?? [];
  } catch (err) {
    toolsError.value = errorText(err, '工具清单加载失败，请稍后重试');
  } finally {
    toolsLoading.value = false;
  }
}

function openToolsDialog(): void {
  toolsVisible.value = true;
  void loadTools();
}

// ---------- 项目列表 ----------

async function loadProjects(): Promise<void> {
  projectsLoading.value = true;
  projectsFailed.value = false;
  try {
    const result = await listProjects({ page: 1, pageSize: 50 });
    projects.value = result.items ?? [];
  } catch {
    projectsFailed.value = true;
  } finally {
    projectsLoading.value = false;
  }
}

// ---------- 消息区自动滚动到底部 ----------

const messageListRef = ref<HTMLElement | null>(null);

function scrollToBottom(): void {
  void nextTick(() => {
    const el = messageListRef.value;
    if (el) {
      el.scrollTop = el.scrollHeight;
    }
  });
}

watch(
  () => [messages.value.length, statusRun.value?.steps?.length ?? 0],
  () => {
    scrollToBottom();
  },
);

onMounted(() => {
  // 落地即工作台：不自动选中会话，仅加载会话列表 / 项目 / 业务概览
  void loadSessions(false);
  void loadProjects();
  void loadOverview();
  // 支持从其他页面带参进入：?sessionId= 选中指定会话，?q= 预填输入框
  const sessionId = typeof route.query.sessionId === 'string' ? route.query.sessionId.trim() : '';
  if (sessionId) {
    void selectSession(sessionId);
  }
  const preset = typeof route.query.q === 'string' ? route.query.q : '';
  if (preset) {
    input.value = preset;
    sendError.value = '';
  }
});

onScopeDispose(() => {
  disposed = true;
  stopPolling();
});
</script>

<template>
  <div class="agent-page">
    <PageHeader
      title="智能助手"
      subtitle="可检索已发布标准、解读条款、查询评分规则、查看台账统计；所有结论均为 AI 草稿，需评估员人工复核"
    />

    <div class="agent-layout">
      <!-- 左栏：会话列表 -->
      <aside class="session-panel">
        <div class="session-panel__actions">
          <el-button
            type="primary"
            class="session-panel__new"
            :disabled="!canSwitchSession"
            @click="startNewConversation"
          >
            <svg
              class="session-panel__new-icon"
              viewBox="0 0 20 20"
              fill="none"
              aria-hidden="true"
            >
              <path
                d="M10 4.5v11M4.5 10h11"
                stroke="currentColor"
                stroke-width="1.8"
                stroke-linecap="round"
              />
            </svg>
            新建会话
          </el-button>
          <el-button @click="openToolsDialog">
            可用工具
          </el-button>
        </div>
        <div class="session-panel__label">
          我的会话<span class="session-panel__count">{{ sessions.length }}</span>
        </div>
        <div class="session-list">
          <div
            v-if="sessionsLoading"
            class="session-list__hint"
          >
            正在加载会话…
          </div>
          <div
            v-else-if="sessionsError"
            class="session-list__error"
            role="alert"
          >
            <span>{{ sessionsError }}</span>
            <el-button
              size="small"
              text
              type="primary"
              @click="loadSessions(false)"
            >
              重试
            </el-button>
          </div>
          <div
            v-else-if="sessions.length === 0"
            class="session-list__hint"
          >
            暂无会话，在右侧输入问题即可开始新对话
          </div>
          <template v-else>
            <button
              v-for="session in sessions"
              :key="session.sessionId"
              type="button"
              class="session-item"
              :class="{ 'is-active': session.sessionId === activeSessionId }"
              :disabled="!canSwitchSession && session.sessionId !== activeSessionId"
              @click="selectSession(session.sessionId)"
            >
              <div class="session-item__title">
                {{ session.title || '新会话' }}
              </div>
              <div class="session-item__meta">
                <span>{{ formatDateTime(session.updatedAt) }}</span>
                <span>{{ session.messageCount }} 条消息</span>
              </div>
            </button>
          </template>
        </div>
      </aside>

      <!-- 右栏：工作台首页 / 消息流 + 输入区 -->
      <section class="chat-panel">
        <div class="chat-panel__head">
          <div class="chat-panel__head-main">
            <div class="chat-panel__title">
              {{ activeSession ? activeSession.title : '智能助手' }}
            </div>
            <div
              v-if="activeSession"
              class="chat-panel__meta"
            >
              <span>{{ sessionProjectLabel }}</span>
              <span>{{ activeSession.messageCount }} 条消息</span>
              <span>更新于 {{ formatDateTime(activeSession.updatedAt) }}</span>
            </div>
            <div
              v-else
              class="chat-panel__meta"
            >
              <span>统一工作台 · 业务概览与快捷入口</span>
            </div>
          </div>
          <el-button
            v-if="activeSession"
            size="small"
            text
            type="primary"
            :disabled="!canSwitchSession"
            @click="startNewConversation"
          >
            返回工作台
          </el-button>
        </div>

        <div
          ref="messageListRef"
          class="message-list"
        >
          <!-- 未选中会话：工作台首页（问候 + 真实 KPI + 模块快捷入口 + 示例问题） -->
          <div
            v-if="!activeSessionId && !detailLoading"
            class="workspace-home"
          >
            <section class="home-hero">
              <div
                class="home-hero__badge"
                aria-hidden="true"
              >
                <svg
                  viewBox="0 0 48 48"
                  fill="none"
                >
                  <path
                    d="M24 4 7 10.5v12.2C7 33.6 14.2 42.4 24 45c9.8-2.6 17-11.4 17-22.3V10.5L24 4Z"
                    fill="currentColor"
                    fill-opacity="0.14"
                    stroke="currentColor"
                    stroke-width="2.6"
                    stroke-linejoin="round"
                  />
                  <path
                    d="m16.5 24.2 5.4 5.4 10-11"
                    stroke="currentColor"
                    stroke-width="3"
                    stroke-linecap="round"
                    stroke-linejoin="round"
                  />
                </svg>
              </div>
              <div class="home-hero__text">
                <h2 class="home-hero__title">
                  {{ greeting }}
                </h2>
                <p class="home-hero__date">
                  {{ todayLabel }}
                </p>
                <p class="home-hero__desc">
                  我可以帮你检索已发布标准、解读条款、查询评分规则、查看台账统计。业务办理请使用下方快捷入口。
                </p>
              </div>
            </section>

            <section class="home-section">
              <div class="home-section__head">
                <h3 class="home-section__title">
                  业务概览
                </h3>
                <div class="home-section__aside">
                  <span
                    v-if="overviewError"
                    class="home-section__error"
                    role="alert"
                  >{{ overviewError }}</span>
                  <button
                    type="button"
                    class="link-btn"
                    :disabled="overviewLoading"
                    @click="loadOverview"
                  >
                    {{ overviewError ? '重试' : overviewLoading ? '刷新中…' : '刷新' }}
                  </button>
                </div>
              </div>
              <div
                class="kpi-grid"
                :class="{ 'is-pending': kpi.pending }"
              >
                <router-link
                  to="/ledger"
                  class="kpi-card"
                >
                  <span class="kpi-card__label">台账已确认</span>
                  <span class="kpi-card__value">
                    {{ kpi.confirmed }}<span
                      v-if="kpi.confirmed !== '—'"
                      class="kpi-card__unit"
                    >条</span>
                  </span>
                  <span class="kpi-card__sub">扣分合计 {{ kpi.deduction }} 分</span>
                </router-link>
                <router-link
                  to="/ledger"
                  class="kpi-card"
                >
                  <span class="kpi-card__label">待人工核定</span>
                  <span class="kpi-card__value">
                    {{ kpi.pendingManual }}<span
                      v-if="kpi.pendingManual !== '—'"
                      class="kpi-card__unit"
                    >条</span>
                  </span>
                  <span class="kpi-card__sub">台账中扣分待人工核定的条目</span>
                </router-link>
                <router-link
                  to="/ledger"
                  class="kpi-card"
                >
                  <span class="kpi-card__label">证据待补</span>
                  <span class="kpi-card__value">
                    {{ kpi.pendingEvidence }}<span
                      v-if="kpi.pendingEvidence !== '—'"
                      class="kpi-card__unit"
                    >条</span>
                  </span>
                  <span class="kpi-card__sub">台账中证据待补充的条目</span>
                </router-link>
                <router-link
                  to="/issues"
                  class="kpi-card"
                >
                  <span class="kpi-card__label">待办问题单</span>
                  <span class="kpi-card__value">
                    {{ kpi.todoTotal }}<span
                      v-if="kpi.todoTotal !== '—'"
                      class="kpi-card__unit"
                    >条</span>
                  </span>
                  <span class="kpi-card__sub">{{ kpi.todoDetail }}</span>
                </router-link>
              </div>
            </section>

            <section class="home-section">
              <div class="home-section__head">
                <h3 class="home-section__title">
                  快捷业务模块
                </h3>
              </div>
              <div class="module-grid">
                <router-link
                  v-for="card in visibleModules"
                  :key="card.to"
                  :to="card.to"
                  class="module-card"
                  :class="`tone--${card.tone}`"
                >
                  <span class="module-card__icon">
                    <svg
                      viewBox="0 0 24 24"
                      fill="none"
                      stroke="currentColor"
                      stroke-width="1.7"
                      stroke-linecap="round"
                      stroke-linejoin="round"
                      aria-hidden="true"
                    >
                      <path :d="card.icon" />
                    </svg>
                  </span>
                  <span class="module-card__body">
                    <span class="module-card__title">{{ card.title }}</span>
                    <span class="module-card__desc">{{ card.desc }}</span>
                  </span>
                  <svg
                    class="module-card__arrow"
                    viewBox="0 0 16 16"
                    fill="none"
                    aria-hidden="true"
                  >
                    <path
                      d="m6 3.5 4.5 4.5L6 12.5"
                      stroke="currentColor"
                      stroke-width="1.6"
                      stroke-linecap="round"
                      stroke-linejoin="round"
                    />
                  </svg>
                </router-link>
              </div>
            </section>

            <section class="home-section">
              <div class="home-section__head">
                <h3 class="home-section__title">
                  试试这样问
                </h3>
              </div>
              <div class="home-examples">
                <button
                  v-for="question in AGENT_EXAMPLE_QUESTIONS"
                  :key="question"
                  type="button"
                  class="example-btn example-btn--home"
                  :disabled="!canSwitchSession"
                  @click="useExample(question)"
                >
                  <svg
                    viewBox="0 0 16 16"
                    fill="none"
                    aria-hidden="true"
                  >
                    <path
                      d="M8 2.2 9.3 6l3.8 1.3-3.8 1.3L8 12.4 6.7 8.6 2.9 7.3 6.7 6 8 2.2Z"
                      fill="currentColor"
                      fill-opacity="0.18"
                      stroke="currentColor"
                      stroke-width="1.3"
                      stroke-linejoin="round"
                    />
                  </svg>
                  {{ question }}
                </button>
              </div>
            </section>

            <p class="home-disclaimer">
              所有 AI 结论均为草稿，须经评估员复核后采信。
            </p>
          </div>

          <div
            v-else-if="detailLoading && !detail"
            class="chat-hint"
          >
            正在加载会话…
          </div>

          <div
            v-else-if="detailError"
            class="chat-error"
            role="alert"
          >
            <span>{{ detailError }}</span>
            <el-button
              size="small"
              text
              type="primary"
              @click="loadActiveSession()"
            >
              重试加载
            </el-button>
          </div>

          <template v-else-if="detail">
            <div
              v-if="messages.length === 0"
              class="chat-hint"
            >
              该会话还没有消息，在下方输入问题开始对话。
            </div>

            <div
              v-for="msg in messages"
              :key="msg.messageId"
              class="msg"
              :class="messageRoleClass(msg.role)"
            >
              <div
                v-if="msg.role !== 'USER'"
                class="msg__avatar"
                aria-hidden="true"
              >
                {{ msg.role === 'ASSISTANT' ? 'AI' : '系' }}
              </div>
              <div class="msg__body">
                <div class="msg__meta">
                  <span class="msg__author">{{ msg.role === 'USER' ? '我' : msg.role === 'ASSISTANT' ? '智能助手' : '系统' }}</span>
                  <span class="msg__time">{{ formatDateTime(msg.createdAt) }}</span>
                </div>
                <div class="msg__bubble">
                  <div class="msg__content">
                    {{ msg.content }}
                  </div>
                </div>

                <!-- ASSISTANT 消息下方：该轮 run 的 ReAct 步骤折叠面板 -->
                <div
                  v-if="msg.role === 'ASSISTANT' && msg.runId"
                  class="run-panel"
                >
                  <button
                    type="button"
                    class="run-panel__toggle"
                    :aria-expanded="isRunExpanded(msg.runId)"
                    @click="toggleRun(msg.runId)"
                  >
                    <span class="run-panel__title">ReAct 执行步骤</span>
                    <el-tag
                      v-if="cachedRun(msg.runId)"
                      size="small"
                      :type="runStateTagType(cachedRun(msg.runId)?.state)"
                      effect="plain"
                    >
                      {{ formatRunState(cachedRun(msg.runId)?.state) }}
                    </el-tag>
                    <span
                      v-if="cachedRun(msg.runId)"
                      class="run-panel__meta"
                    >
                      {{ cachedRun(msg.runId)?.steps?.length ?? 0 }} 步 · {{ cachedRun(msg.runId)?.totalTokens ?? 0 }} tokens
                    </span>
                    <span class="run-panel__arrow">
                      {{ isRunExpanded(msg.runId) ? '收起' : '展开' }}
                    </span>
                  </button>
                  <div
                    v-if="isRunExpanded(msg.runId)"
                    class="run-panel__body"
                  >
                    <AgentRunSteps
                      :steps="cachedRun(msg.runId)?.steps"
                      :loading="!!runLoading[msg.runId]"
                      :error="runErrors[msg.runId] || ''"
                      @retry="ensureRunLoaded(msg.runId)"
                    />
                  </div>
                </div>
              </div>
            </div>
          </template>
        </div>

        <!-- 运行状态条：执行中显示取消按钮；失败/取消保留提示 -->
        <div
          v-if="statusRun"
          class="run-status"
          :class="{
            'run-status--active': statusActive,
            'run-status--failed': statusFailed,
            'run-status--cancelled': !statusActive && statusRun.state === 'CANCELLED',
          }"
          role="status"
        >
          <div class="run-status__head">
            <el-tag
              size="small"
              :type="runStateTagType(statusRun.state)"
            >
              {{ formatRunState(statusRun.state) }}
            </el-tag>
            <span class="run-status__text">
              <template v-if="statusActive">
                {{ statusRun.cancelRequested ? '已请求取消，等待当前步骤结束…' : '助手正在执行，步骤实时刷新…' }}
              </template>
              <template v-else-if="statusFailed">
                {{ statusRun.errorMessage || agentErrorHint(statusRun.errorCode) }}
              </template>
              <template v-else-if="statusRun.state === 'CANCELLED'">
                已取消{{ statusRun.errorMessage ? `：${statusRun.errorMessage}` : '' }}
              </template>
              <template v-else>
                {{ pollNotice || '运行状态查询已停止' }}
              </template>
            </span>
            <div class="run-status__actions">
              <el-button
                v-if="statusActive"
                size="small"
                type="danger"
                plain
                :loading="cancelling"
                :disabled="statusRun.cancelRequested || cancelling"
                @click="handleCancel"
              >
                取消
              </el-button>
              <template v-else>
                <el-button
                  v-if="statusFailed && statusRun.input"
                  size="small"
                  type="primary"
                  plain
                  @click="fillFailedQuestion"
                >
                  重试
                </el-button>
                <el-button
                  size="small"
                  text
                  @click="statusRun = null"
                >
                  关闭
                </el-button>
              </template>
            </div>
          </div>
          <div
            v-if="statusFailed"
            class="run-status__hint"
          >
            <template v-if="statusRun.errorCode">
              错误码：{{ statusRun.errorCode }}。
            </template>
            {{ agentErrorHint(statusRun.errorCode) }}；可重新发送相同问题重试。
          </div>
          <div
            v-if="!statusActive && !statusFailed && statusRun.state !== 'CANCELLED' && pollNotice"
            class="run-status__hint"
          >
            {{ pollNotice }}
          </div>
          <div
            v-if="statusRun.steps && statusRun.steps.length > 0"
            class="run-status__steps"
          >
            <div class="run-status__steps-title">
              本次运行步骤（{{ statusRun.steps.length }}）
            </div>
            <AgentRunSteps :steps="statusRun.steps" />
          </div>
        </div>

        <!-- 底部输入区（卡片化） -->
        <div class="composer">
          <div class="composer__card">
            <div class="composer__toolbar">
              <el-select
                v-model="projectId"
                class="composer__project"
                size="small"
                placeholder="不选项目（跨项目提问）"
                filterable
                clearable
                :loading="projectsLoading"
                :disabled="!canSwitchSession"
              >
                <el-option
                  v-for="project in projects"
                  :key="project.id"
                  :label="`${project.name}（${project.code}）`"
                  :value="project.id"
                />
              </el-select>
              <span class="composer__project-hint">
                {{ projectId ? '提问时会携带所选项目 ID，供助手工具使用' : '未选项目：助手按跨项目口径回答' }}
              </span>
              <span
                v-if="projectsFailed"
                class="composer__project-failed"
              >项目列表加载失败，可不选项目直接提问</span>
            </div>
            <el-input
              ref="composerRef"
              v-model="input"
              class="composer__input"
              type="textarea"
              :rows="3"
              :maxlength="MAX_AGENT_MESSAGE_LENGTH"
              show-word-limit
              resize="none"
              placeholder="输入你的问题，例如：机舱灭火器压力表超压该怎么办？（Ctrl+Enter 发送）"
              @keydown="handleComposerKeydown"
            />
            <div class="composer__footer">
              <div class="composer__examples">
                <button
                  v-for="question in AGENT_EXAMPLE_QUESTIONS"
                  :key="question"
                  type="button"
                  class="example-btn example-btn--small"
                  :disabled="!canSwitchSession"
                  @click="useExample(question)"
                >
                  {{ question }}
                </button>
              </div>
              <el-button
                type="primary"
                class="composer__send"
                :loading="sending"
                :disabled="!canSend"
                @click="handleSend()"
              >
                发送（Ctrl+Enter）
              </el-button>
            </div>
          </div>
          <div
            v-if="sendError"
            class="composer__error"
            role="alert"
          >
            {{ sendError }}
          </div>
          <div
            v-if="isPolling"
            class="composer__hint"
          >
            当前会话有运行中的任务，完成或取消后才能继续提问
          </div>
        </div>
      </section>
    </div>

    <!-- 可用工具对话框 -->
    <el-dialog
      v-model="toolsVisible"
      title="可用工具"
      width="760px"
      :close-on-click-modal="false"
    >
      <div
        v-if="toolsLoading"
        class="tools-hint"
      >
        正在加载工具清单…
      </div>
      <div
        v-else-if="toolsError"
        class="tools-error"
        role="alert"
      >
        <span>{{ toolsError }}</span>
        <el-button
          size="small"
          text
          type="primary"
          @click="loadTools"
        >
          重试
        </el-button>
      </div>
      <div
        v-else-if="tools.length === 0"
        class="tools-hint"
      >
        暂无可用工具
      </div>
      <div
        v-else
        class="tools-list"
      >
        <div
          v-for="tool in tools"
          :key="tool.name"
          class="tool-card"
        >
          <div class="tool-card__head">
            <span class="tool-card__name">{{ formatToolDisplayName(tool.name) }}</span>
          </div>
          <div class="tool-card__desc">
            {{ tool.description }}
          </div>
          <el-table
            :data="tool.parameters"
            size="small"
            border
            empty-text="无参数"
          >
            <el-table-column
              label="参数名"
              prop="name"
              width="140"
            />
            <el-table-column
              label="类型"
              width="90"
            >
              <template #default="{ row }">
                {{ formatParamType(row.type) }}
              </template>
            </el-table-column>
            <el-table-column
              label="必填"
              width="70"
            >
              <template #default="{ row }">
                <el-tag
                  size="small"
                  :type="row.required ? 'danger' : 'info'"
                  effect="plain"
                >
                  {{ row.required ? '必填' : '可选' }}
                </el-tag>
              </template>
            </el-table-column>
            <el-table-column
              label="说明"
              min-width="220"
            >
              <template #default="{ row }">
                {{ row.description }}
                <span
                  v-if="row.enumValues && row.enumValues.length > 0"
                  class="tool-card__enum"
                >可选值：{{ row.enumValues.join('、') }}</span>
              </template>
            </el-table-column>
          </el-table>
        </div>
      </div>
      <template #footer>
        <el-button @click="toolsVisible = false">
          关闭
        </el-button>
      </template>
    </el-dialog>
  </div>
</template>

<style scoped>
.agent-layout {
  display: grid;
  grid-template-columns: 288px minmax(0, 1fr);
  gap: 16px;
  align-items: stretch;
}

/* ---------- 左栏：会话列表 ---------- */
.session-panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
  height: calc(100vh - 212px);
  min-height: 620px;
  max-height: 900px;
  padding: 16px 14px;
  box-sizing: border-box;
  background: var(--sa-bg-card);
  border: 1px solid var(--sa-border);
  border-radius: var(--sa-radius-lg);
  box-shadow: var(--sa-shadow-sm);
}

.session-panel__actions {
  display: flex;
  gap: 8px;
}

.session-panel__new {
  flex: 1;
}

.session-panel__new-icon {
  width: 14px;
  height: 14px;
  margin-right: 4px;
}

.session-panel__label {
  display: flex;
  align-items: center;
  gap: 6px;
  padding: 0 2px;
  font-size: 12.5px;
  font-weight: 600;
  letter-spacing: 0.02em;
  color: var(--sa-text-secondary);
}

.session-panel__count {
  display: inline-flex;
  align-items: center;
  justify-content: center;
  min-width: 20px;
  height: 18px;
  padding: 0 6px;
  border-radius: 999px;
  font-size: 11.5px;
  font-weight: 600;
  color: var(--sa-text-secondary);
  background: var(--sa-bg-subtle);
  border: 1px solid var(--sa-border);
}

.session-list {
  display: flex;
  flex-direction: column;
  gap: 4px;
  flex: 1;
  min-height: 0;
  overflow-y: auto;
  padding-right: 2px;
}

.session-list__hint {
  padding: 12px 4px;
  font-size: 13px;
  line-height: 20px;
  color: var(--sa-text-secondary);
}

.session-list__error {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: var(--sa-danger);
}

.session-item {
  display: block;
  width: 100%;
  padding: 10px 12px;
  text-align: left;
  background: transparent;
  border: 1px solid transparent;
  border-radius: 10px;
  cursor: pointer;
  font: inherit;
  color: inherit;
  transition: background-color 0.16s ease, border-color 0.16s ease, box-shadow 0.16s ease;
}

.session-item:hover:not(:disabled) {
  background: var(--sa-bg-subtle);
  border-color: var(--sa-border);
}

.session-item.is-active {
  background: var(--sa-color-primary-soft);
  border-color: rgba(37, 99, 235, 0.32);
  box-shadow: inset 3px 0 0 var(--sa-color-primary);
}

.session-item.is-active .session-item__title {
  color: var(--sa-color-primary);
}

.session-item:disabled {
  cursor: not-allowed;
  opacity: 0.55;
}

.session-item__title {
  font-size: 14px;
  font-weight: 600;
  color: var(--sa-text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.session-item__meta {
  display: flex;
  justify-content: space-between;
  gap: 8px;
  margin-top: 4px;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

/* ---------- 右栏 ---------- */
.chat-panel {
  display: flex;
  flex-direction: column;
  height: calc(100vh - 212px);
  min-height: 620px;
  max-height: 900px;
  background: var(--sa-bg-card);
  border: 1px solid var(--sa-border);
  border-radius: var(--sa-radius-lg);
  box-shadow: var(--sa-shadow-sm);
  overflow: hidden;
}

.chat-panel__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 12px 18px;
  background: var(--sa-bg-card);
  border-bottom: 1px solid var(--sa-border);
}

.chat-panel__head-main {
  min-width: 0;
}

.chat-panel__title {
  font-size: 15px;
  font-weight: 600;
  color: var(--sa-text-primary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.chat-panel__meta {
  display: flex;
  flex-wrap: wrap;
  gap: 12px;
  margin-top: 3px;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.message-list {
  flex: 1;
  min-height: 0;
  padding: 20px 22px;
  overflow-y: auto;
  background: linear-gradient(180deg, #f8fafc 0%, var(--sa-bg-page) 100%);
  display: flex;
  flex-direction: column;
  gap: 16px;
}

.chat-hint {
  padding: 16px 4px;
  font-size: 13px;
  color: var(--sa-text-secondary);
}

.chat-error {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 10px 12px;
  font-size: 13px;
  color: var(--sa-danger);
  background: var(--sa-danger-bg);
  border: 1px solid var(--sa-danger-border);
  border-radius: 10px;
}

/* ---------- 工作台首页 ---------- */
.workspace-home {
  width: 100%;
  max-width: 920px;
  margin: 0 auto;
  padding: 4px 0 8px;
  display: flex;
  flex-direction: column;
  gap: 22px;
}

.home-hero {
  display: flex;
  align-items: flex-start;
  gap: 16px;
  padding: 4px 2px 0;
}

.home-hero__badge {
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 52px;
  height: 52px;
  border-radius: 16px;
  color: #ffffff;
  background: linear-gradient(135deg, #3b82f6 0%, #1d4ed8 100%);
  box-shadow: 0 10px 22px -10px rgba(37, 99, 235, 0.7);
}

.home-hero__badge svg {
  width: 30px;
  height: 30px;
}

.home-hero__text {
  min-width: 0;
}

.home-hero__title {
  margin: 0;
  font-size: 24px;
  line-height: 32px;
  font-weight: 700;
  letter-spacing: -0.01em;
  color: var(--sa-text-primary);
}

.home-hero__date {
  margin: 4px 0 0;
  font-size: 12.5px;
  color: var(--sa-text-secondary);
}

.home-hero__desc {
  margin: 8px 0 0;
  font-size: 14px;
  line-height: 22px;
  color: var(--sa-text-secondary);
}

.home-section {
  display: flex;
  flex-direction: column;
  gap: 10px;
}

.home-section__head {
  display: flex;
  align-items: center;
  justify-content: space-between;
  gap: 12px;
  padding: 0 2px;
}

.home-section__title {
  margin: 0;
  font-size: 13px;
  font-weight: 700;
  letter-spacing: 0.04em;
  color: var(--sa-text-secondary);
}

.home-section__aside {
  display: inline-flex;
  align-items: center;
  gap: 8px;
}

.home-section__error {
  font-size: 12px;
  color: var(--sa-danger);
}

.link-btn {
  padding: 0;
  font: inherit;
  font-size: 12.5px;
  font-weight: 500;
  color: var(--sa-color-primary);
  background: none;
  border: none;
  cursor: pointer;
}

.link-btn:hover:not(:disabled) {
  text-decoration: underline;
}

.link-btn:disabled {
  color: var(--sa-text-tertiary);
  cursor: default;
}

/* KPI 卡片 */
.kpi-grid {
  display: grid;
  grid-template-columns: repeat(4, minmax(0, 1fr));
  gap: 12px;
}

.kpi-card {
  display: flex;
  flex-direction: column;
  gap: 4px;
  padding: 14px 16px;
  text-decoration: none;
  background: var(--sa-bg-card);
  border: 1px solid var(--sa-border);
  border-radius: var(--sa-radius);
  box-shadow: var(--sa-shadow-xs);
  transition: transform 0.16s ease, box-shadow 0.16s ease, border-color 0.16s ease;
}

.kpi-card:hover {
  transform: translateY(-2px);
  border-color: rgba(37, 99, 235, 0.35);
  box-shadow: var(--sa-shadow-md);
}

.kpi-card__label {
  font-size: 12.5px;
  font-weight: 500;
  color: var(--sa-text-secondary);
}

.kpi-card__value {
  font-size: 26px;
  line-height: 34px;
  font-weight: 700;
  font-variant-numeric: tabular-nums;
  letter-spacing: -0.01em;
  color: var(--sa-text-primary);
}

.kpi-card__unit {
  margin-left: 3px;
  font-size: 12.5px;
  font-weight: 500;
  color: var(--sa-text-secondary);
}

.kpi-card__sub {
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.kpi-grid.is-pending .kpi-card__value {
  color: var(--sa-text-tertiary);
  animation: kpi-pulse 1.2s ease-in-out infinite;
}

@keyframes kpi-pulse {
  0%,
  100% {
    opacity: 0.45;
  }
  50% {
    opacity: 0.9;
  }
}

/* 快捷业务模块 */
.module-grid {
  display: grid;
  grid-template-columns: repeat(3, minmax(0, 1fr));
  gap: 12px;
}

.module-card {
  --tone: #2563eb;
  --tone-bg: #eff6ff;
  display: flex;
  align-items: center;
  gap: 12px;
  padding: 14px;
  text-decoration: none;
  background: var(--sa-bg-card);
  border: 1px solid var(--sa-border);
  border-radius: var(--sa-radius);
  box-shadow: var(--sa-shadow-xs);
  transition: transform 0.16s ease, box-shadow 0.16s ease, border-color 0.16s ease;
}

.module-card:hover {
  transform: translateY(-3px);
  border-color: rgba(37, 99, 235, 0.3);
  box-shadow: var(--sa-shadow-md);
}

.module-card:hover .module-card__arrow {
  color: var(--sa-color-primary);
  transform: translateX(2px);
}

.module-card__icon {
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 40px;
  height: 40px;
  border-radius: 12px;
  color: var(--tone);
  background: var(--tone-bg);
}

.module-card__icon svg {
  width: 21px;
  height: 21px;
}

.module-card__body {
  display: flex;
  flex-direction: column;
  gap: 2px;
  min-width: 0;
  flex: 1;
}

.module-card__title {
  font-size: 14px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.module-card__desc {
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-secondary);
  overflow: hidden;
  text-overflow: ellipsis;
  white-space: nowrap;
}

.module-card__arrow {
  flex-shrink: 0;
  width: 16px;
  height: 16px;
  color: var(--sa-text-tertiary);
  transition: color 0.16s ease, transform 0.16s ease;
}

.tone--blue {
  --tone: #2563eb;
  --tone-bg: #eff6ff;
}

.tone--green {
  --tone: #059669;
  --tone-bg: #ecfdf5;
}

.tone--amber {
  --tone: #d97706;
  --tone-bg: #fffbeb;
}

.tone--cyan {
  --tone: #0891b2;
  --tone-bg: #ecfeff;
}

.tone--violet {
  --tone: #7c3aed;
  --tone-bg: #f5f3ff;
}

.tone--slate {
  --tone: #475569;
  --tone-bg: #f1f5f9;
}

.tone--rose {
  --tone: #e11d48;
  --tone-bg: #fff1f2;
}

/* 示例问题 */
.home-examples {
  display: flex;
  flex-wrap: wrap;
  gap: 8px;
}

.home-disclaimer {
  margin: 0;
  padding: 2px 2px 0;
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-secondary);
}

/* ---------- 示例问题按钮 ---------- */
.example-btn {
  display: inline-flex;
  align-items: center;
  gap: 6px;
  padding: 7px 14px;
  font: inherit;
  font-size: 13px;
  line-height: 20px;
  color: var(--sa-color-primary);
  background: var(--sa-bg-card);
  border: 1px solid var(--sa-original-border);
  border-radius: var(--sa-radius-pill);
  cursor: pointer;
  transition: background-color 0.16s ease, border-color 0.16s ease, box-shadow 0.16s ease;
}

.example-btn:hover:not(:disabled) {
  background: var(--sa-bg-hover);
  border-color: var(--sa-color-primary);
  box-shadow: 0 2px 8px -2px rgba(37, 99, 235, 0.28);
}

.example-btn:disabled {
  cursor: not-allowed;
  opacity: 0.6;
}

.example-btn--home svg {
  width: 14px;
  height: 14px;
  flex-shrink: 0;
  color: #d97706;
}

.example-btn--small {
  padding: 3px 10px;
  font-size: 12px;
  line-height: 18px;
  border-radius: var(--sa-radius-pill);
}

/* ---------- 消息气泡 ---------- */
.msg {
  display: flex;
  align-items: flex-start;
  gap: 10px;
  max-width: 88%;
}

.msg--user {
  align-self: flex-end;
  flex-direction: row-reverse;
  max-width: 78%;
}

.msg--assistant,
.msg--system {
  align-self: flex-start;
}

.msg__avatar {
  flex-shrink: 0;
  display: inline-flex;
  align-items: center;
  justify-content: center;
  width: 32px;
  height: 32px;
  margin-top: 20px;
  border-radius: 50%;
  font-size: 11.5px;
  font-weight: 700;
  letter-spacing: 0.02em;
  color: #ffffff;
  background: linear-gradient(135deg, #3b82f6 0%, #1d4ed8 100%);
  box-shadow: 0 3px 8px -2px rgba(37, 99, 235, 0.5);
}

.msg--system .msg__avatar {
  background: #94a3b8;
  box-shadow: none;
}

.msg__body {
  display: flex;
  flex-direction: column;
  min-width: 0;
}

.msg--user .msg__body {
  align-items: flex-end;
}

.msg__meta {
  display: flex;
  align-items: center;
  gap: 8px;
  padding: 0 2px;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.msg__author {
  font-weight: 600;
  color: #475569;
}

.msg__time {
  color: var(--sa-text-secondary);
}

.msg__bubble {
  margin-top: 4px;
  padding: 10px 14px;
  border-radius: 14px;
  max-width: 100%;
}

.msg--user .msg__bubble {
  color: #1e3a8a;
  background: #dbeafe;
  border: 1px solid #bfdbfe;
  border-bottom-right-radius: 4px;
}

.msg--assistant .msg__bubble {
  color: var(--sa-text-primary);
  background: var(--sa-bg-card);
  border: 1px solid var(--sa-border);
  border-top-left-radius: 4px;
  box-shadow: var(--sa-shadow-sm);
}

.msg--system .msg__bubble {
  color: var(--sa-text-secondary);
  background: var(--sa-bg-subtle);
  border: 1px dashed var(--sa-border);
}

.msg__content {
  font-size: 14px;
  line-height: 23px;
  white-space: pre-wrap;
  word-break: break-word;
}

/* ---------- ReAct 步骤折叠面板 ---------- */
.run-panel {
  width: 100%;
  margin-top: 6px;
}

.run-panel__toggle {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
  width: 100%;
  padding: 7px 10px;
  font: inherit;
  font-size: 13px;
  text-align: left;
  color: var(--sa-text-primary);
  background: var(--sa-bg-card);
  border: 1px solid var(--sa-border);
  border-radius: 10px;
  cursor: pointer;
  transition: background-color 0.16s ease, border-color 0.16s ease;
}

.run-panel__toggle:hover {
  background: var(--sa-bg-hover);
  border-color: var(--sa-original-border);
}

.run-panel__title {
  font-weight: 600;
}

.run-panel__meta {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.run-panel__arrow {
  margin-left: auto;
  font-size: 12px;
  color: var(--sa-color-primary);
}

.run-panel__body {
  margin-top: 6px;
}

/* ---------- 运行状态条 ---------- */
.run-status {
  margin: 0 14px 10px;
  padding: 10px 12px;
  border: 1px solid var(--sa-border);
  border-radius: 12px;
  background: var(--sa-bg-subtle);
}

.run-status--active {
  background: var(--sa-ai-bg);
  border-color: var(--sa-ai-border);
}

.run-status--failed {
  background: var(--sa-danger-bg);
  border-color: var(--sa-danger-border);
}

.run-status--cancelled {
  background: var(--sa-bg-subtle);
}

.run-status__head {
  display: flex;
  align-items: center;
  gap: 8px;
}

.run-status__text {
  flex: 1;
  min-width: 0;
  font-size: 13px;
  line-height: 20px;
  color: var(--sa-text-primary);
  word-break: break-word;
}

.run-status--failed .run-status__text {
  color: var(--sa-danger);
  font-weight: 600;
}

.run-status__actions {
  flex-shrink: 0;
}

.run-status__hint {
  margin-top: 4px;
  font-size: 12px;
  line-height: 18px;
  color: var(--sa-text-secondary);
}

.run-status__steps {
  margin-top: 8px;
  max-height: 260px;
  overflow-y: auto;
}

.run-status__steps-title {
  margin-bottom: 6px;
  font-size: 12px;
  font-weight: 600;
  color: var(--sa-text-secondary);
}

/* ---------- 输入区（卡片化） ---------- */
.composer {
  padding: 12px 16px 14px;
  border-top: 1px solid var(--sa-border);
  background: var(--sa-bg-card);
  display: flex;
  flex-direction: column;
  gap: 8px;
}

.composer__card {
  display: flex;
  flex-direction: column;
  gap: 8px;
  padding: 10px 12px;
  background: var(--sa-bg-card);
  border: 1px solid var(--sa-border-strong);
  border-radius: 14px;
  box-shadow: var(--sa-shadow-sm);
  transition: border-color 0.16s ease, box-shadow 0.16s ease;
}

.composer__card:focus-within {
  border-color: var(--sa-color-primary);
  box-shadow: var(--sa-focus-ring);
}

.composer__toolbar {
  display: flex;
  align-items: center;
  flex-wrap: wrap;
  gap: 8px;
}

.composer__project {
  width: 260px;
}

.composer__project-hint {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.composer__project-failed {
  font-size: 12px;
  color: var(--sa-danger);
}

.composer__input :deep(.el-textarea__inner) {
  padding: 2px 0;
  background: transparent;
  border: none;
  box-shadow: none !important;
  font-size: 14px;
  line-height: 22px;
  color: var(--sa-text-primary);
}

.composer__input :deep(.el-input__count) {
  right: 0;
  bottom: 0;
  font-size: 11.5px;
  background: transparent;
  color: var(--sa-text-tertiary);
}

.composer__footer {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 12px;
  padding-top: 8px;
  border-top: 1px dashed var(--sa-border);
}

.composer__examples {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  flex: 1;
  min-width: 0;
}

.composer__send {
  flex-shrink: 0;
  height: 36px;
  padding: 0 18px;
  border-radius: 10px;
  font-weight: 600;
  box-shadow: 0 6px 14px -6px rgba(37, 99, 235, 0.55);
}

.composer__error {
  font-size: 13px;
  color: var(--sa-danger);
}

.composer__hint {
  font-size: 12px;
  color: var(--sa-text-secondary);
}

/* ---------- 工具对话框 ---------- */
.tools-hint {
  padding: 12px 0;
  font-size: 13px;
  color: var(--sa-text-secondary);
}

.tools-error {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 13px;
  color: var(--sa-danger);
}

.tools-list {
  display: flex;
  flex-direction: column;
  gap: 14px;
  max-height: 60vh;
  overflow-y: auto;
}

.tool-card {
  padding: 12px;
  border: 1px solid var(--sa-border);
  border-radius: var(--sa-radius);
}

.tool-card__head {
  display: flex;
  align-items: center;
  gap: 8px;
}

.tool-card__name {
  font-size: 14px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.tool-card__desc {
  margin: 6px 0 8px;
  font-size: 13px;
  line-height: 20px;
  color: var(--sa-text-secondary);
}

.tool-card__enum {
  display: block;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

/* 中等宽度下模块卡片改 2 列，避免文案挤压 */
@media (max-width: 1400px) {
  .module-grid {
    grid-template-columns: repeat(2, minmax(0, 1fr));
  }
}
</style>
