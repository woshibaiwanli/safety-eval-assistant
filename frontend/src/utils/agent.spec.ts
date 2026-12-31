import { describe, expect, it } from 'vitest';
import {
  AGENT_ERROR_HINTS,
  AGENT_EXAMPLE_QUESTIONS,
  MAX_AGENT_MESSAGE_LENGTH,
  RUN_STATES,
  TERMINAL_RUN_STATES,
  TOOL_LABELS,
  agentErrorHint,
  formatCount,
  formatDateWithWeekday,
  formatParamType,
  formatPoints,
  formatRunState,
  formatStepAction,
  formatToolArguments,
  formatToolDisplayName,
  formatToolName,
  formatToolResult,
  greetingByHour,
  isActiveRunState,
  isFailedRunState,
  isTerminalState,
  runStateTagType,
  stepActionTagType,
  validateAgentMessage,
} from './agent';

describe('agent 运行状态映射', () => {
  it('六种运行状态的中文与标签颜色', () => {
    expect(formatRunState('PENDING')).toBe('排队中');
    expect(formatRunState('RUNNING')).toBe('执行中');
    expect(formatRunState('SUCCEEDED')).toBe('已完成');
    expect(formatRunState('FAILED')).toBe('失败');
    expect(formatRunState('CANCELLED')).toBe('已取消');
    expect(formatRunState('MAX_STEPS')).toBe('达到步数上限');
    expect(formatRunState(null)).toBe('—');
    expect(formatRunState('UNKNOWN')).toBe('UNKNOWN');
  });

  it('RUN_STATES 的颜色与终态标记', () => {
    expect(RUN_STATES.PENDING).toEqual({ label: '排队中', type: 'info', terminal: false });
    expect(RUN_STATES.RUNNING).toEqual({ label: '执行中', type: 'warning', terminal: false });
    expect(RUN_STATES.SUCCEEDED).toEqual({ label: '已完成', type: 'success', terminal: true });
    expect(RUN_STATES.FAILED).toEqual({ label: '失败', type: 'danger', terminal: true });
    expect(RUN_STATES.CANCELLED).toEqual({ label: '已取消', type: 'info', terminal: true });
    expect(RUN_STATES.MAX_STEPS).toEqual({ label: '达到步数上限', type: 'warning', terminal: true });
    expect(runStateTagType('SUCCEEDED')).toBe('success');
    expect(runStateTagType('FAILED')).toBe('danger');
    expect(runStateTagType('RUNNING')).toBe('warning');
    expect(runStateTagType(null)).toBe('info');
    expect(runStateTagType('MAX_STEPS')).toBe('warning');
  });

  it('终态 / 进行中 / 失败类判定', () => {
    expect(TERMINAL_RUN_STATES).toEqual(['SUCCEEDED', 'FAILED', 'CANCELLED', 'MAX_STEPS']);
    expect(isTerminalState('PENDING')).toBe(false);
    expect(isTerminalState('RUNNING')).toBe(false);
    expect(isTerminalState('SUCCEEDED')).toBe(true);
    expect(isTerminalState('FAILED')).toBe(true);
    expect(isTerminalState('CANCELLED')).toBe(true);
    expect(isTerminalState('MAX_STEPS')).toBe(true);
    expect(isTerminalState(null)).toBe(false);
    expect(isTerminalState(undefined)).toBe(false);
    expect(isActiveRunState('PENDING')).toBe(true);
    expect(isActiveRunState('RUNNING')).toBe(true);
    expect(isActiveRunState('SUCCEEDED')).toBe(false);
    expect(isActiveRunState(null)).toBe(false);
    expect(isFailedRunState('FAILED')).toBe(true);
    expect(isFailedRunState('MAX_STEPS')).toBe(true);
    expect(isFailedRunState('CANCELLED')).toBe(false);
    expect(isFailedRunState('SUCCEEDED')).toBe(false);
  });
});

describe('agent 步骤动作与工具名称映射', () => {
  it('动作中文与标签颜色', () => {
    expect(formatStepAction('TOOL_CALL')).toBe('工具调用');
    expect(formatStepAction('FINAL')).toBe('最终答复');
    expect(formatStepAction('ERROR')).toBe('错误');
    expect(formatStepAction(null)).toBe('—');
    expect(formatStepAction('OTHER')).toBe('OTHER');
    expect(stepActionTagType('TOOL_CALL')).toBe('info');
    expect(stepActionTagType('FINAL')).toBe('success');
    expect(stepActionTagType('ERROR')).toBe('danger');
    expect(stepActionTagType(undefined)).toBe('info');
  });

  it('内置工具中文名；未知工具原样展示', () => {
    expect(TOOL_LABELS).toEqual({
      kb_search: '知识库检索',
      clause_interpret: '条款解读',
      rule_lookup: '规则查询',
      ledger_stats: '台账统计',
    });
    expect(formatToolName('kb_search')).toBe('知识库检索');
    expect(formatToolName('clause_interpret')).toBe('条款解读');
    expect(formatToolName('rule_lookup')).toBe('规则查询');
    expect(formatToolName('ledger_stats')).toBe('台账统计');
    expect(formatToolName('custom_tool')).toBe('custom_tool');
    expect(formatToolName(null)).toBe('—');
    expect(formatToolDisplayName('kb_search')).toBe('知识库检索（kb_search）');
    expect(formatToolDisplayName('custom_tool')).toBe('custom_tool');
    expect(formatToolDisplayName('')).toBe('—');
  });

  it('参数类型中文', () => {
    expect(formatParamType('STRING')).toBe('字符串');
    expect(formatParamType('INTEGER')).toBe('整数');
    expect(formatParamType('NUMBER')).toBe('数值');
    expect(formatParamType('BOOLEAN')).toBe('布尔');
    expect(formatParamType('UNKNOWN')).toBe('UNKNOWN');
    expect(formatParamType(null)).toBe('—');
  });
});

describe('agent 工具参数 / 观察结果的安全 JSON 展示', () => {
  it('formatToolArguments：null/undefined 显示 {}，对象美化缩进', () => {
    expect(formatToolArguments(null)).toBe('{}');
    expect(formatToolArguments(undefined)).toBe('{}');
    expect(formatToolArguments({ query: '灭火器', topK: 3 })).toBe(
      '{\n  "query": "灭火器",\n  "topK": 3\n}',
    );
    expect(formatToolArguments({})).toBe('{}');
  });

  it('formatToolResult：null 显示占位说明；JSON 字符串会被解析美化', () => {
    expect(formatToolResult(null)).toBe('（无观察结果）');
    expect(formatToolResult(undefined)).toBe('（无观察结果）');
    expect(formatToolResult({ aiStatus: 'GENERATED_DRAFT' })).toBe('{\n  "aiStatus": "GENERATED_DRAFT"\n}');
    expect(formatToolResult('{"error":"工具执行超时"}')).toBe('{\n  "error": "工具执行超时"\n}');
    expect(formatToolResult('纯文本结果')).toBe('纯文本结果');
  });

  it('不可序列化值不抛异常，退化为字符串', () => {
    const circular: Record<string, unknown> = { name: '自引用' };
    circular.self = circular;
    const text = formatToolArguments(circular);
    expect(typeof text).toBe('string');
    expect(text.length).toBeGreaterThan(0);
    expect(formatToolResult(undefined)).not.toBe('');
  });
});

describe('agent 错误码兜底文案', () => {
  it('已知错误码返回中文提示', () => {
    expect(agentErrorHint('SAE-AGENT-2001')).toBe(AGENT_ERROR_HINTS['SAE-AGENT-2001']);
    expect(agentErrorHint('SAE-AGENT-4001')).toBe('执行队列已满，请稍后重试');
    expect(agentErrorHint('SAE-AGENT-4003')).toBe('模型未按 ReAct 协议输出，请重试');
    expect(agentErrorHint('SAE-AGENT-4004')).toBe('服务重启导致执行中断，请重新发起');
    expect(agentErrorHint('SAE-AI-4005')).toContain('未配置真实模型');
    expect(agentErrorHint('AI_NOT_CONFIGURED')).toContain('未配置真实模型');
  });

  it('未知错误码按前缀兜底', () => {
    expect(agentErrorHint('SAE-AI-9999')).toBe('AI 服务暂时不可用，请稍后重试');
    expect(agentErrorHint('SAE-AGENT-9999')).toBe('Agent 执行失败，请稍后重试');
    expect(agentErrorHint('SOMETHING_ELSE')).toBe('执行失败，请稍后重试');
    expect(agentErrorHint(null)).toBe('执行失败，请稍后重试');
    expect(agentErrorHint('')).toBe('执行失败，请稍后重试');
  });
});

describe('agent 输入校验与示例', () => {
  it('validateAgentMessage：空串/纯空白/超长拦截，正常放行', () => {
    expect(MAX_AGENT_MESSAGE_LENGTH).toBe(2000);
    expect(validateAgentMessage('')).toBe('请输入问题内容');
    expect(validateAgentMessage('   \n ')).toBe('请输入问题内容');
    expect(validateAgentMessage(null)).toBe('请输入问题内容');
    expect(validateAgentMessage('a'.repeat(2000))).toBeNull();
    expect(validateAgentMessage('a'.repeat(2001))).toContain('2000');
    expect(validateAgentMessage('  机舱灭火器压力表超压该怎么办？ ')).toBeNull();
  });

  it('示例问题非空且覆盖三类场景', () => {
    expect(AGENT_EXAMPLE_QUESTIONS.length).toBeGreaterThanOrEqual(3);
    expect(AGENT_EXAMPLE_QUESTIONS.some((q) => q.includes('解读'))).toBe(true);
    expect(AGENT_EXAMPLE_QUESTIONS.some((q) => q.includes('台账'))).toBe(true);
    for (const question of AGENT_EXAMPLE_QUESTIONS) {
      expect(validateAgentMessage(question)).toBeNull();
    }
  });
});

describe('agent 工作台首页格式化', () => {
  it('formatCount：千分位整数，空值/非法值显示 —', () => {
    expect(formatCount(0)).toBe('0');
    expect(formatCount(44)).toBe('44');
    expect(formatCount(1234)).toBe('1,234');
    expect(formatCount(1234567)).toBe('1,234,567');
    expect(formatCount(12.6)).toBe('13');
    expect(formatCount(null)).toBe('—');
    expect(formatCount(undefined)).toBe('—');
    expect(formatCount(Number.NaN)).toBe('—');
  });

  it('formatPoints：保留 0–2 位小数并去掉末尾 0', () => {
    expect(formatPoints(0)).toBe('0');
    expect(formatPoints(12)).toBe('12');
    expect(formatPoints(12.5)).toBe('12.5');
    expect(formatPoints(12.345)).toBe('12.35');
    expect(formatPoints(12.300000000000001)).toBe('12.3');
    expect(formatPoints(1234.5)).toBe('1,234.5');
    expect(formatPoints(null)).toBe('—');
    expect(formatPoints(Number.NaN)).toBe('—');
  });

  it('greetingByHour：按时段返回上午好/下午好/晚上好', () => {
    expect(greetingByHour(5)).toBe('上午好');
    expect(greetingByHour(11)).toBe('上午好');
    expect(greetingByHour(12)).toBe('下午好');
    expect(greetingByHour(17)).toBe('下午好');
    expect(greetingByHour(18)).toBe('晚上好');
    expect(greetingByHour(23)).toBe('晚上好');
    expect(greetingByHour(0)).toBe('晚上好');
    expect(greetingByHour(4)).toBe('晚上好');
  });

  it('formatDateWithWeekday：年月日 + 星期', () => {
    expect(formatDateWithWeekday(new Date(2026, 11, 31))).toBe('2026年12月31日 星期四');
    expect(formatDateWithWeekday(new Date(2026, 0, 4))).toBe('2026年1月4日 星期日');
    expect(formatDateWithWeekday(new Date(2025, 5, 7))).toBe('2025年6月7日 星期六');
  });
});
