import { describe, expect, it } from 'vitest';
import type { ChecklistItem, InterpretResponse } from '@/types/interpret';
import {
  GENERIC_VERSION_BANNER,
  buildInterpretPayload,
  canRetry,
  formatChecklistType,
  formatIssueSource,
  formatSourceLabel,
  groupChecklist,
  hasLinkedRules,
  hasQuote,
  isCustomUnverified,
  isDeprecated,
  isGenericVersion,
  isNotGenerated,
  issueSourceTagType,
  sourceLabelTagType,
  truncateText,
  validateClauseId,
  validateNoteContent,
  validateSupplement,
} from './interpret';

function buildResponse(overrides: Partial<InterpretResponse> = {}): InterpretResponse {
  return {
    clause: {
      clauseId: '5',
      clauseNo: 'SYN-LXFD-04-001',
      title: '风机机舱灭火器配置与检查',
      standardNo: 'SYN-LXFD-2026',
      standardName: '陆上风电评估演示标准（合成）',
      standardVersionId: '1',
      versionLabel: 'V1.0（合成）',
      effectStatus: 'EFFECTIVE',
      effectiveDate: '2026-03-01',
      publishedAt: '2026-12-30T10:00:00+08:00',
      mandatory: 'MANDATORY',
      isCustomUnverified: true,
      quote: '机舱内应配置灭火器，并按周期检查。',
      anchors: [],
    },
    profile: null,
    genericVersion: false,
    interpretation: null,
    linkedRules: [],
    ai: {
      aiStatus: 'GENERATED_DRAFT',
      aiCallId: 'call-1',
      purpose: 'F2_INTERPRET',
      promptVersion: 'f2-interpret@v1',
      modelId: 'stub-chat-v0',
      confidence: 'MEDIUM',
      citations: [],
      missingFields: [],
      warnings: [],
      suggestedActions: [],
      degraded: false,
      degradeReason: null,
      generatedAt: null,
    },
    tookMs: 120,
    ...overrides,
  };
}

describe('utils/interpret 来源标签映射', () => {
  it('ORIGINAL→原文（success）、INFERENCE→推演（warning）', () => {
    expect(formatSourceLabel('ORIGINAL')).toBe('原文');
    expect(sourceLabelTagType('ORIGINAL')).toBe('success');
    expect(formatSourceLabel('INFERENCE')).toBe('推演');
    expect(sourceLabelTagType('INFERENCE')).toBe('warning');
  });

  it('未知标签原样返回，空值兜底为「原文」', () => {
    expect(formatSourceLabel('OTHER')).toBe('OTHER');
    expect(sourceLabelTagType('OTHER')).toBe('info');
    expect(formatSourceLabel(null)).toBe('原文');
    expect(sourceLabelTagType(undefined)).toBe('success');
  });

  it('RULE_KB→规则库/知识库已有、AI_INFERENCE→AI 推演（待评估员判断）', () => {
    expect(formatIssueSource('RULE_KB')).toBe('规则库/知识库已有');
    expect(issueSourceTagType('RULE_KB')).toBe('success');
    expect(formatIssueSource('AI_INFERENCE')).toBe('AI 推演（待评估员判断）');
    expect(issueSourceTagType('AI_INFERENCE')).toBe('warning');
    expect(formatIssueSource(null)).toBe('—');
    expect(issueSourceTagType(undefined)).toBe('info');
  });

  it('hasQuote：仅非空 quote 才展示引用块（INFERENCE 无 quote）', () => {
    expect(hasQuote({ quote: '机舱内应配置灭火器' })).toBe(true);
    expect(hasQuote({ quote: '  ' })).toBe(false);
    expect(hasQuote({ quote: null })).toBe(false);
    expect(hasQuote(null)).toBe(false);
    expect(hasQuote(undefined)).toBe(false);
  });
});

describe('utils/interpret 核查清单类型与分组', () => {
  const items: ChecklistItem[] = [
    { type: 'PERSON', object: 'a', action: 'a', evidence: 'a', judgment: 'a', sampling: 'a' },
    { type: 'DOCUMENT', object: 'b', action: 'b', evidence: 'b', judgment: 'b', sampling: 'b' },
    { type: 'SITE', object: 'c', action: 'c', evidence: 'c', judgment: 'c', sampling: 'c' },
  ];

  it('类型映射：DOCUMENT/SITE/PERSON → 资料/现场/人员', () => {
    expect(formatChecklistType('DOCUMENT')).toBe('资料核查');
    expect(formatChecklistType('SITE')).toBe('现场核查');
    expect(formatChecklistType('PERSON')).toBe('人员访谈');
    expect(formatChecklistType('OTHER')).toBe('OTHER');
    expect(formatChecklistType(null)).toBe('—');
  });

  it('groupChecklist：按 资料→现场→人员 固定顺序分组', () => {
    const groups = groupChecklist(items);
    expect(groups.map((group) => group.type)).toEqual(['DOCUMENT', 'SITE', 'PERSON']);
    expect(groups[0].label).toBe('资料核查');
    expect(groups[0].items).toHaveLength(1);
    expect(groups[0].items[0].object).toBe('b');
  });

  it('groupChecklist：空数组 / null 返回空列表；未知类型追加在末尾', () => {
    expect(groupChecklist([])).toEqual([]);
    expect(groupChecklist(null)).toEqual([]);
    expect(groupChecklist(undefined)).toEqual([]);
    const groups = groupChecklist([{ type: 'OTHER', object: 'x', action: 'x', evidence: 'x', judgment: 'x', sampling: 'x' }]);
    expect(groups).toHaveLength(1);
    expect(groups[0].type).toBe('OTHER');
    expect(groups[0].label).toBe('OTHER');
  });
});

describe('utils/interpret 通用版与告警判定', () => {
  it('isGenericVersion：genericVersion=true 或 warnings 含 GENERIC_VERSION', () => {
    expect(isGenericVersion(buildResponse({ genericVersion: true }))).toBe(true);
    expect(
      isGenericVersion(
        buildResponse({ genericVersion: false, ai: { ...buildResponse().ai, warnings: [{ code: 'GENERIC_VERSION', message: GENERIC_VERSION_BANNER }] } }),
      ),
    ).toBe(true);
    expect(isGenericVersion(buildResponse())).toBe(false);
    expect(isGenericVersion(null)).toBe(false);
  });

  it('isCustomUnverified：clause 标记或 CUSTOM_UNVERIFIED 告警任一成立', () => {
    expect(isCustomUnverified(buildResponse())).toBe(true);
    const plain = buildResponse();
    plain.clause.isCustomUnverified = false;
    expect(isCustomUnverified(plain)).toBe(false);
    plain.ai.warnings = [{ code: 'CUSTOM_UNVERIFIED', message: '未官方核验' }];
    expect(isCustomUnverified(plain)).toBe(true);
    expect(isCustomUnverified(null)).toBe(false);
  });

  it('isDeprecated：warnings 含 DEPRECATED 时展示', () => {
    const resp = buildResponse();
    expect(isDeprecated(resp)).toBe(false);
    resp.ai.warnings = [{ code: 'DEPRECATED', message: '该标准版本已非现行有效' }];
    expect(isDeprecated(resp)).toBe(true);
    expect(isDeprecated(null)).toBe(false);
  });

  it('isNotGenerated / canRetry：NOT_GENERATED + suggestedActions 含 RETRY', () => {
    const resp = buildResponse();
    expect(isNotGenerated(resp)).toBe(false);
    expect(canRetry(resp)).toBe(false);
    const degraded = buildResponse();
    degraded.ai.aiStatus = 'NOT_GENERATED';
    degraded.ai.suggestedActions = [{ code: 'RETRY', label: '重试生成解读', params: {} }];
    expect(isNotGenerated(degraded)).toBe(true);
    expect(canRetry(degraded)).toBe(true);
    expect(canRetry(null)).toBe(false);
  });

  it('hasLinkedRules：空列表展示「暂无关联评分规则，不自动给分」', () => {
    expect(hasLinkedRules(buildResponse())).toBe(false);
    expect(hasLinkedRules(null)).toBe(false);
    const resp = buildResponse({
      linkedRules: [{ ruleId: '1', ruleCode: 'R-FIRE-001', ruleVersion: 'V1', title: '灭火器配备不足', level: 'GENERAL', summary: '摘要' }],
    });
    expect(hasLinkedRules(resp)).toBe(true);
  });
});

describe('utils/interpret 入参校验与请求体组装', () => {
  it('validateClauseId：非空数字通过，其余给中文文案', () => {
    expect(validateClauseId('5')).toBe('');
    expect(validateClauseId(' 12 ')).toBe('');
    expect(validateClauseId('')).toBe('请先选择要解读的条款，或粘贴数字条款 ID');
    expect(validateClauseId(null)).toBe('请先选择要解读的条款，或粘贴数字条款 ID');
    expect(validateClauseId('abc')).toBe('条款 ID 必须为数字');
  });

  it('validateSupplement：≤500 字通过，超限给中文文案', () => {
    expect(validateSupplement('')).toBe('');
    expect(validateSupplement('   ')).toBe('');
    expect(validateSupplement('x'.repeat(500))).toBe('');
    expect(validateSupplement(`  ${'x'.repeat(501)}  `)).toContain('500');
  });

  it('validateNoteContent：去空白 1–5000 字', () => {
    expect(validateNoteContent('结论')).toBe('');
    expect(validateNoteContent('   ')).toBe('请填写笔记内容');
    expect(validateNoteContent('x'.repeat(5001))).toContain('5000');
    expect(validateNoteContent(null)).toBe('请填写笔记内容');
  });

  it('buildInterpretPayload：空串 projectId/supplement 不下发', () => {
    expect(buildInterpretPayload({ clauseId: ' 5 ' })).toEqual({ clauseId: '5' });
    expect(
      buildInterpretPayload({ clauseId: '5', projectId: ' 1 ', supplement: ' 重点检查台账 ' }),
    ).toEqual({ clauseId: '5', projectId: '1', supplement: '重点检查台账' });
    expect(buildInterpretPayload({ clauseId: '5', projectId: '', supplement: null })).toEqual({ clauseId: '5' });
  });
});

describe('utils/interpret 文本格式化', () => {
  it('truncateText：压缩空白并截断', () => {
    expect(truncateText('灭火器  检查\n周期', 40)).toBe('灭火器 检查 周期');
    expect(truncateText('x'.repeat(41), 40)).toBe(`${'x'.repeat(40)}…`);
    expect(truncateText(null)).toBe('—');
  });
});
