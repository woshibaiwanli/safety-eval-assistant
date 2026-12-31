import { describe, expect, it } from 'vitest';
import {
  clauseStatusTagType,
  cleanTags,
  collectDomainTags,
  documentStatusTagType,
  documentStatusText,
  documentStatusType,
  effectStatusTagType,
  formatAnchorDetail,
  formatEffectStatus,
  formatAnchorPages,
  formatCheckCode,
  formatClauseCountText,
  formatClauseStatus,
  formatDeactivateAction,
  formatDocumentStatus,
  formatMandatory,
  formatParseState,
  formatSourceType,
  formatVersionStatus,
  isParseBusy,
  mandatoryTagType,
  parseStateTagType,
  sourceTypeTagType,
  summarizeClauseText,
  versionStatusTagType,
} from './kb';

describe('kb 枚举中文映射', () => {
  it('来源类型：官方标准 / 自定义标准', () => {
    expect(formatSourceType('OFFICIAL')).toBe('官方标准');
    expect(formatSourceType('CUSTOM')).toBe('自定义标准');
    expect(formatSourceType(undefined)).toBe('—');
    expect(formatSourceType('OTHER')).toBe('OTHER');
    expect(sourceTypeTagType('OFFICIAL')).toBe('success');
    expect(sourceTypeTagType('CUSTOM')).toBe('warning');
  });

  it('版本状态：草稿 / 已发布 / 已废止 / 已被替代', () => {
    expect(formatVersionStatus('DRAFT')).toBe('草稿');
    expect(formatVersionStatus('EFFECTIVE')).toBe('已发布');
    expect(formatVersionStatus('REPEALED')).toBe('已废止');
    expect(formatVersionStatus('SUPERSEDED')).toBe('已被替代');
    expect(formatVersionStatus(null)).toBe('未知');
    expect(versionStatusTagType('DRAFT')).toBe('info');
    expect(versionStatusTagType('EFFECTIVE')).toBe('success');
    expect(versionStatusTagType('REPEALED')).toBe('danger');
    expect(versionStatusTagType('SUPERSEDED')).toBe('warning');
  });

  it('文档状态：结合 effectStatus 与 lifecycleState', () => {
    expect(formatDocumentStatus('EFFECTIVE', 'PUBLISHED')).toBe('已发布');
    expect(formatDocumentStatus('REPEALED', 'DISABLED')).toBe('已废止');
    expect(formatDocumentStatus('SUPERSEDED', 'DISABLED')).toBe('已被替代');
    expect(formatDocumentStatus('NOT_EFFECTIVE', 'DRAFT')).toBe('草稿');
    expect(formatDocumentStatus('NOT_EFFECTIVE', 'DISABLED')).toBe('已停用');
    expect(formatDocumentStatus('NOT_EFFECTIVE', 'PUBLISHED')).toBe('已发布');
    expect(formatDocumentStatus(null, null)).toBe('草稿');

    expect(documentStatusTagType('EFFECTIVE', 'PUBLISHED')).toBe('success');
    expect(documentStatusTagType('REPEALED', 'DISABLED')).toBe('danger');
    expect(documentStatusTagType('SUPERSEDED', 'DISABLED')).toBe('warning');
    expect(documentStatusTagType('NOT_EFFECTIVE', 'DRAFT')).toBe('info');

    expect(documentStatusText({ effectStatus: 'EFFECTIVE', lifecycleState: 'PUBLISHED' })).toBe('已发布');
    expect(documentStatusType({ effectStatus: 'REPEALED', lifecycleState: 'DISABLED' })).toBe('danger');
  });

  it('解析状态与繁忙判断', () => {
    expect(formatParseState('NOT_PARSED')).toBe('未解析');
    expect(formatParseState('QUEUED')).toBe('排队中');
    expect(formatParseState('PARSING')).toBe('解析中');
    expect(formatParseState('PARSED')).toBe('已解析');
    expect(formatParseState('FAILED')).toBe('解析失败');
    expect(parseStateTagType('FAILED')).toBe('danger');
    expect(parseStateTagType('PARSED')).toBe('success');
    expect(parseStateTagType('QUEUED')).toBe('warning');
    expect(parseStateTagType('NOT_PARSED')).toBe('info');
    expect(isParseBusy('QUEUED')).toBe(true);
    expect(isParseBusy('PARSING')).toBe(true);
    expect(isParseBusy('PARSED')).toBe(false);
    expect(isParseBusy(null)).toBe(false);
  });

  it('强制属性与条款状态', () => {
    expect(formatMandatory('MANDATORY')).toBe('强制');
    expect(formatMandatory('RECOMMENDED')).toBe('推荐');
    expect(formatMandatory('UNSPECIFIED')).toBe('未标注');
    expect(mandatoryTagType('MANDATORY')).toBe('danger');
    expect(mandatoryTagType('RECOMMENDED')).toBe('warning');
    expect(mandatoryTagType('UNSPECIFIED')).toBe('info');

    expect(formatClauseStatus('DRAFT')).toBe('草稿');
    expect(formatClauseStatus('CURRENT')).toBe('现行');
    expect(formatClauseStatus('INVALID')).toBe('已失效');
    expect(clauseStatusTagType('CURRENT')).toBe('success');
    expect(clauseStatusTagType('INVALID')).toBe('danger');
  });

  it('生效状态：现行 / 已废止 / 已被替代 / 草稿 / 未生效', () => {
    expect(formatEffectStatus('EFFECTIVE')).toBe('现行');
    expect(formatEffectStatus('REPEALED')).toBe('已废止');
    expect(formatEffectStatus('SUPERSEDED')).toBe('已被替代');
    expect(formatEffectStatus('DRAFT')).toBe('草稿');
    expect(formatEffectStatus('NOT_EFFECTIVE')).toBe('未生效');
    expect(formatEffectStatus(null)).toBe('—');
    expect(formatEffectStatus('OTHER')).toBe('OTHER');

    expect(effectStatusTagType('EFFECTIVE')).toBe('success');
    expect(effectStatusTagType('REPEALED')).toBe('danger');
    expect(effectStatusTagType('SUPERSEDED')).toBe('warning');
    expect(effectStatusTagType('DRAFT')).toBe('info');
    expect(effectStatusTagType('NOT_EFFECTIVE')).toBe('info');
    expect(effectStatusTagType(undefined)).toBe('info');
    expect(effectStatusTagType('OTHER')).toBe('info');
  });

  it('停用动作与校验项编码', () => {
    expect(formatDeactivateAction('DEPRECATE')).toBe('废止');
    expect(formatDeactivateAction('SUPERSEDE')).toBe('替代');
    expect(formatDeactivateAction(null)).toBe('—');

    expect(formatCheckCode('NO_CLAUSES')).toBe('没有条款');
    expect(formatCheckCode('EMPTY_CONTENT')).toBe('正文为空');
    expect(formatCheckCode('MISSING_DOMAIN_TAGS')).toBe('缺少领域标签');
    expect(formatCheckCode('MISSING_REVIEWER')).toBe('缺少核对人/核对日期');
    expect(formatCheckCode('MISSING_EFFECTIVE_DATE')).toBe('缺少实施日期');
    expect(formatCheckCode('CUSTOM_UNVERIFIED')).toBe('自定义标准未官方核验');
    expect(formatCheckCode('SOME_NEW_CODE')).toBe('SOME_NEW_CODE');
    expect(formatCheckCode(null)).toBe('未知校验项');
  });
});

describe('kb 格式化工具', () => {
  it('锚点页码压缩展示', () => {
    expect(formatAnchorPages([])).toBe('—');
    expect(formatAnchorPages(null)).toBe('—');
    expect(formatAnchorPages([{ page: 3, charStart: 0, charEnd: 10, clauseNoPath: 'a', fileId: '1' }])).toBe('第 3 页');
    expect(
      formatAnchorPages([
        { page: 3, charStart: 0, charEnd: 10, clauseNoPath: 'a', fileId: '1' },
        { page: 1, charStart: 0, charEnd: 10, clauseNoPath: 'a', fileId: '1' },
        { page: 3, charStart: 10, charEnd: 20, clauseNoPath: 'a', fileId: '1' },
      ]),
    ).toBe('第 1、3 页');
  });

  it('锚点明细展示', () => {
    expect(formatAnchorDetail({ page: 3, charStart: 120, charEnd: 486, clauseNoPath: '5.2.1', fileId: '12' })).toBe(
      '第 3 页 · 字符 120–486 · 5.2.1',
    );
    expect(formatAnchorDetail({ page: 1, charStart: 0, charEnd: 10, clauseNoPath: '', fileId: null })).toBe(
      '第 1 页 · 字符 0–10',
    );
  });

  it('版本条款数：草稿用实时数，已发布优先用发布时数量', () => {
    expect(formatClauseCountText({ effectStatus: 'DRAFT', clauseCount: 3, publishedClauseCount: null })).toBe('3');
    expect(formatClauseCountText({ effectStatus: 'EFFECTIVE', clauseCount: 4, publishedClauseCount: 44 })).toBe('44');
    expect(formatClauseCountText({ effectStatus: 'REPEALED', clauseCount: 4, publishedClauseCount: null })).toBe('4');
    expect(formatClauseCountText({ effectStatus: 'EFFECTIVE', clauseCount: 4, publishedClauseCount: null })).toBe('4');
    expect(
      formatClauseCountText({
        effectStatus: 'EFFECTIVE',
        clauseCount: null as unknown as number,
        publishedClauseCount: null,
      }),
    ).toBe('—');
  });

  it('条款正文摘要：压缩空白、超长截断、空白返回占位符', () => {
    expect(summarizeClauseText('')).toBe('—');
    expect(summarizeClauseText('   \n  ')).toBe('—');
    expect(summarizeClauseText('第一行\n第二行')).toBe('第一行 第二行');
    const long = '甲'.repeat(70);
    expect(summarizeClauseText(long, 60)).toBe(`${'甲'.repeat(60)}…`);
    expect(summarizeClauseText('短文本', 60)).toBe('短文本');
  });

  it('标签清洗与收集：去空、去重、保持顺序', () => {
    expect(cleanTags([' 消防与应急 ', '安全管理', '消防与应急', '', '  '])).toEqual(['消防与应急', '安全管理']);
    expect(cleanTags(null)).toEqual([]);

    const tags = collectDomainTags(
      [{ domainTags: ['消防与应急', '设备设施'] }, { domainTags: ['设备设施', '作业安全'] }],
      ['总则'],
    );
    expect(tags).toEqual(['总则', '消防与应急', '设备设施', '作业安全']);
  });
});
