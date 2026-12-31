<script setup lang="ts">
import { computed, nextTick, onMounted, onScopeDispose, reactive, ref, watch } from 'vue';
import { ElMessage } from 'element-plus';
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
import { listProjects } from '@/api/projects';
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
  formatParamType,
  formatRunState,
  formatToolDisplayName,
  isActiveRunState,
  isFailedRunState,
  isTerminalState,
  runStateTagType,
  validateAgentMessage,
} from '@/utils/agent';
import { formatDateTime } from '@/utils/format';

// ---------- 轮询参数（m8-spec §5：800ms 起、退避至 3s、最长 120s） ----------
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
      // 会话不存在或无权访问：清空选中并提示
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
  void loadSessions(true);
  void loadProjects();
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
            :disabled="!canSwitchSession"
            @click="startNewConversation"
          >
            新建会话
          </el-button>
          <el-button @click="openToolsDialog">
            可用工具
          </el-button>
        </div>
        <div class="session-panel__label">
          我的会话（{{ sessions.length }}）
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

      <!-- 右栏：消息流 + 输入区 -->
      <section class="chat-panel">
        <div class="chat-panel__head">
          <div class="chat-panel__title">
            {{ activeSession ? activeSession.title : '新对话' }}
          </div>
          <div
            v-if="activeSession"
            class="chat-panel__meta"
          >
            <span>{{ sessionProjectLabel }}</span>
            <span>{{ activeSession.messageCount }} 条消息</span>
            <span>更新于 {{ formatDateTime(activeSession.updatedAt) }}</span>
          </div>
        </div>

        <div
          ref="messageListRef"
          class="message-list"
        >
          <!-- 未选中会话：引导（无会话时展示大标题空态） -->
          <div
            v-if="!activeSessionId && !detailLoading"
            class="chat-empty"
          >
            <template v-if="sessions.length === 0">
              <h2 class="chat-empty__title">
                智能助手
              </h2>
              <p class="chat-empty__desc">
                可以帮你检索已发布标准、解读条款、查询评分规则、查看台账统计，并在多轮对话中记住上下文。
              </p>
            </template>
            <template v-else>
              <h2 class="chat-empty__title">
                开始新的对话
              </h2>
              <p class="chat-empty__desc">
                在下方输入问题即可开始新对话，或从左侧选择已有会话继续。
              </p>
            </template>
            <p class="chat-empty__warn">
              所有结论均为 AI 草稿，需评估员人工复核后采信。
            </p>
            <div class="chat-empty__examples">
              <div class="chat-empty__examples-label">
                试试这样问：
              </div>
              <button
                v-for="question in AGENT_EXAMPLE_QUESTIONS"
                :key="question"
                type="button"
                class="example-btn"
                @click="useExample(question)"
              >
                {{ question }}
              </button>
            </div>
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
              :class="msg.role === 'USER' ? 'msg--user' : 'msg--assistant'"
            >
              <div class="msg__meta">
                <span>{{ msg.role === 'USER' ? '我' : msg.role === 'ASSISTANT' ? '智能助手' : '系统' }}</span>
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

        <!-- 底部输入区 -->
        <div class="composer">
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
            v-model="input"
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
              :loading="sending"
              :disabled="!canSend"
              @click="handleSend()"
            >
              发送（Ctrl+Enter）
            </el-button>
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
  grid-template-columns: 280px minmax(0, 1fr);
  gap: 16px;
  align-items: start;
}

/* ---------- 左栏 ---------- */
.session-panel {
  display: flex;
  flex-direction: column;
  gap: 12px;
  padding: 16px;
  background: var(--sa-bg-card);
  border: 1px solid var(--sa-border);
  border-radius: 8px;
}

.session-panel__actions {
  display: flex;
  gap: 8px;
}

.session-panel__label {
  font-size: 13px;
  font-weight: 600;
  color: var(--sa-text-secondary);
}

.session-list {
  display: flex;
  flex-direction: column;
  gap: 6px;
  max-height: 640px;
  overflow-y: auto;
}

.session-list__hint {
  padding: 12px 4px;
  font-size: 13px;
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
  border-radius: 6px;
  cursor: pointer;
  font: inherit;
  color: inherit;
}

.session-item:hover:not(:disabled) {
  background: var(--sa-bg-hover);
}

.session-item.is-active {
  background: var(--sa-bg-hover);
  border-color: var(--sa-color-primary);
}

.session-item:disabled {
  cursor: not-allowed;
  opacity: 0.6;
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
  min-height: 640px;
  max-height: calc(100vh - 180px);
  background: var(--sa-bg-card);
  border: 1px solid var(--sa-border);
  border-radius: 8px;
}

.chat-panel__head {
  padding: 12px 16px;
  border-bottom: 1px solid var(--sa-border);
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
  margin-top: 4px;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.message-list {
  flex: 1;
  min-height: 240px;
  padding: 16px;
  overflow-y: auto;
  background: var(--sa-bg-page);
  display: flex;
  flex-direction: column;
  gap: 14px;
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
  font-size: 13px;
  color: var(--sa-danger);
}

.chat-empty {
  margin: auto;
  max-width: 560px;
  padding: 24px 16px;
  text-align: center;
}

.chat-empty__title {
  margin: 0;
  font-size: 24px;
  line-height: 32px;
  font-weight: 600;
  color: var(--sa-text-primary);
}

.chat-empty__desc {
  margin: 12px 0 0;
  font-size: 14px;
  line-height: 22px;
  color: var(--sa-text-secondary);
}

.chat-empty__warn {
  margin: 8px 0 0;
  font-size: 13px;
  line-height: 20px;
  color: var(--sa-ai-text);
}

.chat-empty__examples {
  display: flex;
  flex-wrap: wrap;
  justify-content: center;
  gap: 8px;
  margin-top: 20px;
}

.chat-empty__examples-label {
  width: 100%;
  font-size: 13px;
  color: var(--sa-text-secondary);
}

.example-btn {
  padding: 6px 12px;
  font: inherit;
  font-size: 13px;
  color: var(--sa-color-primary);
  background: var(--sa-bg-card);
  border: 1px solid var(--sa-original-border);
  border-radius: 16px;
  cursor: pointer;
}

.example-btn:hover:not(:disabled) {
  background: var(--sa-bg-hover);
}

.example-btn:disabled {
  cursor: not-allowed;
  opacity: 0.6;
}

.example-btn--small {
  padding: 3px 10px;
  font-size: 12px;
  border-radius: 12px;
}

/* ---------- 消息气泡 ---------- */
.msg {
  display: flex;
  flex-direction: column;
  max-width: 86%;
}

.msg--user {
  align-self: flex-end;
  align-items: flex-end;
}

.msg--assistant {
  align-self: flex-start;
  align-items: flex-start;
}

.msg__meta {
  display: flex;
  align-items: center;
  gap: 8px;
  font-size: 12px;
  color: var(--sa-text-secondary);
}

.msg__time {
  color: var(--sa-text-secondary);
}

.msg__bubble {
  margin-top: 4px;
  padding: 10px 14px;
  border-radius: 8px;
  max-width: 100%;
}

.msg--user .msg__bubble {
  color: #ffffff;
  background: var(--sa-color-primary);
  border-bottom-right-radius: 2px;
}

.msg--assistant .msg__bubble {
  color: var(--sa-text-primary);
  background: var(--sa-bg-card);
  border: 1px solid var(--sa-border);
  border-bottom-left-radius: 2px;
}

.msg__content {
  font-size: 14px;
  line-height: 22px;
  white-space: pre-wrap;
  word-break: break-word;
}

.msg--assistant .msg__bubble .msg__content {
  padding: 0;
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
  padding: 6px 10px;
  font: inherit;
  font-size: 13px;
  text-align: left;
  color: var(--sa-text-primary);
  background: var(--sa-bg-card);
  border: 1px solid var(--sa-border);
  border-radius: 6px;
  cursor: pointer;
}

.run-panel__toggle:hover {
  background: var(--sa-bg-hover);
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
  padding: 10px 16px;
  border-top: 1px solid var(--sa-border);
  background: var(--sa-bg-card);
}

.run-status--active {
  background: var(--sa-ai-bg);
}

.run-status--failed {
  background: var(--sa-danger-bg);
}

.run-status--cancelled {
  background: var(--sa-bg-page);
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

/* ---------- 输入区 ---------- */
.composer {
  padding: 12px 16px 14px;
  border-top: 1px solid var(--sa-border);
  display: flex;
  flex-direction: column;
  gap: 8px;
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

.composer__footer {
  display: flex;
  align-items: flex-end;
  justify-content: space-between;
  gap: 12px;
}

.composer__examples {
  display: flex;
  flex-wrap: wrap;
  gap: 6px;
  flex: 1;
  min-width: 0;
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
  border-radius: 6px;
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
</style>
