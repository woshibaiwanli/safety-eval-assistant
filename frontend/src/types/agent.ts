/**
 * M8 智能助手（Agent）接口类型。
 * 字段与 `.workbuddy/tmp/m8-spec.md` §4.6 的 DTO 一一对应：
 * JSON 驼峰、ID 一律字符串、时间为带偏移的 ISO-8601；枚举值为大写下划线。
 */

/** Agent 运行状态（6 态，后 4 态为终态） */
export type AgentRunState = 'PENDING' | 'RUNNING' | 'SUCCEEDED' | 'FAILED' | 'CANCELLED' | 'MAX_STEPS';

/** ReAct 步骤动作 */
export type AgentStepAction = 'TOOL_CALL' | 'FINAL' | 'ERROR';

/** 会话消息角色 */
export type AgentMessageRole = 'USER' | 'ASSISTANT' | 'SYSTEM';

/** 工具参数类型 */
export type ToolParameterType = 'STRING' | 'INTEGER' | 'NUMBER' | 'BOOLEAN';

/** 工具参数定义 */
export interface ToolParameter {
  name: string;
  type: ToolParameterType | string;
  required: boolean;
  description: string;
  /** 允许的枚举值；非枚举参数为 null 或空数组 */
  enumValues?: (string | null)[] | null;
}

/** 工具定义（GET /api/agent/tools 的 items 元素） */
export interface ToolDefinition {
  name: string;
  description: string;
  parameters: ToolParameter[];
}

/** GET /api/agent/tools 返回体（按 name 排序） */
export interface AgentToolListResponse {
  items: ToolDefinition[];
}

/** 会话摘要（列表 / 详情里的 session） */
export interface SessionDto {
  sessionId: string;
  title: string;
  projectId: string | null;
  modelId: string | null;
  messageCount: number;
  createdBy: string;
  createdAt: string;
  updatedAt: string;
}

/** 会话消息 */
export interface MessageDto {
  messageId: string;
  role: AgentMessageRole;
  content: string;
  /** 关联的运行 ID（USER 消息可为空，ASSISTANT 消息指向产出它的 run） */
  runId?: string | null;
  createdAt: string;
}

/** 运行摘要（会话详情 runs 最近 10 条） */
export interface RunBriefDto {
  runId: string;
  sessionId?: string;
  state: AgentRunState;
  input?: string | null;
  answer?: string | null;
  errorCode?: string | null;
  errorMessage?: string | null;
  modelId?: string | null;
  promptVersion?: string | null;
  stepCount?: number;
  totalTokens?: number;
  cancelRequested?: boolean;
  createdAt?: string | null;
  startedAt?: string | null;
  finishedAt?: string | null;
  /** 部分实现可能内联步骤；缺省时展开面板按 runId 懒加载 RunDetailDto */
  steps?: AgentStepDto[];
}

/** ReAct 执行步骤（agent_step 一行） */
export interface AgentStepDto {
  seq: number;
  thought: string | null;
  action: AgentStepAction;
  toolName: string | null;
  /** JSON 值：对象 / 数组 / null（由后端 JSONB 透传） */
  toolArguments: unknown;
  /** JSON 值：观察结果对象 / null */
  toolResult: unknown;
  toolSuccess: boolean | null;
  observationSummary: string | null;
  durationMs: number;
  errorMessage: string | null;
  createdAt?: string | null;
}

/** 运行详情（GET /api/agent/runs/{runId}） */
export interface RunDetailDto {
  runId: string;
  sessionId: string;
  state: AgentRunState;
  input: string | null;
  answer: string | null;
  errorCode: string | null;
  errorMessage: string | null;
  modelId: string | null;
  promptVersion: string | null;
  stepCount: number;
  totalTokens: number;
  cancelRequested: boolean;
  steps: AgentStepDto[];
  createdAt: string | null;
  startedAt: string | null;
  finishedAt: string | null;
}

/** GET /api/agent/sessions/{id} 返回体 */
export interface AgentSessionDetailResponse {
  session: SessionDto;
  messages: MessageDto[];
  runs: RunBriefDto[];
}

/** POST /api/agent/sessions 入参（均可空） */
export interface AgentSessionCreatePayload {
  title?: string;
  projectId?: string;
}

/** GET /api/agent/sessions 查询参数 */
export interface AgentSessionListQuery {
  page?: number;
  pageSize?: number;
  mine?: boolean;
}

/** POST /api/agent/chat 入参 */
export interface ChatRequest {
  sessionId?: string;
  message: string;
  projectId?: string;
}

/** POST /api/agent/chat 202 返回体 */
export interface ChatAcceptedResponse {
  sessionId: string;
  runId: string;
  state: AgentRunState;
}

/** POST /api/agent/runs/{runId}/cancel 返回体 */
export interface CancelRunResponse {
  runId: string;
  state: AgentRunState;
  cancelRequested: boolean;
}
