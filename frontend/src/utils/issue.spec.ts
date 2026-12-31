import { describe, expect, it } from 'vitest';
import {
  buildEvidenceItems,
  buildSupplementAnswers,
  canConfirmOrReject,
  canCopy,
  canGenerateRemediation,
  canSubmitReview,
  canVoid,
  formatEvidenceStatus,
  formatIssueState,
  formatIssueType,
  formatPointsDisplay,
  formatPointsState,
  formatSeverity,
  formatSlotSource,
  evidenceStatusTagType,
  issueStateTagType,
  pointsStateTagType,
  severityTagType,
  slotSourceTagType,
  splitNormalizedSegments,
} from './issue';

describe('utils/issue 状态映射', () => {
  it('问题单七态中文映射与颜色', () => {
    expect(formatIssueState('DRAFT')).toBe('草稿');
    expect(formatIssueState('PENDING_FACTS')).toBe('待补事实');
    expect(formatIssueState('AI_GENERATED')).toBe('已生成');
    expect(formatIssueState('PENDING_REVIEW')).toBe('待复核');
    expect(formatIssueState('CONFIRMED')).toBe('已确认');
    expect(formatIssueState('REJECTED')).toBe('已驳回');
    expect(formatIssueState('VOIDED')).toBe('已作废');
    expect(formatIssueState(null)).toBe('—');
    expect(formatIssueState('OTHER')).toBe('OTHER');

    expect(issueStateTagType('CONFIRMED')).toBe('success');
    expect(issueStateTagType('REJECTED')).toBe('danger');
    expect(issueStateTagType('DRAFT')).toBe('info');
    expect(issueStateTagType(null)).toBe('info');
    expect(issueStateTagType('UNKNOWN')).toBe('info');
  });

  it('槽位来源徽标：用户填写/追问回答/企业档案', () => {
    expect(formatSlotSource('USER_INPUT')).toBe('用户填写');
    expect(formatSlotSource('FOLLOW_UP')).toBe('追问回答');
    expect(formatSlotSource('ENTERPRISE_PROFILE')).toBe('企业档案');
    expect(formatSlotSource(null)).toBe('未填写');

    expect(slotSourceTagType('USER_INPUT')).toBe('info');
    expect(slotSourceTagType('FOLLOW_UP')).toBe('success');
    expect(slotSourceTagType('ENTERPRISE_PROFILE')).toBe('warning');
  });

  it('扣分状态映射与颜色', () => {
    expect(formatPointsState('CALCULATED')).toBe('已计算');
    expect(formatPointsState('PENDING_MANUAL')).toBe('待人工选择');
    expect(formatPointsState('PENDING_SUPPLEMENT')).toBe('待补数量/规则');
    expect(formatPointsState('MANUAL_ADJUSTED')).toBe('人工核定');

    expect(pointsStateTagType('CALCULATED')).toBe('success');
    expect(pointsStateTagType('PENDING_MANUAL')).toBe('warning');
    expect(pointsStateTagType('PENDING_SUPPLEMENT')).toBe('warning');
    expect(pointsStateTagType('MANUAL_ADJUSTED')).toBe('info');
  });

  it('证据状态映射与颜色', () => {
    expect(formatEvidenceStatus('PENDING_EVIDENCE')).toBe('证据待补');
    expect(formatEvidenceStatus('COMPLETE')).toBe('证据齐全');
    expect(evidenceStatusTagType('PENDING_EVIDENCE')).toBe('warning');
    expect(evidenceStatusTagType('COMPLETE')).toBe('success');
  });

  it('严重等级与问题类型映射', () => {
    expect(formatSeverity('GENERAL')).toBe('一般');
    expect(formatSeverity('IMPORTANT')).toBe('较重');
    expect(formatSeverity('SEVERE')).toBe('严重');
    expect(severityTagType('SEVERE')).toBe('danger');

    expect(formatIssueType('COMPLIANCE')).toBe('合规类');
    expect(formatIssueType('MANAGEMENT')).toBe('管理类');
    expect(formatIssueType('SITE')).toBe('现场类');
    expect(formatIssueType('OTHER')).toBe('OTHER');
  });
});

describe('utils/issue 状态机判定', () => {
  it('提交复核仅三个前置状态', () => {
    expect(canSubmitReview('DRAFT')).toBe(true);
    expect(canSubmitReview('PENDING_FACTS')).toBe(true);
    expect(canSubmitReview('AI_GENERATED')).toBe(true);
    expect(canSubmitReview('PENDING_REVIEW')).toBe(false);
    expect(canSubmitReview('CONFIRMED')).toBe(false);
    expect(canSubmitReview('VOIDED')).toBe(false);
  });

  it('确认/驳回仅 PENDING_REVIEW；作废仅 CONFIRMED', () => {
    expect(canConfirmOrReject('PENDING_REVIEW')).toBe(true);
    expect(canConfirmOrReject('CONFIRMED')).toBe(false);
    expect(canVoid('CONFIRMED')).toBe(true);
    expect(canVoid('PENDING_REVIEW')).toBe(false);
  });

  it('复制仅 CONFIRMED/REJECTED；生成方案仅 AI_GENERATED/CONFIRMED', () => {
    expect(canCopy('CONFIRMED')).toBe(true);
    expect(canCopy('REJECTED')).toBe(true);
    expect(canCopy('DRAFT')).toBe(false);
    expect(canGenerateRemediation('AI_GENERATED')).toBe(true);
    expect(canGenerateRemediation('CONFIRMED')).toBe(true);
    expect(canGenerateRemediation('PENDING_FACTS')).toBe(false);
  });
});

describe('utils/issue 规范文本占位符切分', () => {
  it('按【待补充：X】切分并标注占位符', () => {
    const segments = splitNormalizedSegments('2026-12-31 检查发现，机舱内灭火器共 2 具压力表超压。【待补充：风险后果】');
    expect(segments).toHaveLength(2);
    expect(segments[0]).toEqual({
      text: '2026-12-31 检查发现，机舱内灭火器共 2 具压力表超压。',
      placeholder: false,
    });
    expect(segments[1]).toEqual({ text: '【待补充：风险后果】', placeholder: true });
  });

  it('多个占位符与前后普通文本', () => {
    const segments = splitNormalizedSegments('前【待补充：时间】中【待补充：地点】后');
    expect(segments.map((item) => item.placeholder)).toEqual([false, true, false, true, false]);
    expect(segments.map((item) => item.text)).toEqual(['前', '【待补充：时间】', '中', '【待补充：地点】', '后']);
  });

  it('空文本返回空数组；无占位符整段为普通文本', () => {
    expect(splitNormalizedSegments(null)).toEqual([]);
    expect(splitNormalizedSegments('')).toEqual([]);
    expect(splitNormalizedSegments('没有占位符的句子')).toEqual([{ text: '没有占位符的句子', placeholder: false }]);
  });
});

describe('utils/issue 追问与证据组装', () => {
  it('buildSupplementAnswers：跳过未填项并透传单位', () => {
    const answers = buildSupplementAnswers({
      time: { value: ' 2026-12-31 ', unit: '' },
      location: { value: '', unit: '' },
      quantity: { value: '2', unit: ' 具 ' },
    });
    expect(answers).toEqual([
      { field: 'time', value: '2026-12-31' },
      { field: 'quantity', value: '2', unit: '具' },
    ]);
  });

  it('buildEvidenceItems：按行拆分、去空行、超长截断 200 字', () => {
    const longLine = 'x'.repeat(210);
    const items = buildEvidenceItems(`  现场照片 2 张 \n\n${longLine}\r\n检查记录`);
    expect(items).toHaveLength(3);
    expect(items[0]).toEqual({ description: '现场照片 2 张' });
    expect(items[1].description).toHaveLength(200);
    expect(items[2]).toEqual({ description: '检查记录' });
    expect(buildEvidenceItems('   \n  ')).toEqual([]);
  });
});

describe('utils/issue 扣分展示', () => {
  it('有分值直接展示；RANGE 未定显示区间并提示人工选择', () => {
    expect(formatPointsDisplay(2, null)).toBe('2 分');
    expect(formatPointsDisplay(null, { lower: 1, upper: 4, scoreMode: 'RANGE' })).toBe('1–4 分（需人工选择）');
    expect(formatPointsDisplay(null, { lower: null, upper: null, scoreMode: 'FIXED' })).toBe('待计算');
    expect(formatPointsDisplay(null, null)).toBe('待计算');
  });
});
