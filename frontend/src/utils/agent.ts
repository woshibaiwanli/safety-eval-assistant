/**
 * M8 智能助手（Agent）工具：运行状态 / 步骤动作 / 工具名称的中文映射与 el-tag 颜色，
 * 终态判定、工具参数/观察结果的安全 JSON 展示、错误码兜底文案。
 * 口径与 `.workbuddy/tmp/m8-spec.md` §4.6 / §5 一致。
 */

import type { AgentRunState, AgentStepAction } from '@/types/agent';
import type { TagType } from './kb';

interface LabeledState {
  label: string;
  type: TagType;
  /** 终态：轮询到这些状态后停止 */
  terminal: boolean;
}

// ---------- 运行状态 ----------

export const RUN_STATES: Record<AgentRunState, LabeledState> = {
  PENDING: { label: '排队中', type: 'info', terminal: false },
  RUNNING: { label: '执行中', type: 'warning', terminal: false },
  SUCCEEDED: { label: '已完成', type: 'success', terminal: true },
  FAILED: { label: '失败', type: 'danger', terminal: true },
  CANCELLED: { label: '已取消', type: 'info', terminal: true },
  MAX_STEPS: { label: '达到步数上限', type: 'warning', terminal: true },
};

export const TERMINAL_RUN_STATES: AgentRunState[] = ['SUCCEEDED', 'FAILED', 'CANCELLED', 'MAX_STEPS'];

export function formatRunState(state: string | null | undefined): string {
  if (!state) {
    return '—';
  }
  return RUN_STATES[state as AgentRunState]?.label ?? state;
}

export function runStateTagType(state: string | null | undefined): TagType {
  if (!state) {
    return 'info';
  }
  return RUN_STATES[state as AgentRunState]?.type ?? 'info';
}

/** 是否终态（SUCCEEDED / FAILED / CANCELLED / MAX_STEPS） */
export function isTerminalState(state: string | null | undefined): boolean {
  if (!state) {
    return false;
  }
  return TERMINAL_RUN_STATES.includes(state as AgentRunState);
}

/** 是否进行中（PENDING / RUNNING，可取消） */
export function isActiveRunState(state: string | null | undefined): boolean {
  return state === 'PENDING' || state === 'RUNNING';
}

/** 是否失败类终态（需提示 errorCode 与 errorMessage，可重试） */
export function isFailedRunState(state: string | null | undefined): boolean {
  return state === 'FAILED' || state === 'MAX_STEPS';
}

// ---------- 步骤动作 ----------

const STEP_ACTIONS: Record<AgentStepAction, { label: string; type: TagType }> = {
  TOOL_CALL: { label: '工具调用', type: 'info' },
  FINAL: { label: '最终答复', type: 'success' },
  ERROR: { label: '错误', type: 'danger' },
};

export function formatStepAction(action: string | null | undefined): string {
  if (!action) {
    return '—';
  }
  return STEP_ACTIONS[action as AgentStepAction]?.label ?? action;
}

export function stepActionTagType(action: string | null | undefined): TagType {
  if (!action) {
    return 'info';
  }
  return STEP_ACTIONS[action as AgentStepAction]?.type ?? 'info';
}

// ---------- 工具名称 ----------

/** 内置工具的中文名；未知工具原样展示英文名 */
export const TOOL_LABELS: Record<string, string> = {
  kb_search: '知识库检索',
  clause_interpret: '条款解读',
  rule_lookup: '规则查询',
  ledger_stats: '台账统计',
};

export function formatToolName(toolName: string | null | undefined): string {
  if (!toolName) {
    return '—';
  }
  return TOOL_LABELS[toolName] ?? toolName;
}

/** 工具展示名：中文名（英文名），中文名与英文名相同/未知时只显示原名 */
export function formatToolDisplayName(toolName: string | null | undefined): string {
  if (!toolName) {
    return '—';
  }
  const label = TOOL_LABELS[toolName];
  return label ? `${label}（${toolName}）` : toolName;
}

/** 工具参数类型中文名 */
const PARAM_TYPE_LABELS: Record<string, string> = {
  STRING: '字符串',
  INTEGER: '整数',
  NUMBER: '数值',
  BOOLEAN: '布尔',
};

export function formatParamType(type: string | null | undefined): string {
  if (!type) {
    return '—';
  }
  return PARAM_TYPE_LABELS[type] ?? type;
}

// ---------- 工具参数 / 观察结果的安全 JSON 展示 ----------

/** 安全 JSON 字符串化：永不抛异常；字符串原样返回，若像 JSON 文本则尝试美化 */
function safeJsonStringify(value: unknown): string {
  if (typeof value === 'string') {
    const text = value.trim();
    if (text && (text.startsWith('{') || text.startsWith('['))) {
      try {
        return JSON.stringify(JSON.parse(text), null, 2);
      } catch {
        return value;
      }
    }
    return value;
  }
  try {
    const text = JSON.stringify(value, null, 2);
    return text === undefined ? String(value) : text;
  } catch {
    // 循环引用 / BigInt 等不可序列化值：退化为字符串，避免页面渲染崩溃
    try {
      return String(value);
    } catch {
      return '[无法展示]';
    }
  }
}

/** 工具参数 → 展示文本（null/undefined 显示 {}） */
export function formatToolArguments(args: unknown): string {
  if (args === null || args === undefined) {
    return '{}';
  }
  return safeJsonStringify(args);
}

/** 工具观察结果 → 展示文本（null/undefined 显示占位说明） */
export function formatToolResult(result: unknown): string {
  if (result === null || result === undefined) {
    return '（无观察结果）';
  }
  return safeJsonStringify(result);
}

// ---------- 错误码兜底文案 ----------

/** 错误码（运行 errorCode / 接口错误码）→ 中文兜底提示；后端已有 detail 时优先用 detail */
export const AGENT_ERROR_HINTS: Record<string, string> = {
  'SAE-AGENT-1001': '请求参数不合法，请检查问题内容后重试',
  'SAE-AGENT-2001': '会话、运行或项目不存在，或无权访问',
  'SAE-AGENT-2002': '运行已结束，无法取消',
  'SAE-AGENT-4001': '执行队列已满，请稍后重试',
  'SAE-AGENT-4003': '模型未按 ReAct 协议输出，请重试',
  'SAE-AGENT-4004': '服务重启导致执行中断，请重新发起',
  'SAE-AGENT-5000': '执行异常，请稍后重试',
  'SAE-AI-4001': 'AI 上游超时，请稍后重试',
  'SAE-AI-4002': 'AI 上游限流，请稍后重试',
  'SAE-AI-4003': 'AI 输出不合法，请重试',
  'SAE-AI-4004': 'AI 今日预算或调用次数已用完，请明日再试',
  'SAE-AI-4005': '未配置真实模型（REAL 模式缺 Key 或模型名），请联系管理员',
  AI_TIMEOUT: 'AI 上游超时，请稍后重试',
  AI_RATE_LIMITED: 'AI 上游限流，请稍后重试',
  AI_OUTPUT_INVALID: 'AI 输出不合法，请重试',
  AI_BUDGET_EXCEEDED: 'AI 今日预算或调用次数已用完，请明日再试',
  AI_NOT_CONFIGURED: '未配置真实模型（REAL 模式缺 Key 或模型名），请联系管理员',
};

export function agentErrorHint(code: string | null | undefined): string {
  if (!code) {
    return '执行失败，请稍后重试';
  }
  const hit = AGENT_ERROR_HINTS[code];
  if (hit) {
    return hit;
  }
  if (code.startsWith('SAE-AI-')) {
    return 'AI 服务暂时不可用，请稍后重试';
  }
  if (code.startsWith('SAE-AGENT-')) {
    return 'Agent 执行失败，请稍后重试';
  }
  return '执行失败，请稍后重试';
}

// ---------- 输入校验与示例 ----------

export const MAX_AGENT_MESSAGE_LENGTH = 2000;

/** 发送前校验：返回中文错误文案；通过返回 null */
export function validateAgentMessage(text: string | null | undefined): string | null {
  const value = (text ?? '').trim();
  if (!value) {
    return '请输入问题内容';
  }
  if (value.length > MAX_AGENT_MESSAGE_LENGTH) {
    return `问题不能超过 ${MAX_AGENT_MESSAGE_LENGTH} 字，请精简后重试`;
  }
  return null;
}

// ---------- 工作台首页：数字与日期格式化 ----------

/** 数量千分位格式化；空值/非法值返回占位符 — */
export function formatCount(value: number | null | undefined): string {
  if (value === null || value === undefined || !Number.isFinite(value)) {
    return '—';
  }
  return Math.round(value).toLocaleString('zh-CN');
}

/** 扣分值格式化：四舍五入保留 0–2 位小数（去掉末尾 0），空值/非法值返回 — */
export function formatPoints(value: number | null | undefined): string {
  if (value === null || value === undefined || !Number.isFinite(value)) {
    return '—';
  }
  const rounded = Math.round(value * 100) / 100;
  return rounded.toLocaleString('zh-CN', { maximumFractionDigits: 2 });
}

/** 按时段问候：05–11 上午好，12–17 下午好，其余晚上好 */
export function greetingByHour(hour: number): string {
  if (hour >= 5 && hour < 12) {
    return '上午好';
  }
  if (hour >= 12 && hour < 18) {
    return '下午好';
  }
  return '晚上好';
}

const WEEKDAY_LABELS = ['星期日', '星期一', '星期二', '星期三', '星期四', '星期五', '星期六'];

/** 当天日期标签：2026年12月31日 星期四 */
export function formatDateWithWeekday(date: Date): string {
  return `${date.getFullYear()}年${date.getMonth() + 1}月${date.getDate()}日 ${WEEKDAY_LABELS[date.getDay()]}`;
}

/** 示例快捷问题（点击填入输入框） */
export const AGENT_EXAMPLE_QUESTIONS: string[] = [
  '机舱灭火器压力表超压该怎么办？',
  '解读 SYN-LXFD-04-001 的要求',
  '现在台账扣分合计是多少？',
];
