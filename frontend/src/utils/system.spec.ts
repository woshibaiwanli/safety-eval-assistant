import { describe, expect, it } from 'vitest';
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
} from './system';
import { formatDateTime } from './format';

describe('utils/system 枚举映射', () => {
  it('角色：ADMIN 管理员 / ASSESSOR 评估员，未知值原样返回，空值 —', () => {
    expect(USER_ROLES.map((item) => item.value)).toEqual(['ADMIN', 'ASSESSOR']);
    expect(formatUserRole('ADMIN')).toBe('管理员');
    expect(formatUserRole('ASSESSOR')).toBe('评估员');
    expect(formatUserRole('AUDITOR')).toBe('AUDITOR');
    expect(formatUserRole(null)).toBe('—');
    expect(formatUserRole(undefined)).toBe('—');
    expect(userRoleTagType('ADMIN')).toBe('warning');
    expect(userRoleTagType('ASSESSOR')).toBe('info');
    expect(userRoleTagType('AUDITOR')).toBe('info');
  });

  it('账号状态：ACTIVE 启用 / DISABLED 停用，标签颜色区分', () => {
    expect(USER_STATUSES.map((item) => item.value)).toEqual(['ACTIVE', 'DISABLED']);
    expect(formatUserStatus('ACTIVE')).toBe('启用');
    expect(formatUserStatus('DISABLED')).toBe('停用');
    expect(formatUserStatus('')).toBe('—');
    expect(userStatusTagType('ACTIVE')).toBe('success');
    expect(userStatusTagType('DISABLED')).toBe('info');
    expect(userStatusTagType('UNKNOWN')).toBe('info');
  });

  it('AI 用途：9 个枚举码全部有中文名', () => {
    const expected: Record<string, string> = {
      F1_MATCH: '条款匹配',
      F2_INTERPRET: '条款解读',
      F3_EXTRACT: '要素抽取',
      F3_NORMALIZE: '文本规范化',
      F3_FOLLOWUP: '追问润色',
      F4_SINGLE: '整改方案',
      EMBED_QUERY: '查询向量化',
      EMBED_DOC: '文档向量化',
      AGENT_CHAT: '智能助手对话',
    };
    expect(AI_PURPOSES.map((item) => item.value)).toEqual(Object.keys(expected));
    for (const [code, label] of Object.entries(expected)) {
      expect(formatAiPurpose(code)).toBe(label);
    }
    expect(formatAiPurpose('UNKNOWN_PURPOSE')).toBe('UNKNOWN_PURPOSE');
    expect(formatAiPurpose(null)).toBe('—');
  });

  it('AI 调用状态：成功/失败/超时/运行中/证据不足未调用模型，标签颜色区分', () => {
    expect(formatAiCallStatus('SUCCEEDED')).toBe('成功');
    expect(formatAiCallStatus('FAILED')).toBe('失败');
    expect(formatAiCallStatus('TIMEOUT')).toBe('超时');
    expect(formatAiCallStatus('RUNNING')).toBe('运行中');
    expect(formatAiCallStatus('REJECTED_INSUFFICIENT_EVIDENCE')).toBe('证据不足未调用模型');
    expect(formatAiCallStatus('')).toBe('—');
    expect(aiCallStatusTagType('SUCCEEDED')).toBe('success');
    expect(aiCallStatusTagType('FAILED')).toBe('danger');
    expect(aiCallStatusTagType('TIMEOUT')).toBe('warning');
    expect(aiCallStatusTagType('REJECTED_INSUFFICIENT_EVIDENCE')).toBe('info');
    expect(aiCallStatusTagType(null)).toBe('info');
    // 每个下拉项都有 label；带 type 的项必须是合法 el-tag 类型
    for (const item of AI_CALL_STATUSES) {
      expect(item.label.length).toBeGreaterThan(0);
      expect(['info', 'success', 'warning', 'danger']).toContain(item.type);
    }
  });

  it('审计大类：SECURITY 安全 / BUSINESS 业务 / SYSTEM 系统，标签颜色区分', () => {
    expect(AUDIT_CATEGORIES.map((item) => item.value)).toEqual(['SECURITY', 'BUSINESS', 'SYSTEM']);
    expect(formatAuditCategory('SECURITY')).toBe('安全');
    expect(formatAuditCategory('BUSINESS')).toBe('业务');
    expect(formatAuditCategory('SYSTEM')).toBe('系统');
    expect(formatAuditCategory(null)).toBe('—');
    expect(auditCategoryTagType('SECURITY')).toBe('warning');
    expect(auditCategoryTagType('BUSINESS')).toBe('success');
    expect(auditCategoryTagType('SYSTEM')).toBe('info');
    expect(auditCategoryTagType('OTHER')).toBe('info');
  });
});

describe('utils/system 格式化', () => {
  it('formatTokens：整数千分位，空值/非法值 —', () => {
    expect(formatTokens(0)).toBe('0');
    expect(formatTokens(999)).toBe('999');
    expect(formatTokens(12345)).toBe('12,345');
    expect(formatTokens(1234567)).toBe('1,234,567');
    expect(formatTokens(-1234)).toBe('-1,234');
    expect(formatTokens('900')).toBe('900');
    expect(formatTokens(null)).toBe('—');
    expect(formatTokens(undefined)).toBe('—');
    expect(formatTokens('')).toBe('—');
    expect(formatTokens('abc')).toBe('—');
    expect(formatTokens(Number.NaN)).toBe('—');
  });

  it('formatDurationMs：1000ms 以下用 ms，以上折算为秒（两位小数）', () => {
    expect(formatDurationMs(0)).toBe('0 ms');
    expect(formatDurationMs(850)).toBe('850 ms');
    expect(formatDurationMs(999)).toBe('999 ms');
    expect(formatDurationMs(1000)).toBe('1.00 s');
    expect(formatDurationMs(1234)).toBe('1.23 s');
    expect(formatDurationMs('61500')).toBe('61.50 s');
    expect(formatDurationMs(null)).toBe('—');
    expect(formatDurationMs(-1)).toBe('—');
    expect(formatDurationMs('abc')).toBe('—');
  });

  it('formatAuditActor：优先用户名，其次 ID（数字 ID 也转字符串），都空则 —', () => {
    expect(formatAuditActor({ actorUsername: 'admin', actorId: '1' })).toBe('admin');
    expect(formatAuditActor({ actorUsername: null, actorId: '42' })).toBe('42');
    expect(formatAuditActor({ actorUsername: '', actorId: 42 })).toBe('42');
    expect(formatAuditActor({ actorUsername: null, actorId: 0 })).toBe('0');
    expect(formatAuditActor({ actorUsername: null, actorId: null })).toBe('—');
    expect(formatAuditActor({})).toBe('—');
  });

  it('prettyJson：对象/JSON 文本美化为 2 空格缩进，普通文本原样，空值 —', () => {
    expect(prettyJson({ username: 'zhangsan', roles: ['ASSESSOR'], sessionInvalidated: false })).toBe(
      [
        '{',
        '  "username": "zhangsan",',
        '  "roles": [',
        '    "ASSESSOR"',
        '  ],',
        '  "sessionInvalidated": false',
        '}',
      ].join('\n'),
    );
    expect(prettyJson('{"a":1,"b":[2,3]}')).toBe('{\n  "a": 1,\n  "b": [\n    2,\n    3\n  ]\n}');
    expect(prettyJson('账号已停用，旧会话失效')).toBe('账号已停用，旧会话失效');
    expect(prettyJson(null)).toBe('—');
    expect(prettyJson(undefined)).toBe('—');
    expect(prettyJson('')).toBe('—');
    expect(prettyJson('   ')).toBe('—');
    expect(prettyJson(3)).toBe('3');
    expect(prettyJson(false)).toBe('false');
    expect(prettyJson([1, 'a'])).toBe('[\n  1,\n  "a"\n]');
  });

  it('formatDateTime 复用 @/utils/format：按本地时区格式化可读输出（不依赖运行环境时区），空值 —', () => {
    // 用无偏移的本地时间字面量断言，避免 CI（UTC）与本地（+08:00）时区差异导致假失败
    expect(formatDateTime('2026-12-30T09:00:00')).toBe('2026-12-30 09:00');
    expect(formatDateTime(null)).toBe('—');
    expect(formatDateTime('not-a-date')).toBe('not-a-date');
  });
});
